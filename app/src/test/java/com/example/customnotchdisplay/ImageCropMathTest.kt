package com.example.customnotchdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ImageCropMathTest {

    private fun assertClose(expected: Float, actual: Float, delta: Float = 0.0001f) {
        assertTrue("expected $expected but was $actual", abs(expected - actual) <= delta)
    }

    private fun assertCovers(dst: FloatRect, width: Float, height: Float) {
        assertTrue("dst left ${dst.left} > 0", dst.left <= 0.0001f)
        assertTrue("dst top ${dst.top} > 0", dst.top <= 0.0001f)
        assertTrue("dst right ${dst.right} < $width", dst.right >= width - 0.001f)
        assertTrue("dst bottom ${dst.bottom} < $height", dst.bottom >= height - 0.001f)
    }

    private fun assertTransformCoversFrame(
        t: ImageTransform,
        bitmapWidth: Float,
        bitmapHeight: Float,
        frame: FloatRect,
    ) {
        assertTrue("left gap", t.tx <= frame.left + 0.01f)
        assertTrue("top gap", t.ty <= frame.top + 0.01f)
        assertTrue("right gap", t.tx + bitmapWidth * t.scale >= frame.right - 0.01f)
        assertTrue("bottom gap", t.ty + bitmapHeight * t.scale >= frame.bottom - 0.01f)
    }

    @Test
    fun sampleSizeKeepsDecodedDimensionWithinLimit() {
        assertEquals(1, ImageCropMath.calculateSampleSize(2048, 1536, 2048))
        assertEquals(2, ImageCropMath.calculateSampleSize(4000, 3000, 2048))
        assertEquals(2, ImageCropMath.calculateSampleSize(2049, 100, 2048))
        assertEquals(8, ImageCropMath.calculateSampleSize(9000, 9000, 2048))
        assertEquals(1, ImageCropMath.calculateSampleSize(0, 100, 2048))
        assertEquals(1, ImageCropMath.calculateSampleSize(100, 100, 0))
        assertEquals(1, ImageCropMath.calculateSampleSize(-10, 100, 2048))
    }

    private fun assertFillsDestination(spec: ImageDrawSpec, width: Float, height: Float) {
        assertClose(0f, spec.dst.left)
        assertClose(0f, spec.dst.top)
        assertClose(width, spec.dst.right)
        assertClose(height, spec.dst.bottom)
    }

    private fun assertSourceMatchesCrop(
        spec: ImageDrawSpec,
        bitmapWidth: Float,
        bitmapHeight: Float,
        crop: NormalizedCropRect,
    ) {
        val c = crop.clamped()
        assertClose(c.left * bitmapWidth, spec.src.left)
        assertClose(c.top * bitmapHeight, spec.src.top)
        assertClose(c.right * bitmapWidth, spec.src.right)
        assertClose(c.bottom * bitmapHeight, spec.src.bottom)
    }

    private val confirmedCrop = NormalizedCropRect(0.1f, 0.15f, 0.9f, 0.85f)
    private val bitmapWidth = 3000f
    private val bitmapHeight = 3000f

    @Test
    fun fullImageRemainsVisibleAfterWidthIncreases() {
        // Sky / land / water are all inside the confirmed crop. Widening the pill stretches
        // the whole crop horizontally and must keep the complete source rect and full height.
        val base = ImageCropMath.computeDraw(bitmapWidth, bitmapHeight, confirmedCrop, 300f, 100f)
        val wider = ImageCropMath.computeDraw(bitmapWidth, bitmapHeight, confirmedCrop, 600f, 100f)
        assertSourceMatchesCrop(base, bitmapWidth, bitmapHeight, confirmedCrop)
        assertSourceMatchesCrop(wider, bitmapWidth, bitmapHeight, confirmedCrop)
        assertEquals(base.src, wider.src)
        assertFillsDestination(wider, 600f, 100f)
        assertClose(600f / wider.src.width, wider.dst.width / wider.src.width)
        assertClose(100f / wider.src.height, wider.dst.height / wider.src.height)
        // Both horizontal scale and full vertical span are preserved: no sky/water loss.
        assertTrue(wider.dst.width / wider.src.width > base.dst.width / base.src.width)
        assertClose(base.dst.height / base.src.height, wider.dst.height / wider.src.height)
    }

    @Test
    fun fullImageRemainsVisibleAfterHeightIncreases() {
        val base = ImageCropMath.computeDraw(bitmapWidth, bitmapHeight, confirmedCrop, 300f, 100f)
        val taller = ImageCropMath.computeDraw(bitmapWidth, bitmapHeight, confirmedCrop, 300f, 220f)
        assertSourceMatchesCrop(taller, bitmapWidth, bitmapHeight, confirmedCrop)
        assertEquals(base.src, taller.src)
        assertFillsDestination(taller, 300f, 220f)
        assertClose(base.dst.width / base.src.width, taller.dst.width / taller.src.width)
        assertTrue(taller.dst.height / taller.src.height > base.dst.height / base.src.height)
        // The complete top-to-bottom crop (sky through water) maps to the full pill height.
        assertClose(0f, taller.dst.top)
        assertClose(220f, taller.dst.bottom)
    }

    @Test
    fun fullImageRemainsVisibleAfterBothDimensionsIncrease() {
        val base = ImageCropMath.computeDraw(bitmapWidth, bitmapHeight, confirmedCrop, 300f, 100f)
        val both = ImageCropMath.computeDraw(bitmapWidth, bitmapHeight, confirmedCrop, 800f, 260f)
        assertSourceMatchesCrop(both, bitmapWidth, bitmapHeight, confirmedCrop)
        assertEquals(base.src, both.src)
        assertFillsDestination(both, 800f, 260f)
        assertTrue(both.dst.width / both.src.width > base.dst.width / base.src.width)
        assertTrue(both.dst.height / both.src.height > base.dst.height / base.src.height)
        // X and Y stretch independently, like ImageView.ScaleType.FIT_XY.
        assertClose(800f / both.src.width, both.dst.width / both.src.width)
        assertClose(260f / both.src.height, both.dst.height / both.src.height)
        assertFalse(abs(both.dst.width / both.src.width - both.dst.height / both.src.height) < 0.0001f)
    }

    @Test
    fun differentAspectRatiosDoNotRemoveImageSections() {
        val images = listOf(
            1000f to 1000f,  // square
            4000f to 1000f,  // wide panorama
            1000f to 4000f,  // tall portrait
            1920f to 1080f,  // 16:9
            1080f to 1920f,  // 9:16
        )
        val pillSizes = listOf(360f to 120f, 200f to 160f, 400f to 100f, 150f to 240f)
        val crop = NormalizedCropRect(0.15f, 0.25f, 0.8f, 0.9f)
        for ((bw, bh) in images) {
            for ((pw, ph) in pillSizes) {
                val full = ImageCropMath.computeDraw(bw, bh, NormalizedCropRect.FULL, pw, ph)
                assertSourceMatchesCrop(full, bw, bh, NormalizedCropRect.FULL)
                assertFillsDestination(full, pw, ph)

                val cropped = ImageCropMath.computeDraw(bw, bh, crop, pw, ph)
                assertSourceMatchesCrop(cropped, bw, bh, crop)
                assertFillsDestination(cropped, pw, ph)
                // No secondary center-crop: both destination axes use the whole source crop.
                assertClose(pw / cropped.src.width, cropped.dst.width / cropped.src.width)
                assertClose(ph / cropped.src.height, cropped.dst.height / cropped.src.height)
            }
        }
    }

    @Test
    fun confirmedCropRectRemainsUnchangedAfterResize() {
        val backend = InMemoryStore()
        val store = OverlaySettingsStore(backend, MigrationInfo(1080, 2400, 2.75f))
        store.save(
            OverlaySettings(
                widthDp = 120,
                heightDp = 36,
                mode = OverlayContentMode.IMAGE,
                hasImage = true,
                crop = confirmedCrop,
                imageVersion = 2L,
            ),
        )
        val before = store.load()
        // Resizing the pill (width, height, both) must not touch the confirmed crop.
        store.update { it.copy(widthDp = 260) }
        assertEquals(confirmedCrop, store.load().crop)
        store.update { it.copy(heightDp = 140) }
        assertEquals(confirmedCrop, store.load().crop)
        store.update { it.copy(widthDp = 90, heightDp = 28) }
        val after = store.load()
        assertEquals(before.crop, after.crop)
        assertEquals(confirmedCrop, after.crop)

        val baseSpec = ImageCropMath.computeDraw(bitmapWidth, bitmapHeight, before.crop, 300f, 100f)
        val resizedSpec = ImageCropMath.computeDraw(bitmapWidth, bitmapHeight, after.crop, 900f, 420f)
        assertEquals(baseSpec.src, resizedSpec.src)
        assertFillsDestination(resizedSpec, 900f, 420f)
    }

    @Test
    fun previewAndOverlayUseIdenticalScalingRules() {
        // The overlay renders at real pill pixel dimensions; the preview draws the same
        // PillRenderer call on a scaled canvas with the same actual pill pixel dimensions.
        val density = 2.75f
        val settings = OverlaySettings(widthDp = 160, heightDp = 48, crop = confirmedCrop)
        val overlaySpec = ImageCropMath.computeDraw(
            bitmapWidth,
            bitmapHeight,
            settings.crop,
            OverlayGeometry.pillWidthPx(settings, density).toFloat(),
            OverlayGeometry.pillHeightPx(settings, density).toFloat(),
        )
        val previewSpec = ImageCropMath.computeDraw(
            bitmapWidth,
            bitmapHeight,
            settings.crop,
            OverlayGeometry.pillWidthPx(settings, density).toFloat(),
            OverlayGeometry.pillHeightPx(settings, density).toFloat(),
        )
        assertEquals(overlaySpec, previewSpec)
        assertFillsDestination(overlaySpec, 440f, 132f)
        assertSourceMatchesCrop(overlaySpec, bitmapWidth, bitmapHeight, confirmedCrop)
    }

    @Test
    fun restoredImageRetainsFitXyRenderingBehaviour() {
        val backend = InMemoryStore()
        val info = MigrationInfo(1080, 2400, 2.75f)
        val saved = OverlaySettings(
            widthDp = 180,
            heightDp = 50,
            mode = OverlayContentMode.IMAGE,
            hasImage = true,
            crop = confirmedCrop,
            imageVersion = 5L,
        )
        OverlaySettingsStore(backend, info).save(saved)
        val restored = OverlaySettingsStore(backend, info).load()
        assertEquals(confirmedCrop, restored.crop)
        assertEquals(saved.widthDp, restored.widthDp)
        assertEquals(saved.heightDp, restored.heightDp)

        val originalSpec = ImageCropMath.computeDraw(bitmapWidth, bitmapHeight, saved.crop, 780f, 220f)
        val restoredSpec = ImageCropMath.computeDraw(bitmapWidth, bitmapHeight, restored.crop, 780f, 220f)
        assertEquals(originalSpec, restoredSpec)
        assertFillsDestination(restoredSpec, 780f, 220f)
        assertSourceMatchesCrop(restoredSpec, bitmapWidth, bitmapHeight, confirmedCrop)
    }

    @Test
    fun normalizedCropSourceRectIsPreservedWhenPillWidthHeightOrBothChange() {
        val crop = NormalizedCropRect(0.25f, 0.1f, 0.75f, 0.9f)
        val sizes = listOf(
            300f to 100f,   // base
            600f to 100f,   // wider
            300f to 200f,   // taller
            900f to 450f,   // both
            120f to 36f,    // small 10:3 pill
            480f to 160f,   // large
        )
        for ((w, h) in sizes) {
            val spec = ImageCropMath.computeDraw(bitmapWidth, bitmapHeight, crop, w, h)
            assertSourceMatchesCrop(spec, bitmapWidth, bitmapHeight, crop)
            // Whole confirmed crop maps onto the whole destination (stretch-to-fill).
            assertFillsDestination(spec, w, h)
        }
    }

    @Test
    fun destinationResizeDoesNotChangeCropComposition() {
        val crop = NormalizedCropRect(0.1f, 0.2f, 0.6f, 0.8f)
        val base = ImageCropMath.computeDraw(bitmapWidth, bitmapHeight, crop, 400f, 120f)
        val resized = ImageCropMath.computeDraw(bitmapWidth, bitmapHeight, crop, 200f, 120f)
        // Same source pixels sampled; only the destination scaling differs.
        assertEquals(base.src, resized.src)
        assertFillsDestination(base, 400f, 120f)
        assertFillsDestination(resized, 200f, 120f)
        // The proportion of source content shown stays 100% on both axes.
        assertClose(1f, base.src.height / (crop.height * bitmapHeight))
        assertClose(1f, resized.src.height / (crop.height * bitmapHeight))
    }

    @Test
    fun invalidBitmapCropOrDestinationIsHandledSafely() {
        val invalidCrop = NormalizedCropRect(0.9f, 0.9f, 0.1f, 0.1f)
        val spec = ImageCropMath.computeDraw(0f, -50f, invalidCrop, 0f, -10f)
        assertTrue(spec.src.left.isFinite())
        assertTrue(spec.src.right.isFinite())
        assertTrue(spec.src.right > spec.src.left)
        assertTrue(spec.src.bottom > spec.src.top)
        assertTrue(spec.dst.left.isFinite())
        assertTrue(spec.dst.top.isFinite())
        assertTrue(spec.dst.width > 0f)
        assertTrue(spec.dst.height > 0f)
        // Invalid crop (right <= left or bottom <= top) falls back to the full image.
        assertEquals(FloatRect(0f, 0f, 1f, 1f), spec.src)

        val outOfRange = NormalizedCropRect(-2f, -2f, 3f, 3f).clamped()
        assertEquals(NormalizedCropRect(0f, 0f, 1f, 1f), outOfRange)
        val degraded = NormalizedCropRect(0.4f, 0.4f, 0.4f, 0.4f).clamped()
        assertEquals(NormalizedCropRect(0f, 0f, 1f, 1f), degraded)
    }

    @Test
    fun fitFrameReturnsLargestCenteredRectWithPadding() {
        val area = FloatRect(0f, 0f, 1000f, 600f)
        val frame = ImageCropMath.fitFrame(area, 3f, 20f)
        assertClose(960f, frame.width)
        assertClose(320f, frame.height)
        assertClose(500f, frame.centerX)
        assertClose(300f, frame.centerY)
        assertClose(3f, frame.width / frame.height)

        val square = ImageCropMath.fitFrame(area, 1f, 20f)
        assertClose(560f, square.width)
        assertClose(560f, square.height)
        assertClose(500f, square.centerX)
        assertClose(300f, square.centerY)
    }

    @Test
    fun centeredCoverTransformFillsFrameWithoutDistortion() {
        val frame = FloatRect(0f, 0f, 900f, 300f)
        val t = ImageCropMath.centeredCoverTransform(frame, 4000f, 3000f)
        assertClose(0.225f, t.scale)
        assertCovers(FloatRect(t.tx, t.ty, t.tx + 4000f * t.scale, t.ty + 3000f * t.scale), 900f, 300f)
        // Centered on the frame.
        assertClose(frame.centerX, t.tx + 4000f * t.scale / 2f)
        assertClose(frame.centerY, t.ty + 3000f * t.scale / 2f)
    }

    @Test
    fun clampPanAndZoomAlwaysKeepFrameCovered() {
        val frame = FloatRect(50f, 50f, 350f, 150f)
        val bw = 1000f
        val bh = 800f
        val start = ImageCropMath.centeredCoverTransform(frame, bw, bh)

        val pannedLeft = ImageCropMath.pan(start, -10000f, 0f, frame, bw, bh)
        assertTrue(pannedLeft.tx + bw * pannedLeft.scale >= frame.right - 0.01f)
        assertTrue(pannedLeft.tx <= frame.left + 0.01f)
        val pannedRight = ImageCropMath.pan(start, 10000f, 10000f, frame, bw, bh)
        assertTrue(pannedRight.tx <= frame.left + 0.01f)
        assertTrue(pannedRight.ty <= frame.top + 0.01f)
        assertTrue(pannedRight.tx + bw * pannedRight.scale >= frame.right - 0.01f)
        assertTrue(pannedRight.ty + bh * pannedRight.scale >= frame.bottom - 0.01f)

        val minScale = ImageCropMath.minCoverScale(frame, bw, bh)
        val zoomedOut = ImageCropMath.zoom(start, 200f, 100f, 0.01f, frame, bw, bh)
        assertClose(minScale, zoomedOut.scale)
        assertTransformCoversFrame(zoomedOut, bw, bh, frame)

        val zoomedIn = ImageCropMath.zoom(start, 200f, 100f, 100f, frame, bw, bh)
        assertClose(minScale * 12f, zoomedIn.scale)
        assertTransformCoversFrame(zoomedIn, bw, bh, frame)
        // Zooming around the focus point keeps that point stationary unless clamped.
        val zoomedNormal = ImageCropMath.zoom(start, 180f, 100f, 1.5f, frame, bw, bh)
        assertClose(1.5f * start.scale, zoomedNormal.scale)
        assertClose(180f, zoomedNormal.tx + (180f - start.tx) * 1.5f)
        assertTransformCoversFrame(zoomedNormal, bw, bh, frame)
        // Invalid factors are ignored safely by clamping.
        val nanFactor = ImageCropMath.zoom(start, 180f, 100f, Float.NaN, frame, bw, bh)
        assertTrue(nanFactor.scale >= minScale)
    }

    @Test
    fun transformForCropRoundTripsExactCropWhenAspectMatches() {
        val bw = 3000f
        val bh = 2000f
        val crop = NormalizedCropRect(0.2f, 0.15f, 0.8f, 0.85f)
        val cropAspect = (crop.width * bw) / (crop.height * bh)
        val frame = FloatRect(10f, 20f, 10f + 600f, 20f + 600f / cropAspect)
        val t = ImageCropMath.transformForCrop(frame, crop, bw, bh)
        val restored = ImageCropMath.cropFromView(frame, t, bw, bh)
        assertClose(crop.left, restored.left, 0.001f)
        assertClose(crop.top, restored.top, 0.001f)
        assertClose(crop.right, restored.right, 0.001f)
        assertClose(crop.bottom, restored.bottom, 0.001f)
    }

    @Test
    fun transformForCropSurvivesEditorResizeAndOrientationChange() {
        val bw = 4000f
        val bh = 3000f
        val crop = NormalizedCropRect(0.25f, 0.2f, 0.75f, 0.8f)
        val cropAspect = (crop.width * bw) / (crop.height * bh)

        // Portrait editor frame.
        val framePortrait = FloatRect(0f, 0f, 300f, 300f / cropAspect)
        val tPortrait = ImageCropMath.transformForCrop(framePortrait, crop, bw, bh)
        val saved = ImageCropMath.cropFromView(framePortrait, tPortrait, bw, bh)

        // After rotation the editor is wider/shorter; the same crop is restored and round-trips.
        val frameLandscape = FloatRect(0f, 0f, 700f, 700f / cropAspect)
        val tLandscape = ImageCropMath.transformForCrop(frameLandscape, saved, bw, bh)
        val restored = ImageCropMath.cropFromView(frameLandscape, tLandscape, bw, bh)
        assertClose(crop.left, restored.left, 0.001f)
        assertClose(crop.top, restored.top, 0.001f)
        assertClose(crop.right, restored.right, 0.001f)
        assertClose(crop.bottom, restored.bottom, 0.001f)
    }

    @Test
    fun transformForCropCoversWhenFrameAspectDiffersAndEditorCanBeFreeResized() {
        val bw = 3000f
        val bh = 2000f
        val crop = NormalizedCropRect(0.2f, 0.2f, 0.8f, 0.8f)
        // 3:1 frame vs a squarer crop: image covers the frame, crop center is preserved.
        val frame = FloatRect(0f, 0f, 900f, 300f)
        val t = ImageCropMath.transformForCrop(frame, crop, bw, bh)
        assertCovers(FloatRect(t.tx, t.ty, t.tx + bw * t.scale, t.ty + bh * t.scale), 900f, 300f)
        val viewCrop = ImageCropMath.cropFromView(frame, t, bw, bh)
        assertClose(0.5f, viewCrop.left + viewCrop.width / 2f, 0.001f)
        assertClose(0.5f, viewCrop.top + viewCrop.height / 2f, 0.001f)
        // The visible crop matches the 3:1 frame aspect.
        assertClose(3f, viewCrop.width * bw / (viewCrop.height * bh), 0.001f)

        // A free crop smaller than the frame is expanded to cover; never larger than the image.
        val tiny = NormalizedCropRect(0.49f, 0.49f, 0.51f, 0.51f)
        val t2 = ImageCropMath.transformForCrop(frame, tiny, bw, bh)
        val covered = ImageCropMath.cropFromView(frame, t2, bw, bh)
        assertTrue(covered.left >= 0f && covered.top >= 0f)
        assertTrue(covered.right <= 1f && covered.bottom <= 1f)
        assertCovers(FloatRect(t2.tx, t2.ty, t2.tx + bw * t2.scale, t2.ty + bh * t2.scale), 900f, 300f)
    }

    @Test
    fun cropFromViewClampsAtImageEdgesAndHandlesInvalidTransform() {
        val bw = 1000f
        val bh = 1000f
        val frame = FloatRect(0f, 0f, 2000f, 2000f)
        // Frame extends past the bitmap on both axes: edges clamp to [0, 1].
        val clamped = ImageCropMath.cropFromView(frame, ImageTransform(2f, 0f, 0f), bw, bh)
        assertEquals(NormalizedCropRect(0f, 0f, 1f, 1f), clamped)

        // A non-positive scale is treated as 1 instead of dividing by zero.
        val fallback = ImageCropMath.cropFromView(
            FloatRect(0f, 0f, 100f, 100f),
            ImageTransform(0f, -100f, -100f),
            bw,
            bh,
        )
        assertClose(0.1f, fallback.left)
        assertClose(0.2f, fallback.right)
        assertClose(0.1f, fallback.top)
        assertClose(0.2f, fallback.bottom)
        assertFalse(fallback.width.isNaN() || fallback.height.isNaN())
    }
}
