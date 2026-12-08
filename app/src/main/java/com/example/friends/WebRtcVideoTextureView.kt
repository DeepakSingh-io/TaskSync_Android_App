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
 * Hardware-composited TextureView-backed WebRTC VideoSink using EglRenderer.
 *
 * Used for BOTH full-screen primary video and rounded PiP previews inside Jetpack Compose:
 * - Renders directly inside Compose's View hierarchy, completely eliminating SurfaceView
 *   window z-order occlusion behind Scaffold/HorizontalPager and SurfaceHolder fixed-size freezes.
 * - Coalesces a `postInvalidateOnAnimation()` refresh whenever a new GPU frame arrives so
 *   Jetpack Compose's AndroidView RenderNode composites every frame continuously at 24–30 FPS
 *   instead of freezing on frame 1 until a screen switch forces a redraw.
 * - Releases the EGL surface asynchronously in [onSurfaceTextureDestroyed] (returning `false`
 *   and releasing the SurfaceTexture in the completion callback) so the main UI thread never
 *   blocks during swaps or teardown.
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
    private var attachedSurfaceTexture: SurfaceTexture? = null

    @Volatile
    private var pendingSurfaceTexture: SurfaceTexture? = null

    private var rotatedFrameWidth = 0
    private var rotatedFrameHeight = 0
    private var onFirstFrameRendered: (() -> Unit)? = null

    @Volatile
    private var firstFrameReported = false

    private val surfaceAttachQueued = AtomicBoolean(false)
    private val invalidateQueued = AtomicBoolean(false)

    private val invalidateRunnable = Runnable {
        invalidateQueued.set(false)
        if (isInitialized && isAttachedToWindow) {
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
        onFirstFrameRendered = onFirstFrame
        isOpaque = opaque
        if (isInitialized) {
            eglRenderer.setMirror(mirror)
            if (firstFrameReported && onFirstFrame != null) {
                mainHandler.post { onFirstFrame.invoke() }
            }
            ensureEglSurfaceAttached()
            scheduleFrameComposite()
            return
        }
        isInitialized = true
        firstFrameReported = false
        eglRenderer.init(sharedContext, EglBase.CONFIG_PLAIN, GlRectDrawer())
        eglRenderer.setMirror(mirror)
        eglRenderer.disableFpsReduction()
        ensureEglSurfaceAttached()
    }

    private fun ensureEglSurfaceAttached() {
        if (!isInitialized) return
        val candidate = pendingSurfaceTexture ?: if (isAvailable) surfaceTexture else null
        if (candidate == null) return
        if (attachedSurfaceTexture === candidate) return
        pendingSurfaceTexture = null
        attachedSurfaceTexture = candidate
        runCatching {
            eglRenderer.createEglSurface(candidate)
            updateLayoutAspectRatio(width, height)
            scheduleFrameComposite()
        }.onFailure {
            attachedSurfaceTexture = null
        }
    }

    private fun scheduleFrameComposite() {
        if (!isInitialized) return
        if (invalidateQueued.compareAndSet(false, true)) {
            postOnAnimation(invalidateRunnable)
        }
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
        attachedSurfaceTexture = null
        pendingSurfaceTexture = null
        onFirstFrameRendered = null
        removeCallbacks(invalidateRunnable)
        invalidateQueued.set(false)
        runCatching { eglRenderer.release() }
    }

    override fun onFrame(frame: VideoFrame) {
        if (!isInitialized) return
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
        scheduleFrameComposite()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        if (!isInitialized) {
            pendingSurfaceTexture = surface
            return
        }
        pendingSurfaceTexture = null
        attachedSurfaceTexture = surface
        runCatching { eglRenderer.createEglSurface(surface) }
            .onFailure { attachedSurfaceTexture = null }
        updateLayoutAspectRatio(width, height)
        scheduleFrameComposite()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        if (!isInitialized) return
        if (attachedSurfaceTexture !== surface) {
            attachedSurfaceTexture = surface
            runCatching { eglRenderer.createEglSurface(surface) }
                .onFailure { attachedSurfaceTexture = null }
        }
        updateLayoutAspectRatio(width, height)
        scheduleFrameComposite()
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        pendingSurfaceTexture = null
        if (isInitialized && attachedSurfaceTexture === surface) {
            attachedSurfaceTexture = null
            // Asynchronous EGL surface teardown: never block the UI thread; release SurfaceTexture after EGL unbinds
            eglRenderer.releaseEglSurface {
                runCatching { surface.release() }
            }
            return false
        }
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        // Trigger a single coalesced Compose RenderNode composite whenever GPU swaps a new frame
        scheduleFrameComposite()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isInitialized) {
            ensureEglSurfaceAttached()
            scheduleFrameComposite()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isInitialized) {
            ensureEglSurfaceAttached()
            scheduleFrameComposite()
        }
    }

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
