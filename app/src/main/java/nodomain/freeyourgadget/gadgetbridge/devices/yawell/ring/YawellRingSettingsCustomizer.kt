/*  Copyright (C) 2026 Gadgetbridge contributors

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
package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import androidx.preference.ListPreference
import androidx.preference.Preference
import kotlinx.parcelize.Parcelize
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsCustomizer
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsHandler
import nodomain.freeyourgadget.gadgetbridge.util.Prefs

/**
 * Adds a "Find phone" choice to the button actions. The action lists are shared with other
 * devices, so the entry is only appended here, for Yawell devices that have a button.
 */
@Parcelize
class YawellRingSettingsCustomizer : DeviceSpecificSettingsCustomizer {

    override fun onPreferenceChange(preference: Preference, handler: DeviceSpecificSettingsHandler) {
    }

    override fun getPreferenceKeysWithSummary(): Set<String> = emptySet()

    override fun customizeSettings(handler: DeviceSpecificSettingsHandler, prefs: Prefs, rootKey: String?) {
        for (key in BUTTON_ACTION_KEYS) {
            val pref = handler.findPreference<ListPreference>(key) ?: continue
            val value = YawellRingConstants.PREF_BUTTON_ACTION_SELECTION_FIND_PHONE
            if (pref.entryValues.contains(value)) continue
            pref.entries = pref.entries + pref.context.getString(R.string.menuitem_findphone)
            pref.entryValues = pref.entryValues + value
        }
    }

    companion object {
        private val BUTTON_ACTION_KEYS = listOf(
            "button_single_press_action_selection",
            "button_double_press_action_selection",
            "button_triple_press_action_selection",
        )
    }
}
