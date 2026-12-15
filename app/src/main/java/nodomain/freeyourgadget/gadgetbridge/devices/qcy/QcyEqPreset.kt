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

import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.LabeledEntry

/** An equalizer filter. [gain] and [q] are multiplied by 100. */
data class QcyEqBand(val frequency: Int, val gain: Int, val q: Int, val type: Int = 0)

/** The earbuds do not store the curves of the presets, so each preset includes its [bands]. */
enum class QcyEqPreset(val code: Int, override val label: Int, val bands: List<QcyEqBand>) : LabeledEntry {
    DEFAULT(
        0x01, R.string.pref_default,
        listOf(
            QcyEqBand(30, 0, 70, TYPE_BASE), QcyEqBand(220, -800, 100), QcyEqBand(900, -200, 150),
            QcyEqBand(2800, 400, 100), QcyEqBand(12000, 300, 80), QcyEqBand(5300, -300, 200),
        ),
    ),
    POP(
        0x02, R.string.nothing_equalizer_pop,
        listOf(
            QcyEqBand(30, 0, 40, TYPE_BASE), QcyEqBand(220, -800, 100), QcyEqBand(2800, 350, 100),
            QcyEqBand(12000, 300, 80), QcyEqBand(5300, -300, 200), QcyEqBand(60, -300, 50),
        ),
    ),
    HEAVY_BASS(
        0x03, R.string.qcy_equalizer_heavy_bass,
        listOf(
            QcyEqBand(30, 0, 70, TYPE_BASE), QcyEqBand(220, -800, 100), QcyEqBand(2800, 100, 100),
            QcyEqBand(12000, 800, 80), QcyEqBand(5300, -500, 200), QcyEqBand(60, 500, 60),
        ),
    ),
    ROCK(
        0x04, R.string.nothing_equalizer_rock,
        listOf(
            QcyEqBand(30, 0, 70, TYPE_BASE), QcyEqBand(220, -1000, 100), QcyEqBand(2800, 200, 100),
            QcyEqBand(12000, 300, 80), QcyEqBand(5300, -100, 200), QcyEqBand(60, 300, 60),
        ),
    ),
    SOFT(
        0x05, R.string.pref_title_equalizer_soft,
        listOf(
            QcyEqBand(30, 0, 40, TYPE_BASE), QcyEqBand(220, -800, 100), QcyEqBand(2800, 100, 100),
            QcyEqBand(12000, 100, 80), QcyEqBand(5300, -300, 200), QcyEqBand(60, -200, 50),
        ),
    ),
    CLASSIC(
        0x06, R.string.soundcore_equalizer_preset_classic,
        listOf(
            QcyEqBand(30, 0, 70, TYPE_BASE), QcyEqBand(220, -500, 100), QcyEqBand(2800, 100, 100),
            QcyEqBand(12000, 100, 80), QcyEqBand(5300, -500, 200), QcyEqBand(60, 200, 60),
        ),
    ),
    SPATIAL(0x0A, R.string.nothing_prefs_spatial_audio_title, DEFAULT.bands),

    /** See [QcyCustomEq]. */
    CUSTOM(0x80, R.string.custom, emptyList()),
    ;

    companion object {
        fun fromCode(code: Int): QcyEqPreset? = entries.find { it.code == code }

        fun fromPreference(value: String?): QcyEqPreset =
            entries.find { it.name.equals(value, ignoreCase = true) } ?: DEFAULT
    }
}

private const val TYPE_BASE = 0x04
