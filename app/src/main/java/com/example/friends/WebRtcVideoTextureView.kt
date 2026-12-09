package com.example.friends

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.TextureView
import android.view.View
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reliable, thread-safe TextureView-backed WebRTC VideoSink using EglRenderer.
 *
 * Key stability fixes over previous versions:
 * - Never calls View.postOnAnimation() from WebRTC's background decoder/camera threads (which
 *   silently dropped runnables and permanently wedged frame compositing after frame 1).
 * - Uses main-Looper Handler posting with guaranteed flag reset so every new GPU video frame
 *   composites smoothly inside Jetpack Compose at full camera/remote FPS.
 * - Cleanly binds and unbinds EGL surfaces across SurfaceTexture lifecycle events without
 *   blocking the main thread or racing with teardown.
 */
class WebRtcVideoTextureView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : TextureView(context, attrs), TextureView.SurfaceTextureListener, VideoSink {

    private val eglRenderer = EglRenderer("WebRtcTex_${System.identityHashCode(this)}")
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var isInitialized = false

    @Volatile
    private var isReleased = false

    @Volatile
    private var attachedSurfaceTexture: SurfaceTexture? = null

    @Volatile
    private var pendingSurfaceTexture: SurfaceTexture? = null

    private var rotatedFrameWidth = 0
    private var rotatedFrameHeight = 0
    private var onFirstFrameRendered: (() -> Unit)? = null

    @Volatile
    private var firstFrameReported = false

    private val surfaceAttachQueued = AtomicBoolean(false)
    private val redrawQueued = AtomicBoolean(false)

    private val redrawRunnable = Runnable {
        redrawQueued.set(false)
        if (!isReleased && isInitialized && isAttachedToWindow) {
            invalidate()
        }
    }

    init {
        surfaceTextureListener = this
        isOpaque = true
    }

    fun init(
        sharedContext: EglBase.Context,
        mirror: Boolean = false,
        opaque: Boolean = true,
        onFirstFrame: (() -> Unit)? = null
    ) {
        if (isReleased) return
        onFirstFrameRendered = onFirstFrame
        isOpaque = opaque
        if (isInitialized) {
            eglRenderer.setMirror(mirror)
            if (firstFrameReported && onFirstFrame != null) {
                mainHandler.post { onFirstFrame.invoke() }
            }
            mainHandler.post { ensureEglSurfaceAttached() }
            requestCompositeOnMainThread()
            return
        }
        isInitialized = true
        firstFrameReported = false
        eglRenderer.init(sharedContext, EglBase.CONFIG_PLAIN, GlRectDrawer())
        eglRenderer.setMirror(mirror)
        eglRenderer.disableFpsReduction()
        mainHandler.post { ensureEglSurfaceAttached() }
    }

    private fun ensureEglSurfaceAttached() {
        if (isReleased || !isInitialized) return
        val candidate = pendingSurfaceTexture ?: if (isAvailable) surfaceTexture else null
        if (candidate == null) return
        if (attachedSurfaceTexture === candidate) return
        pendingSurfaceTexture = null
        attachedSurfaceTexture = candidate
        runCatching {
            eglRenderer.createEglSurface(candidate)
            updateLayoutAspectRatio(width, height)
            requestCompositeOnMainThread()
        }.onFailure {
            attachedSurfaceTexture = null
        }
    }

    /**
     * Thread-safe main-Looper invalidation so frames arriving from WebRTC's background camera
     * and decoder threads ALWAYS trigger a Compose RenderNode composite without ever wedging.
     */
    private fun requestCompositeOnMainThread() {
        if (isReleased || !isInitialized) return
        if (redrawQueued.compareAndSet(false, true)) {
            if (!mainHandler.post(redrawRunnable)) {
                redrawQueued.set(false)
            }
        }
    }

    fun setMirror(mirror: Boolean) {
        if (isInitialized && !isReleased) {
            eglRenderer.setMirror(mirror)
        }
    }

    fun clearImage() {
        if (isInitialized && !isReleased) {
            runCatching { eglRenderer.clearImage() }
        }
    }

    fun release() {
        if (isReleased) return
        isReleased = true
        isInitialized = false
        attachedSurfaceTexture = null
        pendingSurfaceTexture = null
        onFirstFrameRendered = null
        mainHandler.removeCallbacks(redrawRunnable)
        redrawQueued.set(false)
        runCatching { eglRenderer.release() }
    }

    override fun onFrame(frame: VideoFrame) {
        if (isReleased || !isInitialized) return
        if (attachedSurfaceTexture == null && surfaceAttachQueued.compareAndSet(false, true)) {
            mainHandler.post {
                surfaceAttachQueued.set(false)
                ensureEglSurfaceAttached()
            }
        }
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
        requestCompositeOnMainThread()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (isReleased) return
        if (!isInitialized) {
            pendingSurfaceTexture = surface
            return
        }
        pendingSurfaceTexture = null
        attachedSurfaceTexture = surface
        runCatching { eglRenderer.createEglSurface(surface) }
            .onFailure { attachedSurfaceTexture = null }
        updateLayoutAspectRatio(width, height)
        requestCompositeOnMainThread()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        if (isReleased || !isInitialized) return
        if (attachedSurfaceTexture !== surface) {
            attachedSurfaceTexture = surface
            runCatching { eglRenderer.createEglSurface(surface) }
                .onFailure { attachedSurfaceTexture = null }
        }
        updateLayoutAspectRatio(width, height)
        requestCompositeOnMainThread()
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        pendingSurfaceTexture = null
        if (!isReleased && isInitialized && attachedSurfaceTexture === surface) {
            attachedSurfaceTexture = null
            eglRenderer.releaseEglSurface {
                runCatching { surface.release() }
            }
            return false
        }
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        requestCompositeOnMainThread()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isReleased && isInitialized) {
            ensureEglSurfaceAttached()
            requestCompositeOnMainThread()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && !isReleased && isInitialized) {
            ensureEglSurfaceAttached()
            requestCompositeOnMainThread()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (!isReleased && isInitialized) {
            updateLayoutAspectRatio(right - left, bottom - top)
        }
    }

    private fun updateLayoutAspectRatio(w: Int, h: Int) {
        if (w > 0 && h > 0 && !isReleased && isInitialized) {
            eglRenderer.setLayoutAspectRatio(w.toFloat() / h.toFloat())
        }
    }
}
