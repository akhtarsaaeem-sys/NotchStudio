package com.example.customnotchdisplay

import kotlin.math.max
import kotlin.math.roundToInt

/** Immutable integer point used for window coordinates. */
data class IntPoint(val x: Int, val y: Int)

/**
 * Geometry shared by the floating overlay, the dashboard preview and the crop preview.
 * Position is stored as a normalized travel fraction (0 = left/top edge, 1 = right/bottom edge)
 * so it stays valid across pill size changes, densities, rotations and screen sizes.
 *
 * The pixel coordinate space is the FULL physical display (status bar, navigation bar and
 * cutout included). The overlay window requests full-display layout flags and the preview draws
 * the same full-display bounds, so both use exactly these calculations and the bottom of the
 * display (including the navigation-bar region) is reachable.
 */
object OverlayGeometry {

    fun pillWidthPx(settings: OverlaySettings, density: Float): Int =
        max(1, (settings.widthDp * density).roundToInt())

    fun pillHeightPx(settings: OverlaySettings, density: Float): Int =
        max(1, (settings.heightDp * density).roundToInt())

    fun travelX(screenWidthPx: Int, pillWidthPx: Int): Int = max(0, screenWidthPx - pillWidthPx)

    fun travelY(screenHeightPx: Int, pillHeightPx: Int): Int = max(0, screenHeightPx - pillHeightPx)

    fun positionPx(
        screenWidthPx: Int,
        screenHeightPx: Int,
        pillWidthPx: Int,
        pillHeightPx: Int,
        xFraction: Float,
        yFraction: Float,
    ): IntPoint {
        val tx = travelX(screenWidthPx, pillWidthPx)
        val ty = travelY(screenHeightPx, pillHeightPx)
        return IntPoint(
            x = (xFraction.coerceIn(0f, 1f) * tx).roundToInt(),
            y = (yFraction.coerceIn(0f, 1f) * ty).roundToInt(),
        )
    }

    fun clampPx(
        xPx: Int,
        yPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        pillWidthPx: Int,
        pillHeightPx: Int,
    ): IntPoint = IntPoint(
        x = xPx.coerceIn(0, travelX(screenWidthPx, pillWidthPx)),
        y = yPx.coerceIn(0, travelY(screenHeightPx, pillHeightPx)),
    )

    /** Fine manual adjustment: moves by [dxPx]/[dyPx] and clamps to the full display. */
    fun nudgePx(
        xPx: Int,
        yPx: Int,
        dxPx: Int,
        dyPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        pillWidthPx: Int,
        pillHeightPx: Int,
    ): IntPoint = clampPx(
        xPx + dxPx,
        yPx + dyPx,
        screenWidthPx,
        screenHeightPx,
        pillWidthPx,
        pillHeightPx,
    )

    fun fractionsFromPx(
        xPx: Int,
        yPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        pillWidthPx: Int,
        pillHeightPx: Int,
    ): Pair<Float, Float> {
        val tx = travelX(screenWidthPx, pillWidthPx)
        val ty = travelY(screenHeightPx, pillHeightPx)
        val fx = if (tx <= 0) 0.5f else (xPx.toFloat() / tx).coerceIn(0f, 1f)
        val fy = if (ty <= 0) 0.5f else (yPx.toFloat() / ty).coerceIn(0f, 1f)
        return fx to fy
    }

    /** Converts a drag delta in preview pixels into a new normalized position. */
    fun fractionFromPreviewDrag(
        startXPx: Int,
        startYPx: Int,
        deltaPreviewX: Float,
        deltaPreviewY: Float,
        previewScale: Float,
        screenWidthPx: Int,
        screenHeightPx: Int,
        pillWidthPx: Int,
        pillHeightPx: Int,
    ): Pair<Float, Float> {
        val scale = if (previewScale <= 0f) 1f else previewScale
        val movedX = startXPx + (deltaPreviewX / scale).roundToInt()
        val movedY = startYPx + (deltaPreviewY / scale).roundToInt()
        val clamped = clampPx(movedX, movedY, screenWidthPx, screenHeightPx, pillWidthPx, pillHeightPx)
        return fractionsFromPx(
            clamped.x, clamped.y, screenWidthPx, screenHeightPx, pillWidthPx, pillHeightPx,
        )
    }
}
