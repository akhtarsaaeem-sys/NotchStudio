package com.example.customnotchdisplay

import androidx.annotation.StringRes
import java.util.Locale

/** One predefined colour swatch: opaque ARGB value plus a human-readable name resource. */
data class PaletteColor(val color: Int, @param:StringRes val nameRes: Int)

/** Shared predefined palette used by both the background and text colour rows and picker. */
object ColorPalette {
    val COLORS: List<PaletteColor> = listOf(
        PaletteColor(0xFFFFFFFF.toInt(), R.string.color_white),
        PaletteColor(0xFF000000.toInt(), R.string.color_black),
        PaletteColor(0xFFD0D0D0.toInt(), R.string.color_light_grey),
        PaletteColor(0xFF808080.toInt(), R.string.color_grey),
        PaletteColor(0xFF404040.toInt(), R.string.color_dark_grey),
        PaletteColor(0xFFB71C1C.toInt(), R.string.color_red),
        PaletteColor(0xFFF44336.toInt(), R.string.color_bright_red),
        PaletteColor(0xFFFF7A1A.toInt(), R.string.color_orange),
        PaletteColor(0xFFFFC107.toInt(), R.string.color_amber),
        PaletteColor(0xFFFFEA00.toInt(), R.string.color_yellow),
        PaletteColor(0xFF8BC34A.toInt(), R.string.color_lime),
        PaletteColor(0xFF4CAF50.toInt(), R.string.color_green),
        PaletteColor(0xFF009688.toInt(), R.string.color_teal),
        PaletteColor(0xFF00E5FF.toInt(), R.string.color_cyan),
        PaletteColor(0xFF29B6F6.toInt(), R.string.color_sky_blue),
        PaletteColor(0xFF0D47A1.toInt(), R.string.color_blue),
        PaletteColor(0xFF3F51B5.toInt(), R.string.color_indigo),
        PaletteColor(0xFF6200EA.toInt(), R.string.color_purple),
        PaletteColor(0xFFFF007F.toInt(), R.string.color_pink),
        PaletteColor(0xFF795548.toInt(), R.string.color_brown),
    )

    fun isPreset(color: Int): Boolean = COLORS.any { it.color == color }
}

/** Pure HEX parsing/formatting for opaque RGB colours, independent of Android framework classes. */
object ColorHex {
    private val RGB_PATTERN = Regex("^#?([0-9a-fA-F]{6})$")
    private const val OPAQUE = 0xFF000000.toInt()

    /**
     * Parses "#RRGGBB" or "RRGGBB" (surrounding whitespace allowed) into an opaque ARGB colour.
     * Returns null for anything else so callers can show a validation message.
     */
    fun parseRgb(input: String): Int? {
        val match = RGB_PATTERN.matchEntire(input.trim()) ?: return null
        val rgb = match.groupValues[1].toInt(16)
        return OPAQUE or rgb
    }

    /** Formats the RGB channels of [color] as uppercase "#RRGGBB". */
    fun formatRgb(color: Int): String =
        String.format(Locale.ROOT, "#%06X", color and 0x00FFFFFF)
}
