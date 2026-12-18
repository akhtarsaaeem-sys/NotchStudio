package com.example.customnotchdisplay

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), OnPreviewDragListener {

    private lateinit var rootScroll: View
    private lateinit var screenPreview: ScreenPreviewView
    private lateinit var tvOverlayStatus: TextView
    private lateinit var btnResetPosition: MaterialButton
    private lateinit var inputEditText: EditText
    private lateinit var btnLaunch: MaterialButton
    private lateinit var btnStop: MaterialButton
    private lateinit var btnPickImage: MaterialButton
    private lateinit var tvContentStatus: TextView
    private lateinit var seekTextSize: SeekBar
    private lateinit var tvTextSizeValue: TextView
    private lateinit var seekWidth: SeekBar
    private lateinit var tvWidthValue: TextView
    private lateinit var seekHeight: SeekBar
    private lateinit var tvHeightValue: TextView
    private lateinit var btnResetSize: MaterialButton
    private lateinit var etPosX: EditText
    private lateinit var etPosY: EditText
    private lateinit var btnXMinus: MaterialButton
    private lateinit var btnXPlus: MaterialButton
    private lateinit var btnYMinus: MaterialButton
    private lateinit var btnYPlus: MaterialButton

    private lateinit var sectionPreview: CollapsibleSectionView
    private lateinit var sectionContent: CollapsibleSectionView
    private lateinit var sectionAppearance: CollapsibleSectionView
    private lateinit var sectionSize: CollapsibleSectionView
    private lateinit var contentModeGroup: MaterialButtonToggleGroup
    private var contentPane = ContentPane.TEXT
    private var lastSyncedMode: OverlayContentMode? = null
    private var suppressContentPaneListener = false

    private lateinit var bgSwatchContainer: LinearLayout
    private lateinit var textSwatchContainer: LinearLayout
    private lateinit var swatchBgCurrent: ColorSwatchView
    private lateinit var swatchTextCurrent: ColorSwatchView
    private lateinit var tvBgColorValue: TextView
    private lateinit var tvTextColorValue: TextView
    private lateinit var btnBgCustom: MaterialButton
    private lateinit var btnTextCustom: MaterialButton
    private val bgSwatches = mutableMapOf<ColorSwatchView, PaletteColor>()
    private val textSwatches = mutableMapOf<ColorSwatchView, PaletteColor>()

    private lateinit var prefs: SharedPreferences
    private lateinit var store: OverlaySettingsStore
    private lateinit var screen: ScreenBounds
    private lateinit var limits: OverlayLimits

    private val mainHandler = Handler(Looper.getMainLooper())
    private val copyExecutor = Executors.newSingleThreadExecutor()
    private val imageLoader = ImageFileLoader()

    private var currentSettings: OverlaySettings = OverlaySettings.DEFAULTS
    private var bitmap: Bitmap? = null
    private var loadedImageVersion = -1L
    private var requestedImageVersion = -1L
    private var failedImageVersion = -1L

    private var isWritingSelf = false
    private var savePending = false
    private var destroyed = false
    private var copyGeneration = 0
    private var pendingLaunch = false
    private var suppressTextWatcher = false
    private var suppressPositionWatcher = false

    private val saveRunnable = Runnable {
        savePending = false
        persistNow()
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        if (destroyed || isWritingSelf) return@OnSharedPreferenceChangeListener
        if (savePending) return@OnSharedPreferenceChangeListener
        reloadFromStore()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        // The overlay works without notifications; keep launching regardless of the answer.
        continueLaunchAfterNotificationStep()
    }

    private val overlaySettingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (pendingLaunch && canDrawOverlays()) {
            pendingLaunch = false
            startOverlayService()
        } else {
            pendingLaunch = false
            if (!canDrawOverlays()) {
                showToast(getString(R.string.msg_overlay_permission_required))
            }
            updateStatus()
        }
    }

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) copyPickedImage(uri)
    }

    private val cropLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            reloadFromStore()
            if (canDrawOverlays() && !OverlayService.isRunning) {
                // The overlay is not running; the user can launch it when ready.
                updateStatus()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app is always dark, so keep light system-bar icons regardless of system theme.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContentView(R.layout.activity_main)

        bindViews()
        setupContentModeSwitch()
        applyWindowInsets()

        screen = DisplayBounds.read(this)
        limits = OverlayLimits.fromDisplay(screen.widthPx, screen.heightPx, screen.density)
        prefs = SettingsKeys.prefs(this)
        store = OverlaySettingsStore(
            SharedPrefsStore(prefs),
            MigrationInfo(screen.widthPx, screen.heightPx, screen.density),
        )

        setupSwatches()
        setupSeekBars()
        setupPositionControls()
        setupActions()

        currentSettings = store.load()
        syncControlsFromSettings()
        ensureImageLoaded()
        updatePreview()

        if (savedInstanceState != null) {
            // UI-only state: section expansion and the visible content pane survive recreation.
            sectionPreview.setExpanded(
                savedInstanceState.getBoolean(KEY_SECTION_PREVIEW, true),
                animate = false,
            )
            sectionContent.setExpanded(
                savedInstanceState.getBoolean(KEY_SECTION_CONTENT, true),
                animate = false,
            )
            sectionAppearance.setExpanded(
                savedInstanceState.getBoolean(KEY_SECTION_APPEARANCE, false),
                animate = false,
            )
            sectionSize.setExpanded(
                savedInstanceState.getBoolean(KEY_SECTION_SIZE, false),
                animate = false,
            )
            setContentPane(
                if (savedInstanceState.getBoolean(KEY_CONTENT_PANE_IMAGE, false)) {
                    ContentPane.IMAGE
                } else {
                    ContentPane.TEXT
                },
            )
        }

        if (savedInstanceState == null && pendingImageFileExists()) {
            // A pending file without an open crop editor is stale (e.g. process death).
            ImageStorage.deletePending(this)
        }
    }

    private fun bindViews() {
        rootScroll = findViewById(R.id.rootScroll)
        screenPreview = findViewById(R.id.screenPreview)
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        btnResetPosition = findViewById(R.id.btnResetPosition)
        inputEditText = findViewById(R.id.inputEditText)
        btnLaunch = findViewById(R.id.btnLaunch)
        btnStop = findViewById(R.id.btnStop)
        btnPickImage = findViewById(R.id.btnPickImage)
        tvContentStatus = findViewById(R.id.tvContentStatus)
        seekTextSize = findViewById(R.id.seekTextSize)
        tvTextSizeValue = findViewById(R.id.tvTextSizeValue)
        seekWidth = findViewById(R.id.seekWidth)
        tvWidthValue = findViewById(R.id.tvWidthValue)
        seekHeight = findViewById(R.id.seekHeight)
        tvHeightValue = findViewById(R.id.tvHeightValue)
        btnResetSize = findViewById(R.id.btnResetSize)
        etPosX = findViewById(R.id.etPosX)
        etPosY = findViewById(R.id.etPosY)
        btnXMinus = findViewById(R.id.btnXMinus)
        btnXPlus = findViewById(R.id.btnXPlus)
        btnYMinus = findViewById(R.id.btnYMinus)
        btnYPlus = findViewById(R.id.btnYPlus)

        sectionPreview = findViewById(R.id.sectionPreview)
        sectionContent = findViewById(R.id.sectionContent)
        sectionAppearance = findViewById(R.id.sectionAppearance)
        sectionSize = findViewById(R.id.sectionSize)
        contentModeGroup = findViewById(R.id.contentModeGroup)

        bgSwatchContainer = findViewById(R.id.bgSwatchContainer)
        textSwatchContainer = findViewById(R.id.textSwatchContainer)
        swatchBgCurrent = findViewById<ColorSwatchView>(R.id.swatchBgCurrent).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        swatchTextCurrent = findViewById<ColorSwatchView>(R.id.swatchTextCurrent).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        tvBgColorValue = findViewById(R.id.tvBgColorValue)
        tvTextColorValue = findViewById(R.id.tvTextColorValue)
        btnBgCustom = findViewById(R.id.btnBgCustom)
        btnTextCustom = findViewById(R.id.btnTextCustom)

        screenPreview.setDragListener(this)
        screenPreview.contentDescription = getString(R.string.preview_content_desc)
    }

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootScroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(rootScroll)
    }

    private fun setupSwatches() {
        populateSwatches(bgSwatchContainer, bgSwatches, isBackground = true)
        populateSwatches(textSwatchContainer, textSwatches, isBackground = false)
        btnBgCustom.setOnClickListener { openColorPicker(isBackground = true) }
        btnTextCustom.setOnClickListener { openColorPicker(isBackground = false) }
    }

    private fun populateSwatches(
        container: LinearLayout,
        target: MutableMap<ColorSwatchView, PaletteColor>,
        isBackground: Boolean,
    ) {
        container.removeAllViews()
        target.clear()
        val size = (48f * resources.displayMetrics.density).roundToInt()
        for (entry in ColorPalette.COLORS) {
            val swatch = ColorSwatchView(this).apply {
                color = entry.color
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    marginStart = (2f * resources.displayMetrics.density).roundToInt()
                    marginEnd = (2f * resources.displayMetrics.density).roundToInt()
                }
                setOnClickListener {
                    if (isBackground) {
                        updateColorSetting { it.copy(bgColor = entry.color) }
                    } else {
                        updateColorSetting { it.copy(textColor = entry.color) }
                    }
                }
            }
            container.addView(swatch)
            target[swatch] = entry
        }
    }

    private fun setupContentModeSwitch() {
        contentModeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || suppressContentPaneListener) return@addOnButtonCheckedListener
            val pane = if (checkedId == R.id.btnModeImage) ContentPane.IMAGE else ContentPane.TEXT
            if (pane == ContentPane.IMAGE && contentPane != ContentPane.IMAGE) {
                hideKeyboard(inputEditText)
            }
            setContentPane(pane)
        }
    }

    private fun setContentPane(pane: ContentPane) {
        contentPane = pane
        val showImage = pane == ContentPane.IMAGE
        inputEditText.visibility = if (showImage) View.GONE else View.VISIBLE
        btnPickImage.visibility = if (showImage) View.VISIBLE else View.GONE
        suppressContentPaneListener = true
        contentModeGroup.check(if (showImage) R.id.btnModeImage else R.id.btnModeText)
        suppressContentPaneListener = false
    }

    /** Keeps the visible content pane in step when the applied content mode changes. */
    private fun syncContentPaneForMode() {
        val mode = currentSettings.mode
        if (mode == lastSyncedMode) return
        lastSyncedMode = mode
        setContentPane(if (mode == OverlayContentMode.IMAGE) ContentPane.IMAGE else ContentPane.TEXT)
    }

    private fun openColorPicker(isBackground: Boolean) {
        val current = if (isBackground) currentSettings.bgColor else currentSettings.textColor
        val picker = ColorPickerDialog(
            context = this,
            titleRes = if (isBackground) {
                R.string.color_picker_title_bg
            } else {
                R.string.color_picker_title_text
            },
            initialColor = current,
        ) { picked ->
            if (isBackground) {
                updateColorSetting { it.copy(bgColor = picked) }
            } else {
                updateColorSetting { it.copy(textColor = picked) }
            }
        }
        picker.show()
    }

    private fun setupPositionControls() {
        btnXMinus.setOnClickListener { nudgePosition(-1, 0) }
        btnXPlus.setOnClickListener { nudgePosition(1, 0) }
        btnYMinus.setOnClickListener { nudgePosition(0, -1) }
        btnYPlus.setOnClickListener { nudgePosition(0, 1) }

        val positionWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressPositionWatcher) return
                applyTypedPosition()
            }
        }
        etPosX.addTextChangedListener(positionWatcher)
        etPosY.addTextChangedListener(positionWatcher)

        val editorAction = { view: TextView, actionId: Int ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                commitPositionFields()
                hideKeyboard(view)
                true
            } else {
                false
            }
        }
        etPosX.setOnEditorActionListener { view, actionId, _ -> editorAction(view, actionId) }
        etPosY.setOnEditorActionListener { view, actionId, _ -> editorAction(view, actionId) }

        val focusListener = View.OnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) commitPositionFields()
        }
        etPosX.setOnFocusChangeListener(focusListener)
        etPosY.setOnFocusChangeListener(focusListener)
    }

    private fun currentPixelPosition(): IntPoint {
        val s = currentSettings
        return OverlayGeometry.positionPx(
            screen.widthPx,
            screen.heightPx,
            OverlayGeometry.pillWidthPx(s, screen.density),
            OverlayGeometry.pillHeightPx(s, screen.density),
            s.xFraction,
            s.yFraction,
        )
    }

    /** Clamps manual pixel coordinates to the full display, updates overlay + preview together. */
    private fun applyPositionTarget(targetX: Int, targetY: Int, syncFields: Boolean) {
        val s = currentSettings
        val pillW = OverlayGeometry.pillWidthPx(s, screen.density)
        val pillH = OverlayGeometry.pillHeightPx(s, screen.density)
        val clamped = OverlayGeometry.clampPx(
            targetX, targetY, screen.widthPx, screen.heightPx, pillW, pillH,
        )
        val frac = OverlayGeometry.fractionsFromPx(
            clamped.x, clamped.y, screen.widthPx, screen.heightPx, pillW, pillH,
        )
        if (frac.first != s.xFraction || frac.second != s.yFraction) {
            currentSettings = s.copy(xFraction = frac.first, yFraction = frac.second)
            updatePreview()
            schedulePersist()
        }
        if (syncFields) syncPositionFields()
    }

    private fun applyTypedPosition() {
        val x = etPosX.text?.toString()?.trim()?.toIntOrNull()
        val y = etPosY.text?.toString()?.trim()?.toIntOrNull()
        if (x == null && y == null) return
        val current = currentPixelPosition()
        applyPositionTarget(x ?: current.x, y ?: current.y, syncFields = false)
    }

    private fun commitPositionFields() {
        val x = etPosX.text?.toString()?.trim()?.toIntOrNull()
        val y = etPosY.text?.toString()?.trim()?.toIntOrNull()
        val current = currentPixelPosition()
        applyPositionTarget(x ?: current.x, y ?: current.y, syncFields = true)
        if (savePending) persistNow()
    }

    private fun nudgePosition(dx: Int, dy: Int) {
        val pos = currentPixelPosition()
        val s = currentSettings
        val moved = OverlayGeometry.nudgePx(
            pos.x,
            pos.y,
            dx,
            dy,
            screen.widthPx,
            screen.heightPx,
            OverlayGeometry.pillWidthPx(s, screen.density),
            OverlayGeometry.pillHeightPx(s, screen.density),
        )
        applyPositionTarget(moved.x, moved.y, syncFields = true)
    }

    private fun syncPositionFields() {
        val pos = currentPixelPosition()
        setPositionText(etPosX, pos.x.toString())
        setPositionText(etPosY, pos.y.toString())
        ViewCompat.setStateDescription(
            etPosX,
            resources.getQuantityString(R.plurals.position_x_state, pos.x, pos.x),
        )
        ViewCompat.setStateDescription(
            etPosY,
            resources.getQuantityString(R.plurals.position_y_state, pos.y, pos.y),
        )
    }

    private fun setPositionText(field: EditText, text: String) {
        if (field.text.toString() == text) return
        suppressPositionWatcher = true
        field.setText(text)
        field.setSelection(text.length)
        suppressPositionWatcher = false
    }

    private fun setupSeekBars() {
        seekTextSize.max = OverlaySettings.TEXT_SIZE_MAX_SP - OverlaySettings.TEXT_SIZE_MIN_SP
        seekTextSize.setOnSeekBarChangeListener(continuousSeekListener { progress ->
            val value = progress + OverlaySettings.TEXT_SIZE_MIN_SP
            applyContinuousSettings { it.copy(textSizeSp = value) }
        })

        seekWidth.max = (limits.maxWidthDp - OverlaySettings.WIDTH_MIN_DP).coerceAtLeast(0)
        seekWidth.setOnSeekBarChangeListener(continuousSeekListener { progress ->
            val value = (progress + OverlaySettings.WIDTH_MIN_DP)
                .coerceIn(OverlaySettings.WIDTH_MIN_DP, limits.maxWidthDp)
            applyContinuousSettings { it.copy(widthDp = value) }
        })

        seekHeight.max = (limits.maxHeightDp - OverlaySettings.HEIGHT_MIN_DP).coerceAtLeast(0)
        seekHeight.setOnSeekBarChangeListener(continuousSeekListener { progress ->
            val value = (progress + OverlaySettings.HEIGHT_MIN_DP)
                .coerceIn(OverlaySettings.HEIGHT_MIN_DP, limits.maxHeightDp)
            applyContinuousSettings { it.copy(heightDp = value) }
        })

        inputEditText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressTextWatcher) return
                val text = s?.toString().orEmpty()
                if (text == currentSettings.text && currentSettings.mode == OverlayContentMode.TEXT) return
                currentSettings = limits.clamp(
                    currentSettings.copy(text = text, mode = OverlayContentMode.TEXT),
                )
                updatePreview()
                schedulePersist()
            }
        })
    }

    private fun continuousSeekListener(onValue: (Int) -> Unit): SeekBar.OnSeekBarChangeListener =
        object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) onValue(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                // Flush immediately so the overlay and saved state settle at the final value.
                if (savePending) persistNow()
            }
        }

    private fun setupActions() {
        btnLaunch.setOnClickListener { onLaunchClicked() }
        btnStop.setOnClickListener {
            flushPendingSave()
            stopService(Intent(this, OverlayService::class.java))
            mainHandler.post { updateStatus() }
        }
        btnPickImage.setOnClickListener {
            flushPendingSave()
            pickImageLauncher.launch(
                androidx.activity.result.PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageOnly,
                ),
            )
        }
        btnResetPosition.setOnClickListener {
            applyDiscreteSettings {
                it.copy(
                    xFraction = OverlaySettings.DEFAULT_X_FRACTION,
                    yFraction = OverlaySettings.DEFAULT_Y_FRACTION,
                )
            }
        }
        btnResetSize.setOnClickListener {
            applyDiscreteSettings {
                it.copy(
                    widthDp = OverlaySettings.DEFAULT_WIDTH_DP,
                    heightDp = OverlaySettings.DEFAULT_HEIGHT_DP,
                )
            }
        }
    }

    // ---------------------------------------------------------------------
    // Settings / persistence
    // ---------------------------------------------------------------------

    private fun applyDiscreteSettings(transform: (OverlaySettings) -> OverlaySettings) {
        currentSettings = limits.clamp(transform(currentSettings))
        syncControlsFromSettings()
        ensureImageLoaded()
        updatePreview()
        persistNow()
    }

    private fun updateColorSetting(transform: (OverlaySettings) -> OverlaySettings) {
        // Colours are discrete taps; write immediately. Never starts the overlay service.
        applyDiscreteSettings(transform)
    }

    private fun applyContinuousSettings(transform: (OverlaySettings) -> OverlaySettings) {
        currentSettings = limits.clamp(transform(currentSettings))
        syncValueLabels()
        ensureImageLoaded()
        updatePreview()
        schedulePersist()
    }

    private fun schedulePersist() {
        savePending = true
        mainHandler.removeCallbacks(saveRunnable)
        mainHandler.postDelayed(saveRunnable, SAVE_DEBOUNCE_MS)
    }

    private fun flushPendingSave() {
        if (savePending) persistNow()
    }

    private fun persistNow() {
        savePending = false
        mainHandler.removeCallbacks(saveRunnable)
        if (destroyed) return
        val normalized = limits.clamp(currentSettings)
        if (normalized == currentSettings && store.load() == normalized) {
            // Nothing changed; avoid a redundant write (and notification to the service).
            syncControlsFromSettings()
            return
        }
        isWritingSelf = true
        try {
            currentSettings = store.save(normalized)
        } finally {
            isWritingSelf = false
        }
        syncControlsFromSettings()
        updatePreview()
    }

    private fun reloadFromStore() {
        val persisted = store.load()
        if (persisted == currentSettings) {
            updatePreview()
            return
        }
        currentSettings = limits.clamp(persisted)
        syncControlsFromSettings()
        ensureImageLoaded()
        updatePreview()
    }

    private fun syncControlsFromSettings() {
        val s = currentSettings

        seekTextSize.progress = (s.textSizeSp - OverlaySettings.TEXT_SIZE_MIN_SP)
            .coerceIn(0, seekTextSize.max)
        seekWidth.progress = (s.widthDp - OverlaySettings.WIDTH_MIN_DP)
            .coerceIn(0, seekWidth.max)
        seekHeight.progress = (s.heightDp - OverlaySettings.HEIGHT_MIN_DP)
            .coerceIn(0, seekHeight.max)
        syncValueLabels()

        if (inputEditText.text.toString() != s.text) {
            suppressTextWatcher = true
            inputEditText.setText(s.text)
            inputEditText.setSelection(inputEditText.text.length)
            suppressTextWatcher = false
        }

        updateSwatchSelection()
    }

    private fun syncValueLabels() {
        val s = currentSettings
        tvTextSizeValue.text = getString(R.string.text_size_value, s.textSizeSp)
        tvWidthValue.text = getString(R.string.width_value, s.widthDp)
        tvHeightValue.text = getString(R.string.height_value, s.heightDp)
        ViewCompat.setStateDescription(seekTextSize, tvTextSizeValue.text)
        ViewCompat.setStateDescription(seekWidth, tvWidthValue.text)
        ViewCompat.setStateDescription(seekHeight, tvHeightValue.text)
        // Pixel coordinates depend on pill size and display bounds, so refresh them together.
        syncPositionFields()
    }

    private fun updateSwatchSelection() {
        updateSwatchRow(
            swatches = bgSwatches,
            currentColor = currentSettings.bgColor,
            currentSwatch = swatchBgCurrent,
            valueText = tvBgColorValue,
            customButton = btnBgCustom,
            swatchDescRes = R.string.swatch_bg_desc,
            customDescRes = R.string.btn_custom_bg_color_desc,
        )
        updateSwatchRow(
            swatches = textSwatches,
            currentColor = currentSettings.textColor,
            currentSwatch = swatchTextCurrent,
            valueText = tvTextColorValue,
            customButton = btnTextCustom,
            swatchDescRes = R.string.swatch_text_desc,
            customDescRes = R.string.btn_custom_text_color_desc,
        )
    }

    private fun updateSwatchRow(
        swatches: Map<ColorSwatchView, PaletteColor>,
        currentColor: Int,
        currentSwatch: ColorSwatchView,
        valueText: TextView,
        customButton: MaterialButton,
        swatchDescRes: Int,
        customDescRes: Int,
    ) {
        var matchedPreset = false
        for ((swatch, entry) in swatches) {
            val selected = entry.color == currentColor
            if (selected) matchedPreset = true
            swatch.isColorSelected = selected
            val base = getString(swatchDescRes, getString(entry.nameRes))
            swatch.contentDescription = if (selected) {
                getString(R.string.swatch_desc_selected, base)
            } else {
                base
            }
        }
        val hex = ColorHex.formatRgb(currentColor)
        valueText.text = hex
        valueText.contentDescription = getString(R.string.selected_color_desc, hex)
        // Header swatch always shows the active colour; ring highlights custom (non-preset) picks.
        currentSwatch.color = currentColor
        currentSwatch.isColorSelected = !matchedPreset
        customButton.contentDescription = getString(customDescRes, hex)
    }

    // ---------------------------------------------------------------------
    // Image loading and crop flow
    // ---------------------------------------------------------------------

    private fun pendingImageFileExists(): Boolean =
        ImageStorage.pendingFile(this).let { it.exists() && it.length() > 0L }

    private fun ensureImageLoaded() {
        val s = currentSettings
        if (!s.hasImage) {
            requestedImageVersion = -1L
            failedImageVersion = -1L
            loadedImageVersion = -1L
            recycleBitmap()
            return
        }
        if (s.imageVersion == loadedImageVersion || s.imageVersion == requestedImageVersion ||
            s.imageVersion == failedImageVersion
        ) {
            return
        }
        val version = s.imageVersion
        requestedImageVersion = version
        imageLoader.load(ImageStorage.activeFile(this)) { loaded ->
            if (destroyed) {
                loaded?.recycle()
                return@load
            }
            val latest = currentSettings
            if (!latest.hasImage || latest.imageVersion != version) {
                loaded?.recycle()
                return@load
            }
            if (requestedImageVersion == version) requestedImageVersion = -1L
            if (loaded == null) {
                failedImageVersion = version
                loadedImageVersion = -1L
                recycleBitmap()
            } else {
                failedImageVersion = -1L
                loadedImageVersion = version
                val old = bitmap
                bitmap = loaded
                if (old != null && old !== loaded && !old.isRecycled) old.recycle()
            }
            updatePreview()
        }
    }

    private fun recycleBitmap() {
        bitmap?.let { if (!it.isRecycled) it.recycle() }
        bitmap = null
    }

    private fun copyPickedImage(uri: Uri) {
        val generation = ++copyGeneration
        val appContext = applicationContext
        copyExecutor.execute {
            try {
                ImageStorage.copyUriToPending(appContext, uri)
                mainHandler.post {
                    if (destroyed || generation != copyGeneration) {
                        ImageStorage.deletePending(appContext)
                        return@post
                    }
                    // Flush any pending slider writes before leaving for the crop editor.
                    if (canDrawOverlays()) {
                        flushPendingSave()
                        cropLauncher.launch(Intent(this, CropActivity::class.java))
                    } else {
                        ImageStorage.deletePending(this)
                        showToast(getString(R.string.msg_overlay_permission_required))
                    }
                }
            } catch (e: ImageTooLargeException) {
                ImageStorage.deletePending(appContext)
                mainHandler.post {
                    if (!destroyed && generation == copyGeneration) {
                        showToast(getString(R.string.msg_image_too_large))
                    }
                }
            } catch (e: Exception) {
                ImageStorage.deletePending(appContext)
                mainHandler.post {
                    if (!destroyed && generation == copyGeneration) {
                        showToast(getString(R.string.msg_image_unreadable))
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // Preview / status
    // ---------------------------------------------------------------------

    private fun updatePreview() {
        val s = currentSettings
        screenPreview.update(screen, s, bitmap)
        updateStatus()
        tvContentStatus.text = contentStatusText()
        syncContentPaneForMode()
    }

    private fun contentStatusText(): String {
        val s = currentSettings
        val imageFailed = s.hasImage && failedImageVersion == s.imageVersion &&
            loadedImageVersion != s.imageVersion
        return when {
            s.mode == OverlayContentMode.IMAGE && imageFailed ->
                getString(R.string.content_status_image_missing)
            s.mode == OverlayContentMode.IMAGE && s.hasImage && bitmap == null ->
                getString(R.string.content_status_image_missing)
            s.mode == OverlayContentMode.IMAGE && s.hasImage ->
                getString(R.string.content_status_image)
            s.text.isNotBlank() -> getString(R.string.content_status_text, s.text)
            else -> getString(R.string.content_status_none)
        }
    }

    private fun updateStatus() {
        val running = OverlayService.isRunning
        tvOverlayStatus.text = when {
            screen.isLandscape -> getString(R.string.preview_status_hidden)
            running -> getString(R.string.preview_status_live)
            else -> getString(R.string.preview_status_preview)
        }
        tvOverlayStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (running && !screen.isLandscape) R.color.orange_primary else R.color.text_secondary,
            ),
        )
        btnLaunch.text = getString(if (running) R.string.btn_update else R.string.btn_launch)
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    // ---------------------------------------------------------------------
    // Launch / permission flow
    // ---------------------------------------------------------------------

    private fun onLaunchClicked() {
        flushPendingSave()
        val s = currentSettings
        val imageFailed = s.hasImage && failedImageVersion == s.imageVersion
        if (s.mode == OverlayContentMode.IMAGE) {
            if (!s.hasImage) {
                showToast(getString(R.string.msg_enter_text_or_image))
                return
            }
            if (imageFailed && bitmap == null) {
                showToast(getString(R.string.msg_image_load_failed))
                return
            }
        } else if (s.text.isBlank()) {
            showToast(getString(R.string.msg_enter_text_or_image))
            return
        }

        hideKeyboard()
        if (OverlayService.isRunning) {
            // The service is already listening to the persisted settings.
            startOverlayService()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            continueLaunchAfterNotificationStep()
        }
    }

    private fun continueLaunchAfterNotificationStep() {
        if (canDrawOverlays()) {
            startOverlayService()
            return
        }
        pendingLaunch = true
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.permission_dialog_title)
            .setMessage(R.string.permission_dialog_message)
            .setNegativeButton(R.string.permission_dialog_cancel) { _, _ ->
                pendingLaunch = false
                updateStatus()
            }
            .setPositiveButton(R.string.permission_dialog_open_settings) { _, _ ->
                openOverlaySettings()
            }
            .setOnCancelListener { pendingLaunch = false }
            .show()
    }

    private fun openOverlaySettings() {
        try {
            overlaySettingsLauncher.launch(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    "package:$packageName".toUri(),
                ),
            )
        } catch (e: Exception) {
            pendingLaunch = false
            showToast(getString(R.string.msg_overlay_permission_required))
        }
    }

    private fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(this)

    private fun startOverlayService() {
        if (!canDrawOverlays()) {
            showToast(getString(R.string.msg_overlay_permission_required))
            return
        }
        try {
            ContextCompat.startForegroundService(this, OverlayService.startIntent(this))
        } catch (e: Exception) {
            showToast(getString(R.string.msg_overlay_permission_required))
        }
    }

    private fun hideKeyboard(view: View = inputEditText) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
        view.clearFocus()
    }

    // ---------------------------------------------------------------------
    // Preview drag callback
    // ---------------------------------------------------------------------

    override fun onPreviewDrag(xFraction: Float, yFraction: Float) {
        currentSettings = currentSettings.copy(
            xFraction = xFraction.coerceIn(0f, 1f),
            yFraction = yFraction.coerceIn(0f, 1f),
        )
        updatePreview()
        syncPositionFields()
        schedulePersist()
    }

    override fun onPreviewDragEnd() {
        if (savePending) persistNow()
    }

    // ---------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------

    override fun onStart() {
        super.onStart()
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        OverlayService.stateListener = { if (!destroyed) updateStatus() }
        reloadFromStore()
        updateStatus()
    }

    override fun onResume() {
        super.onResume()
        if (OverlayService.isRunning && !canDrawOverlays()) {
            // Permission was revoked while the overlay was running.
            stopService(Intent(this, OverlayService::class.java))
        }
        updateStatus()
    }

    override fun onPause() {
        super.onPause()
        flushPendingSave()
    }

    override fun onStop() {
        super.onStop()
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        if (OverlayService.stateListener != null) OverlayService.stateListener = null
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Dashboard UI state only; settings continue to live exclusively in OverlaySettingsStore.
        outState.putBoolean(KEY_SECTION_PREVIEW, sectionPreview.isExpanded)
        outState.putBoolean(KEY_SECTION_CONTENT, sectionContent.isExpanded)
        outState.putBoolean(KEY_SECTION_APPEARANCE, sectionAppearance.isExpanded)
        outState.putBoolean(KEY_SECTION_SIZE, sectionSize.isExpanded)
        outState.putBoolean(KEY_CONTENT_PANE_IMAGE, contentPane == ContentPane.IMAGE)
    }

    override fun onDestroy() {
        destroyed = true
        copyGeneration++
        mainHandler.removeCallbacksAndMessages(null)
        imageLoader.close()
        copyExecutor.shutdownNow()
        recycleBitmap()
        super.onDestroy()
    }

    private enum class ContentPane { TEXT, IMAGE }

    companion object {
        private const val SAVE_DEBOUNCE_MS = 24L
        private const val KEY_SECTION_PREVIEW = "dashboard_section_preview"
        private const val KEY_SECTION_CONTENT = "dashboard_section_content"
        private const val KEY_SECTION_APPEARANCE = "dashboard_section_appearance"
        private const val KEY_SECTION_SIZE = "dashboard_section_size"
        private const val KEY_CONTENT_PANE_IMAGE = "dashboard_content_pane_image"
    }
}
