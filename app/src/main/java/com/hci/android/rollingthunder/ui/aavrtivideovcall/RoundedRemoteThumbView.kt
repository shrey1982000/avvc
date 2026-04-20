package com.hci.android.rollingthunder.ui.aavrtivideovcall

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.TextureView
import android.widget.FrameLayout
import org.webrtc.EglBase
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class RoundedRemoteThumbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : FrameLayout(context, attrs, defStyle), VideoSink {

    private val textureView = TextureView(context)

    @Volatile private var released    = false
    @Volatile private var initialized = false

    // ── Crash-fix additions ────────────────────────────────────────────────
    private val surfaceReady = AtomicBoolean(false)
    private val frameLock    = ReentrantLock()
    // ──────────────────────────────────────────────────────────────────────

    private var frameBitmap: Bitmap? = null
    private var pixelBuf: IntArray? = null

    private val clipPath     = Path()
    private val rectF        = RectF()
    private val cornerRadius = 16f * context.resources.displayMetrics.density

    init {
        clipToOutline = true
        textureView.isOpaque = false

        // Track surface lifetime — only safe signal readable off the UI thread
        textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                surfaceReady.set(true)
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                surfaceReady.set(false)   // signal frame thread before surface dies
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }

        addView(textureView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun dispatchDraw(canvas: Canvas) {
        rectF.set(0f, 0f, width.toFloat(), height.toFloat())
        clipPath.reset()
        clipPath.addRoundRect(rectF, cornerRadius, cornerRadius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        super.dispatchDraw(canvas)
        canvas.restore()
    }

    // ── Public API ─────────────────────────────────────────────────────────

    fun init(eglBase: EglBase) {
        released    = false
        initialized = true
    }

    fun release() {
        initialized = false
        surfaceReady.set(false)
        // Wait for any in-flight lockCanvas block to finish before bitmap is freed
        frameLock.withLock {
            released    = true
            frameBitmap?.recycle()
            frameBitmap = null
            pixelBuf    = null
        }
    }

    fun clearImage() {
        if (!surfaceReady.get()) return
        frameLock.withLock {
            if (!surfaceReady.get()) return
            val canvas = textureView.lockCanvas(null) ?: return
            try {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            } finally {
                textureView.unlockCanvasAndPost(canvas)
            }
        }
    }

    // ── VideoSink ──────────────────────────────────────────────────────────

    override fun onFrame(frame: VideoFrame) {
        frame.retain()

        // Fast-path: bail without lock if obviously not ready
        if (released || !initialized || !surfaceReady.get()) {
            frame.release()
            return
        }

        val rotation = frame.rotation
        val i420 = frame.buffer.toI420()
        if (i420 == null) { frame.release(); return }

        try {
            val bmp  = getOrCreateBitmap(i420.width, i420.height)
            val yArr = ByteArray(i420.dataY.remaining()).also { i420.dataY.get(it) }
            val uArr = ByteArray(i420.dataU.remaining()).also { i420.dataU.get(it) }
            val vArr = ByteArray(i420.dataV.remaining()).also { i420.dataV.get(it) }
            i420YuvToBitmap(
                yArr, uArr, vArr,
                i420.strideY, i420.strideU, i420.strideV,
                i420.width, i420.height, bmp
            )
        } finally {
            i420.release()
        }

        // Critical section: lockCanvas must not race with release()
        frameLock.withLock {
            // Re-check inside lock — release() may have fired during YUV conversion
            if (released || !surfaceReady.get()) { frame.release(); return }

            val bmp    = frameBitmap ?: run { frame.release(); return }
            val canvas = textureView.lockCanvas(null) ?: run { frame.release(); return }

            try {
                canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                val cw = canvas.width.toFloat()
                val ch = canvas.height.toFloat()

                canvas.save()
                canvas.translate(cw / 2f, ch / 2f)

                // Mirror horizontally before rotating — the loopback track comes
                // from the front camera which needs horizontal flip to look natural.
                // In real calls the remote frame.rotation will differ so this still
                // renders correctly (mirror + rotation = correct orientation).
                canvas.scale(-1f, 1f)

                canvas.rotate(rotation.toFloat())

                val rotated  = rotation == 90 || rotation == 270
                val logicalW = if (rotated) ch else cw
                val logicalH = if (rotated) cw else ch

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
    }

    // ── Helpers ────────────────────────────────────────────────────────────

    private fun getOrCreateBitmap(w: Int, h: Int): Bitmap {
        val existing = frameBitmap
        if (existing != null && !existing.isRecycled &&
            existing.width == w && existing.height == h) return existing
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
        width: Int, height: Int, out: Bitmap
    ) {
        val pixels = getOrCreatePixelBuf(width * height)
        for (row in 0 until height) {
            val yRow  = row * yStride
            val uvRow = (row shr 1) * uStride
            for (col in 0 until width) {
                val y = yPlane[yRow + col].toInt() and 0xFF
                val u = (uPlane[uvRow + (col shr 1)].toInt() and 0xFF) - 128
                val v = (vPlane[uvRow + (col shr 1)].toInt() and 0xFF) - 128
                val r = (y + 1.370705f * v).toInt().coerceIn(0, 255)
                val g = (y - 0.698001f * v - 0.337633f * u).toInt().coerceIn(0, 255)
                val b = (y + 1.732446f * u).toInt().coerceIn(0, 255)
                pixels[row * width + col] = Color.rgb(r, g, b)
            }
        }
        out.setPixels(pixels, 0, width, 0, 0, width, height)
    }
}