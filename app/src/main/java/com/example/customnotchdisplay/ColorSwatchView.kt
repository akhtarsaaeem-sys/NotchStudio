package com.example.customnotchdisplay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import kotlin.math.min

/** Circular colour swatch with clear selected ring + check mark and a full 48dp touch target. */
class ColorSwatchView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density

    var color: Int = Color.BLACK
        set(value) {
            field = value
            invalidate()
        }

    var isColorSelected: Boolean = false
        set(value) {
            field = value
            isSelected = value
            invalidate()
        }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val checkPath = Path()

    // Clickability is set by callers: palette swatches are buttons, the dialog/current
    // colour previews are decorative and must not steal focus or announce themselves as buttons.
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val maxR = min(width, height) / 2f - 2f * density
        if (maxR <= 0f) return

        val ringWidth = if (isColorSelected) 2.5f * density else 1f * density
        strokePaint.strokeWidth = ringWidth
        strokePaint.color = if (isColorSelected) {
            ContextCompat.getColor(context, R.color.orange_primary)
        } else {
            ContextCompat.getColor(context, R.color.stroke_strong)
        }
        canvas.drawCircle(cx, cy, maxR - ringWidth / 2f, strokePaint)

        val fillR = maxR - ringWidth - 2.5f * density
        fillPaint.color = color
        canvas.drawCircle(cx, cy, fillR, fillPaint)

        if (isColorSelected) {
            checkPaint.color = if (Color.luminance(color) > 0.45f) Color.BLACK else Color.WHITE
            checkPath.reset()
            checkPath.moveTo(cx - 4.2f * density, cy + 0.2f * density)
            checkPath.lineTo(cx - 1.2f * density, cy + 3.2f * density)
            checkPath.lineTo(cx + 4.4f * density, cy - 3.0f * density)
            canvas.drawPath(checkPath, checkPaint)
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
