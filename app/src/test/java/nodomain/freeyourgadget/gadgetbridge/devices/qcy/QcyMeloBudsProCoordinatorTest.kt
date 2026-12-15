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

import android.bluetooth.BluetoothAdapter
import android.os.Looper
import android.util.SparseArray
import android.view.ContextThemeWrapper
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import io.mockk.every
import io.mockk.mockk
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.SettingsRenderHost
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.ActionSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingRenderer
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.GroupSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.ListEntry
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.ListSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.SeekBarSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.SwitchSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.TextSetting
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.DeviceHelper
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

class QcyMeloBudsProCoordinatorTest : TestBase() {
    private val address = "00:11:22:33:44:55"
    private val device = GBDevice(address, "QCY MeloBuds Pro", null, null, DeviceType.QCY_MELOBUDS_PRO)
    private val coordinator = QcyMeloBudsProCoordinator()

    @Test
    fun recognizedByManufacturerData() {
        // The Bluetooth addresses at the end of the captured data are replaced
        assertTrue(isMeloBudsPro("4d4a6b806e636300000000000000000000000000000000"))
        assertTrue(isMeloBudsPro("4d4a"))
    }

    @Test
    fun otherManufacturerDataIsIgnored() {
        assertFalse(QcyMeloBudsProCoordinator.isMeloBudsPro(null))
        assertFalse(isMeloBudsPro(""))
        assertFalse(isMeloBudsPro("4d"))
        assertFalse(isMeloBudsPro("4a4d6b806e6363"))
    }

    private fun isMeloBudsPro(hex: String): Boolean =
        QcyMeloBudsProCoordinator.isMeloBudsPro(GB.hexStringToByteArray(hex))

    private fun candidate(companyId: Int): GBDeviceCandidate {
        val manufacturerData = SparseArray<ByteArray>()
        manufacturerData.put(companyId, GB.hexStringToByteArray("4d4a6b806e636300000000000000000000000000000000"))
        val bluetoothDevice = BluetoothAdapter.getDefaultAdapter().getRemoteDevice(address)
        return GBDeviceCandidate(bluetoothDevice, 0, null, manufacturerData)
    }

    /** Also fails if another coordinator claims the earbuds first. */
    @Test
    fun discoveredWithoutName() {
        val candidate = candidate(0x521C)
        assertEquals(DeviceType.QCY_MELOBUDS_PRO, DeviceHelper.getInstance().resolveDeviceType(candidate, false))
        assertFalse(coordinator.supports(candidate(0x1C52)))

        assertEquals("QCY MeloBuds Pro", coordinator.createDevice(candidate, DeviceType.QCY_MELOBUDS_PRO).name)
    }

    @Test
    fun knownNameIsKept() {
        val candidate = candidate(0x521C)
        shadowOf(candidate.device).setName("My earbuds")
        candidate.refreshNameIfUnknown()

        assertEquals("My earbuds", coordinator.createDevice(candidate, DeviceType.QCY_MELOBUDS_PRO).name)
    }

    private fun settings(): List<DeviceSetting> = leaves(coordinator.getDeviceSettings(device).items)
        .filter { it is SwitchSetting || it is ListSetting || it is SeekBarSetting || it is TextSetting }

    private fun leaves(settings: List<DeviceSetting>): List<DeviceSetting> =
        settings.flatMap { if (it is GroupSetting) leaves(it.children) else listOf(it) }

    /** Keys and values are stored on the phone, so changing one of them loses the setting of existing users. */
    @Test
    fun storedKeysAndValuesAreStable() {
        val touchActions = setOf(
            "none", "play_pause", "previous", "next", "voice_assistant", "volume_up", "volume_down", "game_mode",
            "noise_control",
        )
        val listValues = mapOf(
            "qcy_noise_mode" to setOf("noise_cancelling", "off", "transparency"),
            "qcy_noise_scene" to setOf("adaptive", "indoor", "commuting", "noisy", "anti_wind"),
            "qcy_eq_preset" to setOf(
                "default", "pop", "heavy_bass", "rock", "soft", "classic", "spatial", "custom",
            ),
            "qcy_beep_volume" to setOf("low", "medium", "high", "maximum"),
            "qcy_touch_single_left" to touchActions,
            "qcy_touch_single_right" to touchActions,
            "qcy_touch_double_left" to touchActions,
            "qcy_touch_double_right" to touchActions,
            "qcy_touch_triple_left" to touchActions,
            "qcy_touch_triple_right" to touchActions,
            "qcy_wear_music" to setOf("off", "pause_resume", "pause", "pause_resume_both"),
            "qcy_power_timer" to setOf("off", "minutes_15", "minutes_30", "minutes_60", "minutes_90", "custom"),
            "qcy_power_off_on_disconnect" to setOf("minutes_5", "minutes_10", "minutes_30", "minutes_60", "never"),
        )
        val otherKeys = listOf(
            "qcy_noise_level", "qcy_voice_focus", "qcy_transparency_level", "qcy_balance", "qcy_game_mode", "qcy_ldac",
            "qcy_wear_detection", "qcy_wear_noise_control", "qcy_sleeping_mode", "qcy_dual_connection",
            "qcy_name", "qcy_power_timer_custom",
        )

        // Sorted lists, to notice a key that is used twice
        assertEquals((listValues.keys + otherKeys).sorted(), settings().map { it.key }.sorted())
        assertEquals(
            listValues,
            settings().filterIsInstance<ListSetting>().associate { setting ->
                setting.key to setting.entries.map { (it as ListEntry.Res).value }.toSet()
            },
        )
    }

