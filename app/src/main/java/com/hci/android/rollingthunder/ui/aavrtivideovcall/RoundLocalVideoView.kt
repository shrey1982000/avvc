package com.hci.android.rollingthunder.ui.aavrtivideovcall

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.TextureView
import android.widget.FrameLayout
import org.webrtc.EglBase
import org.webrtc.VideoFrame
import org.webrtc.VideoSink

/**
 * A FrameLayout wrapper whose child TextureView renders WebRTC local video.
 *
 * TextureView participates in the normal View compositing pipeline, so
 * clipToOutline="true" on this FrameLayout actually clips it — unlike
 * SurfaceViewRenderer whose GL surface bypasses the View pipeline entirely.
 *
 * Bugs fixed vs original:
 *  1. frame.rotation is now applied — camera sensors on phones are physically
 *     rotated 90°; ignoring this produces a sideways picture.
 *  2. lockCanvas failure / i420 leak plugged — if lockCanvas returns null we
 *     now release i420 properly instead of leaking it. Leaking buffers backs
 *     up WebRTC's internal queue and eventually causes disconnection.
 *  3. Canvas is only locked while bitmap is ready — avoids blocking the
 *     WebRTC frame delivery thread.
 */
class RoundedLocalVideoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : FrameLayout(context, attrs, defStyle), VideoSink {

    private val textureView = TextureView(context)

    @Volatile private var released    = false
    @Volatile private var initialized = false
    @Volatile private var mirror      = false

    // Scratch bitmap reused across frames — avoids per-frame allocation
    private var frameBitmap: Bitmap? = null

    // Pixel scratch buffer — reused to avoid per-frame IntArray allocation
    private var pixelBuf: IntArray? = null

