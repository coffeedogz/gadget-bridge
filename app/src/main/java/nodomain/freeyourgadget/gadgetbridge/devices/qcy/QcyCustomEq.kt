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
package nodomain.freeyourgadget.gadgetbridge.devices.qcy

import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst

/** The bands that the user can change. They are the same as in the official app. */
enum class QcyEqSlider(val frequency: Int, val preferenceKey: String) {
    HZ_31(31, DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_BAND_31),
    HZ_62(62, DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_BAND_62),
    HZ_125(125, DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_BAND_125),
    HZ_250(250, DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_BAND_250),
    HZ_500(500, DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_BAND_500),
    HZ_1000(1000, DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_BAND_1000),
    HZ_2000(2000, DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_BAND_2000),
    HZ_4000(4000, DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_BAND_4000),
    HZ_8000(8000, DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_BAND_8000),
    HZ_16000(16000, DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_BAND_16000),
    ;

    val label: String
        get() = if (frequency < 1000) frequency.toString() else "${frequency / 1000}k"
}

/**
 * A custom equalizer curve: the curve of a preset, plus a filter for each changed band.
 *
 * @param base the preset that the curve is based on
 * @param gains the gain in dB of each changed band. A band that is not included does not change the preset.
 * @param masterGain the overall gain in dB, multiplied by 100
 */
data class QcyCustomEq(val base: QcyEqPreset, val gains: Map<QcyEqSlider, Int>, val masterGain: Int) {
    val bands: List<QcyEqBand>
        get() = QcyEqSlider.entries.mapNotNull { slider ->
            gains[slider]?.takeIf { it != 0 }?.let { QcyEqBand(slider.frequency, it * 100, SLIDER_Q, TYPE_SLIDER) }
        } + base.bands.sortedBy { it.frequency }

    companion object {
        const val GAIN_MIN = -10
        const val GAIN_MAX = 10
        const val MASTER_GAIN_MIN = -12
        const val MASTER_GAIN_MAX = 0

        private const val SLIDER_Q = 100
        private const val TYPE_SLIDER = 0xFF

        /** Returns null if the curve has bands that the user interface can not show. */
        fun fromBands(bands: List<QcyEqBand>, masterGain: Int): QcyCustomEq? {
            val (sliderBands, baseBands) = bands.partition { it.type == TYPE_SLIDER }
            val base = QcyEqPreset.entries.find {
                it.bands.isNotEmpty() && it.bands.toSet() == baseBands.toSet()
            } ?: return null

            val gains = sliderBands.associate { band ->
                val slider = QcyEqSlider.entries.find { it.frequency == band.frequency } ?: return null
                slider to Math.round(band.gain / 100f)
            }
            return QcyCustomEq(base, gains, masterGain)
        }
    }
}
