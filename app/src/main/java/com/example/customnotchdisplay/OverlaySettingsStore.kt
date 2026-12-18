package com.example.customnotchdisplay

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlin.math.roundToInt

/** Tiny key-value abstraction so settings persistence is unit-testable without Android. */
interface KeyValueStore {
    fun contains(key: String): Boolean
    fun getInt(key: String, defaultValue: Int): Int
    fun getLong(key: String, defaultValue: Long): Long
    fun getFloat(key: String, defaultValue: Float): Float
    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun getString(key: String, defaultValue: String?): String?
    fun write(values: Map<String, Any>)
}

/** SharedPreferences-backed store. All writes go through one editor/apply call. */
class SharedPrefsStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun contains(key: String): Boolean = prefs.contains(key)
    override fun getInt(key: String, defaultValue: Int): Int = prefs.getInt(key, defaultValue)
    override fun getLong(key: String, defaultValue: Long): Long = prefs.getLong(key, defaultValue)
    override fun getFloat(key: String, defaultValue: Float): Float = prefs.getFloat(key, defaultValue)
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = prefs.getBoolean(key, defaultValue)
    override fun getString(key: String, defaultValue: String?): String? = prefs.getString(key, defaultValue)

    override fun write(values: Map<String, Any>) {
        prefs.edit {
            for ((key, value) in values) {
                when (value) {
                    is Int -> putInt(key, value)
                    is Long -> putLong(key, value)
                    is Float -> putFloat(key, value)
                    is Boolean -> putBoolean(key, value)
                    is String -> putString(key, value)
                    else -> error("Unsupported preference type for $key: ${value::class.java}")
                }
            }
        }
    }
}

object SettingsKeys {
    const val FILE = "NotchPrefs"
    const val SCHEMA_VERSION = 2

    // New (v2) keys
    const val SCHEMA = "schema_version"
    const val WIDTH_DP = "v2_width_dp"
    const val HEIGHT_DP = "v2_height_dp"
    const val X_FRACTION = "v2_x_fraction"
    const val Y_FRACTION = "v2_y_fraction"
    const val BG_COLOR = "v2_bg_color"
    const val TEXT_COLOR = "v2_text_color"
    const val TEXT_SIZE_SP = "v2_text_size_sp"
    const val TEXT = "v2_text"
    const val MODE = "v2_mode"
    const val HAS_IMAGE = "v2_has_image"
    const val CROP_LEFT = "v2_crop_left"
    const val CROP_TOP = "v2_crop_top"
    const val CROP_RIGHT = "v2_crop_right"
    const val CROP_BOTTOM = "v2_crop_bottom"
    const val IMAGE_VERSION = "v2_image_version"

    // Legacy (v1) keys, migrated once
    const val LEGACY_WIDTH = "width"
    const val LEGACY_HEIGHT = "height"
    const val LEGACY_POS_X = "posX"
    const val LEGACY_POS_Y = "posY"
    const val LEGACY_BG_COLOR = "bgColor"
    const val LEGACY_TEXT_COLOR = "textColor"

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}

data class MigrationInfo(val screenWidthPx: Int, val screenHeightPx: Int, val density: Float)

/**
 * Persistent single source of truth. Activity and Service both read/write through this class.
 * Legacy v1 pixel-based settings are migrated once into dp + normalized fractions.
 */