    @Test
    fun noiseControlSettingsAreShownWhenTheyApply() {
        assertEquals(emptySet<String>(), visibleNoiseSettings(null))
        assertEquals(emptySet<String>(), visibleNoiseSettings("off", scene = "indoor"))

        assertEquals(setOf("qcy_noise_scene"), visibleNoiseSettings("noise_cancelling"))
        assertEquals(setOf("qcy_noise_scene"), visibleNoiseSettings("noise_cancelling", scene = "anti_wind"))
        for (scene in listOf("indoor", "commuting", "noisy")) {
            assertEquals(
                setOf("qcy_noise_scene", "qcy_noise_level"),
                visibleNoiseSettings("noise_cancelling", scene = scene),
            )
        }

        assertEquals(setOf("qcy_voice_focus", "qcy_transparency_level"), visibleNoiseSettings("transparency"))
        assertEquals(setOf("qcy_voice_focus"), visibleNoiseSettings("transparency", voiceFocus = true))
    }

    private fun visibleNoiseSettings(mode: String?, scene: String? = null, voiceFocus: Boolean = false): Set<String> {
        val sharedPrefs = GBApplication.getDeviceSpecificSharedPrefs(address)
        sharedPrefs.edit().clear()
            .putString("qcy_noise_mode", mode)
            .putString("qcy_noise_scene", scene)
            .putBoolean("qcy_voice_focus", voiceFocus)
            .commit()
        val prefs = Prefs(sharedPrefs)
        return settings().filter { it.visibleWhen?.invoke(prefs) == true }.map { it.key }.toSet()
    }

    @Test
    fun customMinutesAreOnlyShownForACustomTimer() {
        val sharedPrefs = GBApplication.getDeviceSpecificSharedPrefs(address)
        val setting = settings().single { it.key == "qcy_power_timer_custom" }
        for ((timer, visible) in mapOf(null to false, "off" to false, "minutes_15" to false, "custom" to true)) {
            sharedPrefs.edit().putString("qcy_power_timer", timer).commit()
            assertEquals(timer, visible, setting.visibleWhen!!(Prefs(sharedPrefs)))
        }
    }

    @Test
    fun resetIsSent() {
        val reset = leaves(coordinator.getDeviceSettings(device).items).filterIsInstance<ActionSetting>()
            .single { it.key == "qcy_reset" }
        assertTrue(reset.confirmationMessage != 0)

        while (shadowOf(app).nextStartedService != null) {
            // Ignore what was started before
        }
        reset.onClick!!(context, device)
        assertEquals("qcy_reset", shadowOf(app).nextStartedService.getStringExtra(DeviceService.EXTRA_CONFIG))
    }

    @Test
    fun pairingAndPowerOff() {
        assertEquals(DeviceCoordinator.BONDING_STYLE_NONE, coordinator.bondingStyle)
        assertTrue(coordinator.supportsPowerOff(device))
    }

    /** A wrong text or icon only fails when the settings are shown. */
    @Test
    fun settingsScreenCanBeShown() {
        val themedContext = ContextThemeWrapper(context, R.style.GadgetbridgeTheme)
        val preferenceManager = PreferenceManager(themedContext)
        preferenceManager.sharedPreferencesName = "qcy_settings_screen_test"
        val screen = preferenceManager.createPreferenceScreen(themedContext)
        // Like PreferenceFragmentCompat.setPreferenceScreen, needed to find the dependencies
        preferenceManager.setPreferences(screen)
        val host = mockk<SettingsRenderHost>(relaxed = true)
        every { host.context } returns themedContext
        every { host.device } returns device

        DeviceSettingRenderer.render(
            coordinator.getDeviceSettings(device).items,
            screen,
            Prefs(preferenceManager.sharedPreferences!!),
            host,
        ).run()

        for (setting in settings()) {
            val preference = screen.findPreference<Preference>(setting.key)
            assertNotNull(setting.key, preference)
            assertFalse(setting.key, preference!!.title.isNullOrEmpty())
        }

        // The minutes are asked when a custom timer is selected
        val dialogs = mutableListOf<String>()
        preferenceManager.setOnDisplayPreferenceDialogListener { dialogs.add(it.key) }
        val timer = screen.findPreference<Preference>("qcy_power_timer")!!
        for ((value, expected) in listOf("minutes_15" to emptyList(), "custom" to listOf("qcy_power_timer_custom"))) {
            timer.onPreferenceChangeListener!!.onPreferenceChange(timer, value)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(value, expected, dialogs)
        }
    }

    @Test
    fun quickControls() {
        assertEquals(listOf("qcy_noise_mode", "qcy_game_mode"), coordinator.getQuickControls(device).map { it.id })
    }
}