    init {
        clipToOutline = true
        textureView.isOpaque = false
        addView(
            textureView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
    }

    // ── Public API ─────────────────────────────────────────────────────────

    /** Call once after EglBase is ready. EglBase unused internally but kept
     *  for API symmetry with SurfaceViewRenderer. */
    fun init(eglBase: EglBase) {
        released    = false
        initialized = true
    }

    fun setMirror(mirrored: Boolean) {
        mirror = mirrored
    }

    /** Call before videoTrack.removeSink(this) when tearing down. */
    fun release() {
        released    = true
        initialized = false
        frameBitmap?.recycle()
        frameBitmap = null
        pixelBuf    = null
    }

    // ── VideoSink ──────────────────────────────────────────────────────────

    override fun onFrame(frame: VideoFrame) {
        frame.retain()

        if (released || !initialized || !textureView.isAvailable) {
            frame.release()
            return
        }

        // Capture rotation before any work — WebRTC rotation values: 0/90/180/270
        val rotation = frame.rotation

        val i420 = frame.buffer.toI420()
        if (i420 == null) {
            frame.release()
            return
        }

        try {
            val bmp = getOrCreateBitmap(i420.width, i420.height)

            val yBuf = i420.dataY
            val uBuf = i420.dataU
            val vBuf = i420.dataV
            val yArr = ByteArray(yBuf.remaining()).also { yBuf.get(it) }
            val uArr = ByteArray(uBuf.remaining()).also { uBuf.get(it) }
            val vArr = ByteArray(vBuf.remaining()).also { vBuf.get(it) }

            i420YuvToBitmap(
                yArr, uArr, vArr,
                i420.strideY, i420.strideU, i420.strideV,
                i420.width, i420.height,
                bmp
            )
        } finally {
            // Always release i420 — it has its own independent ref-count
            i420.release()
        }

        val bmp = frameBitmap ?: run {
            frame.release()
            return
        }

        // Lock canvas — if unavailable skip this frame rather than blocking
        val canvas = textureView.lockCanvas(null) ?: run {
            frame.release()
            return
        }

        try {
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val cw = canvas.width.toFloat()
            val ch = canvas.height.toFloat()

            // ── Apply rotation + mirror ────────────────────────────────────
            // The camera sensor delivers frames in its native orientation.
            // We rotate to match the display, then mirror for the front camera.
            //
            // IMPORTANT ORDER: mirror must be applied BEFORE rotation in canvas
            // space. After canvas.rotate(90), the canvas X-axis points downward
            // in screen space, so scale(-1,1) would flip vertically instead of
            // horizontally — producing the 90°/180° flipping artefact.
            // By applying scale(-1,1) first (pre-multiply), we always flip on
            // the true horizontal screen axis regardless of rotation value.
            canvas.save()

            canvas.translate(cw / 2f, ch / 2f)

            // 1. Mirror first (in original screen-space, X is still horizontal)
            if (mirror) {
                canvas.scale(-1f, 1f)
            }

            // 2. Rotate after mirroring
            canvas.rotate(rotation.toFloat())

            // After rotation, logical width/height may swap for 90/270
            val rotated = rotation == 90 || rotation == 270
            val logicalW = if (rotated) ch else cw
            val logicalH = if (rotated) cw else ch

            // SCALE_ASPECT_FILL: crop src centre to fill dst
            val srcAspect = bmp.width.toFloat() / bmp.height
            val dstAspect = logicalW / logicalH

            val scaledSrc = if (srcAspect > dstAspect) {
                val scaledW = (bmp.height * dstAspect).toInt()
                val xOff    = (bmp.width - scaledW) / 2
                Rect(xOff, 0, xOff + scaledW, bmp.height)
            } else {
                val scaledH = (bmp.width / dstAspect).toInt()
                val yOff    = (bmp.height - scaledH) / 2
                Rect(0, yOff, bmp.width, yOff + scaledH)
            }

            // Destination rect centred at origin (we translated to centre above)
            val dstRect = RectF(
                -logicalW / 2f, -logicalH / 2f,
                logicalW / 2f,  logicalH / 2f
            )

            canvas.drawBitmap(bmp, scaledSrc, dstRect, paint)
            canvas.restore()

        } finally {
            textureView.unlockCanvasAndPost(canvas)
            frame.release()
        }
    }

    // ── Helpers ────────────────────────────────────────────────────────────

    private fun getOrCreateBitmap(w: Int, h: Int): Bitmap {
        val existing = frameBitmap
        if (existing != null && !existing.isRecycled &&
            existing.width == w && existing.height == h
        ) return existing
        existing?.recycle()
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { frameBitmap = it }
    }

    private fun getOrCreatePixelBuf(size: Int): IntArray {
        val existing = pixelBuf
        if (existing != null && existing.size == size) return existing
        return IntArray(size).also { pixelBuf = it }
    }

    private fun i420YuvToBitmap(
        yPlane: ByteArray, uPlane: ByteArray, vPlane: ByteArray,
        yStride: Int, uStride: Int, @Suppress("UNUSED_PARAMETER") vStride: Int,
        width: Int, height: Int,
        out: Bitmap
    ) {
        val pixels = getOrCreatePixelBuf(width * height)
        for (row in 0 until height) {
            val yRow  = row * yStride
            val uvRow = (row shr 1) * uStride
            for (col in 0 until width) {
                val y = yPlane[yRow + col].toInt() and 0xFF
                val u = (uPlane[uvRow + (col shr 1)].toInt() and 0xFF) - 128
                val v = (vPlane[uvRow + (col shr 1)].toInt() and 0xFF) - 128
                val r = (y + 1.370705f  * v).toInt().coerceIn(0, 255)
                val g = (y - 0.698001f  * v - 0.337633f * u).toInt().coerceIn(0, 255)
                val b = (y + 1.732446f  * u).toInt().coerceIn(0, 255)
                pixels[row * width + col] = Color.rgb(r, g, b)
            }
        }
        out.setPixels(pixels, 0, width, 0, 0, width, height)
    }
}