/*  Copyright (C) 2026 unisonmalt

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.activities.qcy

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.edit
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.roundToInt
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_BASE
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_MASTER_GAIN
import nodomain.freeyourgadget.gadgetbridge.activities.soundpeats.SoundpeatsBandSlider
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyCustomEq
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyEqPreset
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyEqSlider
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getParcelableCompat

/** Editor for the custom equalizer. Changes are sent to the earbuds while a slider is dragged. */
class QcyEqualizerActivity : AbstractGBActivity() {
    private lateinit var device: GBDevice
    private lateinit var baseButton: MaterialButton
    private lateinit var masterGainLabel: TextView
    private lateinit var masterGainSeekBar: SeekBar
    private val sliders = mutableMapOf<QcyEqSlider, SoundpeatsBandSlider>()
    private val sliderLabels = mutableMapOf<QcyEqSlider, TextView>()

    private val handler = Handler(Looper.getMainLooper())
    private val sendRunnable = Runnable { send() }
    private var sendScheduled = false

    private val prefs
        get() = GBApplication.getDeviceSpecificSharedPrefs(device.address)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val extraDevice = intent.getParcelableCompat<GBDevice>(GBDevice.EXTRA_DEVICE)
        if (extraDevice == null) {
            finish()
            return
        }
        device = extraDevice

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        baseButton = MaterialButton(this).apply { setOnClickListener { selectBase() } }
        root.addView(baseButton, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val bands = LinearLayout(this).apply { setPadding(0, dp(24), 0, dp(24)) }
        for (slider in QcyEqSlider.entries) {
            bands.addView(createBand(slider), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        root.addView(bands)

        root.addView(TextView(this).apply { setText(R.string.soundpeats_eq_master_gain) })
        root.addView(TextView(this).apply { setText(R.string.qcy_equalizer_master_gain_summary) })
        masterGainLabel = TextView(this).apply { gravity = Gravity.END }
        root.addView(masterGainLabel, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        masterGainSeekBar = createMasterGainSeekBar()
        root.addView(masterGainSeekBar)

        root.addView(
            MaterialButton(this).apply {
                setText(R.string.reset)
                setOnClickListener { reset() }
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(24) },
        )

        setContentView(ScrollView(this).apply { addView(root) })
        showValues()
    }

    override fun onStop() {
        if (sendScheduled) {
            send()
        }
        super.onStop()
    }

    private fun createBand(slider: QcyEqSlider): LinearLayout {
        val valueLabel = TextView(this).apply { gravity = Gravity.CENTER }
        val sliderView = SoundpeatsBandSlider(this).apply {
            minDb = QcyCustomEq.GAIN_MIN.toFloat()
            maxDb = QcyCustomEq.GAIN_MAX.toFloat()
            contentDescription = getString(R.string.qcy_equalizer_band, slider.label)
            onValueChanged = { value, released ->
                val gain = value.roundToInt()
                if (released) {
                    this.value = gain.toFloat()
                }
                valueLabel.text = formatGain(gain)
                prefs.edit { putInt(slider.preferenceKey, gain) }
                scheduleSend(released)
            }
        }
        sliders[slider] = sliderView
        sliderLabels[slider] = valueLabel

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(valueLabel, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(sliderView, LinearLayout.LayoutParams(MATCH_PARENT, dp(220)))
            addView(
                TextView(context).apply {
                    gravity = Gravity.CENTER
                    text = slider.label
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
        }
    }

    private fun createMasterGainSeekBar() = SeekBar(this).apply {
        max = QcyCustomEq.MASTER_GAIN_MAX - QcyCustomEq.MASTER_GAIN_MIN
        contentDescription = getString(R.string.soundpeats_eq_master_gain)
        // The color of the band sliders
        val color = ColorStateList.valueOf(
            MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, Color.GRAY)
        )
        progressTintList = color
        thumbTintList = color
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                val gain = progress + QcyCustomEq.MASTER_GAIN_MIN
                masterGainLabel.text = getString(R.string.soundpeats_db_value, gain)
                if (fromUser) {
                    prefs.edit { putInt(PREF_QCY_EQUALIZER_MASTER_GAIN, gain) }
                    scheduleSend(false)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {}

            override fun onStopTrackingTouch(seekBar: SeekBar) = scheduleSend(true)
        })
    }

    private fun showValues() {
        val base = QcyEqPreset.fromPreference(prefs.getString(PREF_QCY_EQUALIZER_BASE, null))
        baseButton.text = getString(R.string.qcy_custom_equalizer_base, getString(base.label))
        for (slider in QcyEqSlider.entries) {
            val gain = prefs.getInt(slider.preferenceKey, 0)
            sliders.getValue(slider).value = gain.toFloat()
            sliderLabels.getValue(slider).text = formatGain(gain)
        }
        val masterGain = prefs.getInt(PREF_QCY_EQUALIZER_MASTER_GAIN, 0)
        masterGainSeekBar.progress = masterGain - QcyCustomEq.MASTER_GAIN_MIN
        masterGainLabel.text = getString(R.string.soundpeats_db_value, masterGain)
    }

    private fun selectBase() {
        val current = QcyEqPreset.fromPreference(prefs.getString(PREF_QCY_EQUALIZER_BASE, null))
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.prefs_equalizer_preset)
            .setSingleChoiceItems(
                BASES.map { getString(it.label) }.toTypedArray(),
                BASES.indexOf(current),
            ) { dialog, which ->
                prefs.edit { putString(PREF_QCY_EQUALIZER_BASE, BASES[which].name.lowercase()) }
                showValues()
                scheduleSend(true)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun reset() {
        prefs.edit {
            QcyEqSlider.entries.forEach { putInt(it.preferenceKey, 0) }
            putInt(PREF_QCY_EQUALIZER_MASTER_GAIN, 0)
        }
        showValues()
        scheduleSend(true)
    }

    /** Limits the number of writes while a slider is dragged. */
    private fun scheduleSend(now: Boolean) {
        if (now) {
            send()
        } else if (!sendScheduled) {
            sendScheduled = true
            handler.postDelayed(sendRunnable, SEND_INTERVAL_MS)
        }
    }

    private fun send() {
        handler.removeCallbacks(sendRunnable)
        sendScheduled = false
        GBApplication.deviceService(device).onSendConfiguration(PREF_QCY_EQUALIZER_BASE)
    }

    private fun formatGain(gain: Int): String = if (gain > 0) "+$gain" else gain.toString()

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        private const val SEND_INTERVAL_MS = 200L

        // The spatial preset has the same curve as the default preset
        private val BASES = QcyEqPreset.entries - QcyEqPreset.CUSTOM - QcyEqPreset.SPATIAL
    }
}
