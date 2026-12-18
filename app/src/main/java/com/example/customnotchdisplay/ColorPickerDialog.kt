package com.example.customnotchdisplay

import android.content.Context
import android.content.DialogInterface
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.roundToInt

/**
 * Dark/orange custom colour picker: HEX input plus Hue/Saturation/Brightness sliders with a live
 * preview. Applies any opaque RGB colour, or leaves the current colour untouched on Cancel.
 */
class ColorPickerDialog(
    context: Context,
    @StringRes titleRes: Int,
    initialColor: Int,
    private val onColorSelected: (Int) -> Unit,
) {
    private val preview: ColorSwatchView
    private val hexInput: EditText
    private val hexError: TextView
    private val hueBar: SeekBar
    private val saturationBar: SeekBar
    private val brightnessBar: SeekBar
    private val dialog: AlertDialog

    private var currentColor: Int = initialColor or OPAQUE_ALPHA
    private var syncingHex = false

    init {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_color_picker, null)
        preview = view.findViewById(R.id.pickerPreview)
        hexInput = view.findViewById(R.id.pickerHex)
        hexError = view.findViewById(R.id.pickerHexError)
        hueBar = view.findViewById(R.id.pickerHue)
        saturationBar = view.findViewById(R.id.pickerSaturation)
        brightnessBar = view.findViewById(R.id.pickerBrightness)

        preview.isClickable = false
        preview.isFocusable = false
        preview.color = currentColor
        hexInput.setText(ColorHex.formatRgb(currentColor))
        syncSlidersFromColor(currentColor)

        hexInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncingHex) return
                val text = s?.toString().orEmpty()
                val parsed = ColorHex.parseRgb(text)
                if (parsed != null) {
                    currentColor = parsed
                    preview.color = parsed
                    showHexError(false)
                    syncSlidersFromColor(parsed)
                } else {
                    // Keep the last valid colour/preview; only flag the invalid text.
                    showHexError(text.isNotEmpty())
                }
            }
        })

        val sliderListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || syncingHex) return
                val hue = (hueBar.progress.toFloat() % 360f + 360f) % 360f
                val color = Color.HSVToColor(
                    floatArrayOf(
                        hue,
                        saturationBar.progress / 100f,
                        brightnessBar.progress / 100f,
                    ),
                ) or OPAQUE_ALPHA
                currentColor = color
                preview.color = color
                showHexError(false)
                syncingHex = true
                val formatted = ColorHex.formatRgb(color)
                if (hexInput.text.toString() != formatted) {
                    hexInput.setText(formatted)
                    hexInput.setSelection(formatted.length)
                }
                syncingHex = false
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }
        hueBar.setOnSeekBarChangeListener(sliderListener)
        saturationBar.setOnSeekBarChangeListener(sliderListener)
        brightnessBar.setOnSeekBarChangeListener(sliderListener)

        hexInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                applyAndDismissIfValid()
                true
            } else {
                false
            }
        }

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(titleRes)
            .setView(view)
            .setPositiveButton(R.string.apply, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                applyAndDismissIfValid()
            }
        }
    }

    fun show() {
        dialog.show()
    }

    private fun applyAndDismissIfValid() {
        val parsed = ColorHex.parseRgb(hexInput.text?.toString().orEmpty())
        if (parsed == null) {
            showHexError(true)
            hexInput.requestFocus()
            return
        }
        currentColor = parsed
        onColorSelected(parsed)
        dialog.dismiss()
    }

    private fun syncSlidersFromColor(color: Int) {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hueBar.progress = hsv[0].roundToInt().coerceIn(0, 360)
        saturationBar.progress = (hsv[1] * 100f).roundToInt().coerceIn(0, 100)
        brightnessBar.progress = (hsv[2] * 100f).roundToInt().coerceIn(0, 100)
    }

    private fun showHexError(visible: Boolean) {
        hexError.visibility = if (visible) View.VISIBLE else View.GONE
    }

    private companion object {
        const val OPAQUE_ALPHA = 0xFF000000.toInt()
    }
}
