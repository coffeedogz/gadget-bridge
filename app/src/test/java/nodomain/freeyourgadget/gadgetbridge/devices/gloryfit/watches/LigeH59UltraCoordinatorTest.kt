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
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsScreen
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.regex.Pattern

class LigeH59UltraCoordinatorTest : TestBase() {
    private val coordinator = LigeH59UltraCoordinator()
    private val device = GBDevice("78:02:B7:77:33:F6", "H59 Ultra", null, null, DeviceType.LIGE_H59_ULTRA)

    @Test
    fun testMetadata() {
        assertEquals("LIGE", coordinator.manufacturer)
        assertEquals(DeviceCoordinator.DeviceKind.FITNESS_BAND, coordinator.getDeviceKind(device))
        assertEquals(R.string.devicetype_lige_h59_ultra, coordinator.deviceNameResource)
        assertEquals(R.drawable.ic_device_miband, coordinator.defaultIconResource)
    }

    @Test
    fun testSupportedAndDisabledCapabilities() {
        // Core sensor, tracking & vibration-motor capabilities retained
        assertTrue(coordinator.supportsDataFetching(device))
        assertTrue(coordinator.supportsActivityTracking(device))
        assertTrue(coordinator.supportsHeartRateMeasurement(device))
        assertTrue(coordinator.supportsSpo2(device))
        assertTrue(coordinator.supportsRemSleep(device))
        assertTrue(coordinator.supportsAwakeSleep(device))
        assertTrue(coordinator.addBatteryPollingSettings())
        assertTrue(coordinator.supportsPhoneCalls(device))
        assertTrue(coordinator.supportsFindDevice(device))
        assertEquals(3, coordinator.getAlarmSlotCount(device))

        // Screen / display / interactive watch-only capabilities disabled
        assertFalse(coordinator.supportsAppNotifications(device))
        assertFalse(coordinator.supportsCallControl(device))
        assertFalse(coordinator.supportsSmsReply(device))
        assertFalse(coordinator.supportsWeather(device))
        assertFalse(coordinator.supportsMusicInfo(device))
        assertFalse(coordinator.supportsNotificationVibrationPatterns(device))
        assertFalse(coordinator.supportsNotificationVibrationRepetitionPatterns(device))
        assertEquals(0, coordinator.getContactsSlotCount(device))
        assertEquals(0, coordinator.getCannedRepliesSlotCount(device))
        assertNull(coordinator.getSupportedLanguageSettings(device))
        assertNull(coordinator.getSupportedDeviceSpecificExperimentalSettings(device))
        assertTrue(coordinator.customActions.isEmpty())

        val settings = coordinator.getDeviceSpecificSettings(device)
        assertEquals(listOf(DeviceSpecificSettingsScreen.HEALTH.xml), settings.rootScreens)
        assertEquals(
            listOf(
                DeviceSpecificSettingsScreen.HEALTH.xml,
                R.xml.devicesettings_heartrate_automatic_enable,
                R.xml.devicesettings_heartrate_alerts,
                R.xml.devicesettings_spo2,
                R.xml.devicesettings_inactivity_dnd,
            ),
            settings.getScreen(DeviceSpecificSettingsScreen.HEALTH.key)
        )
    }

    @Test
    fun testSupportedDeviceNamePattern() {
        val method = LigeH59UltraCoordinator::class.java.getDeclaredMethod("getSupportedDeviceName")
        method.isAccessible = true
        val pattern = method.invoke(coordinator) as Pattern
        assertTrue(pattern.matcher("H59 Ultra").matches())
        assertTrue(pattern.matcher("h59 ultra").matches())
        assertTrue(pattern.matcher("H59 Ultra(ID-33F6)").matches())
        assertTrue(pattern.matcher("H59 Ultra (ID-33F6)").matches())

        assertFalse(pattern.matcher("H59MAX_8502").matches())
        assertFalse(pattern.matcher("H59_1234").matches())
        assertFalse(pattern.matcher("H59").matches())
    }
}
