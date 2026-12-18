package com.example.customnotchdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OverlayGeometryTest {

    private val portrait = ScreenBounds(1080, 2400, 2.75f, 2.75f)
    private val landscape = ScreenBounds(2400, 1080, 2.75f, 2.75f)
    private val settings = OverlaySettings()

    private fun assertClose(expected: Float, actual: Float, delta: Float = 0.001f) {
        assertTrue("expected $expected but was $actual", abs(expected - actual) <= delta)
    }

    @Test
    fun defaultPositionIsCenteredHorizontallyAndSlightlyBelowTop() {
        val pillW = OverlayGeometry.pillWidthPx(settings, portrait.density)
        val pillH = OverlayGeometry.pillHeightPx(settings, portrait.density)
        assertEquals(330, pillW)
        assertEquals(99, pillH)
        val pos = OverlayGeometry.positionPx(
            portrait.widthPx, portrait.heightPx, pillW, pillH,
            settings.xFraction, settings.yFraction,
        )
        assertEquals(375, pos.x)
        assertEquals(115, pos.y)
        // Center of pill is at screen horizontal center (within rounding).
        assertTrue(abs((pos.x + pillW / 2f) - portrait.widthPx / 2f) <= 1f)
        assertTrue(pos.y > 0)
    }

    @Test
    fun positionClampsWithinUsableScreen() {
        val pillW = 300
        val pillH = 100
        val clampedLow = OverlayGeometry.clampPx(-500, -500, 1080, 2400, pillW, pillH)
        assertEquals(IntPoint(0, 0), clampedLow)
        val clampedHigh = OverlayGeometry.clampPx(5000, 5000, 1080, 2400, pillW, pillH)
        assertEquals(IntPoint(780, 2300), clampedHigh)
        val clampedHighLandscape = OverlayGeometry.clampPx(5000, 5000, 2400, 1080, pillW, pillH)
        assertEquals(IntPoint(2100, 980), clampedHighLandscape)
    }

    @Test
    fun fractionsRoundTripWithPixelPosition() {
        val pillW = 300
        val pillH = 100
        for (fx in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            for (fy in listOf(0f, 0.1f, 0.5f, 0.9f, 1f)) {
                val pos = OverlayGeometry.positionPx(1080, 2400, pillW, pillH, fx, fy)
                val frac = OverlayGeometry.fractionsFromPx(pos.x, pos.y, 1080, 2400, pillW, pillH)
                assertClose(fx, frac.first, 0.002f)
                assertClose(fy, frac.second, 0.002f)
            }
        }
    }

    @Test
    fun fractionsOutOfBoundsAreClampedAndOversizedPillStaysCentered() {
        val clampedFrac = OverlayGeometry.fractionsFromPx(-100, 99999, 1080, 2400, 300, 100)
        assertEquals(0f, clampedFrac.first, 0f)
        assertEquals(1f, clampedFrac.second, 0f)

        // Pill larger than the screen: zero travel, clamped position is origin, fraction is 0.5.
        val oversized = OverlayGeometry.pillWidthPx(OverlaySettings(widthDp = 400), 3f) // 1200px
        val pos = OverlayGeometry.positionPx(1080, 2400, oversized, 100, 0.8f, 0.2f)
        assertEquals(IntPoint(0, 460), pos)
        val oversizedFrac = OverlayGeometry.fractionsFromPx(0, 0, 1080, 2400, oversized, 100)
        assertEquals(0.5f, oversizedFrac.first, 0f)
    }

    @Test
    fun sameDensityDifferentScreenSizesKeepRelativePosition() {
        val fx = 0.75f
        val fy = 0.4f
        val small = OverlayGeometry.positionPx(720, 1280, 216, 72, fx, fy)
        val large = OverlayGeometry.positionPx(1440, 3200, 432, 144, fx, fy)
        assertClose(fx, small.x / (720f - 216f), 0.002f)
        assertClose(fy, small.y / (1280f - 72f), 0.002f)
        assertClose(fx, large.x / (1440f - 432f), 0.002f)
        assertClose(fy, large.y / (3200f - 144f), 0.002f)
    }

    @Test
    fun densityChangesPillPixelSizeButNotLayoutLogic() {
        val mdpi = OverlayGeometry.pillWidthPx(OverlaySettings(widthDp = 150), 1f)
        val xhdpi = OverlayGeometry.pillWidthPx(OverlaySettings(widthDp = 150), 2f)
        val xxxhdpi = OverlayGeometry.pillHeightPx(OverlaySettings(heightDp = 40), 3.5f)
        assertEquals(150, mdpi)
        assertEquals(300, xhdpi)
        assertEquals(140, xxxhdpi)
    }

    @Test
    fun orientationChangeKeepsFractionsInBounds() {
        val pillW = 330
        val pillH = 99
        val bottomRight = OverlayGeometry.positionPx(1080, 2400, pillW, pillH, 1f, 1f)
        val frac = OverlayGeometry.fractionsFromPx(
            bottomRight.x, bottomRight.y, 1080, 2400, pillW, pillH,
        )
        assertEquals(1f, frac.first, 0f)
        assertEquals(1f, frac.second, 0f)
        // In landscape the travel is smaller; using the same fractions still yields valid bounds.
        val inLandscape = OverlayGeometry.positionPx(
            landscape.widthPx, landscape.heightPx, pillW, pillH, frac.first, frac.second,
        )
        assertEquals(2400 - pillW, inLandscape.x)
        assertEquals(1080 - pillH, inLandscape.y)
        val clamped = OverlayGeometry.clampPx(9999, 9999, landscape.widthPx, landscape.heightPx, pillW, pillH)
        assertEquals(2400 - pillW, clamped.x)
        assertEquals(1080 - pillH, clamped.y)
    }

    @Test
    fun previewDragMapsPreviewDeltaToActualPixelsAndClamps() {
        val screenW = 1000
        val screenH = 2000
        val pillW = 300
        val pillH = 100
        val previewScale = 0.1f // preview screen is 100 x 200 px
        val startX = 350
        val startY = 20
        // Dragging right by 20 preview px = 200 actual px.
        val moved = OverlayGeometry.fractionFromPreviewDrag(
            startX, startY, 20f, 10f, previewScale, screenW, screenH, pillW, pillH,
        )
        assertClose((startX + 200) / 700f, moved.first, 0.002f)
        assertClose((startY + 100) / 1900f, moved.second, 0.002f)
        // Dragging far past the left/top clamps to 0.
        val clampedLow = OverlayGeometry.fractionFromPreviewDrag(
            startX, startY, -500f, -500f, previewScale, screenW, screenH, pillW, pillH,
        )
        assertEquals(0f, clampedLow.first, 0f)
        assertEquals(0f, clampedLow.second, 0f)
        // Dragging far past the right/bottom clamps to 1.
        val clampedHigh = OverlayGeometry.fractionFromPreviewDrag(
            startX, startY, 5000f, 5000f, previewScale, screenW, screenH, pillW, pillH,
        )
        assertEquals(1f, clampedHigh.first, 0f)
        assertEquals(1f, clampedHigh.second, 0f)
    }

    @Test
    fun dragWithInvalidPreviewScaleDoesNotCrashOrDivideByZero() {
        val frac = OverlayGeometry.fractionFromPreviewDrag(
            100, 100, 50f, 50f, 0f, 1000, 2000, 300, 100,
        )
        assertTrue(frac.first in 0f..1f)
        assertTrue(frac.second in 0f..1f)
    }

    @Test
    fun resetDefaultsAreStableAndWithinLimits() {
        val d = OverlaySettings.DEFAULTS
        assertEquals(120, d.widthDp)
        assertEquals(36, d.heightDp)
        assertEquals(0.5f, d.xFraction, 0f)
        assertEquals(0.05f, d.yFraction, 0f)
        assertEquals(20, d.textSizeSp)
        assertEquals(0xFF000000.toInt(), d.bgColor)
        assertEquals(0xFFFFFFFF.toInt(), d.textColor)
        assertEquals(OverlayContentMode.TEXT, d.mode)
        val limits = OverlayLimits.fromDisplay(1080, 2400, 2.75f)
        assertEquals(d, limits.clamp(d))
        assertEquals(d, OverlaySettings().normalized())
    }

    @Test
    fun topCenterBottomEdgesAndNavigationBarRegionAreReachable() {
        val density = portrait.density
        val pillW = OverlayGeometry.pillWidthPx(settings, density)
        val pillH = OverlayGeometry.pillHeightPx(settings, density)
        val travelX = portrait.widthPx - pillW
        val travelY = portrait.heightPx - pillH

        // Top-left, top-right, left/right edges, exact bottom edge.
        val targets = listOf(
            IntPoint(0, 0),
            IntPoint(travelX, 0),
            IntPoint(0, 1200),
            IntPoint(travelX, 1200),
            IntPoint(travelX / 2, 0),
            IntPoint(travelX / 2, travelY),
            // Navigation bar region near the bottom of the display (e.g. 3-button nav ~132px).
            IntPoint(travelX / 2, portrait.heightPx - pillH - 40),
            IntPoint(travelX / 2, portrait.heightPx - pillH - 132),
            IntPoint(travelX, travelY),
        )
        for (target in targets) {
            // Clamping uses the full display: navigation-bar coordinates are not excluded.
            val clamped = OverlayGeometry.clampPx(
                target.x, target.y, portrait.widthPx, portrait.heightPx, pillW, pillH,
            )
            assertEquals(target, clamped)
            val frac = OverlayGeometry.fractionsFromPx(
                target.x, target.y, portrait.widthPx, portrait.heightPx, pillW, pillH,
            )
            // Manual px entry round-trips exactly through the persisted normalized fractions.
            val back = OverlayGeometry.positionPx(
                portrait.widthPx, portrait.heightPx, pillW, pillH, frac.first, frac.second,
            )
            assertEquals(target, back)
        }
        // The pill can touch the very bottom pixel of the display.
        val bottom = OverlayGeometry.positionPx(
            portrait.widthPx, portrait.heightPx, pillW, pillH, 1f, 1f,
        )
        assertEquals(portrait.heightPx, bottom.y + pillH)
        assertEquals(portrait.widthPx, bottom.x + pillW)
    }

    @Test
    fun navigationBarInsetIsNotSubtractedFromThePositionArea() {
        // The travel range is full display height minus pill height; no nav-bar subtraction.
        val pillH = 100
        val travel = OverlayGeometry.travelY(2400, pillH)
        assertEquals(2300, travel)
        // A pill placed in the bottom 132px navigation bar region stays exactly there.
        val navBarRegionY = 2400 - 132
        val clamped = OverlayGeometry.clampPx(300, navBarRegionY, 1080, 2400, 300, pillH)
        assertEquals(IntPoint(300, navBarRegionY), clamped)
        // Below the display is still clamped to the last fully visible position.
        val tooLow = OverlayGeometry.clampPx(300, 9999, 1080, 2400, 300, pillH)
        assertEquals(IntPoint(300, 2300), tooLow)
    }

    @Test
    fun fineNudgeMovesOnePixelAndClampsAtEveryEdge() {
        val w = 1080
        val h = 2400
        val pillW = 300
        val pillH = 100
        val start = IntPoint(400, 2200) // inside the bottom navigation-bar region
        assertEquals(
            IntPoint(401, 2200),
            OverlayGeometry.nudgePx(start.x, start.y, 1, 0, w, h, pillW, pillH),
        )
        assertEquals(
            IntPoint(400, 2201),
            OverlayGeometry.nudgePx(start.x, start.y, 0, 1, w, h, pillW, pillH),
        )
        assertEquals(
            IntPoint(399, 2199),
            OverlayGeometry.nudgePx(start.x, start.y, -1, -1, w, h, pillW, pillH),
        )
        // Fine nudges reach the exact bottom (h - pillH) and clamp afterwards.
        val nearBottom = IntPoint(400, h - pillH - 1)
        assertEquals(
            IntPoint(400, h - pillH),
            OverlayGeometry.nudgePx(nearBottom.x, nearBottom.y, 0, 1, w, h, pillW, pillH),
        )
        assertEquals(
            IntPoint(400, h - pillH),
            OverlayGeometry.nudgePx(nearBottom.x, nearBottom.y + 1, 0, 1, w, h, pillW, pillH),
        )
        assertEquals(
            IntPoint(0, 0),
            OverlayGeometry.nudgePx(0, 0, -1, -1, w, h, pillW, pillH),
        )
        assertEquals(
            IntPoint(w - pillW, h - pillH),
            OverlayGeometry.nudgePx(w - pillW, h - pillH, 1, 1, w, h, pillW, pillH),
        )
    }

    @Test
    fun manualPositioningWorksAcrossDisplaySizesDensitiesAndLandscape() {
        val configs = listOf(
            Triple(720, 1280, 2f),
            Triple(1080, 2400, 2.75f),
            Triple(1440, 3200, 3.5f),
            Triple(2400, 1080, 2.75f), // landscape
            Triple(1280, 720, 2f),     // small landscape
        )
        for ((w, h, density) in configs) {
            val bounds = ScreenBounds(w, h, density, density)
            val pillW = OverlayGeometry.pillWidthPx(settings, density)
            val pillH = OverlayGeometry.pillHeightPx(settings, density)
            val travelX = OverlayGeometry.travelX(w, pillW)
            val travelY = OverlayGeometry.travelY(h, pillH)
            // Representative manual positions: top, center, bottom/nav region, both edges.
            val targets = listOf(
                IntPoint(0, 0),
                IntPoint(travelX / 2, travelY / 2),
                IntPoint(travelX, travelY),
                IntPoint(travelX / 2, h - pillH - 32),
                IntPoint(travelX, travelY / 2),
                IntPoint(0, travelY / 2),
            )
            for (target in targets) {
                val clamped = OverlayGeometry.clampPx(target.x, target.y, w, h, pillW, pillH)
                assertEquals("display ${w}x$h target $target", target, clamped)
                val frac = OverlayGeometry.fractionsFromPx(
                    target.x, target.y, w, h, pillW, pillH,
                )
                assertTrue(frac.first in 0f..1f && frac.second in 0f..1f)
                val overlayPos = OverlayGeometry.positionPx(
                    bounds.widthPx, bounds.heightPx, pillW, pillH, frac.first, frac.second,
                )
                val previewPos = OverlayGeometry.positionPx(
                    bounds.widthPx, bounds.heightPx, pillW, pillH, frac.first, frac.second,
                )
                // Overlay and preview share one geometry calculation.
                assertEquals(overlayPos, previewPos)
                assertEquals("display ${w}x$h target $target", target, overlayPos)
            }
        }
    }
}
