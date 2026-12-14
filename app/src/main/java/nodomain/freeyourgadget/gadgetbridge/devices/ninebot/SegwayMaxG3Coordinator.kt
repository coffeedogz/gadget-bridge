/*  Copyright (C) 2026 Yeia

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
package nodomain.freeyourgadget.gadgetbridge.devices.ninebot

import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingsSpec
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.components.enumList
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.deviceSettings
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.devices.ninebot.NinebotAcceleration
import nodomain.freeyourgadget.gadgetbridge.service.devices.ninebot.NinebotModel
import java.util.regex.Pattern

/**
 * Segway eKickScooter MAX G3 / G3 Plus with the classic Ninebot protocol (BLE name `1C` and twelve
 * more characters). Speaks the same encrypted protocol as the F2 Pro, but with other board
 * addresses and registers (see [NinebotModel.MaxG3]).
 *
 * The scooter has no register based lock; it is switched on and off with vehicle action commands
 * of the BLE module that carry the `ident` authorization token of the official app, which has to
 * be entered in the device settings. Settings are only written while the scooter stands still.
 */
class SegwayMaxG3Coordinator : NinebotScooterCoordinator(NinebotModel.MaxG3) {
    override fun getSupportedDeviceName(): Pattern = Pattern.compile("^1C[0-9A-Z]{12}$")

    override fun getDeviceNameResource(): Int = R.string.devicetype_segway_max_g3

    override fun getDeviceSettings(device: GBDevice): DeviceSettingsSpec = deviceSettings {
        text(
            key = DeviceSettingsPreferenceConst.PREF_NINEBOT_IDENT,
            title = R.string.ninebot_ident_title,
            summary = R.string.ninebot_ident_summary,
            icon = R.drawable.ic_vpn_key,
            connectedOnly = false,
            maxLength = 32,
        )
        text(
            key = DeviceSettingsPreferenceConst.PREF_AUTH_KEY,
            title = R.string.ninebot_pairing_key_title,
            summary = R.string.ninebot_pairing_key_summary,
            icon = R.drawable.ic_vpn_key,
            connectedOnly = false,
            maxLength = 44,
        )

        switchSetting(
            key = DeviceSettingsPreferenceConst.PREF_NINEBOT_SEARCH,
            title = R.string.ninebot_search_title,
            summary = R.string.ninebot_search_summary,
            icon = R.drawable.ic_bluetooth_searching,
            connectedOnly = false,
        )
        switchSetting(
            key = DeviceSettingsPreferenceConst.PREF_NINEBOT_RANGE_DISPLAY,
            title = R.string.ninebot_range_display_title,
            summary = R.string.ninebot_range_display_summary,
            icon = R.drawable.ic_distance,
        )

        enumList<NinebotAcceleration>(
            key = DeviceSettingsPreferenceConst.PREF_NINEBOT_MODE,
            title = R.string.ninebot_acceleration_title,
            defaultValue = NinebotAcceleration.LEVEL_2,
            icon = R.drawable.ic_speed,
        )

        screen(
            key = "ninebot_status",
            title = R.string.ninebot_range_title,
            icon = R.drawable.ic_speed,
        ) {
            info(
                key = DeviceSettingsPreferenceConst.PREF_NINEBOT_RANGE,
                title = R.string.ninebot_range_title,
                icon = R.drawable.ic_distance,
            )
            info(
                key = DeviceSettingsPreferenceConst.PREF_NINEBOT_ODOMETER,
                title = R.string.ninebot_odometer_title,
                icon = R.drawable.ic_distance_total,
            )
            info(
                key = DeviceSettingsPreferenceConst.PREF_NINEBOT_TEMPERATURE,
                title = R.string.ninebot_temperature_title,
                icon = R.drawable.ic_thermometer,
            )
        }

        action(
            key = DeviceSettingsPreferenceConst.PREF_NINEBOT_POWER_ON,
            title = R.string.ninebot_power_on_title,
            summary = R.string.ninebot_power_on_summary,
            icon = R.drawable.ic_power_settings_new,
            onClick = { _, device ->
                GBApplication.deviceService(device).onSendConfiguration(DeviceSettingsPreferenceConst.PREF_NINEBOT_POWER_ON)
                true
            },
        )
        action(
            key = DeviceSettingsPreferenceConst.PREF_NINEBOT_POWER_OFF,
            title = R.string.ninebot_power_off_title,
            summary = R.string.ninebot_power_off_summary,
            icon = R.drawable.ic_power_settings_new,
            confirmationMessage = R.string.ninebot_power_off_summary,
            onClick = { _, device ->
                GBApplication.deviceService(device).onSendConfiguration(DeviceSettingsPreferenceConst.PREF_NINEBOT_POWER_OFF)
                true
            },
        )
    }
}
