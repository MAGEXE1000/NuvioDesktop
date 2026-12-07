package com.nuvio.app.features.player.desktop

import java.awt.Component
import java.awt.Container
import java.awt.Window
import java.lang.reflect.Field
import java.lang.reflect.Method
import org.jetbrains.skia.DirectContext
import org.jetbrains.skiko.SkiaLayer

internal data class SkikoD3d12Handles(
    val adapterPtr: Long,
    val d3d12DevicePtr: Long,
    val directContext: DirectContext,
)

/**
 * Resolves the active Skiko Direct3DRenderer's DXGI adapter and ID3D12Device pointers
 * so native Rust D3D11/WGL interop textures can be shared directly on the same GPU
 * without CPU readback. Returns null on OpenGL/Software/non-Windows backends.
 */
internal object DesktopSkikoD3d12Bridge {
    private const val D3D_RENDERER_CLASS = "org.jetbrains.skiko.renderer.Direct3DRenderer"

    @Volatile
    private var reflectionInitialized = false

    @Volatile
    private var frameDriverManagerField: Field? = null

    @Volatile
    private var fallbackCurrentField: Field? = null

    @Volatile
    private var getRendererMethod: Method? = null

    @Volatile
    private var d3dAdapterField: Field? = null

    @Volatile
    private var d3dDeviceField: Field? = null

    @Volatile
    private var d3dContextField: Field? = null

    @Volatile
    private var getDirectXDeviceMethod: Method? = null

    fun resolveHandles(): SkikoD3d12Handles? {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return null
        val windows = Window.getWindows()
        // Check focused/active windows first, then any displayable window.
        val ordered = windows.sortedByDescending { if (it.isActive || it.isFocused) 1 else 0 }
        for (win in ordered) {
            if (!win.isDisplayable) continue
            val layer = findSkiaLayer(win) ?: continue
            val handles = extractHandlesFromLayer(layer)
            if (handles != null) return handles
        }
        return null
    }

    private fun findSkiaLayer(component: Component): SkiaLayer? {
        if (component is SkiaLayer) return component
        if (component is Container) {
            val count = component.componentCount
            for (i in 0 until count) {
                val child = runCatching { component.getComponent(i) }.getOrNull() ?: continue
                val found = findSkiaLayer(child)
                if (found != null) return found
            }
        }
        return null
    }

    private fun ensureReflection(rendererClass: Class<*>): Boolean {
        if (reflectionInitialized) {
            return frameDriverManagerField != null &&
                fallbackCurrentField != null &&
                getRendererMethod != null &&
                d3dAdapterField != null &&
                d3dDeviceField != null &&
                d3dContextField != null &&
                getDirectXDeviceMethod != null
        }
        synchronized(this) {
            if (!reflectionInitialized) {
                runCatching {
                    val fdm = SkiaLayer::class.java.getDeclaredField("frameDriverManager").apply {
                        isAccessible = true
                    }
                    val fbClass = Class.forName("org.jetbrains.skiko.renderer.RenderApiFallbackManager")
                    val fbCurrent = fbClass.getDeclaredField("current").apply {
                        isAccessible = true
                    }
                    val fdClass = Class.forName("org.jetbrains.skiko.renderer.FrameDriver")
                    val fdRenderer = fdClass.getDeclaredMethod("getRenderer").apply {
                        isAccessible = true
                    }
                    val adapterFld = rendererClass.getDeclaredField("adapter").apply {
                        isAccessible = true
                    }
                    val deviceFld = rendererClass.getDeclaredField("device").apply {
                        isAccessible = true
                    }
                    val ctxFld = rendererClass.getDeclaredField("context").apply {
                        isAccessible = true
                    }
                    val getDxDev = rendererClass.getDeclaredMethod("getDirectXDevice", Long::class.javaPrimitiveType).apply {
                        isAccessible = true
                    }
                    frameDriverManagerField = fdm
                    fallbackCurrentField = fbCurrent
                    getRendererMethod = fdRenderer
                    d3dAdapterField = adapterFld
                    d3dDeviceField = deviceFld
                    d3dContextField = ctxFld
                    getDirectXDeviceMethod = getDxDev
                }
                reflectionInitialized = true
            }
        }
        return d3dDeviceField != null && d3dContextField != null && getDirectXDeviceMethod != null
    }

    private fun extractHandlesFromLayer(layer: SkiaLayer): SkikoD3d12Handles? = runCatching {
        val fdm = frameDriverManagerField ?: SkiaLayer::class.java.getDeclaredField("frameDriverManager").apply {
            isAccessible = true
            frameDriverManagerField = this
        }
        val manager = fdm.get(layer) ?: return null
        val curFld = fallbackCurrentField ?: manager.javaClass.getDeclaredField("current").apply {
            isAccessible = true
            fallbackCurrentField = this
        }
        val driver = curFld.get(manager) ?: return null
        val getRend = getRendererMethod ?: driver.javaClass.getDeclaredMethod("getRenderer").apply {
            isAccessible = true
            getRendererMethod = this
        }
        val renderer = getRend.invoke(driver) ?: return null
        if (renderer.javaClass.name != D3D_RENDERER_CLASS) return null
        if (!ensureReflection(renderer.javaClass)) return null

        val adapterPtr = (d3dAdapterField?.getLong(renderer)) ?: 0L
        val rawDevice = (d3dDeviceField?.getLong(renderer)) ?: 0L
        if (rawDevice == 0L) return null
        val d3d12DevicePtr = (getDirectXDeviceMethod?.invoke(renderer, rawDevice) as? Long) ?: 0L
        if (d3d12DevicePtr == 0L) return null
        val directContext = (d3dContextField?.get(renderer) as? DirectContext) ?: return null
        if (directContext.isClosed) return null
        SkikoD3d12Handles(
            adapterPtr = adapterPtr,
            d3d12DevicePtr = d3d12DevicePtr,
            directContext = directContext,
        )
    }.getOrNull()
}
