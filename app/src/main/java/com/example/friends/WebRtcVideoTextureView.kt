package com.example.friends

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.Log
import android.view.TextureView
import android.view.View
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Reliable, thread-safe TextureView-backed WebRTC VideoSink using EglRenderer.
 *
 * Key stability guarantees:
 * - Invalidates inside [onSurfaceTextureUpdated] (which Android invokes on the main thread AFTER
 *   `eglSwapBuffers()` publishes a real frame), ensuring Jetpack Compose `AndroidView` always
 *   composites new frames instead of sticking on a black cleared buffer.
 * - Chains replacement `SurfaceTexture` attachment inside `releaseEglSurface` completion callback
 *   so old and new EGLSurfaces never race on OEM EGL drivers.
 * - Logs renderer lifecycle, EGL surface transitions, SurfaceTexture availability, layout/visibility,
 *   and milestone frame counts for debugging.
 */
class WebRtcVideoTextureView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : TextureView(context, attrs), TextureView.SurfaceTextureListener, VideoSink {

    private val rendererName = "WebRtcTex_${System.identityHashCode(this)}"
    private val eglRenderer = EglRenderer(rendererName)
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

    private val renderedFrames = AtomicLong(0L)
    @Volatile
    private var lastFrameAtMs = 0L

    private val surfaceAttachQueued = AtomicBoolean(false)

    init {
        surfaceTextureListener = this
        isOpaque = true
    }

    fun getRenderedFrameCount(): Long = renderedFrames.get()

    fun getLastFrameTimestampMs(): Long = lastFrameAtMs

    fun init(
        sharedContext: EglBase.Context,
        mirror: Boolean = false,
        opaque: Boolean = true,
        onFirstFrame: (() -> Unit)? = null
    ) {
        if (isReleased) {
            Log.w(TAG, "$rendererName init() ignored because renderer is already released")
            return
        }
        onFirstFrameRendered = onFirstFrame
        isOpaque = opaque
        if (isInitialized) {
            eglRenderer.setMirror(mirror)
            Log.d(TAG, "$rendererName init() reused existing EglRenderer (mirror=$mirror, size=${width}x${height})")
            if (firstFrameReported && onFirstFrame != null) {
                mainHandler.post { onFirstFrame.invoke() }
            }
            mainHandler.post { ensureEglSurfaceAttached() }
            return
        }
        isInitialized = true
        firstFrameReported = false
        renderedFrames.set(0L)
        lastFrameAtMs = 0L
        Log.i(TAG, "$rendererName init() starting EglRenderer (mirror=$mirror, opaque=$opaque, size=${width}x${height}, vis=$visibility)")
        eglRenderer.init(sharedContext, EglBase.CONFIG_PLAIN, GlRectDrawer())
        eglRenderer.setMirror(mirror)
        eglRenderer.disableFpsReduction()
        mainHandler.post { ensureEglSurfaceAttached() }
    }

    /**
     * Prepares the view when switching between local/remote tracks.
     * Avoids clearing the surface before a new EGL surface is even attached, and relies on
     * [onSurfaceTextureUpdated] to composite the first frame of the new track immediately.
     */
    fun resetForSourceSwitch(mirror: Boolean, clearExistingFrame: Boolean = false) {
        if (isReleased || !isInitialized) return
        firstFrameReported = false
        rotatedFrameWidth = 0
        rotatedFrameHeight = 0
        eglRenderer.setMirror(mirror)
        if (clearExistingFrame && attachedSurfaceTexture != null) {
            runCatching { eglRenderer.clearImage() }
        }
        Log.i(TAG, "$rendererName resetForSourceSwitch(mirror=$mirror, clear=$clearExistingFrame, attached=${attachedSurfaceTexture != null})")
        mainHandler.post { ensureEglSurfaceAttached() }
    }

    private fun attachSurfaceTexture(surface: SurfaceTexture, w: Int, h: Int) {
        if (isReleased || !isInitialized) return
        val previous = attachedSurfaceTexture
        if (previous === surface) {
            updateLayoutAspectRatio(w, h)
            return
        }
        pendingSurfaceTexture = null
        attachedSurfaceTexture = surface
        if (previous != null) {
            Log.i(TAG, "$rendererName replacing previous EGLSurface before attaching new SurfaceTexture (${w}x${h})")
            runCatching {
                eglRenderer.releaseEglSurface {
                    mainHandler.post {
                        if (!isReleased && isInitialized && attachedSurfaceTexture === surface) {
                            createEglSurfaceInternal(surface, w, h)
                        }
                    }
                }
            }.onFailure { err ->
                Log.w(TAG, "$rendererName releaseEglSurface failed during replace", err)
                createEglSurfaceInternal(surface, w, h)
            }
        } else {
            createEglSurfaceInternal(surface, w, h)
        }
    }

    private fun createEglSurfaceInternal(surface: SurfaceTexture, w: Int, h: Int) {
        if (isReleased || !isInitialized || attachedSurfaceTexture !== surface) return
        runCatching {
            Log.i(TAG, "$rendererName createEglSurface(${w}x${h}, vis=$visibility, attachedToWindow=$isAttachedToWindow)")
            eglRenderer.createEglSurface(surface)
            updateLayoutAspectRatio(w, h)
            invalidate()
        }.onFailure { err ->
            Log.w(TAG, "$rendererName failed to create EGLSurface", err)
            if (attachedSurfaceTexture === surface) {
                attachedSurfaceTexture = null
            }
        }
    }

