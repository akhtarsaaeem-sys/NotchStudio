package com.example.customnotchdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class InMemoryStore(initial: Map<String, Any> = emptyMap()) : KeyValueStore {
    val data: MutableMap<String, Any> = initial.toMutableMap()
    var writes: Int = 0
        private set
    var lastWrittenKeys: Set<String> = emptySet()
        private set

    override fun contains(key: String): Boolean = data.containsKey(key)

    override fun getInt(key: String, defaultValue: Int): Int = data[key] as? Int ?: defaultValue

    override fun getLong(key: String, defaultValue: Long): Long = data[key] as? Long ?: defaultValue

    override fun getFloat(key: String, defaultValue: Float): Float =
        data[key] as? Float ?: defaultValue

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        data[key] as? Boolean ?: defaultValue

    override fun getString(key: String, defaultValue: String?): String? =
        data[key] as? String ?: defaultValue

    override fun write(values: Map<String, Any>) {
        writes++
        lastWrittenKeys = values.keys
        data.putAll(values)
    }
}

class OverlaySettingsStoreTest {

    private val info = MigrationInfo(1080, 2400, 2f)

    private fun assertClose(expected: Float, actual: Float, delta: Float = 0.002f) {
        assertTrue("expected $expected but was $actual", abs(expected - actual) <= delta)
    }

    @Test
    fun freshStoreLoadsDefaultsAndWritesSchemaOnce() {
        val backend = InMemoryStore()
        val store = OverlaySettingsStore(backend, info)
        val loaded = store.load()
        assertEquals(OverlaySettings.DEFAULTS, loaded)
        assertEquals(OverlaySettings.DEFAULTS.widthDp, loaded.widthDp)
        assertEquals(OverlaySettings.DEFAULTS.heightDp, loaded.heightDp)
        assertEquals(OverlaySettings.DEFAULTS.xFraction, loaded.xFraction, 0f)
        assertEquals(OverlaySettings.DEFAULTS.yFraction, loaded.yFraction, 0f)
        assertEquals(OverlaySettings.DEFAULTS.bgColor, loaded.bgColor)
        assertEquals(OverlaySettings.DEFAULTS.textColor, loaded.textColor)
        assertEquals(OverlaySettings.DEFAULTS.textSizeSp, loaded.textSizeSp)
        assertEquals("", loaded.text)
        assertEquals(OverlayContentMode.TEXT, loaded.mode)
        assertFalse(loaded.hasImage)
        assertEquals(NormalizedCropRect.FULL, loaded.crop)
        assertEquals(1, backend.writes)
        assertEquals(SettingsKeys.SCHEMA_VERSION, backend.data[SettingsKeys.SCHEMA])

        store.load()
        store.load()
        assertEquals("subsequent loads must not rewrite migrated defaults", 1, backend.writes)
    }

    @Test
    fun everySettingRoundTripsThroughPersistence() {
        val backend = InMemoryStore()
        val store = OverlaySettingsStore(backend, info)
        store.load()
        val writesBefore = backend.writes

        val custom = OverlaySettings(
            widthDp = 180,
            heightDp = 64,
            xFraction = 0.33f,
            yFraction = 0.77f,
            bgColor = 0xFF6200EA.toInt(),
            textColor = 0xFFFFEA00.toInt(),
            textSizeSp = 28,
            text = "Hi 🚀 notch",
            mode = OverlayContentMode.IMAGE,
            hasImage = true,
            crop = NormalizedCropRect(0.1f, 0.2f, 0.9f, 0.8f),
            imageVersion = 7L,
        )
        val saved = store.save(custom)
        assertEquals(custom, saved)
        assertEquals(writesBefore + 1, backend.writes)
        assertTrue(backend.lastWrittenKeys.containsAll(setOf(SettingsKeys.TEXT, SettingsKeys.CROP_LEFT)))

        val reloaded = OverlaySettingsStore(backend, info)
        assertEquals(custom, reloaded.load())
        assertEquals(writesBefore + 1, backend.writes)
    }

