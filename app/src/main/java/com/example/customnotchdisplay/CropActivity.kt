package com.example.customnotchdisplay

import android.graphics.Color
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup

/**
 * Themed crop editor. Works on the app-owned pending image copy, keeps the original file
 * untouched until the user confirms, and stores the result as a normalized crop rect so the
 * pill can be resized later without losing the crop.
 */
class CropActivity : AppCompatActivity(), CropEditorView.OnCropChangedListener {

    private val viewModel: CropViewModel by viewModels()
    private val imageLoader = ImageFileLoader()

    private lateinit var root: View
    private lateinit var cropEditor: CropEditorView
    private lateinit var cropLoadingBox: View
    private lateinit var btnCropReset: MaterialButton
    private lateinit var ratioGroup: MaterialButtonToggleGroup
    private lateinit var pillPreview: PillPreviewView
    private lateinit var btnCropCancel: MaterialButton
    private lateinit var btnCropApply: MaterialButton

    private lateinit var store: OverlaySettingsStore
    private var previewBase: OverlaySettings = OverlaySettings.DEFAULTS
    private var pillAspect: Float = 10f / 3f
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContentView(R.layout.activity_crop)

        root = findViewById(R.id.cropRoot)
        applyWindowInsets()

        cropEditor = findViewById(R.id.cropEditor)
        cropLoadingBox = findViewById(R.id.cropLoadingBox)
        btnCropReset = findViewById(R.id.btnCropReset)
        ratioGroup = findViewById(R.id.ratioGroup)
        pillPreview = findViewById(R.id.pillPreview)
        btnCropCancel = findViewById(R.id.btnCropCancel)
        btnCropApply = findViewById(R.id.btnCropApply)

        val bounds = DisplayBounds.read(this)
        store = OverlaySettingsStore(
            SharedPrefsStore(SettingsKeys.prefs(this)),
            MigrationInfo(bounds.widthPx, bounds.heightPx, bounds.density),
        )
        val saved = store.load()
        pillAspect = saved.widthDp.toFloat() / saved.heightDp.coerceAtLeast(1).toFloat()
        previewBase = saved.copy(mode = OverlayContentMode.IMAGE, hasImage = true)

        if (savedInstanceState != null && viewModel.crop == null) {
            // Restore editor state after process death.
            val l = savedInstanceState.getFloat(KEY_LEFT, Float.NaN)
            val t = savedInstanceState.getFloat(KEY_TOP, Float.NaN)
            val r = savedInstanceState.getFloat(KEY_RIGHT, Float.NaN)
            val b = savedInstanceState.getFloat(KEY_BOTTOM, Float.NaN)
            if (!l.isNaN() && !t.isNaN() && !r.isNaN() && !b.isNaN()) {
                viewModel.crop = NormalizedCropRect(l, t, r, b).clamped()
            }
            val presetName = savedInstanceState.getString(KEY_PRESET)
            viewModel.preset = CropAspect.entries.firstOrNull { it.name == presetName }
                ?: CropAspect.R3_1
        }

