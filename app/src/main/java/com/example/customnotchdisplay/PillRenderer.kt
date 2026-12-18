package com.example.customnotchdisplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The ONLY place that paints the pill. The floating overlay, the dashboard screen preview and
 * the crop preview all call this renderer, so text, image crop, scaling, colours and corner
 * shape are guaranteed to match. Callers draw in "actual pill pixel" units; previews scale the
 * canvas around this call.
 */
object PillRenderer {

    fun draw(
        canvas: Canvas,
        width: Float,
        height: Float,
        settings: OverlaySettings,
        bitmap: Bitmap?,
        density: Float,
        scaledDensity: Float,
    ) {
        if (width <= 0f || height <= 0f) return
        val radius = min(width, height) / 2f
        val path = Path().apply {
            reset()
            addRoundRect(0f, 0f, width, height, radius, radius, Path.Direction.CW)
        }
        val d = if (density > 0f) density else 1f
        val sd = if (scaledDensity > 0f) scaledDensity else d

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = settings.bgColor }
        val bmp = bitmap?.takeIf {
            !it.isRecycled && it.width > 0 && it.height > 0
        }

        canvas.withClip(path) {
            drawRect(0f, 0f, width, height, bgPaint)
            if (settings.mode == OverlayContentMode.IMAGE && bmp != null) {
                val spec = ImageCropMath.computeDraw(
                    bmp.width.toFloat(),
                    bmp.height.toFloat(),
                    settings.crop,
                    width,
                    height,
                )
                val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                val srcRect = Rect(
                    spec.src.left.roundToInt().coerceIn(0, bmp.width),
                    spec.src.top.roundToInt().coerceIn(0, bmp.height),
                    spec.src.right.roundToInt().coerceIn(0, bmp.width),
                    spec.src.bottom.roundToInt().coerceIn(0, bmp.height),
                )
                if (srcRect.width() > 0 && srcRect.height() > 0) {
                    // Destination is the full pill content rect: the complete confirmed crop is
                    // scaled to fit both axes, never cropped again on resize.
                    drawBitmap(
                        bmp,
                        srcRect,
                        RectF(spec.dst.left, spec.dst.top, spec.dst.right, spec.dst.bottom),
                        imagePaint,
                    )
                }
            } else if (settings.text.isNotEmpty()) {
                drawFittedText(this, width, height, settings, d, sd)
            }
        }
    }

    private fun drawFittedText(
        canvas: Canvas,
        width: Float,
        height: Float,
        settings: OverlaySettings,
        density: Float,
        scaledDensity: Float,
    ) {
        val text = settings.text
        val horizontalPad = min(8f * density, width * 0.12f)
        val verticalPad = min(4f * density, height * 0.12f)
        val innerW = max(1, (width - horizontalPad * 2f).toInt())
        val innerH = max(1f, height - verticalPad * 2f)

        val maxSize = settings.textSizeSp.coerceIn(
            OverlaySettings.TEXT_SIZE_MIN_SP, OverlaySettings.TEXT_SIZE_MAX_SP,
        ) * scaledDensity
        val minSize = min(maxSize, OverlaySettings.TEXT_SIZE_MIN_SP * scaledDensity)

        val maxPx = maxSize.roundToInt().coerceAtLeast(1)
        val minPx = minSize.roundToInt().coerceIn(1, maxPx)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = settings.textColor
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.LEFT
        }

        fun layoutAt(sizePx: Int): StaticLayout {
            paint.textSize = sizePx.toFloat()
            return buildLayout(text, paint, innerW)
        }

        fun fits(candidate: StaticLayout): Boolean {
            if (candidate.height > innerH) return false
            for (line in 0 until candidate.lineCount) {
                if (candidate.getLineWidth(line) > innerW + 0.5f) return false
            }
            return true
        }

        // Binary search for the largest integer pixel size that fits both width and height.
        var lo = minPx
        var hi = maxPx
        var best: StaticLayout? = null
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val candidate = layoutAt(mid)
            if (fits(candidate)) {
                best = candidate
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        val finalLayout = best ?: layoutAt(minPx)
        canvas.withTranslation(horizontalPad, (height - finalLayout.height) / 2f) {
            finalLayout.draw(this)
        }
    }

    private fun buildLayout(text: String, paint: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .setLineSpacing(0f, 1f)
            .build()
}

/** Window view for the floating overlay. Draws with PillRenderer in its own pixel bounds. */
class OverlayPillView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var settings: OverlaySettings? = null
    private var bitmap: Bitmap? = null

    /** Drag/click handling is delegated to the service that owns the window. */
    var touchHandler: ((MotionEvent) -> Boolean)? = null

    fun render(settings: OverlaySettings, bitmap: Bitmap?) {
        this.settings = settings
        this.bitmap = bitmap
        invalidate()
    }

    fun setBitmap(bitmap: Bitmap?) {
        this.bitmap = bitmap
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val handled = touchHandler?.invoke(event) ?: false
        if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
        return handled || super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = settings ?: return
        if (width <= 0 || height <= 0) return
        val d = resources.displayMetrics.density.let { if (it > 0f) it else 1f }
        val sd = UiMetrics.spUnit(resources)
        PillRenderer.draw(
            canvas, width.toFloat(), height.toFloat(), s, bitmap, d, sd,
        )
    }
}
