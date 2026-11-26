package com.example.friends

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.TextureView
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.ThreadUtils
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.concurrent.CountDownLatch

/**
 * TextureView-backed WebRTC VideoSink using EglRenderer.
 *
 * Sets isOpaque = true (required when pairing TextureView with EglBase.CONFIG_PLAIN so GPUs
 * never composite the video surface as transparent/blank), queues surface creation if
 * SurfaceTexture arrives before init(), and cleanly participates in Jetpack Compose layouts.
 */
class WebRtcVideoTextureView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : TextureView(context, attrs), TextureView.SurfaceTextureListener, VideoSink {

    private val eglRenderer = EglRenderer("WebRtcTextureRenderer")
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var isInitialized = false
    private var hasEglSurface = false
    private var pendingSurfaceTexture: SurfaceTexture? = null
    private var rotatedFrameWidth = 0
    private var rotatedFrameHeight = 0
    private var onFirstFrameRendered: (() -> Unit)? = null
    @Volatile
    private var firstFrameReported = false

    init {
        surfaceTextureListener = this
        isOpaque = true
    }

    fun init(
        sharedContext: EglBase.Context,
        mirror: Boolean = false,
        onFirstFrame: (() -> Unit)? = null
    ) {
        onFirstFrameRendered = onFirstFrame
        if (isInitialized) {
            eglRenderer.setMirror(mirror)
            return
        }
        isInitialized = true
        firstFrameReported = false
        eglRenderer.init(sharedContext, EglBase.CONFIG_PLAIN, GlRectDrawer())
        eglRenderer.setMirror(mirror)
        eglRenderer.setFpsReduction(Float.POSITIVE_INFINITY)
        eglRenderer.disableFpsReduction()

        val readySurface = pendingSurfaceTexture ?: if (isAvailable) surfaceTexture else null
        if (readySurface != null && !hasEglSurface) {
            hasEglSurface = true
            pendingSurfaceTexture = null
            eglRenderer.createEglSurface(readySurface)
            updateLayoutAspectRatio(width, height)
        }
    }

    fun updateFirstFrameCallback(onFirstFrame: (() -> Unit)?) {
        onFirstFrameRendered = onFirstFrame
    }

    fun resetFirstFrameFlag() {
        firstFrameReported = false
    }

    fun setMirror(mirror: Boolean) {
        if (isInitialized) {
            eglRenderer.setMirror(mirror)
        }
    }

    fun clearFrame() {
        if (isInitialized) {
            runCatching { eglRenderer.clearImage() }
        }
    }

    fun release() {
        if (!isInitialized) return
        isInitialized = false
        hasEglSurface = false
        pendingSurfaceTexture = null
        onFirstFrameRendered = null
        runCatching { eglRenderer.release() }
    }

    override fun onFrame(frame: VideoFrame) {
        if (!isInitialized) return
        if (!firstFrameReported) {
            firstFrameReported = true
            val cb = onFirstFrameRendered
            if (cb != null) {
                mainHandler.post { cb.invoke() }
            }
        }
        val rw = frame.rotatedWidth
        val rh = frame.rotatedHeight
        if (rw > 0 && rh > 0 && (rw != rotatedFrameWidth || rh != rotatedFrameHeight)) {
            rotatedFrameWidth = rw
            rotatedFrameHeight = rh
            mainHandler.post { updateLayoutAspectRatio(width, height) }
        }
        eglRenderer.onFrame(frame)
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (!isInitialized) {
            pendingSurfaceTexture = surface
            return
        }
        if (!hasEglSurface) {
            hasEglSurface = true
            eglRenderer.createEglSurface(surface)
        }
        updateLayoutAspectRatio(width, height)
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        if (!isInitialized) return
        updateLayoutAspectRatio(width, height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        pendingSurfaceTexture = null
        if (isInitialized && hasEglSurface) {
            hasEglSurface = false
            val latch = CountDownLatch(1)
            eglRenderer.releaseEglSurface { latch.countDown() }
            ThreadUtils.awaitUninterruptibly(latch)
        }
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (isInitialized) {
            updateLayoutAspectRatio(right - left, bottom - top)
        }
    }

    private fun updateLayoutAspectRatio(w: Int, h: Int) {
        if (w > 0 && h > 0) {
            eglRenderer.setLayoutAspectRatio(w.toFloat() / h.toFloat())
        }
    }
}
