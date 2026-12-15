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
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.LabeledEntry

enum class QcyTouchGesture(val code: Int, val preferenceKey: String) {
    SINGLE_LEFT(0x01, DeviceSettingsPreferenceConst.PREF_QCY_TOUCH_SINGLE_LEFT),
    SINGLE_RIGHT(0x02, DeviceSettingsPreferenceConst.PREF_QCY_TOUCH_SINGLE_RIGHT),
    DOUBLE_LEFT(0x03, DeviceSettingsPreferenceConst.PREF_QCY_TOUCH_DOUBLE_LEFT),
    DOUBLE_RIGHT(0x04, DeviceSettingsPreferenceConst.PREF_QCY_TOUCH_DOUBLE_RIGHT),
    TRIPLE_LEFT(0x05, DeviceSettingsPreferenceConst.PREF_QCY_TOUCH_TRIPLE_LEFT),
    TRIPLE_RIGHT(0x06, DeviceSettingsPreferenceConst.PREF_QCY_TOUCH_TRIPLE_RIGHT),
    ;

    companion object {
        fun fromCode(code: Int): QcyTouchGesture? = entries.find { it.code == code }

        fun fromPreferenceKey(key: String): QcyTouchGesture? = entries.find { it.preferenceKey == key }
    }
}

enum class QcyTouchAction(val code: Int, override val label: Int) : LabeledEntry {
    NONE(0x00, R.string.none),
    PLAY_PAUSE(0x01, R.string.moondrop_touch_action_play_pause),
    PREVIOUS(0x02, R.string.pref_media_previous),
    NEXT(0x03, R.string.pref_media_next),
    VOICE_ASSISTANT(0x04, R.string.pref_title_touch_voice_assistant),
    VOLUME_UP(0x05, R.string.qhybrid_button_function_volume_up),
    VOLUME_DOWN(0x06, R.string.qhybrid_button_function_volume_down),
    GAME_MODE(0x07, R.string.prefs_game_mode),
    NOISE_CONTROL(0x0B, R.string.pref_switch_noise_control),
    ;

    companion object {
        fun fromCode(code: Int): QcyTouchAction? = entries.find { it.code == code }

        fun fromPreference(value: String?): QcyTouchAction =
            entries.find { it.name.equals(value, ignoreCase = true) } ?: NONE
    }
}

/** What happens to the music when the earbuds are taken out and put back in. */
enum class QcyWearMusic(val code: Int, override val label: Int) : LabeledEntry {
    OFF(0x00, R.string.off),
    PAUSE_RESUME(0x01, R.string.qcy_wear_music_pause_resume),
    PAUSE(0x02, R.string.qcy_wear_music_pause),
    PAUSE_RESUME_BOTH(0x03, R.string.qcy_wear_music_pause_resume_both),
    ;

    companion object {
        fun fromCode(code: Int): QcyWearMusic? = entries.find { it.code == code }

        fun fromPreference(value: String?): QcyWearMusic =
            entries.find { it.name.equals(value, ignoreCase = true) } ?: PAUSE_RESUME
    }
}

enum class QcyBeepVolume(val code: Int, override val label: Int) : LabeledEntry {
    LOW(0x04, R.string.low),
    MEDIUM(0x06, R.string.medium_amount),
    HIGH(0x08, R.string.high),
    MAXIMUM(0x0A, R.string.hr_maximum),
    ;

    companion object {
        fun fromCode(code: Int): QcyBeepVolume? = entries.find { it.code == code }

        fun fromPreference(value: String?): QcyBeepVolume =
            entries.find { it.name.equals(value, ignoreCase = true) } ?: HIGH
    }
}

/** Turns the earbuds off after some time. [minutes] is null if the timer is off, or has another duration. */
enum class QcyPowerTimer(val minutes: Int?, override val label: Int) : LabeledEntry {
    OFF(null, R.string.off),
    MINUTES_15(15, R.string.minutes_15),
    MINUTES_30(30, R.string.minutes_30),
    MINUTES_60(60, R.string.minutes_60),
    MINUTES_90(90, R.string.minutes_90),
    CUSTOM(null, R.string.custom),
    ;

    companion object {
        const val CUSTOM_MAX_DIGITS = 3
        const val CUSTOM_DEFAULT_MINUTES = "120"

        fun fromMinutes(minutes: Int?): QcyPowerTimer =
            if (minutes == null) OFF else entries.find { it.minutes == minutes } ?: CUSTOM

        fun fromPreference(value: String?): QcyPowerTimer =
            entries.find { it.name.equals(value, ignoreCase = true) } ?: OFF
    }
}

/** Turns the earbuds off some time after they disconnect. [minutes] is null if they stay on. */
enum class QcyDisconnectPowerOff(val minutes: Int?, override val label: Int) : LabeledEntry {
    MINUTES_5(5, R.string.minutes_5),
    MINUTES_10(10, R.string.minutes_10),
    MINUTES_30(30, R.string.minutes_30),
    MINUTES_60(60, R.string.minutes_60),
    NEVER(null, R.string.never),
    ;

    companion object {
        fun fromMinutes(minutes: Int?): QcyDisconnectPowerOff? = entries.find { it.minutes == minutes }

        fun fromPreference(value: String?): QcyDisconnectPowerOff =
            entries.find { it.name.equals(value, ignoreCase = true) } ?: MINUTES_5
    }
}
