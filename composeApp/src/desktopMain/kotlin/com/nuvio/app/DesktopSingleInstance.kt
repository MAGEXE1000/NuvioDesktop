package com.nuvio.app

import com.nuvio.app.core.nativeopt.WindowsRustCore
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.Closeable
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.Properties
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.Volatile
import kotlin.system.exitProcess

internal class DesktopSingleInstance private constructor(
    private val lockFile: RandomAccessFile,
    private val fileLock: FileLock,
    private val ipcFile: Path,
    private val serverSocket: ServerSocket,
    private val token: String,
) : Closeable {
    private val closed = AtomicBoolean(false)
    private val handlerLock = Any()
    private val pendingActivations = mutableListOf<List<String>>()
    private var activationHandler: ((List<String>) -> Unit)? = null

    private val listenerThread = Thread({
        listenLoop()
    }, "nuvio-single-instance-ipc").apply {
        isDaemon = true
        start()
    }

    fun registerActivationHandler(handler: (List<String>) -> Unit) {
        val queued: List<List<String>>
        synchronized(handlerLock) {
            activationHandler = handler
            queued = if (pendingActivations.isEmpty()) {
                emptyList()
            } else {
                pendingActivations.toList().also { pendingActivations.clear() }
            }
        }
        queued.forEach { args ->
            runCatching { handler(args) }
        }
    }

    private fun listenLoop() {
        while (!closed.get() && !serverSocket.isClosed) {
            val client = try {
                serverSocket.accept()
            } catch (_: SocketException) {
                break
            } catch (_: Throwable) {
                if (closed.get()) break else continue
            }
            handleClient(client)
        }
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            runCatching {
                socket.soTimeout = IPC_SOCKET_TIMEOUT_MS
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                val line = reader.readLine() ?: return@runCatching
                val parts = line.split('\t')
                if (parts.size < 2 || parts[0] != token || parts[1] != COMMAND_ACTIVATE) {
                    return@runCatching
                }
                val decodedArgs = parts.drop(2).mapNotNull { encoded ->
                    runCatching {
                        String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8)
                    }.getOrNull()
                }
                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))
                writer.write("OK\n")
                writer.flush()
                dispatchActivation(decodedArgs)
            }
        }
    }

    private fun dispatchActivation(args: List<String>) {
        val handler = synchronized(handlerLock) {
            val current = activationHandler
            if (current == null) {
                pendingActivations += args
            }
            current
        }
        if (handler != null) {
            runCatching { handler(args) }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(handlerLock) {
            activationHandler = null
            pendingActivations.clear()
        }
        runCatching { serverSocket.close() }
        runCatching { Files.deleteIfExists(ipcFile) }
        runCatching { if (fileLock.isValid) fileLock.release() }
        runCatching { lockFile.close() }
        runCatching {
            if (Thread.currentThread() !== listenerThread) {
                listenerThread.join(250L)
            }
        }
    }

    companion object {
        private const val LOCK_FILE_NAME = "nuvio.instance.lock"
        private const val IPC_FILE_NAME = "nuvio.instance.ipc"
        private const val COMMAND_ACTIVATE = "ACTIVATE"
        private const val IPC_SOCKET_TIMEOUT_MS = 1_000
        private const val CLIENT_TIMEOUT_MS = 600
        private const val IPC_READ_ATTEMPTS = 5
        private const val IPC_READ_DELAY_MS = 100L

        fun tryAcquireOrNotifyExisting(
            lockDir: Path,
            args: Array<String> = emptyArray(),
            onAllowForeground: (Long) -> Unit = { pid -> WindowsRustCore.allowSetForegroundWindow(pid) },
        ): DesktopSingleInstance? {
            Files.createDirectories(lockDir)
            val lockPath = lockDir.resolve(LOCK_FILE_NAME)
            val ipcPath = lockDir.resolve(IPC_FILE_NAME)
            val raf = RandomAccessFile(lockPath.toFile(), "rw")
            val lock = try {
                raf.channel.tryLock()
            } catch (_: OverlappingFileLockException) {
                null
            } catch (error: Throwable) {
                runCatching { raf.close() }
                throw error
            }

            if (lock == null) {
                runCatching { raf.close() }
                notifyExistingInstance(ipcPath, args, onAllowForeground)
                return null
            }

            return try {
                val loopback = InetAddress.getByName("127.0.0.1")
                val server = ServerSocket(0, 8, loopback)
                val token = UUID.randomUUID().toString()
                val pid = runCatching { ProcessHandle.current().pid() }.getOrDefault(0L)
                writeIpcMetadata(ipcPath, server.localPort, token, pid)
                DesktopSingleInstance(
                    lockFile = raf,
                    fileLock = lock,
                    ipcFile = ipcPath,
                    serverSocket = server,
                    token = token,
                )
            } catch (error: Throwable) {
                runCatching { if (lock.isValid) lock.release() }
                runCatching { raf.close() }
                throw error
            }
        }

        private fun writeIpcMetadata(ipcPath: Path, port: Int, token: String, pid: Long) {
            val tmpPath = ipcPath.resolveSibling("$IPC_FILE_NAME.tmp.$pid")
            val content = "port=$port\ntoken=$token\npid=$pid\n"
            Files.writeString(tmpPath, content, StandardCharsets.UTF_8)
            runCatching {
                Files.move(tmpPath, ipcPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }.getOrElse {
                Files.move(tmpPath, ipcPath, StandardCopyOption.REPLACE_EXISTING)
            }
        }

        private data class IpcEndpoint(
            val port: Int,
            val token: String,
            val pid: Long,
        )

        private fun readIpcMetadata(ipcPath: Path): IpcEndpoint? {
            for (attempt in 0 until IPC_READ_ATTEMPTS) {
                if (Files.isRegularFile(ipcPath)) {
                    val props = runCatching {
                        Properties().apply {
                            Files.newBufferedReader(ipcPath, StandardCharsets.UTF_8).use(::load)
                        }
                    }.getOrNull()
                    val port = props?.getProperty("port")?.toIntOrNull()
                    val token = props?.getProperty("token")?.takeIf(String::isNotBlank)
                    val pid = props?.getProperty("pid")?.toLongOrNull() ?: 0L
                    if (port != null && port in 1..65535 && token != null) {
                        return IpcEndpoint(port = port, token = token, pid = pid)
                    }
                }
                if (attempt + 1 < IPC_READ_ATTEMPTS) {
                    runCatching { Thread.sleep(IPC_READ_DELAY_MS) }
                }
            }
            return null
        }

        private fun notifyExistingInstance(
            ipcPath: Path,
            args: Array<String>,
            onAllowForeground: (Long) -> Unit,
        ) {
            val endpoint = readIpcMetadata(ipcPath) ?: return
            if (endpoint.pid > 0L) {
                runCatching { onAllowForeground(endpoint.pid) }
            }
            runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", endpoint.port), CLIENT_TIMEOUT_MS)
                    socket.soTimeout = CLIENT_TIMEOUT_MS
                    val encodedArgs = args.map { arg ->
                        Base64.getUrlEncoder().withoutPadding()
                            .encodeToString(arg.toByteArray(StandardCharsets.UTF_8))
                    }
                    val message = buildString {
                        append(endpoint.token)
                        append('\t')
                        append(COMMAND_ACTIVATE)
                        encodedArgs.forEach { encoded ->
                            append('\t')
                            append(encoded)
                        }
                        append('\n')
                    }
                    val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))
                    writer.write(message)
                    writer.flush()
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                    reader.readLine()
                }
            }
        }
    }
}

internal object DesktopSingleInstanceManager {
    @Volatile
    private var activeInstance: DesktopSingleInstance? = null

    fun acquireOrExit(lockDir: Path, args: Array<String>) {
        val instance = runCatching {
            DesktopSingleInstance.tryAcquireOrNotifyExisting(lockDir, args)
        }.getOrElse {
            // Never block startup on an unexpected filesystem/socket anomaly.
            return
        }
        if (instance == null) {
            exitProcess(0)
        }
        activeInstance = instance
    }

    fun registerActivationHandler(handler: (List<String>) -> Unit) {
        activeInstance?.registerActivationHandler(handler)
    }

    fun release() {
        val current = activeInstance
        activeInstance = null
        runCatching { current?.close() }
    }
}
