package com.example.customnotchdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OverlayServicePolicyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val info = MigrationInfo(1080, 2400, 2.75f)

    @Test
    fun nullIntentFromSystemRestartRestoresPersistedSettings() {
        val backend = InMemoryStore()
        val store = OverlaySettingsStore(backend, info)
        val custom = store.update {
            it.copy(
                widthDp = 200,
                heightDp = 72,
                xFraction = 0.25f,
                yFraction = 0.6f,
                bgColor = 0xFF6200EA.toInt(),
                textColor = 0xFFFFEA00.toInt(),
                text = "Restored",
                mode = OverlayContentMode.TEXT,
            )
        }
        // System restarts a sticky service with a null intent.
        assertEquals(OverlayServiceCommand.SHOW, OverlayServicePolicy.commandFor(null, true))
        val restored = OverlaySettingsStore(backend, info).load()
        assertEquals(custom, restored)
        assertEquals("Restored", restored.text)
        assertEquals(0xFF6200EA.toInt(), restored.bgColor)
    }

    @Test
    fun explicitStartAndStopCommandsBehavePredictably() {
        assertEquals(
            OverlayServiceCommand.SHOW,
            OverlayServicePolicy.commandFor(OverlayActions.ACTION_START, true),
        )
        assertEquals(
            OverlayServiceCommand.STOP,
            OverlayServicePolicy.commandFor(OverlayActions.ACTION_STOP, true),
        )
        assertEquals(
            OverlayServiceCommand.STOP,
            OverlayServicePolicy.commandFor(OverlayActions.ACTION_STOP, false),
        )
    }

    @Test
    fun missingOverlayPermissionNeverShowsTheOverlay() {
        assertEquals(
            OverlayServiceCommand.DENIED,
            OverlayServicePolicy.commandFor(OverlayActions.ACTION_START, false),
        )
        assertEquals(
            OverlayServiceCommand.DENIED,
            OverlayServicePolicy.commandFor(null, false),
        )
        assertEquals(
            OverlayServiceCommand.DENIED,
            OverlayServicePolicy.commandFor("some.other.action", false),
        )
    }

    @Test
    fun overlayIsHiddenInLandscapeAndShownInPortrait() {
        assertTrue(OverlayServicePolicy.shouldShowInOrientation(isLandscape = false))
        assertFalse(OverlayServicePolicy.shouldShowInOrientation(isLandscape = true))
    }

    @Test
    fun imageIsDrawnOnlyWhenModeImageEnabledHasImageAndBitmapDecoded() {
        assertTrue(OverlayServicePolicy.shouldDrawImage(OverlayContentMode.IMAGE, true, true))
        assertFalse(OverlayServicePolicy.shouldDrawImage(OverlayContentMode.TEXT, true, true))
        assertFalse(OverlayServicePolicy.shouldDrawImage(OverlayContentMode.IMAGE, false, true))
        assertFalse(OverlayServicePolicy.shouldDrawImage(OverlayContentMode.IMAGE, true, false))
        assertFalse(OverlayServicePolicy.shouldDrawImage(OverlayContentMode.IMAGE, false, false))
    }

    @Test
    fun missingPersistedImageDoesNotOverwriteValidSettingsOrCrashRendering() {
        val backend = InMemoryStore()
        val store = OverlaySettingsStore(backend, info)
        val stored = store.update {
            it.copy(
                text = "Fallback text",
                mode = OverlayContentMode.IMAGE,
                hasImage = true,
                crop = NormalizedCropRect(0.1f, 0.1f, 0.9f, 0.8f),
                imageVersion = 5L,
            )
        }
        val missingFile = File(tempFolder.root, "does_not_exist")
        assertFalse(ImageFileProbe.isUsable(missingFile))
        // Renderer falls back (e.g. to text) when the bitmap is unavailable.
        assertFalse(OverlayServicePolicy.shouldDrawImage(stored.mode, stored.hasImage, false))
        // Persisted settings remain intact, including the crop and version.
        val reloaded = OverlaySettingsStore(backend, info).load()
        assertEquals(stored, reloaded)
        assertTrue(reloaded.hasImage)
        assertEquals("Fallback text", reloaded.text)
        assertEquals(5L, reloaded.imageVersion)
    }

    @Test
    fun imageFileProbeRejectsMissingEmptyAndDirectoryEntries() {
        val missing = File(tempFolder.root, "missing.png")
        assertFalse(ImageFileProbe.isUsable(missing))

        val empty = tempFolder.newFile("empty.png")
        assertFalse(ImageFileProbe.isUsable(empty))

        val directory = tempFolder.newFolder("dir.png")
        assertFalse(ImageFileProbe.isUsable(directory))

        val bytes = tempFolder.newFile("image.png")
        bytes.writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(ImageFileProbe.isUsable(bytes))
    }
}
