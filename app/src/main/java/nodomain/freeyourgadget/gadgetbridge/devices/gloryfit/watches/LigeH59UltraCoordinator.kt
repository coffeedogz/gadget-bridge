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
package nodomain.freeyourgadget.gadgetbridge.devices.gloryfit.watches

import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettings
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsScreen
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCardAction
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.gloryfit.GloryFitCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import java.util.regex.Pattern

/**
 * Device coordinator for the LIGE H59 Ultra screenless fitness band (GloryFit BLE protocol).
 */
class LigeH59UltraCoordinator : GloryFitCoordinator() {
    override fun getManufacturer(): String = "LIGE"

    override fun getSupportedDeviceName(): Pattern =
        Pattern.compile("^H59 Ultra( *\\(ID-[0-9A-F]{4}\\))?$", Pattern.CASE_INSENSITIVE)

    override fun getDeviceNameResource(): Int = R.string.devicetype_lige_h59_ultra

    override fun getDefaultIconResource(): Int = R.drawable.ic_device_miband

    override fun getDeviceKind(device: GBDevice): DeviceCoordinator.DeviceKind =
        DeviceCoordinator.DeviceKind.FITNESS_BAND

    override fun supportsMusicInfo(device: GBDevice): Boolean = false

    override fun getCannedRepliesSlotCount(device: GBDevice): Int = 0

    override fun getContactsSlotCount(device: GBDevice): Int = 0

    override fun supportsWeather(device: GBDevice): Boolean = false

    override fun supportsAppNotifications(device: GBDevice): Boolean = false

    override fun supportsCallControl(device: GBDevice): Boolean = false

    override fun supportsNotificationVibrationPatterns(device: GBDevice): Boolean = false

    override fun supportsNotificationVibrationRepetitionPatterns(device: GBDevice): Boolean = false

    override fun getSupportedDeviceSpecificExperimentalSettings(device: GBDevice): IntArray? = null

    override fun getSupportedLanguageSettings(device: GBDevice): Array<String>? = null

    override fun getCustomActions(): List<DeviceCardAction> = emptyList()

    override fun getDeviceSpecificSettings(device: GBDevice): DeviceSpecificSettings {
        val deviceSpecificSettings = DeviceSpecificSettings()
        val health = deviceSpecificSettings.addRootScreen(DeviceSpecificSettingsScreen.HEALTH)
        health.add(R.xml.devicesettings_heartrate_automatic_enable)
        health.add(R.xml.devicesettings_heartrate_alerts)
        if (supportsSpo2(device)) {
            health.add(R.xml.devicesettings_spo2)
        }
        health.add(R.xml.devicesettings_inactivity_dnd)
        return deviceSpecificSettings
    }
}
