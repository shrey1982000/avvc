package com.hci.android.rollingthunder.ui.aavrtivideovcall

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.ViewOutlineProvider
import android.widget.FrameLayout

/**
 * A FrameLayout that clips ALL children — including SurfaceViewRenderer's
 * GL surface — to a rounded rectangle via canvas.clipPath() in dispatchDraw().
 *
 * Why not clipToOutline? Android's outline/elevation clipping only applies to
 * the View compositing layer. SurfaceViewRenderer draws into its own GL surface
 * which sits outside that layer, so clipToOutline is silently ignored for it.
 * Intercepting dispatchDraw and installing a clipPath before delegating to
 * super works because it clips at the Canvas level, which the GL composite step
 * also honours on API 21+.
 *
 * Corner radius can be set:
 *   • via XML:  app:cornerRadius="20dp"   (declare in attrs.xml — see below)
 *   • in code:  layout.cornerRadiusDp = 20f
 *
 * attrs.xml entry needed (add once to your res/values/attrs.xml):
 *   <declare-styleable name="RoundedFrameLayout">
 *       <attr name="cornerRadius" format="dimension" />
 *   </declare-styleable>
 *
 * If you haven't added the styleable yet, the view falls back to [defaultRadiusDp].
 */
class RoundedFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : FrameLayout(context, attrs, defStyle) {

    companion object {
        /** Fallback used when no XML attr is present. */
        private const val DEFAULT_RADIUS_DP = 12f
    }

    /** Corner radius in pixels. Change at runtime via [cornerRadiusDp]. */
    private var cornerRadiusPx: Float

    /** Convenience setter — converts dp to px and invalidates. */
    var cornerRadiusDp: Float
        get() = cornerRadiusPx / context.resources.displayMetrics.density
        set(value) {
            cornerRadiusPx = value * context.resources.displayMetrics.density
            invalidate()
        }

    private val clipPath = Path()
    private val rectF    = RectF()

    init {
        val density = context.resources.displayMetrics.density

        // Try to read app:cornerRadius from XML; fall back to default if the
        // styleable hasn't been declared yet (safe no-op).
        var radiusDp = DEFAULT_RADIUS_DP
        if (attrs != null) {
            val ta = context.obtainStyledAttributes(
                attrs, R.styleable.RoundedFrameLayout, defStyle, 0
            )
            radiusDp = ta.getDimension(
                R.styleable.RoundedFrameLayout_cornerRadius,
                DEFAULT_RADIUS_DP * density          // default in px
            ) / density                              // convert back to dp for uniform handling
            ta.recycle()
        }

        cornerRadiusPx = radiusDp * density

        // clipToOutline clips the View's compositing layer — this works for
        // normal View children. SurfaceViewRenderer's GL surface is composited
        // separately, but setting clipToOutline + a matching OutlineProvider
        // ensures both paths clip to the same rounded rect.
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, cornerRadiusPx)
            }
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        rectF.set(0f, 0f, width.toFloat(), height.toFloat())
        clipPath.reset()
        clipPath.addRoundRect(rectF, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        super.dispatchDraw(canvas)
        canvas.restore()
    }
}