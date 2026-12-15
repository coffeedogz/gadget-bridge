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

enum class QcyNoiseMode(val code: Int, override val label: Int) : LabeledEntry {
    NOISE_CANCELLING(0x01, R.string.prefs_active_noise_cancelling),
    OFF(0x02, R.string.off),
    TRANSPARENCY(0x03, R.string.prefs_active_noise_cancelling_transparency),
    ;

    companion object {
        fun fromCode(code: Int): QcyNoiseMode? = entries.find { it.code == code }

        fun fromPreference(value: String?): QcyNoiseMode =
            entries.find { it.name.equals(value, ignoreCase = true) } ?: OFF
    }
}

/** Noise cancelling profiles. Only some of them have an adjustable level. */
enum class QcyNoiseScene(val code: Int, override val label: Int, val hasLevel: Boolean) : LabeledEntry {
    ADAPTIVE(0x05, R.string.prefs_active_noise_cancelling_adaptive, false),
    INDOOR(0x01, R.string.prefs_active_noise_cancelling_indoor, true),
    COMMUTING(0x02, R.string.qcy_noise_scene_commuting, true),
    NOISY(0x03, R.string.qcy_noise_scene_noisy, true),
    ANTI_WIND(0x04, R.string.sennheiser_momentum_3_noise_control_anti_wind, false),
    ;

    companion object {
        fun fromCode(code: Int): QcyNoiseScene? = entries.find { it.code == code }

        fun fromPreference(value: String?): QcyNoiseScene =
            entries.find { it.name.equals(value, ignoreCase = true) } ?: ADAPTIVE
    }
}