        cropEditor.setOnCropChangedListener(this)
        btnCropReset.setOnClickListener { cropEditor.reset() }
        btnCropCancel.setOnClickListener { cancelCrop() }
        btnCropApply.setOnClickListener { confirmCrop() }
        ratioGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val preset = presetForButton(checkedId) ?: return@addOnButtonCheckedListener
            viewModel.preset = preset
            cropEditor.selectPreset(preset)
            updatePreview()
        }

        btnCropApply.isEnabled = false
        val retained = viewModel.bitmap
        if (retained != null && !retained.isRecycled) {
            bindImage(retained)
        } else {
            loadPendingImage()
        }
    }

    private fun applyWindowInsets() {
        val baseLeft = root.paddingLeft
        val baseTop = root.paddingTop
        val baseRight = root.paddingRight
        val baseBottom = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom,
            )
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun loadPendingImage() {
        if (loading) return
        loading = true
        cropLoadingBox.visibility = View.VISIBLE
        btnCropApply.isEnabled = false
        val pending = ImageStorage.pendingFile(this)
        if (!pending.exists() || pending.length() == 0L) {
            loading = false
            showLoadErrorAndFinish()
            return
        }
        imageLoader.load(pending) { bitmap ->
            loading = false
            if (isFinishing || isDestroyed) {
                bitmap?.recycle()
                return@load
            }
            if (bitmap == null) {
                showLoadErrorAndFinish()
                return@load
            }
            viewModel.bitmap = bitmap
            bindImage(bitmap)
        }
    }

    private fun showLoadErrorAndFinish() {
        Toast.makeText(this, R.string.crop_error_load, Toast.LENGTH_LONG).show()
        setResult(RESULT_CANCELED)
        finish()
    }

    private fun bindImage(bitmap: Bitmap) {
        cropLoadingBox.visibility = View.GONE
        btnCropApply.isEnabled = true
        ratioGroup.check(buttonForPreset(viewModel.preset))
        cropEditor.setImage(bitmap, viewModel.preset, viewModel.crop, pillAspect)
        updatePreview()
    }

    override fun onCropChanged(crop: NormalizedCropRect) {
        viewModel.crop = crop
        updatePreview()
    }

    private fun updatePreview() {
        val bitmap = viewModel.bitmap ?: return
        val crop = viewModel.crop ?: cropEditor.currentCrop() ?: NormalizedCropRect.FULL
        pillPreview.setContent(previewBase.copy(crop = crop), bitmap)
    }

    private fun confirmCrop() {
        val bitmap = viewModel.bitmap
        if (bitmap == null || bitmap.isRecycled) return
        val crop = cropEditor.currentCrop() ?: viewModel.crop ?: NormalizedCropRect.FULL
        try {
            ImageStorage.promotePending(this)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.msg_crop_save_failed, Toast.LENGTH_LONG).show()
            return
        }
        try {
            store.update { current ->
                current.copy(
                    mode = OverlayContentMode.IMAGE,
                    hasImage = true,
                    crop = crop,
                    imageVersion = current.imageVersion + 1L,
                )
            }
        } catch (e: Exception) {
            Toast.makeText(this, R.string.msg_crop_save_failed, Toast.LENGTH_LONG).show()
            // The pending file has already been promoted; remove the orphan so it cannot be
            // mistaken for a staged image later. The previous image (if any) stays valid.
            ImageStorage.clearActive(this)
            return
        }
        viewModel.crop = crop
        viewModel.confirmed = true
        setResult(RESULT_OK)
        finish()
    }

    private fun cancelCrop() {
        if (viewModel.confirmed) {
            finish()
            return
        }
        setResult(RESULT_CANCELED)
        finish()
    }

    private fun presetForButton(id: Int): CropAspect? = when (id) {
        R.id.btnRatio3x1 -> CropAspect.R3_1
        R.id.btnRatio2x1 -> CropAspect.R2_1
        R.id.btnRatio1x1 -> CropAspect.R1_1
        R.id.btnRatioFree -> CropAspect.FREE
        else -> null
    }

    private fun buttonForPreset(preset: CropAspect): Int = when (preset) {
        CropAspect.R3_1 -> R.id.btnRatio3x1
        CropAspect.R2_1 -> R.id.btnRatio2x1
        CropAspect.R1_1 -> R.id.btnRatio1x1
        CropAspect.FREE -> R.id.btnRatioFree
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val crop = viewModel.crop ?: cropEditor.currentCrop()
        if (crop != null) {
            outState.putFloat(KEY_LEFT, crop.left)
            outState.putFloat(KEY_TOP, crop.top)
            outState.putFloat(KEY_RIGHT, crop.right)
            outState.putFloat(KEY_BOTTOM, crop.bottom)
        }
        outState.putString(KEY_PRESET, viewModel.preset.name)
    }

    override fun onDestroy() {
        imageLoader.close()
        val finishing = isFinishing
        if (finishing && !viewModel.confirmed) {
            // Cancel/back/process cleanup: discard the staged copy, leaving the previous
            // pill image and settings untouched.
            ImageStorage.deletePending(this)
        }
        super.onDestroy()
    }

    companion object {
        private const val KEY_LEFT = "crop_left"
        private const val KEY_TOP = "crop_top"
        private const val KEY_RIGHT = "crop_right"
        private const val KEY_BOTTOM = "crop_bottom"
        private const val KEY_PRESET = "crop_preset"
    }
}