class OverlaySettingsStore(
    private val backend: KeyValueStore,
    private val migrationInfo: MigrationInfo,
) {
    fun load(): OverlaySettings {
        migrateIfNeeded()
        val d = OverlaySettings.DEFAULTS
        val mode = when (backend.getString(SettingsKeys.MODE, OverlayContentMode.TEXT.name)) {
            OverlayContentMode.IMAGE.name -> OverlayContentMode.IMAGE
            else -> OverlayContentMode.TEXT
        }
        val crop = NormalizedCropRect(
            left = backend.getFloat(SettingsKeys.CROP_LEFT, 0f),
            top = backend.getFloat(SettingsKeys.CROP_TOP, 0f),
            right = backend.getFloat(SettingsKeys.CROP_RIGHT, 1f),
            bottom = backend.getFloat(SettingsKeys.CROP_BOTTOM, 1f),
        )
        return OverlaySettings(
            widthDp = backend.getInt(SettingsKeys.WIDTH_DP, d.widthDp),
            heightDp = backend.getInt(SettingsKeys.HEIGHT_DP, d.heightDp),
            xFraction = backend.getFloat(SettingsKeys.X_FRACTION, d.xFraction),
            yFraction = backend.getFloat(SettingsKeys.Y_FRACTION, d.yFraction),
            bgColor = backend.getInt(SettingsKeys.BG_COLOR, d.bgColor),
            textColor = backend.getInt(SettingsKeys.TEXT_COLOR, d.textColor),
            textSizeSp = backend.getInt(SettingsKeys.TEXT_SIZE_SP, d.textSizeSp),
            text = backend.getString(SettingsKeys.TEXT, d.text) ?: d.text,
            mode = mode,
            hasImage = backend.getBoolean(SettingsKeys.HAS_IMAGE, false),
            crop = crop,
            imageVersion = backend.getLong(SettingsKeys.IMAGE_VERSION, 0L),
        ).normalized()
    }

    /** Saves normalized settings, skipping writes when nothing changed. */
    fun save(settings: OverlaySettings): OverlaySettings {
        migrateIfNeeded()
        val normalized = settings.normalized()
        if (readWithoutMigration() == normalized) return normalized
        backend.write(valuesOf(normalized))
        return normalized
    }

    fun update(transform: (OverlaySettings) -> OverlaySettings): OverlaySettings =
        save(transform(load()))

    private fun readWithoutMigration(): OverlaySettings {
        val d = OverlaySettings.DEFAULTS
        val mode = when (backend.getString(SettingsKeys.MODE, OverlayContentMode.TEXT.name)) {
            OverlayContentMode.IMAGE.name -> OverlayContentMode.IMAGE
            else -> OverlayContentMode.TEXT
        }
        return OverlaySettings(
            widthDp = backend.getInt(SettingsKeys.WIDTH_DP, d.widthDp),
            heightDp = backend.getInt(SettingsKeys.HEIGHT_DP, d.heightDp),
            xFraction = backend.getFloat(SettingsKeys.X_FRACTION, d.xFraction),
            yFraction = backend.getFloat(SettingsKeys.Y_FRACTION, d.yFraction),
            bgColor = backend.getInt(SettingsKeys.BG_COLOR, d.bgColor),
            textColor = backend.getInt(SettingsKeys.TEXT_COLOR, d.textColor),
            textSizeSp = backend.getInt(SettingsKeys.TEXT_SIZE_SP, d.textSizeSp),
            text = backend.getString(SettingsKeys.TEXT, d.text) ?: d.text,
            mode = mode,
            hasImage = backend.getBoolean(SettingsKeys.HAS_IMAGE, false),
            crop = NormalizedCropRect(
                backend.getFloat(SettingsKeys.CROP_LEFT, 0f),
                backend.getFloat(SettingsKeys.CROP_TOP, 0f),
                backend.getFloat(SettingsKeys.CROP_RIGHT, 1f),
                backend.getFloat(SettingsKeys.CROP_BOTTOM, 1f),
            ),
            imageVersion = backend.getLong(SettingsKeys.IMAGE_VERSION, 0L),
        ).normalized()
    }

    private fun valuesOf(s: OverlaySettings): Map<String, Any> = mapOf(
        SettingsKeys.SCHEMA to SettingsKeys.SCHEMA_VERSION,
        SettingsKeys.WIDTH_DP to s.widthDp,
        SettingsKeys.HEIGHT_DP to s.heightDp,
        SettingsKeys.X_FRACTION to s.xFraction,
        SettingsKeys.Y_FRACTION to s.yFraction,
        SettingsKeys.BG_COLOR to s.bgColor,
        SettingsKeys.TEXT_COLOR to s.textColor,
        SettingsKeys.TEXT_SIZE_SP to s.textSizeSp,
        SettingsKeys.TEXT to s.text,
        SettingsKeys.MODE to s.mode.name,
        SettingsKeys.HAS_IMAGE to s.hasImage,
        SettingsKeys.CROP_LEFT to s.crop.left,
        SettingsKeys.CROP_TOP to s.crop.top,
        SettingsKeys.CROP_RIGHT to s.crop.right,
        SettingsKeys.CROP_BOTTOM to s.crop.bottom,
        SettingsKeys.IMAGE_VERSION to s.imageVersion,
    )

    private fun migrateIfNeeded() {
        if (backend.getInt(SettingsKeys.SCHEMA, 0) >= SettingsKeys.SCHEMA_VERSION) return
        val defaults = OverlaySettings.DEFAULTS.normalized()
        val density = if (migrationInfo.density > 0f) migrationInfo.density else 1f

        val widthDp = if (backend.contains(SettingsKeys.LEGACY_WIDTH)) {
            (backend.getInt(SettingsKeys.LEGACY_WIDTH, 0) / density).roundToInt()
                .coerceIn(OverlaySettings.WIDTH_MIN_DP, OverlaySettings.WIDTH_MAX_DP)
        } else defaults.widthDp
        val heightDp = if (backend.contains(SettingsKeys.LEGACY_HEIGHT)) {
            (backend.getInt(SettingsKeys.LEGACY_HEIGHT, 0) / density).roundToInt()
                .coerceIn(OverlaySettings.HEIGHT_MIN_DP, OverlaySettings.HEIGHT_MAX_DP)
        } else defaults.heightDp
        val bg = if (backend.contains(SettingsKeys.LEGACY_BG_COLOR)) {
            backend.getInt(SettingsKeys.LEGACY_BG_COLOR, defaults.bgColor)
        } else defaults.bgColor
        val textColor = if (backend.contains(SettingsKeys.LEGACY_TEXT_COLOR)) {
            backend.getInt(SettingsKeys.LEGACY_TEXT_COLOR, defaults.textColor)
        } else defaults.textColor

        var fx = defaults.xFraction
        var fy = defaults.yFraction
        if (backend.contains(SettingsKeys.LEGACY_POS_X) && backend.contains(SettingsKeys.LEGACY_POS_Y)) {
            val pillW = (widthDp * density).roundToInt()
            val pillH = (heightDp * density).roundToInt()
            val frac = OverlayGeometry.fractionsFromPx(
                backend.getInt(SettingsKeys.LEGACY_POS_X, 0),
                backend.getInt(SettingsKeys.LEGACY_POS_Y, 0),
                migrationInfo.screenWidthPx,
                migrationInfo.screenHeightPx,
                pillW,
                pillH,
            )
            fx = frac.first
            fy = frac.second
        }

        val migrated = OverlaySettings(
            widthDp = widthDp,
            heightDp = heightDp,
            xFraction = fx,
            yFraction = fy,
            bgColor = bg,
            textColor = textColor,
        ).normalized()
        backend.write(valuesOf(migrated))
    }
}
