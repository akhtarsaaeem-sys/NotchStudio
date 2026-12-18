package com.example.customnotchdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayLimitsTest {

    @Test
    fun limitsAreDerivedFromScreenSizeAndDensity() {
        val phone = OverlayLimits.fromDisplay(1080, 2400, 2.75f)
        // Short side 393dp, long side 873dp: width capped by screen, height capped by max.
        assertEquals(393, phone.maxWidthDp)
        assertEquals(240, phone.maxHeightDp)

        val huge = OverlayLimits.fromDisplay(1600, 2560, 2f)
        assertEquals(400, huge.maxWidthDp)
        assertEquals(240, huge.maxHeightDp)

        val small = OverlayLimits.fromDisplay(320, 480, 2f)
        assertEquals(160, small.maxWidthDp)
        assertEquals(240, small.maxHeightDp)
    }

    @Test
    fun limitsAreIdenticalInPortraitAndLandscape() {
        val portrait = OverlayLimits.fromDisplay(1080, 2400, 2.75f)
        val landscape = OverlayLimits.fromDisplay(2400, 1080, 2.75f)
        assertEquals(portrait, landscape)
    }

    @Test
    fun clampKeepsSettingsInsideDeviceAwareLimits() {
        val limits = OverlayLimits.fromDisplay(1080, 2400, 2.75f)
        val tooBig = limits.clamp(OverlaySettings(widthDp = 999, heightDp = 999))
        assertEquals(393, tooBig.widthDp)
        assertEquals(240, tooBig.heightDp)

        val tooSmall = limits.clamp(OverlaySettings(widthDp = 1, heightDp = 1))
        assertEquals(OverlaySettings.WIDTH_MIN_DP, tooSmall.widthDp)
        assertEquals(OverlaySettings.HEIGHT_MIN_DP, tooSmall.heightDp)

        val tiny = OverlayLimits.fromDisplay(320, 480, 2f)
        assertEquals(160, tiny.clamp(OverlaySettings(widthDp = 300)).widthDp)
        assertEquals(24, tiny.clamp(OverlaySettings(heightDp = 5)).heightDp)
    }

    @Test
    fun defaultsFitEverySupportedDeviceSize() {
        val limits = OverlayLimits.fromDisplay(320, 480, 2f)
        val defaults = limits.clamp(OverlaySettings.DEFAULTS)
        assertEquals(OverlaySettings.DEFAULTS.widthDp, defaults.widthDp)
        assertEquals(OverlaySettings.DEFAULTS.heightDp, defaults.heightDp)
        assertTrue(limits.maxWidthDp >= OverlaySettings.WIDTH_MIN_DP)
        assertTrue(limits.maxHeightDp >= OverlaySettings.HEIGHT_MIN_DP)
    }

    @Test
    fun degenerateScreenMetricsDoNotCrash() {
        val limits = OverlayLimits.fromDisplay(0, 0, 0f)
        // Falls back to minimum usable bounds instead of dividing by zero or inverting min/max.
        assertEquals(OverlaySettings.WIDTH_MIN_DP, limits.maxWidthDp)
        assertEquals(OverlaySettings.HEIGHT_MIN_DP, limits.maxHeightDp)
    }
}