    @Test
    fun savingIdenticalSettingsSkipsTheWrite() {
        val backend = InMemoryStore()
        val store = OverlaySettingsStore(backend, info)
        val loaded = store.load()
        assertEquals(1, backend.writes)

        store.save(loaded)
        store.save(loaded)
        assertEquals(1, backend.writes)

        val changed = store.save(loaded.copy(widthDp = 150))
        assertEquals(2, backend.writes)
        assertEquals(150, changed.widthDp)
        store.save(changed)
        assertEquals(2, backend.writes)
    }

    @Test
    fun updateReadsAndWritesThroughTheStore() {
        val backend = InMemoryStore()
        val store = OverlaySettingsStore(backend, info)
        store.load()
        val updated = store.update { it.copy(text = "Hello", mode = OverlayContentMode.TEXT) }
        assertEquals("Hello", updated.text)
        assertEquals("Hello", store.load().text)
        // No-op update does not write.
        val writes = backend.writes
        store.update { it }
        assertEquals(writes, backend.writes)
    }

    @Test
    fun savedValuesAreNotOverwrittenByDefaultsOnLaterLoad() {
        val backend = InMemoryStore()
        val store = OverlaySettingsStore(backend, info)
        val custom = OverlaySettings(
            widthDp = 200,
            heightDp = 80,
            xFraction = 0.2f,
            yFraction = 0.6f,
            bgColor = 0xFF0D47A1.toInt(),
            textColor = 0xFF00E5FF.toInt(),
            textSizeSp = 32,
            text = "Saved",
            mode = OverlayContentMode.TEXT,
        )
        store.save(custom)
        // Simulate stale legacy keys changing after migration; v2 values must win.
        backend.data[SettingsKeys.LEGACY_WIDTH] = 50
        backend.data[SettingsKeys.LEGACY_HEIGHT] = 20
        backend.data[SettingsKeys.LEGACY_BG_COLOR] = 0xFFFF0000.toInt()
        val writes = backend.writes
        val restarted = OverlaySettingsStore(backend, info)
        assertEquals(custom, restarted.load())
        assertEquals(writes, backend.writes)
        assertNotEquals(OverlaySettings.DEFAULTS, restarted.load())
    }

    @Test
    fun legacyPixelPreferencesAreMigratedToDpAndNormalizedFractions() {
        val backend = InMemoryStore(
            mapOf(
                SettingsKeys.LEGACY_WIDTH to 300,   // 150dp at density 2
                SettingsKeys.LEGACY_HEIGHT to 90,   // 45dp
                SettingsKeys.LEGACY_POS_X to 150,   // of travel 1080 - 300 = 780
                SettingsKeys.LEGACY_POS_Y to 300,   // of travel 2400 - 90 = 2310
                SettingsKeys.LEGACY_BG_COLOR to 0xFFB71C1C.toInt(),
                SettingsKeys.LEGACY_TEXT_COLOR to 0xFFFFEA00.toInt(),
            ),
        )
        val store = OverlaySettingsStore(backend, info)
        val migrated = store.load()
        assertEquals(150, migrated.widthDp)
        assertEquals(45, migrated.heightDp)
        assertClose(150f / 780f, migrated.xFraction)
        assertClose(300f / 2310f, migrated.yFraction)
        assertEquals(0xFFB71C1C.toInt(), migrated.bgColor)
        assertEquals(0xFFFFEA00.toInt(), migrated.textColor)
        assertEquals(OverlayContentMode.TEXT, migrated.mode)
        assertFalse(migrated.hasImage)
        assertEquals(1, backend.writes)
        assertEquals(SettingsKeys.SCHEMA_VERSION, backend.data[SettingsKeys.SCHEMA])

        // Migration runs once.
        store.load()
        assertEquals(1, backend.writes)
        assertEquals(migrated, OverlaySettingsStore(backend, info).load())
    }

    @Test
    fun legacyMigrationFallsBackToDefaultsForMissingKeys() {
        val backend = InMemoryStore(mapOf(SettingsKeys.LEGACY_WIDTH to 300))
        val loaded = OverlaySettingsStore(backend, info).load()
        assertEquals(150, loaded.widthDp)
        assertEquals(OverlaySettings.DEFAULT_HEIGHT_DP, loaded.heightDp)
        assertEquals(OverlaySettings.DEFAULT_X_FRACTION, loaded.xFraction, 0f)
        assertEquals(OverlaySettings.DEFAULT_Y_FRACTION, loaded.yFraction, 0f)
        assertEquals(OverlaySettings.DEFAULT_BG_COLOR, loaded.bgColor)
        assertEquals(OverlaySettings.DEFAULT_TEXT_COLOR, loaded.textColor)
    }

