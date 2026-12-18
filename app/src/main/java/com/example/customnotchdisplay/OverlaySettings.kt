package com.example.customnotchdisplay

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Content shown inside the floating pill. */
enum class OverlayContentMode { TEXT, IMAGE }

/** Normalized crop rectangle in the upright source image, each value in 0..1. */
data class NormalizedCropRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    fun clamped(): NormalizedCropRect {
        var l = left.coerceIn(0f, 1f)
        var t = top.coerceIn(0f, 1f)
        var r = right.coerceIn(0f, 1f)
        var b = bottom.coerceIn(0f, 1f)
        if (r <= l) {
            l = 0f
            r = 1f
        }
        if (b <= t) {
            t = 0f
            b = 1f
        }
        return NormalizedCropRect(l, t, r, b)
    }

    companion object {
        val FULL = NormalizedCropRect(0f, 0f, 1f, 1f)
    }
}

/** Single source of truth for every user-visible overlay setting. */
data class OverlaySettings(
    val widthDp: Int = DEFAULT_WIDTH_DP,
    val heightDp: Int = DEFAULT_HEIGHT_DP,
    val xFraction: Float = DEFAULT_X_FRACTION,
    val yFraction: Float = DEFAULT_Y_FRACTION,
    val bgColor: Int = DEFAULT_BG_COLOR,
    val textColor: Int = DEFAULT_TEXT_COLOR,
    val textSizeSp: Int = DEFAULT_TEXT_SIZE_SP,
    val text: String = "",
    val mode: OverlayContentMode = OverlayContentMode.TEXT,
    val hasImage: Boolean = false,
    val crop: NormalizedCropRect = NormalizedCropRect.FULL,
    val imageVersion: Long = 0L,
) {
    /** Clamp only against orientation-independent hard limits. */
    fun normalized(): OverlaySettings = copy(
        widthDp = widthDp.coerceIn(WIDTH_MIN_DP, WIDTH_MAX_DP),
        heightDp = heightDp.coerceIn(HEIGHT_MIN_DP, HEIGHT_MAX_DP),
        xFraction = xFraction.coerceIn(0f, 1f),
        yFraction = yFraction.coerceIn(0f, 1f),
        textSizeSp = textSizeSp.coerceIn(TEXT_SIZE_MIN_SP, TEXT_SIZE_MAX_SP),
        crop = crop.clamped(),
    )

    companion object {
        const val WIDTH_MIN_DP = 48
        const val WIDTH_MAX_DP = 400
        const val HEIGHT_MIN_DP = 24
        const val HEIGHT_MAX_DP = 240
        const val TEXT_SIZE_MIN_SP = 8
        const val TEXT_SIZE_MAX_SP = 40
        const val DEFAULT_WIDTH_DP = 120
        const val DEFAULT_HEIGHT_DP = 36
        const val DEFAULT_TEXT_SIZE_SP = 20
        const val DEFAULT_X_FRACTION = 0.5f
        const val DEFAULT_Y_FRACTION = 0.05f
        const val DEFAULT_BG_COLOR = 0xFF000000.toInt()
        const val DEFAULT_TEXT_COLOR = 0xFFFFFFFF.toInt()

        val DEFAULTS = OverlaySettings()
    }
}

/** Device-aware limits for the pill dimensions. */
data class OverlayLimits(val maxWidthDp: Int, val maxHeightDp: Int) {
    fun clamp(settings: OverlaySettings): OverlaySettings {
        val n = settings.normalized()
        return n.copy(
            widthDp = n.widthDp.coerceIn(OverlaySettings.WIDTH_MIN_DP, maxWidthDp),
            heightDp = n.heightDp.coerceIn(OverlaySettings.HEIGHT_MIN_DP, maxHeightDp),
        )
    }

    companion object {
        /**
         * Limits are orientation independent: width is based on the shorter display
         * side (portrait width), height on the longer side.
         */
        fun fromDisplay(displayWidthPx: Int, displayHeightPx: Int, density: Float): OverlayLimits {
            val safeDensity = if (density.isFinite() && density > 0f) density else 1f
            val hasSize = displayWidthPx > 0 && displayHeightPx > 0
            val shortDp = if (hasSize) {
                (min(displayWidthPx, displayHeightPx) / safeDensity).roundToInt()
            } else {
                0
            }
            val longDp = if (hasSize) {
                (max(displayWidthPx, displayHeightPx) / safeDensity).roundToInt()
            } else {
                0
            }
            val maxW = min(OverlaySettings.WIDTH_MAX_DP, shortDp)
                .coerceAtLeast(OverlaySettings.WIDTH_MIN_DP)
            val maxH = min(OverlaySettings.HEIGHT_MAX_DP, longDp)
                .coerceAtLeast(OverlaySettings.HEIGHT_MIN_DP)
            return OverlayLimits(maxW, maxH)
        }
    }
}
