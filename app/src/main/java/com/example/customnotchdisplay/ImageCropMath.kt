package com.example.customnotchdisplay

import kotlin.math.max
import kotlin.math.min

/** Simple immutable rectangle, free of Android framework types so it is unit-testable. */
data class FloatRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom
}

/**
 * Draw instructions mapping the confirmed crop (source pixels) to the entire destination
 * content rectangle. The confirmed crop is stretched to fill both axes (FIT_XY semantics), so
 * resizing the pill never crops away any part of the selected image.
 */
data class ImageDrawSpec(val src: FloatRect, val dst: FloatRect)

/** Uniform scale + translation mapping bitmap pixels to view pixels. */
data class ImageTransform(val scale: Float, val tx: Float, val ty: Float)

/**
 * Pure image/crop math. The crop is always stored normalized (0..1) relative to the upright
 * source bitmap, which is what allows the pill and the editor preview to resize independently
 * while preserving the exact same composition.
 */
object ImageCropMath {

    /** Sample size for ImageDecoder: power of two so the decoded max dimension stays <= maxDim. */
    fun calculateSampleSize(width: Int, height: Int, maxDim: Int): Int {
        if (width <= 0 || height <= 0 || maxDim <= 0) return 1
        var sample = 1
        while (max(width, height) / sample > maxDim) sample *= 2
        return sample
    }

    /**
     * Maps the normalized crop to the source bitmap and maps that source rect onto the whole
     * destination rectangle. Cropping is the only place image content is ever removed; once
     * confirmed, resizing the destination stretches the complete crop independently on X and Y
     * (equivalent to ImageView.ScaleType.FIT_XY), so every sky/land/water section stays visible.
     */
    fun computeDraw(
        bitmapWidth: Float,
        bitmapHeight: Float,
        crop: NormalizedCropRect,
        destWidth: Float,
        destHeight: Float,
    ): ImageDrawSpec {
        val c = crop.clamped()
        val bw = max(1f, bitmapWidth)
        val bh = max(1f, bitmapHeight)
        val src = FloatRect(
            left = c.left * bw,
            top = c.top * bh,
            right = c.right * bw,
            bottom = c.bottom * bh,
        )
        val dw = max(1f, destWidth)
        val dh = max(1f, destHeight)
        val dst = FloatRect(0f, 0f, dw, dh)
        return ImageDrawSpec(src, dst)
    }

    // ---------------------------------------------------------------------
    // Crop editor math
    // ---------------------------------------------------------------------

