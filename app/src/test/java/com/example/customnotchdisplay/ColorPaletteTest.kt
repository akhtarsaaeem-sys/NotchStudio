package com.example.customnotchdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorPaletteTest {

    @Test
    fun paletteIncludesRequiredColoursAndKeepsExistingSwatches() {
        val requiredNames = listOf(
            R.string.color_white,
            R.string.color_black,
            R.string.color_red,
            R.string.color_orange,
            R.string.color_yellow,
            R.string.color_green,
            R.string.color_blue,
            R.string.color_cyan,
            R.string.color_purple,
            R.string.color_pink,
            R.string.color_grey,
        )
        val availableNames = ColorPalette.COLORS.map { it.nameRes }.toSet()
        for (nameRes in requiredNames) {
            assertTrue("missing palette colour for name resource $nameRes", nameRes in availableNames)
        }
        assertTrue("palette should offer more than the old five swatches", ColorPalette.COLORS.size >= 16)

        val colors = ColorPalette.COLORS.map { it.color }
        assertEquals("palette colours must be unique", colors.size, colors.toSet().size)
        for (color in colors) {
            assertEquals("palette colours must be opaque", 0xFF, (color ushr 24) and 0xFF)
        }

        // Existing background and text swatches remain available as presets.
        val existing = listOf(
            0xFF000000.toInt(), // black
            0xFFFFFFFF.toInt(), // white
            0xFF6200EA.toInt(), // purple
            0xFF0D47A1.toInt(), // blue
            0xFFB71C1C.toInt(), // red
            0xFFFFEA00.toInt(), // yellow
            0xFF00E5FF.toInt(), // cyan
            0xFFFF007F.toInt(), // pink
        )
        for (color in existing) {
            assertTrue("existing colour ${Integer.toHexString(color)} missing", ColorPalette.isPreset(color))
        }
        assertTrue(ColorPalette.isPreset(0xFFFF7A1A.toInt())) // orange
        assertTrue(ColorPalette.isPreset(0xFF4CAF50.toInt())) // green
        assertTrue(ColorPalette.isPreset(0xFF808080.toInt())) // grey
        assertTrue(!ColorPalette.isPreset(0xFF123456.toInt()))
    }

    @Test
    fun hexParserAcceptsSixDigitRgbWithOptionalHashAndWhitespace() {
        assertEquals(0xFFFF7A1A.toInt(), ColorHex.parseRgb("#FF7A1A"))
        assertEquals(0xFFFF7A1A.toInt(), ColorHex.parseRgb("ff7a1a"))
        assertEquals(0xFFFF7A1A.toInt(), ColorHex.parseRgb("  #ff7A1a  "))
        assertEquals(0xFF000000.toInt(), ColorHex.parseRgb("#000000"))
        assertEquals(0xFFFFFFFF.toInt(), ColorHex.parseRgb("ffffff"))
    }

    @Test
    fun hexParserRejectsInvalidInputWithoutThrowing() {
        val invalid = listOf(
            "",
            " ",
            "#",
            "#FFF",
            "FFF",
            "#12345",
            "#1234567",
            "#GGGGGG",
            "FF 7A 1A",
            "0xFF7A1A",
            "red",
            "#-12345",
            "#+12345",
        )
        for (input in invalid) {
            assertNull("expected invalid hex: '$input'", ColorHex.parseRgb(input))
        }
    }

    @Test
    fun hexFormatterOutputsUppercaseOpaqueRgbAndRoundTrips() {
        assertEquals("#FF7A1A", ColorHex.formatRgb(0xFFFF7A1A.toInt()))
        assertEquals("#000000", ColorHex.formatRgb(0xFF000000.toInt()))
        assertEquals("#12AB34", ColorHex.formatRgb(0xFF12AB34.toInt()))
        // Alpha channel is not part of the RGB hex representation.
        assertEquals("#12AB34", ColorHex.formatRgb(0x0012AB34))
        val parsed = ColorHex.parseRgb(ColorHex.formatRgb(0xFF203040.toInt()))
        assertNotNull(parsed)
        assertEquals(0xFF203040.toInt(), parsed)
    }

    @Test
    fun customColoursPersistAcrossUnrelatedChangesAndRestart() {
        val backend = InMemoryStore()
        val info = MigrationInfo(1080, 2400, 2.75f)
        val store = OverlaySettingsStore(backend, info)
        store.load()

        val customText = 0xFF12AB34.toInt()
        val customBg = 0xFF203040.toInt()
        store.update { it.copy(textColor = customText, bgColor = customBg) }

        // Changing text, size, position, mode or crop must preserve the custom colours.
        store.update {
            it.copy(
                text = "Hello",
                widthDp = 200,
                heightDp = 70,
                xFraction = 0.2f,
                yFraction = 0.85f,
                textSizeSp = 26,
                mode = OverlayContentMode.IMAGE,
                hasImage = true,
                crop = NormalizedCropRect(0.1f, 0.2f, 0.9f, 0.8f),
                imageVersion = 4L,
            )
        }
        val afterEdits = store.load()
        assertEquals(customText, afterEdits.textColor)
        assertEquals(customBg, afterEdits.bgColor)

        val restarted = OverlaySettingsStore(backend, info).load()
        assertEquals(customText, restarted.textColor)
        assertEquals(customBg, restarted.bgColor)
        assertEquals("#12AB34", ColorHex.formatRgb(restarted.textColor))
        assertEquals("#203040", ColorHex.formatRgb(restarted.bgColor))
    }
}