    private fun ensureEglSurfaceAttached() {
        if (isReleased || !isInitialized) return
        val candidate = pendingSurfaceTexture ?: if (isAvailable) surfaceTexture else null
        if (candidate == null) return
        attachSurfaceTexture(candidate, width, height)
    }

    fun setMirror(mirror: Boolean) {
        if (isInitialized && !isReleased) {
            eglRenderer.setMirror(mirror)
        }
    }

    fun clearImage() {
        if (isInitialized && !isReleased && attachedSurfaceTexture != null) {
            runCatching { eglRenderer.clearImage() }
        }
    }

    fun release() {
        if (isReleased) return
        Log.i(TAG, "$rendererName release() (frames=${renderedFrames.get()}, size=${width}x${height})")
        isReleased = true
        isInitialized = false
        attachedSurfaceTexture = null
        pendingSurfaceTexture = null
        onFirstFrameRendered = null
        runCatching { eglRenderer.release() }
    }

    override fun onFrame(frame: VideoFrame) {
        if (isReleased || !isInitialized) return
        val count = renderedFrames.incrementAndGet()
        lastFrameAtMs = System.currentTimeMillis()
        if (attachedSurfaceTexture == null && surfaceAttachQueued.compareAndSet(false, true)) {
            mainHandler.post {
                surfaceAttachQueued.set(false)
                ensureEglSurfaceAttached()
            }
        }
        val hasSurface = attachedSurfaceTexture != null
        val isFirst = !firstFrameReported && hasSurface
        if (isFirst) {
            firstFrameReported = true
            Log.i(TAG, "$rendererName first VideoFrame rendered: ${frame.rotatedWidth}x${frame.rotatedHeight} (view=${width}x${height}, eglAttached=true)")
            val cb = onFirstFrameRendered
            if (cb != null) {
                mainHandler.post { cb.invoke() }
            }
        } else if (count == 1L && !hasSurface) {
            Log.i(TAG, "$rendererName VideoFrame #1 arrived before EGLSurface ready (${frame.rotatedWidth}x${frame.rotatedHeight}); awaiting SurfaceTexture")
        } else if (count == 30L || count % 150L == 0L) {
            Log.d(TAG, "$rendererName frame #$count (${frame.rotatedWidth}x${frame.rotatedHeight}, view=${width}x${height}, vis=$visibility)")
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
        Log.i(TAG, "$rendererName onSurfaceTextureAvailable(${width}x${height}, initialized=$isInitialized, released=$isReleased)")
        if (isReleased) return
        if (!isInitialized) {
            pendingSurfaceTexture = surface
            return
        }
        attachSurfaceTexture(surface, width, height)
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        Log.d(TAG, "$rendererName onSurfaceTextureSizeChanged(${width}x${height})")
        if (isReleased || !isInitialized) return
        attachSurfaceTexture(surface, width, height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        Log.i(TAG, "$rendererName onSurfaceTextureDestroyed(initialized=$isInitialized, released=$isReleased, matchesAttached=${attachedSurfaceTexture === surface})")
        pendingSurfaceTexture = null
        if (!isReleased && isInitialized && attachedSurfaceTexture === surface) {
            attachedSurfaceTexture = null
            eglRenderer.releaseEglSurface {
                Log.d(TAG, "$rendererName EGLSurface released; releasing SurfaceTexture")
                runCatching { surface.release() }
            }
            return false
        }
        return true
    }

    /**
     * Android invokes this on the UI thread AFTER `eglSwapBuffers()` delivers a new frame into
     * the SurfaceTexture. Calling `invalidate()` here ensures Jetpack Compose's AndroidView
     * RenderNode composites the updated hardware texture reliably across all OEMs.
     */
    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        if (!isReleased && isInitialized && isAttachedToWindow) {
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Log.d(TAG, "$rendererName onAttachedToWindow(size=${width}x${height}, vis=$visibility, available=$isAvailable)")
        if (!isReleased && isInitialized) {
            ensureEglSurfaceAttached()
            invalidate()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        Log.d(TAG, "$rendererName onVisibilityChanged(vis=$visibility, size=${width}x${height})")
        if (visibility == VISIBLE && !isReleased && isInitialized) {
            ensureEglSurfaceAttached()
            invalidate()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val w = right - left
        val h = bottom - top
        if (changed) {
            Log.d(TAG, "$rendererName onLayout(${w}x${h}, vis=$visibility)")
        }
        if (!isReleased && isInitialized) {
            updateLayoutAspectRatio(w, h)
        }
    }

    private fun updateLayoutAspectRatio(w: Int, h: Int) {
        if (w > 0 && h > 0 && !isReleased && isInitialized) {
            eglRenderer.setLayoutAspectRatio(w.toFloat() / h.toFloat())
        }
    }

    companion object {
        private const val TAG = "WebRtcVideoTextureView"
    }
}