    /** Largest centered rect with the requested aspect (width / height) inside [area]. */
    fun fitFrame(area: FloatRect, aspect: Float, padding: Float): FloatRect {
        val a = if (aspect > 0f) aspect else 1f
        val availW = max(1f, area.width - padding * 2f)
        val availH = max(1f, area.height - padding * 2f)
        val w: Float
        val h: Float
        if (availW / availH > a) {
            h = availH
            w = h * a
        } else {
            w = availW
            h = w / a
        }
        val cx = area.centerX
        val cy = area.centerY
        return FloatRect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    fun minCoverScale(frame: FloatRect, bitmapWidth: Float, bitmapHeight: Float): Float =
        max(frame.width / max(1f, bitmapWidth), frame.height / max(1f, bitmapHeight))

    /** Centers the image behind the frame at cover scale. */
    fun centeredCoverTransform(frame: FloatRect, bitmapWidth: Float, bitmapHeight: Float): ImageTransform {
        val scale = minCoverScale(frame, bitmapWidth, bitmapHeight)
        val tx = frame.centerX - bitmapWidth * scale / 2f
        val ty = frame.centerY - bitmapHeight * scale / 2f
        return ImageTransform(scale, tx, ty)
    }

    /**
     * Transform that places [crop] onto [frame]. When aspects match it maps the crop exactly;
     * otherwise the crop is centered and scaled to cover the frame without gaps.
     */
    fun transformForCrop(
        frame: FloatRect,
        crop: NormalizedCropRect,
        bitmapWidth: Float,
        bitmapHeight: Float,
    ): ImageTransform {
        val c = crop.clamped()
        val bw = max(1f, bitmapWidth)
        val bh = max(1f, bitmapHeight)
        val cropW = max(1f, c.width * bw)
        val cropH = max(1f, c.height * bh)
        val scale = max(frame.width / cropW, frame.height / cropH)
        val cropCenterX = (c.left + c.width / 2f) * bw
        val cropCenterY = (c.top + c.height / 2f) * bh
        val tx = frame.centerX - cropCenterX * scale
        val ty = frame.centerY - cropCenterY * scale
        return ImageTransform(scale, tx, ty)
    }

    /** Keeps the frame fully covered by the image and clamps zoom between cover and max. */
    fun clampTransform(
        transform: ImageTransform,
        frame: FloatRect,
        bitmapWidth: Float,
        bitmapHeight: Float,
        maxZoomFactor: Float = 12f,
    ): ImageTransform {
        val bw = max(1f, bitmapWidth)
        val bh = max(1f, bitmapHeight)
        val minScale = minCoverScale(frame, bw, bh)
        val maxScale = minScale * max(1f, maxZoomFactor)
        val rawScale = if (transform.scale.isFinite() && transform.scale > 0f) transform.scale else minScale
        val scale = rawScale.coerceIn(minScale, maxScale)
        // Keep the frame covered: tx <= frame.left and tx + bw*scale >= frame.right.
        val minTx = frame.right - bw * scale
        val maxTx = frame.left
        val minTy = frame.bottom - bh * scale
        val maxTy = frame.top
        val rawTx = if (transform.tx.isFinite()) transform.tx else frame.centerX - bw * scale / 2f
        val rawTy = if (transform.ty.isFinite()) transform.ty else frame.centerY - bh * scale / 2f
        val tx = if (minTx <= maxTx) rawTx.coerceIn(minTx, maxTx) else (minTx + maxTx) / 2f
        val ty = if (minTy <= maxTy) rawTy.coerceIn(minTy, maxTy) else (minTy + maxTy) / 2f
        return ImageTransform(scale, tx, ty)
    }

    fun pan(
        start: ImageTransform,
        dx: Float,
        dy: Float,
        frame: FloatRect,
        bitmapWidth: Float,
        bitmapHeight: Float,
    ): ImageTransform = clampTransform(
        start.copy(tx = start.tx + dx, ty = start.ty + dy),
        frame, bitmapWidth, bitmapHeight,
    )

    fun zoom(
        start: ImageTransform,
        focusX: Float,
        focusY: Float,
        factor: Float,
        frame: FloatRect,
        bitmapWidth: Float,
        bitmapHeight: Float,
        maxZoomFactor: Float = 12f,
    ): ImageTransform {
        if (!factor.isFinite() || factor <= 0f) {
            return clampTransform(start, frame, bitmapWidth, bitmapHeight, maxZoomFactor)
        }
        val minScale = minCoverScale(frame, bitmapWidth, bitmapHeight)
        val maxScale = minScale * max(1f, maxZoomFactor)
        val newScale = (start.scale * factor).coerceIn(minScale, maxScale)
        val ratio = newScale / start.scale
        val newTx = focusX - (focusX - start.tx) * ratio
        val newTy = focusY - (focusY - start.ty) * ratio
        return clampTransform(
            ImageTransform(newScale, newTx, newTy), frame, bitmapWidth, bitmapHeight, maxZoomFactor,
        )
    }

    /** Converts the visible frame back to a normalized crop of the source bitmap. */
    fun cropFromView(
        frame: FloatRect,
        transform: ImageTransform,
        bitmapWidth: Float,
        bitmapHeight: Float,
    ): NormalizedCropRect {
        val bw = max(1f, bitmapWidth)
        val bh = max(1f, bitmapHeight)
        val scale = if (transform.scale <= 0f) 1f else transform.scale
        val left = ((frame.left - transform.tx) / scale / bw).coerceIn(0f, 1f)
        val top = ((frame.top - transform.ty) / scale / bh).coerceIn(0f, 1f)
        val right = ((frame.right - transform.tx) / scale / bw).coerceIn(0f, 1f)
        val bottom = ((frame.bottom - transform.ty) / scale / bh).coerceIn(0f, 1f)
        return NormalizedCropRect(left, top, right, bottom).clamped()
    }
}
