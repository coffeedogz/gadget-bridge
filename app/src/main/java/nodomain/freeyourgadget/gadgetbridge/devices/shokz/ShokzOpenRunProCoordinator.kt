/*  Copyright (C) 2026 xz05753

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
package nodomain.freeyourgadget.gadgetbridge.devices.shokz

import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingsScope
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingsSpec
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.deviceSettings
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractBLClassicDeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.devices.shokz.ShokzOpenRunProSupport
import java.util.regex.Pattern

class ShokzOpenRunProCoordinator : AbstractBLClassicDeviceCoordinator() {
    override fun getSupportedDeviceName(): Pattern? {
        return Pattern.compile("^OpenRun Pro by Shokz$")
    }

    override fun getDeviceNameResource(): Int {
        return R.string.devicetype_shokz_openrun_pro
    }

    override fun getManufacturer(): String {
        return "Shokz"
    }

    override fun getDefaultIconResource(): Int {
        return R.drawable.ic_device_headphones
    }

    override fun getDeviceKind(device: GBDevice): DeviceCoordinator.DeviceKind {
        return DeviceCoordinator.DeviceKind.HEADPHONES
    }

    override fun createDeviceSupport(device: GBDevice): DeviceSupport {
        return ShokzOpenRunProSupport()
    }

    override fun getDeviceSettings(device: GBDevice): DeviceSettingsSpec {
        return deviceSettings {
            category(key = "pref_shokz_orp_category_media", titleText = "Media") {
                testPacket(ShokzOpenRunProSupport.PREF_MEDIA_PLAY, "Play")
                testPacket(ShokzOpenRunProSupport.PREF_MEDIA_PAUSE, "Pause")
                testPacket(ShokzOpenRunProSupport.PREF_MEDIA_NEXT, "Next")
                testPacket(ShokzOpenRunProSupport.PREF_MEDIA_PREVIOUS, "Previous")
            }
            category(key = "pref_shokz_orp_category_volume", titleText = "Volume") {
                testPacket(ShokzOpenRunProSupport.PREF_VOLUME_OFF, "Off")
                testPacket(ShokzOpenRunProSupport.PREF_VOLUME_LOW, "Low")
                testPacket(ShokzOpenRunProSupport.PREF_VOLUME_MEDIUM, "Medium")
                testPacket(ShokzOpenRunProSupport.PREF_VOLUME_HIGH, "High")
                testPacket(ShokzOpenRunProSupport.PREF_VOLUME_MAX, "Max")
            }
            category(key = "pref_shokz_orp_category_language", titleText = "Language") {
                testPacket(ShokzOpenRunProSupport.PREF_LANGUAGE_ENGLISH, "English")
                testPacket(ShokzOpenRunProSupport.PREF_LANGUAGE_CHINESE, "Chinese")
                testPacket(ShokzOpenRunProSupport.PREF_LANGUAGE_JAPANESE, "Japanese")
                testPacket(ShokzOpenRunProSupport.PREF_LANGUAGE_KOREAN, "Korean")
            }
            category(key = "pref_shokz_orp_category_mode", titleText = "Mode") {
                testPacket(ShokzOpenRunProSupport.PREF_MODE_STANDARD, "Standard mode")
                testPacket(ShokzOpenRunProSupport.PREF_MODE_BOOSTER, "Booster mode")
            }
            category(key = "pref_shokz_orp_category_multipoint", titleText = "Multipoint") {
                testPacket(ShokzOpenRunProSupport.PREF_MULTIPOINT_DISABLE, "Disable")
                testPacket(ShokzOpenRunProSupport.PREF_MULTIPOINT_ENABLE, "Enable")
            }
            category(key = "pref_shokz_orp_category_unknown", titleText = "Get data") {
                testPacket(ShokzOpenRunProSupport.PREF_BATTERY_STATUS, "Battery")
                testPacket(ShokzOpenRunProSupport.PREF_UNKNOWN_7004, "Unknown 0x7004")
                testPacket(ShokzOpenRunProSupport.PREF_UNKNOWN_7006, "Unknown 0x7006")
                testPacket(ShokzOpenRunProSupport.PREF_UNKNOWN_7007, "Unknown 0x7007")
                testPacket(ShokzOpenRunProSupport.PREF_UNKNOWN_7009, "Unknown 0x7009")
                testPacket(ShokzOpenRunProSupport.PREF_UNKNOWN_700D, "Unknown 0x700d")
                testPacket(ShokzOpenRunProSupport.PREF_UNKNOWN_7010, "Unknown 0x7010")
                testPacket(ShokzOpenRunProSupport.PREF_UNKNOWN_7012, "Unknown 0x7012")
            }
        }
    }

    private fun DeviceSettingsScope.testPacket(key: String, title: String) {
        action(
            key = key,
            titleText = title,
            onClick = { _, device ->
                if (device == null) {
                    false
                } else {
                    GBApplication.deviceService(device).onSendConfiguration(key)
                    true
                }
            },
        )
    }
}
