package com.hci.android.rollingthunder.ui.aavrtivideovcall

import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.widget.FrameLayout
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

/**
 * A FrameLayout that wraps SurfaceViewRenderer and clips it to rounded corners
 * by overriding dispatchDraw with a clip path.
 *
 * This works reliably for WebRTC's SurfaceViewRenderer (unlike clipToOutline).
 */
class RoundedRemoteVideoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : FrameLayout(context, attrs, defStyle) {

    private val clipPath = Path()
    private val rectF = RectF()

    // You can adjust this or make it customizable via XML attrs if needed
    private val cornerRadius: Float = 24f * context.resources.displayMetrics.density  // 24dp default

    private lateinit var surfaceRenderer: SurfaceViewRenderer

    init {
        // Create the SurfaceViewRenderer internally
        surfaceRenderer = SurfaceViewRenderer(context).apply {
            setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            setEnableHardwareScaler(true)
            setBackgroundColor(0) // transparent
        }

        addView(
            surfaceRenderer,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
    }

    /**
     * Initialize the renderer (call this instead of remoteVideoView.init())
     */
    fun init(eglBaseContext: org.webrtc.EglBase.Context?) {
        surfaceRenderer.init(eglBaseContext, null)
    }

    /**
     * Same API as SurfaceViewRenderer for attaching video track
     */
    fun addSink(videoTrack: VideoTrack?) {
        videoTrack?.addSink(surfaceRenderer)
    }

    /**
     * Same API for removing sink
     */
    fun removeSink(videoTrack: VideoTrack?) {
        videoTrack?.removeSink(surfaceRenderer)
    }

    fun clearImage() {
        surfaceRenderer.clearImage()
    }

    fun release() {
        surfaceRenderer.release()
    }

    // ── Clipping Magic ─────────────────────────────────────────────────────
    override fun dispatchDraw(canvas: Canvas) {
        rectF.set(0f, 0f, width.toFloat(), height.toFloat())
        clipPath.reset()
        clipPath.addRoundRect(rectF, cornerRadius, cornerRadius, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)
        super.dispatchDraw(canvas)
        canvas.restore()
    }

    // Optional: expose some common methods
    fun setMirror(mirror: Boolean) {
        surfaceRenderer.setMirror(mirror)
    }

    fun setScalingType(scalingType: RendererCommon.ScalingType) {
        surfaceRenderer.setScalingType(scalingType)
    }
}