package com.nuvio.app.features.player.desktop

import java.awt.Component
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.awt.dnd.DropTargetEvent
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.swing.SwingUtilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private val SupportedSubtitleExtensions = setOf("srt", "vtt", "ass", "ssa")

internal fun isSupportedSubtitleFileName(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").trim().lowercase(Locale.ROOT)
    return ext in SupportedSubtitleExtensions
}

internal fun extractDroppedSubtitleFile(files: List<File>): File? =
    files.firstOrNull { file ->
        file.isFile && file.canRead() && isSupportedSubtitleFileName(file.name)
    }

internal object DesktopSubtitleDropBus {
    private val nextToken = AtomicLong(0L)
    private val _isDragHovering = MutableStateFlow(false)
    val isDragHovering: StateFlow<Boolean> = _isDragHovering.asStateFlow()

    private val _lastDroppedFile = MutableStateFlow<Pair<Long, String>?>(null)
    val lastDroppedFile: StateFlow<Pair<Long, String>?> = _lastDroppedFile.asStateFlow()

    fun setDragHovering(active: Boolean) {
        _isDragHovering.value = active
    }

    fun notifyDropped(fileName: String) {
        _isDragHovering.value = false
        _lastDroppedFile.value = nextToken.incrementAndGet() to fileName
    }

    fun reset() {
        _isDragHovering.value = false
    }
}

internal fun installDesktopSubtitleDropTarget(
    host: Component,
    onSubtitleDropped: (File) -> Unit,
): () -> Unit {
    val targetComponent = SwingUtilities.getWindowAncestor(host) ?: host
    val previousDropTarget = targetComponent.dropTarget
    val listener = object : DropTargetAdapter() {
        private fun hasSupportedFiles(dtde: DropTargetDragEvent): Boolean {
            if (!dtde.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) return false
            val files = runCatching {
                @Suppress("UNCHECKED_CAST")
                dtde.transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<File>
            }.getOrNull()
            // On Windows, Java AWT may defer transfer data until drop(); accept fileListFlavor optimistically.
            return files == null || extractDroppedSubtitleFile(files) != null
        }

        override fun dragEnter(dtde: DropTargetDragEvent) {
            if (hasSupportedFiles(dtde)) {
                dtde.acceptDrag(DnDConstants.ACTION_COPY)
                DesktopSubtitleDropBus.setDragHovering(true)
            } else {
                dtde.rejectDrag()
            }
        }

        override fun dragOver(dtde: DropTargetDragEvent) {
            if (hasSupportedFiles(dtde)) {
                dtde.acceptDrag(DnDConstants.ACTION_COPY)
            } else {
                dtde.rejectDrag()
            }
        }

        override fun dragExit(dte: DropTargetEvent) {
            DesktopSubtitleDropBus.setDragHovering(false)
        }

        override fun drop(dtde: DropTargetDropEvent) {
            DesktopSubtitleDropBus.setDragHovering(false)
            if (!dtde.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                dtde.rejectDrop()
                return
            }
            dtde.acceptDrop(DnDConstants.ACTION_COPY)
            val files = runCatching {
                @Suppress("UNCHECKED_CAST")
                dtde.transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<File>
            }.getOrNull().orEmpty()
            val subtitleFile = extractDroppedSubtitleFile(files)
            if (subtitleFile != null) {
                dtde.dropComplete(true)
                SwingUtilities.invokeLater { onSubtitleDropped(subtitleFile) }
            } else {
                dtde.dropComplete(false)
            }
        }
    }
    val customDropTarget = DropTarget(targetComponent, DnDConstants.ACTION_COPY, listener, true)
    targetComponent.dropTarget = customDropTarget

    return {
        DesktopSubtitleDropBus.reset()
        if (targetComponent.dropTarget === customDropTarget) {
            targetComponent.dropTarget = previousDropTarget
        }
    }
}