    @Test
    fun legacyMigrationClampsInvalidOrExtremePixelValues() {
        val backend = InMemoryStore(
            mapOf(
                SettingsKeys.LEGACY_WIDTH to 5000,
                SettingsKeys.LEGACY_HEIGHT to 5,
                SettingsKeys.LEGACY_POS_X to -400,
                SettingsKeys.LEGACY_POS_Y to 99999,
            ),
        )
        val infoDensity1 = MigrationInfo(1080, 2400, 1f)
        val migrated = OverlaySettingsStore(backend, infoDensity1).load()
        assertEquals(OverlaySettings.WIDTH_MAX_DP, migrated.widthDp)
        assertEquals(OverlaySettings.HEIGHT_MIN_DP, migrated.heightDp)
        assertEquals(0f, migrated.xFraction, 0f)
        assertEquals(1f, migrated.yFraction, 0f)
    }

    @Test
    fun loadAndSaveClampOutOfRangeValues() {
        val backend = InMemoryStore()
        val store = OverlaySettingsStore(backend, info)
        val crazy = OverlaySettings(
            widthDp = 9999,
            heightDp = -5,
            xFraction = 2f,
            yFraction = -1f,
            textSizeSp = 200,
            crop = NormalizedCropRect(0.9f, 0.8f, 0.1f, 0.2f),
        )
        val saved = store.save(crazy)
        assertEquals(OverlaySettings.WIDTH_MAX_DP, saved.widthDp)
        assertEquals(OverlaySettings.HEIGHT_MIN_DP, saved.heightDp)
        assertEquals(1f, saved.xFraction, 0f)
        assertEquals(0f, saved.yFraction, 0f)
        assertEquals(OverlaySettings.TEXT_SIZE_MAX_SP, saved.textSizeSp)
        assertEquals(NormalizedCropRect.FULL, saved.crop)
        assertEquals(saved, store.load())

        // Corrupt raw values in storage are sanitized on read without crashing.
        backend.data[SettingsKeys.CROP_LEFT] = 0.7f
        backend.data[SettingsKeys.CROP_RIGHT] = 0.2f
        backend.data[SettingsKeys.TEXT_SIZE_SP] = -10
        backend.data[SettingsKeys.MODE] = "bogus"
        val sanitized = store.load()
        assertEquals(NormalizedCropRect.FULL, sanitized.crop)
        assertEquals(OverlaySettings.TEXT_SIZE_MIN_SP, sanitized.textSizeSp)
        assertEquals(OverlayContentMode.TEXT, sanitized.mode)
    }

    @Test
    fun imageCropAndModeArePersistedIndependentlyOfText() {
        val backend = InMemoryStore()
        val store = OverlaySettingsStore(backend, info)
        val withImage = store.update {
            it.copy(
                text = "kept text",
                mode = OverlayContentMode.IMAGE,
                hasImage = true,
                crop = NormalizedCropRect(0.2f, 0.3f, 0.6f, 0.7f),
                imageVersion = 3L,
            )
        }
        // Dimensions and position can change later without resetting crop.
        store.update { it.copy(widthDp = 220, heightDp = 90, xFraction = 0.1f, yFraction = 0.9f) }
        val final = store.load()
        assertEquals(withImage.crop, final.crop)
        assertEquals(OverlayContentMode.IMAGE, final.mode)
        assertTrue(final.hasImage)
        assertEquals(3L, final.imageVersion)
        assertEquals("kept text", final.text)
        assertEquals(220, final.widthDp)
        assertEquals(90, final.heightDp)

        // Replacing the image bumps version and crop, leaving other settings intact.
        val replaced = store.update {
            it.copy(crop = NormalizedCropRect(0.05f, 0.1f, 0.95f, 0.6f), imageVersion = it.imageVersion + 1)
        }
        assertEquals(4L, replaced.imageVersion)
        assertEquals(220, replaced.widthDp)
        assertEquals(NormalizedCropRect(0.05f, 0.1f, 0.95f, 0.6f), store.load().crop)
    }
}
