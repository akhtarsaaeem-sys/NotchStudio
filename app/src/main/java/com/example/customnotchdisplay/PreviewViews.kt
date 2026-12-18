package com.example.customnotchdisplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Shows the pill at its real aspect ratio using the same renderer as the overlay. */
class PillPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var settings: OverlaySettings = OverlaySettings.DEFAULTS
    private var bitmap: Bitmap? = null
    private val density = resources.displayMetrics.density

    fun setContent(settings: OverlaySettings, bitmap: Bitmap?) {
        this.settings = settings
        this.bitmap = bitmap
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val width = if (widthMode == MeasureSpec.UNSPECIFIED) {
            (320f * density).roundToInt()
        } else {
            widthSize
        }
        val aspect = settings.heightDp.toFloat() / max(1, settings.widthDp).toFloat()
        val naturalHeight = (width * aspect).roundToInt()
        val maxHeight = (150f * density).roundToInt()
        val minHeight = (28f * density).roundToInt()
        val height = naturalHeight.coerceIn(minHeight, maxHeight)
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val d = resources.displayMetrics.density.let { if (it > 0f) it else 1f }
        val sd = UiMetrics.spUnit(resources)
        val actualW = OverlayGeometry.pillWidthPx(settings, density).toFloat()
        val actualH = OverlayGeometry.pillHeightPx(settings, density).toFloat()
        val scale = min(width / actualW, height / actualH)
        val drawW = actualW * scale
        val drawH = actualH * scale
        val left = (width - drawW) / 2f
        val top = (height - drawH) / 2f
        canvas.withTranslation(left, top) {
            scale(scale, scale)
            PillRenderer.draw(this, actualW, actualH, settings, bitmap, d, sd)
        }
    }
}

/** Listener for dragging the pill inside the screen preview. */
interface OnPreviewDragListener {
    fun onPreviewDrag(xFraction: Float, yFraction: Float)
    fun onPreviewDragEnd()
}

/**
 * Scaled representation of the real device screen. Geometry is computed in actual display pixels
 * using OverlayGeometry and then scaled, so the pill's position and size are exact regardless
 * of screen size/density. The pill itself is painted with PillRenderer on a scaled canvas.
 */
class ScreenPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var screen: ScreenBounds? = null
    private var settings: OverlaySettings? = null
    private var bitmap: Bitmap? = null
    private var dragListener: OnPreviewDragListener? = null

    private var screenRect = FloatRect(0f, 0f, 0f, 0f)
    private var pillRect = FloatRect(0f, 0f, 0f, 0f)
    private var previewScale = 1f
    private var actualPillW = 1
    private var actualPillH = 1

    private var dragging = false
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var startPxX = 0
    private var startPxY = 0

    private val screenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF171717.toInt()
        style = Paint.Style.FILL
    }
    private val screenStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.stroke_strong)
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_muted)
        textSize = 9f * UiMetrics.spUnit(resources)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val homeBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF444444.toInt()
        style = Paint.Style.FILL
    }
    private val hiddenTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_secondary)
        textSize = 12f * UiMetrics.spUnit(resources)
        textAlign = Paint.Align.CENTER
    }
    private val pillOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.orange_primary)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * resources.displayMetrics.density
        alpha = 160
    }

    // Reused draw objects to keep onDraw allocation free.
    private val tempRect = RectF()
    private val clipPath = Path()

    fun setDragListener(listener: OnPreviewDragListener?) {
        dragListener = listener
    }

    fun update(screenBounds: ScreenBounds, overlaySettings: OverlaySettings, image: Bitmap?) {
        screen = screenBounds
        settings = overlaySettings
        bitmap = image
        recomputeGeometry()
        invalidate()
    }

    private fun recomputeGeometry() {
        val s = screen ?: return
        if (width == 0 || height == 0) return
        val pad = 4f * resources.displayMetrics.density
        val availW = max(1f, width - pad * 2f)
        val availH = max(1f, height - pad * 2f)
        val scale = min(availW / s.widthPx, availH / s.heightPx)
        val sw = s.widthPx * scale
        val sh = s.heightPx * scale
        val left = (width - sw) / 2f
        val top = (height - sh) / 2f
        screenRect = FloatRect(left, top, left + sw, top + sh)
        previewScale = scale

        val current = settings ?: return
        actualPillW = OverlayGeometry.pillWidthPx(current, s.density)
        actualPillH = OverlayGeometry.pillHeightPx(current, s.density)
        val pos = OverlayGeometry.positionPx(
            s.widthPx, s.heightPx, actualPillW, actualPillH,
            current.xFraction, current.yFraction,
        )
        val pl = screenRect.left + pos.x * previewScale
        val pt = screenRect.top + pos.y * previewScale
        pillRect = FloatRect(
            pl, pt, pl + actualPillW * previewScale, pt + actualPillH * previewScale,
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeGeometry()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = screen ?: return
        if (screenRect.width <= 0f) return
        val density = resources.displayMetrics.density
        val radius = 18f * density
        tempRect.set(screenRect.left, screenRect.top, screenRect.right, screenRect.bottom)
        canvas.drawRoundRect(tempRect, radius, radius, screenPaint)
        canvas.drawRoundRect(tempRect, radius, radius, screenStrokePaint)

        clipPath.reset()
        clipPath.addRoundRect(tempRect, radius, radius, Path.Direction.CW)
        canvas.withClip(clipPath) {
            // Minimal status bar hint for context inside the simulated device screen.
            val inset = 8f * density
            val statusBaseline = screenRect.top + inset + hintPaint.textSize
            if (screenRect.width > hintPaint.textSize * 4) {
                drawText("9:41", screenRect.left + inset, statusBaseline, hintPaint)
                val batteryW = 14f * density
                val batteryH = 7f * density
                val bx = screenRect.right - inset - batteryW
                val by = statusBaseline - batteryH + 1f * density
                hintPaint.style = Paint.Style.STROKE
                hintPaint.strokeWidth = 1f * density
                tempRect.set(bx, by, bx + batteryW, by + batteryH)
                drawRoundRect(tempRect, 1.5f * density, 1.5f * density, hintPaint)
                hintPaint.style = Paint.Style.FILL
                tempRect.set(
                    bx + 1.5f * density, by + 1.5f * density,
                    bx + batteryW - 3f * density, by + batteryH - 1.5f * density,
                )
                drawRect(tempRect, hintPaint)
            }
            val barW = screenRect.width * 0.34f
            val barH = 2.5f * density
            val barTop = screenRect.bottom - 5f * density - barH
            tempRect.set(
                screenRect.centerX - barW / 2f, barTop,
                screenRect.centerX + barW / 2f, barTop + barH,
            )
            drawRoundRect(tempRect, 2f * density, 2f * density, homeBarPaint)

            val current = settings
            if (s.isLandscape) {
                drawText(
                    context.getString(R.string.preview_hidden_landscape),
                    screenRect.centerX,
                    screenRect.centerY + hiddenTextPaint.textSize / 3f,
                    hiddenTextPaint,
                )
            } else if (current != null) {
                withTranslation(pillRect.left, pillRect.top) {
                    scale(previewScale, previewScale)
                    PillRenderer.draw(
                        this,
                        actualPillW.toFloat(),
                        actualPillH.toFloat(),
                        current,
                        bitmap,
                        s.density,
                        s.scaledDensity,
                    )
                }
                if (dragging) {
                    val r = min(pillRect.width, pillRect.height) / 2f
                    tempRect.set(pillRect.left, pillRect.top, pillRect.right, pillRect.bottom)
                    drawRoundRect(tempRect, r, r, pillOutlinePaint)
                }
            }
        }
    }

    private fun expandedPillRect(): FloatRect {
        val minTarget = 48f * resources.displayMetrics.density
        val pad = 10f * resources.displayMetrics.density
        val ex = max(pad, (minTarget - pillRect.width) / 2f)
        val ey = max(pad, (minTarget - pillRect.height) / 2f)
        return FloatRect(pillRect.left - ex, pillRect.top - ey, pillRect.right + ex, pillRect.bottom + ey)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val s = screen ?: return false
        val current = settings ?: return false
        if (s.isLandscape) return false
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = expandedPillRect()
                if (event.x < hit.left || event.x > hit.right || event.y < hit.top || event.y > hit.bottom) {
                    return false
                }
                dragging = true
                activePointerId = event.getPointerId(0)
                downX = event.x
                downY = event.y
                val start = OverlayGeometry.positionPx(
                    s.widthPx, s.heightPx, actualPillW, actualPillH,
                    current.xFraction, current.yFraction,
                )
                startPxX = start.x
                startPxY = start.y
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                val idx = event.findPointerIndex(activePointerId)
                if (idx < 0) return true
                val dx = event.getX(idx) - downX
                val dy = event.getY(idx) - downY
                if (kotlin.math.abs(dx) < touchSlop && kotlin.math.abs(dy) < touchSlop) return true
                val frac = OverlayGeometry.fractionFromPreviewDrag(
                    startPxX, startPxY, dx, dy, previewScale,
                    s.widthPx, s.heightPx, actualPillW, actualPillH,
                )
                dragListener?.onPreviewDrag(frac.first, frac.second)
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (!dragging) return false
                val pointerIndex = event.actionIndex
                val pointerId = event.getPointerId(pointerIndex)
                if (pointerId == activePointerId) {
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    dragListener?.onPreviewDragEnd()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging) return false
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                dragListener?.onPreviewDragEnd()
                invalidate()
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return false
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                dragListener?.onPreviewDragEnd()
                invalidate()
                return true
            }
        }
        return false
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
