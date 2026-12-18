package com.example.customnotchdisplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import androidx.lifecycle.ViewModel
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Aspect ratio presets available in the crop editor. */
enum class CropAspect(val ratio: Float?) {
    R3_1(3f),
    R2_1(2f),
    R1_1(1f),
    FREE(null),
}

/** Retains the decoded image and editor state across configuration changes. */
class CropViewModel : ViewModel() {
    var bitmap: Bitmap? = null
    var preset: CropAspect = CropAspect.R3_1
    var crop: NormalizedCropRect? = null
    var confirmed: Boolean = false

    override fun onCleared() {
        super.onCleared()
        bitmap?.let { if (!it.isRecycled) it.recycle() }
        bitmap = null
    }
}

/**
 * Interactive crop editor. A crop frame defines the visible region; the image can be dragged
 * and pinch-zoomed beneath it (and the frame can be resized in Free mode). The result is stored
 * as a normalized crop rect so the pill can re-render it at any size without losing composition.
 */
class CropEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    interface OnCropChangedListener {
        fun onCropChanged(crop: NormalizedCropRect)
    }

    private val density = resources.displayMetrics.density
    private val framePadding = 20f * density
    private val handleTouchRadius = 28f * density
    private val minFrameSize = 56f * density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var bitmap: Bitmap? = null
    private var preset: CropAspect = CropAspect.R3_1
    private var pillAspect: Float = 10f / 3f
    private var frame = FloatRect(0f, 0f, 0f, 0f)
    private var transform = ImageTransform(1f, 0f, 0f)
    private var frameInitialized = false
    private var pendingRestore: NormalizedCropRect? = null
    private var listener: OnCropChangedListener? = null

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var activeHandle = -1
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var moved = false

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dimPaint = Paint().apply { color = 0xA6000000.toInt() }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66FFFFFF
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.FILL
    }
    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF0A0A0A.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val matrix = Matrix()
    private val dimPath = Path()

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                activeHandle = -1
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val b = bitmap ?: return false
                if (!frameInitialized) return false
                val factor = detector.scaleFactor
                if (factor.isNaN() || factor <= 0f) return false
                transform = ImageCropMath.zoom(
                    transform, detector.focusX, detector.focusY, factor, frame,
                    b.width.toFloat(), b.height.toFloat(),
                )
                notifyCropChanged()
                invalidate()
                return true
            }
        },
    ).apply {
        isQuickScaleEnabled = false
        isStylusScaleEnabled = false
    }

    fun setOnCropChangedListener(l: OnCropChangedListener?) {
        listener = l
    }

    fun setImage(
        bitmap: Bitmap,
        preset: CropAspect,
        restoreCrop: NormalizedCropRect?,
        pillAspectRatio: Float,
    ) {
        this.bitmap = bitmap
        this.preset = preset
        this.pillAspect = if (pillAspectRatio > 0f) pillAspectRatio else 1f
        this.pendingRestore = restoreCrop
        this.frameInitialized = false
        activeHandle = -1
        activePointerId = MotionEvent.INVALID_POINTER_ID
        if (width > 0 && height > 0) initializeFrame()
        invalidate()
    }

    fun currentCrop(): NormalizedCropRect? {
        val b = bitmap ?: return null
        if (!frameInitialized) return null
        return ImageCropMath.cropFromView(frame, transform, b.width.toFloat(), b.height.toFloat())
    }

    fun selectPreset(newPreset: CropAspect) {
        val b = bitmap
        if (b == null) {
            preset = newPreset
            return
        }
        if (!frameInitialized) {
            preset = newPreset
            pendingRestore = null
            if (width > 0 && height > 0) initializeFrame()
            return
        }
        if (newPreset == CropAspect.FREE) {
            if (preset == CropAspect.FREE) return
            preset = CropAspect.FREE
            // Keep the current frame so the user can freely resize from it.
            transform = ImageCropMath.clampTransform(
                transform, frame, b.width.toFloat(), b.height.toFloat(),
            )
        } else {
            preset = newPreset
            frame = ImageCropMath.fitFrame(availableRect(), newPreset.ratio ?: 1f, framePadding)
            transform = ImageCropMath.centeredCoverTransform(frame, b.width.toFloat(), b.height.toFloat())
            transform = ImageCropMath.clampTransform(transform, frame, b.width.toFloat(), b.height.toFloat())
        }
        notifyCropChanged()
        invalidate()
    }

    fun reset() {
        val b = bitmap ?: return
        if (!frameInitialized) {
            pendingRestore = null
            if (width > 0 && height > 0) initializeFrame()
            return
        }
        val aspect = preset.ratio ?: pillAspect.coerceIn(0.2f, 6f)
        frame = ImageCropMath.fitFrame(availableRect(), aspect, framePadding)
        transform = ImageCropMath.centeredCoverTransform(frame, b.width.toFloat(), b.height.toFloat())
        transform = ImageCropMath.clampTransform(transform, frame, b.width.toFloat(), b.height.toFloat())
        notifyCropChanged()
        invalidate()
    }

    private fun availableRect(): FloatRect = FloatRect(
        framePadding,
        framePadding,
        max(framePadding + 1f, width - framePadding),
        max(framePadding + 1f, height - framePadding),
    )

    private fun initializeFrame() {
        val b = bitmap ?: return
        if (width <= 0 || height <= 0) return
        val restore = pendingRestore
        val bw = b.width.toFloat()
        val bh = b.height.toFloat()
        val aspect: Float = when {
            preset.ratio != null -> preset.ratio!!
            restore != null && restore.height > 0f && restore.width > 0f ->
                (restore.width * bw) / (restore.height * bh)
            else -> pillAspect
        }
        frame = ImageCropMath.fitFrame(availableRect(), aspect.coerceIn(0.1f, 12f), framePadding)
        transform = if (restore != null) {
            ImageCropMath.clampTransform(
                ImageCropMath.transformForCrop(frame, restore, bw, bh), frame, bw, bh,
            )
        } else {
            ImageCropMath.centeredCoverTransform(frame, bw, bh)
        }
        pendingRestore = null
        frameInitialized = true
        notifyCropChanged()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val b = bitmap ?: return
        if (w <= 0 || h <= 0) return
        val saved = if (frameInitialized) {
            ImageCropMath.cropFromView(frame, transform, b.width.toFloat(), b.height.toFloat())
        } else {
            pendingRestore
        }
        pendingRestore = saved
        frameInitialized = false
        initializeFrame()
    }

    private fun notifyCropChanged() {
        val crop = currentCrop() ?: return
        listener?.onCropChanged(crop)
    }

    private fun handleIndexAt(x: Float, y: Float): Int {
        if (preset != CropAspect.FREE || !frameInitialized) return -1
        val corners = arrayOf(
            floatArrayOf(frame.left, frame.top),
            floatArrayOf(frame.right, frame.top),
            floatArrayOf(frame.right, frame.bottom),
            floatArrayOf(frame.left, frame.bottom),
        )
        var best = -1
        var bestDist = Float.MAX_VALUE
        for (i in corners.indices) {
            val dist = hypot(x - corners[i][0], y - corners[i][1])
            if (dist <= handleTouchRadius && dist < bestDist) {
                bestDist = dist
                best = i
            }
        }
        return best
    }

    private fun resizeFreeFrame(handle: Int, x: Float, y: Float) {
        val b = bitmap ?: return
        val avail = availableRect()
        val imgL = transform.tx
        val imgT = transform.ty
        val imgR = imgL + b.width * transform.scale
        val imgB = imgT + b.height * transform.scale
        val leftBound = max(avail.left, imgL)
        val topBound = max(avail.top, imgT)
        val rightBound = min(avail.right, imgR)
        val bottomBound = min(avail.bottom, imgB)

        var l = frame.left
        var t = frame.top
        var r = frame.right
        var bt = frame.bottom
        when (handle) {
            0 -> { // top-left
                l = x.coerceIn(leftBound, r - minFrameSize)
                t = y.coerceIn(topBound, bt - minFrameSize)
            }
            1 -> { // top-right
                r = x.coerceIn(l + minFrameSize, rightBound)
                t = y.coerceIn(topBound, bt - minFrameSize)
            }
            2 -> { // bottom-right
                r = x.coerceIn(l + minFrameSize, rightBound)
                bt = y.coerceIn(t + minFrameSize, bottomBound)
            }
            3 -> { // bottom-left
                l = x.coerceIn(leftBound, r - minFrameSize)
                bt = y.coerceIn(t + minFrameSize, bottomBound)
            }
        }
        if (r - l < minFrameSize || bt - t < minFrameSize) return
        frame = FloatRect(l, t, r, bt)
        transform = ImageCropMath.clampTransform(
            transform, frame, b.width.toFloat(), b.height.toFloat(),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val b = bitmap
        val w = width.toFloat()
        val h = height.toFloat()
        if (b == null || !frameInitialized || w <= 0f || h <= 0f) {
            canvas.drawRect(0f, 0f, w, h, dimPaint)
            return
        }
        matrix.reset()
        matrix.setScale(transform.scale, transform.scale)
        matrix.postTranslate(transform.tx, transform.ty)
        canvas.drawBitmap(b, matrix, bitmapPaint)

        // Dim everything outside the crop frame (even-odd fill).
        dimPath.reset()
        dimPath.fillType = Path.FillType.EVEN_ODD
        dimPath.addRect(0f, 0f, w, h, Path.Direction.CW)
        dimPath.addRect(frame.left, frame.top, frame.right, frame.bottom, Path.Direction.CW)
        canvas.drawPath(dimPath, dimPaint)

        // Rule of thirds grid when there is enough space.
        if (frame.width > 72f * density && frame.height > 48f * density) {
            for (i in 1..2) {
                val gx = frame.left + frame.width * i / 3f
                val gy = frame.top + frame.height * i / 3f
                canvas.drawLine(gx, frame.top, gx, frame.bottom, gridPaint)
                canvas.drawLine(frame.left, gy, frame.right, gy, gridPaint)
            }
        }

        canvas.drawRect(frame.left, frame.top, frame.right, frame.bottom, borderPaint)

        if (preset == CropAspect.FREE) {
            val r = 7f * density
            val corners = arrayOf(
                floatArrayOf(frame.left, frame.top),
                floatArrayOf(frame.right, frame.top),
                floatArrayOf(frame.right, frame.bottom),
                floatArrayOf(frame.left, frame.bottom),
            )
            for (c in corners) {
                canvas.drawCircle(c[0], c[1], r, handleFillPaint)
                canvas.drawCircle(c[0], c[1], r, handleStrokePaint)
            }
        } else {
            val arm = 12f * density
            // Corner brackets indicate a fixed, aspect-locked crop window.
            canvas.drawLine(frame.left, frame.top, frame.left + arm, frame.top, borderPaint)
            canvas.drawLine(frame.left, frame.top, frame.left, frame.top + arm, borderPaint)
            canvas.drawLine(frame.right, frame.top, frame.right - arm, frame.top, borderPaint)
            canvas.drawLine(frame.right, frame.top, frame.right, frame.top + arm, borderPaint)
            canvas.drawLine(frame.left, frame.bottom, frame.left + arm, frame.bottom, borderPaint)
            canvas.drawLine(frame.left, frame.bottom, frame.left, frame.bottom - arm, borderPaint)
            canvas.drawLine(frame.right, frame.bottom, frame.right - arm, frame.bottom, borderPaint)
            canvas.drawLine(frame.right, frame.bottom, frame.right, frame.bottom - arm, borderPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val b = bitmap ?: return false
        if (!frameInitialized) return false
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                lastX = event.x
                lastY = event.y
                downX = event.x
                downY = event.y
                moved = false
                activeHandle = handleIndexAt(event.x, event.y)
                // Handles are hit-tested before the scale detector sees a second pointer.
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                activeHandle = -1
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val idx = event.findPointerIndex(activePointerId)
                if (event.pointerCount > 1 || scaleDetector.isInProgress) {
                    activeHandle = -1
                    if (idx >= 0) {
                        lastX = event.getX(idx)
                        lastY = event.getY(idx)
                    }
                    return true
                }
                if (idx < 0) return true
                val x = event.getX(idx)
                val y = event.getY(idx)
                if (abs(x - downX) > touchSlop || abs(y - downY) > touchSlop) moved = true
                val dx = x - lastX
                val dy = y - lastY
                lastX = x
                lastY = y
                if (activeHandle >= 0) {
                    resizeFreeFrame(activeHandle, x, y)
                } else if (dx != 0f || dy != 0f) {
                    transform = ImageCropMath.pan(
                        transform, dx, dy, frame, b.width.toFloat(), b.height.toFloat(),
                    )
                } else {
                    return true
                }
                notifyCropChanged()
                invalidate()
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                val pointerId = event.getPointerId(pointerIndex)
                if (pointerId == activePointerId) {
                    val newIndex = if (pointerIndex == 0) 1 else 0
                    if (newIndex < event.pointerCount) {
                        activePointerId = event.getPointerId(newIndex)
                        lastX = event.getX(newIndex)
                        lastY = event.getY(newIndex)
                        downX = lastX
                        downY = lastY
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!moved) performClick()
                activeHandle = -1
                activePointerId = MotionEvent.INVALID_POINTER_ID
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                activeHandle = -1
                activePointerId = MotionEvent.INVALID_POINTER_ID
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
