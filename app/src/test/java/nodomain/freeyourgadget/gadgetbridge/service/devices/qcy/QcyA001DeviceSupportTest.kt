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
package nodomain.freeyourgadget.gadgetbridge.service.devices.qcy

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.GroupSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.ListSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.SeekBarSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.SwitchSetting
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder
import nodomain.freeyourgadget.gadgetbridge.service.btle.actions.NotifyAction
import nodomain.freeyourgadget.gadgetbridge.service.btle.actions.ReadAction
import nodomain.freeyourgadget.gadgetbridge.service.btle.actions.RequestMtuAction
import nodomain.freeyourgadget.gadgetbridge.service.btle.actions.SetDeviceStateAction
import nodomain.freeyourgadget.gadgetbridge.service.btle.actions.WriteAction
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Values go through the real Bluetooth callbacks, and the queued actions are inspected instead of sent. */
class QcyA001DeviceSupportTest : TestBase() {
    private val device = GBDevice("00:11:22:33:44:55", "QCY MeloBuds Pro", null, null, DeviceType.QCY_MELOBUDS_PRO)
    private val builders = mutableListOf<TransactionBuilder>()
    private val requestedMtus = mutableListOf<Int>()
    private val notificationStates = mutableListOf<Boolean>()
    private val characteristics = listOf(WRITE, NOTIFY, FIRMWARE, BATTERY, TOUCH).associateWith {
        BluetoothGattCharacteristic(
            UUIDS.getValue(it),
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_WRITE,
            BluetoothGattCharacteristic.PERMISSION_READ,
        )
    }
    private val gatt = mockk<BluetoothGatt>()
    private lateinit var support: QcyA001DeviceSupport
    private lateinit var prefs: SharedPreferences

    override fun setUp() {
        super.setUp()

        val service = BluetoothGattService(
            QcyA001Protocol.UUID_SERVICE,
            BluetoothGattService.SERVICE_TYPE_PRIMARY,
        )
        characteristics.values.forEach { service.addCharacteristic(it) }
        every { gatt.services } returns listOf(service)
        every { gatt.requestMtu(capture(requestedMtus)) } returns true
        // False, so that the action does not continue with the descriptor
        every { gatt.setCharacteristicNotification(any(), capture(notificationStates)) } returns false

        prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address)
        support = spyk(QcyA001DeviceSupport())
        every { support.createTransactionBuilder(any()) } answers { callOriginal().also { builders.add(it) } }
        support.setContext(device, BluetoothAdapter.getDefaultAdapter(), context)
        support.onServicesDiscovered(gatt)
        support.onMtuChanged(gatt, 247, BluetoothGatt.GATT_SUCCESS)
    }

    /** Runs or describes the actions that were queued since the last call. */
    private fun takeActions(): List<String> {
        val actions = builders.flatMap { it.transaction.actions }
        builders.clear()
        return actions.mapNotNull { action ->
            val uuid = action.characteristic?.uuid?.toString()?.substring(4, 8)
            when (action) {
                is WriteAction -> "$uuid ${GB.hexdump(action.value).lowercase()}"
                is ReadAction -> "read $uuid"
                is NotifyAction -> {
                    action.run(gatt)
                    if (notificationStates.last()) "notify $uuid" else "stop notify $uuid"
                }

                is RequestMtuAction -> {
                    action.run(gatt)
                    "mtu ${requestedMtus.last()}"
                }

                is SetDeviceStateAction -> {
                    action.run(gatt)
                    "state ${device.state}"
                }

                else -> null
            }
        }
    }

    private fun send(key: String): List<String> {
        takeActions()
        support.onSendConfiguration(key)
        return takeActions()
    }

    private fun receive(characteristic: String, hex: String) = assertTrue(
        support.onCharacteristicChanged(gatt, characteristics.getValue(characteristic), GB.hexStringToByteArray(hex))
    )

    private fun read(characteristic: String, hex: String, status: Int = BluetoothGatt.GATT_SUCCESS): Boolean =
        support.onCharacteristicRead(
            gatt,
            characteristics.getValue(characteristic),
            GB.hexStringToByteArray(hex),
            status,
        )

    private fun store(values: Map<String, Any>) {
        val editor = prefs.edit().clear()
        for ((key, value) in values) {
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                else -> editor.putString(key, value as String)
            }
        }
        editor.commit()
    }

    private fun stored(): Map<String, Any?> = prefs.all.filterKeys { it.startsWith("qcy_") }

    @Test
    fun initialization() {
        assertEquals(
            listOf(
                "state INITIALIZING",
                "mtu 247",
                // Before the requests, because the answers are notifications
                "notify 1002",
                "notify 0008",
                "read 0007",
                "read 0008",
                "read 000d",
                "read 1002",
                "1001 ff03fe0122",
                "1001 ff03fe0114",
                "1001 ff03fe0118",
                "state INITIALIZED",
            ),
            takeActions(),
        )
        assertEquals("N/A", device.firmwareVersion)
    }

    @Test
    fun reconnectionKeepsFirmwareVersion() {
        assertTrue(read(FIRMWARE, "020006020007"))
        assertEquals("2.0.6", device.firmwareVersion)
        assertEquals("2.0.7", device.firmwareVersion2)

        takeActions()
        device.state = GBDevice.State.NOT_CONNECTED
        support.onServicesDiscovered(gatt)
        assertEquals("state INITIALIZED", takeActions().last())
        assertEquals("2.0.6", device.firmwareVersion)
        assertEquals("2.0.7", device.firmwareVersion2)
    }

    /** Each group of settings, and how it is written to the earbuds and reported by them. */
    @Test
    fun settingsAreSentAndReceived() {
        val settings = listOf(
            mapOf("qcy_noise_mode" to "off") to "1001 ff051703020000",
            mapOf("qcy_noise_mode" to "noise_cancelling", "qcy_noise_scene" to "adaptive") to "1001 ff051703010500",
            mapOf("qcy_noise_mode" to "noise_cancelling", "qcy_noise_scene" to "indoor", "qcy_noise_level" to 1) to
                "1001 ff051703010100",
            mapOf("qcy_noise_mode" to "noise_cancelling", "qcy_noise_scene" to "commuting", "qcy_noise_level" to 3) to
                "1001 ff051703010202",
            mapOf("qcy_noise_mode" to "transparency", "qcy_voice_focus" to false, "qcy_transparency_level" to 4) to
                "1001 ff051703030104",
            mapOf("qcy_noise_mode" to "transparency", "qcy_voice_focus" to true) to "1001 ff051703030200",

            mapOf("qcy_balance" to -50) to "1001 ff03160100",
            mapOf("qcy_balance" to 0) to "1001 ff03160132",
            mapOf("qcy_balance" to 50) to "1001 ff03160164",
            mapOf("qcy_beep_volume" to "low") to "1001 ff041d020400",
            mapOf("qcy_beep_volume" to "medium") to "1001 ff041d020600",
            mapOf("qcy_beep_volume" to "high") to "1001 ff041d020800",
            mapOf("qcy_beep_volume" to "maximum") to "1001 ff041d020a00",

            mapOf("qcy_game_mode" to true) to "1001 ff03090101",
            mapOf("qcy_sleeping_mode" to true) to "1001 ff03100101",
            mapOf("qcy_ldac" to true) to "1001 ff03230101",
            mapOf("qcy_dual_connection" to false) to "1001 ff03240102",

            mapOf("qcy_power_timer" to "off") to "1001 ff061404ffff0000",
            mapOf("qcy_power_timer" to "minutes_15") to "1001 ff0614040f000000",
            mapOf("qcy_power_timer" to "minutes_30") to "1001 ff0614041e000000",
            mapOf("qcy_power_timer" to "minutes_60") to "1001 ff0614043c000000",
            mapOf("qcy_power_timer" to "minutes_90") to "1001 ff0614045a000000",
            mapOf("qcy_power_timer" to "custom", "qcy_power_timer_custom" to "88") to "1001 ff06140458000000",
            mapOf("qcy_name" to "test1") to "1001 ff0718057465737431",
            mapOf("qcy_power_off_on_disconnect" to "never") to "1001 ff041f02ffff",
            mapOf("qcy_power_off_on_disconnect" to "minutes_5") to "1001 ff041f020500",
            mapOf("qcy_power_off_on_disconnect" to "minutes_10") to "1001 ff041f020a00",
            mapOf("qcy_power_off_on_disconnect" to "minutes_30") to "1001 ff041f021e00",
            mapOf("qcy_power_off_on_disconnect" to "minutes_60") to "1001 ff041f023c00",

            wear(true, "pause_resume", false) to "1001 ff052c03010100",
            wear(true, "pause", true) to "1001 ff052c03010201",
            wear(true, "pause_resume_both", true) to "1001 ff052c03010301",
            wear(false, "off", true) to "1001 ff052c03000001",

            mapOf("qcy_touch_single_left" to "play_pause") to "000d 0101",
            mapOf("qcy_touch_single_right" to "previous") to "000d 0202",
            mapOf("qcy_touch_double_left" to "next") to "000d 0303",
            mapOf("qcy_touch_double_right" to "voice_assistant") to "000d 0404",
            mapOf("qcy_touch_triple_left" to "noise_control") to "000d 050b",
            mapOf("qcy_touch_triple_right" to "volume_up") to "000d 0605",
            mapOf("qcy_touch_single_left" to "volume_down") to "000d 0106",
            mapOf("qcy_touch_single_left" to "game_mode") to "000d 0107",
            mapOf("qcy_touch_single_left" to "none") to "000d 0100",
        )

        for ((values, write) in settings) {
            store(values)
            for (key in values.keys) {
                assertEquals("$key in $values", listOf(write), send(key))
            }

            store(emptyMap())
            val (characteristic, hex) = write.split(" ")
            receive(if (characteristic == WRITE) NOTIFY else characteristic, hex)
            assertEquals(write, values, stored())
        }
    }

    private fun wear(enabled: Boolean, music: String, noiseControl: Boolean): Map<String, Any> = mapOf(
        "qcy_wear_detection" to enabled,
        "qcy_wear_music" to music,
        "qcy_wear_noise_control" to noiseControl,
    )

    /** A missing preference has to be sent as the default that the settings screen shows for it. */
    @Test
    fun allShownSettingsAreSentWithTheirDefaults() {
        val settings = leaves(device.deviceCoordinator.getDeviceSettings(device)!!.items)
        val defaults = settings.mapNotNull {
            when (it) {
                is SwitchSetting -> it.key to it.defaultValue
                is ListSetting -> it.key to it.defaultValue
                is SeekBarSetting -> it.key to it.defaultValue
                else -> null
            }
        }.toMap()
        assertEquals(23, defaults.size)

        val modes = listOf("off", "noise_cancelling", "transparency").map { mapOf("qcy_noise_mode" to it) } +
            mapOf("qcy_noise_mode" to "noise_cancelling", "qcy_noise_scene" to "indoor")
        for (mode in modes) {
            for (key in defaults.keys) {
                store(mode)
                val sent = send(key)
                assertEquals("$key is not sent", 1, sent.size)

                store(defaults + mode)
                assertEquals("$key with $mode", send(key), sent)
            }
        }
    }

    private fun leaves(settings: List<DeviceSetting>): List<DeviceSetting> =
        settings.flatMap { if (it is GroupSetting) leaves(it.children) else listOf(it) }

    @Test
    fun settingsBlock() {
        assertTrue(
            read(
                NOTIFY,
                "ff302c0400010101080319190f09010217030105001001001601320401022301002401011f0205001d02080f190457513030",
            )
        )
        assertEquals(
            wear(false, "pause_resume", true) + mapOf(
                "qcy_game_mode" to false,
                "qcy_noise_mode" to "noise_cancelling",
                "qcy_noise_scene" to "adaptive",
                "qcy_sleeping_mode" to false,
                "qcy_balance" to 0,
                "qcy_ldac" to false,
                "qcy_dual_connection" to true,
                "qcy_power_off_on_disconnect" to "minutes_5",
                "qcy_beep_volume" to "high",
            ),
            stored(),
        )
    }

    @Test
    fun touchIsReadAndReported() {
        val touch = "0100020003060405050706030700080000000000"
        val expected = mapOf(
            "qcy_touch_single_left" to "none",
            "qcy_touch_single_right" to "none",
            "qcy_touch_double_left" to "volume_down",
            "qcy_touch_double_right" to "volume_up",
            "qcy_touch_triple_left" to "game_mode",
            "qcy_touch_triple_right" to "next",
        )

        assertTrue(read(TOUCH, touch))
        assertEquals(expected, stored())

        store(emptyMap())
        receive(NOTIFY, "ff162b14$touch")
        assertEquals(expected, stored())
    }

    @Test
    fun invalidValuesAreIgnored() {
        val values = mapOf("qcy_noise_mode" to "transparency", "qcy_power_timer" to "minutes_15")
        store(values)

        // Truncated, and a noise control scene that is not known
        receive(NOTIFY, "ff0517030105")
        receive(NOTIFY, "ff051703010900")
        receive(NOTIFY, "ff03140100")
        assertFalse(read(NOTIFY, "ff051703020000", BluetoothGatt.GATT_FAILURE))

        assertEquals(values, stored())
    }

    @Test
    fun batteries() {
        assertTrue(read(BATTERY, "626100"))
        assertBattery(0, 98, BatteryState.BATTERY_NORMAL)
        assertBattery(1, 97, BatteryState.BATTERY_NORMAL)

        receive(BATTERY, "dad900")
        assertBattery(0, 90, BatteryState.BATTERY_CHARGING)
        assertBattery(1, 89, BatteryState.BATTERY_CHARGING)

        // The right earbud must not end up in the place of a left earbud that is missing
        receive(BATTERY, "006200")
        assertBattery(1, 98, BatteryState.BATTERY_NORMAL)
        assertBattery(0, GBDevice.BATTERY_UNKNOWN.toInt(), BatteryState.UNKNOWN)
    }

    private fun assertBattery(index: Int, level: Int, state: BatteryState) {
        assertEquals(level, device.getBatteryLevel(index))
        assertEquals(state, device.getBatteryState(index))
    }

    @Test
    fun equalizerPresetNeedsLargeMtu() {
        store(mapOf("qcy_eq_preset" to "pop"))
        val frame = "1001 ff91228f$POP_VALUE"

        support.onMtuChanged(gatt, 150, BluetoothGatt.GATT_SUCCESS)
        assertEquals(listOf(frame), send("qcy_eq_preset"))

        support.onMtuChanged(gatt, 149, BluetoothGatt.GATT_SUCCESS)
        store(mapOf("qcy_eq_preset" to "rock"))
        assertEquals(emptyList<String>(), send("qcy_eq_preset"))
        // The preset that is still active
        assertEquals("pop", stored()["qcy_eq_preset"])
    }

    @Test
    fun customEqualizerCurveIsRestored() {
        receive(NOTIFY, CUSTOM_CURVE)
        assertEquals("custom", stored()["qcy_eq_preset"])

        receive(NOTIFY, "ff91228f$POP_VALUE")
        assertEquals("pop", stored()["qcy_eq_preset"])

        prefs.edit().putString("qcy_eq_preset", "custom").commit()
        assertEquals(listOf("1001 $CUSTOM_CURVE"), send("qcy_eq_preset"))
    }

    @Test
    fun customEqualizerIsSentFromTheSliders() {
        store(
            mapOf(
                "qcy_eq_preset" to "pop",
                "qcy_eq_base" to "classic",
                "qcy_eq_band_31" to 8,
                "qcy_eq_band_125" to -5,
                "qcy_eq_band_16000" to 5,
                "qcy_eq_master_gain" to -3,
            )
        )
        // Like the curve of the official app, with a master gain of -3 dB
        val frame = "1001 " + CUSTOM_CURVE.replaceFirst("808eff", "80d4fe")
        assertEquals(listOf(frame), send("qcy_eq_base"))
        assertEquals("custom", stored()["qcy_eq_preset"])

        // The same curve is restored after another preset was used
        assertEquals(listOf(frame), send("qcy_eq_preset"))
    }

    @Test
    fun reportedPresetIsShownAgainIfAnotherOneCannotBeSent() {
        receive(NOTIFY, "ff91228f$POP_VALUE")
        support.onMtuChanged(gatt, 149, BluetoothGatt.GATT_SUCCESS)
        prefs.edit().putString("qcy_eq_preset", "rock").commit()
        assertEquals(emptyList<String>(), send("qcy_eq_preset"))
        assertEquals("pop", stored()["qcy_eq_preset"])
    }

    @Test
    fun customEqualizerOfTheOfficialAppIsShown() {
        receive(NOTIFY, CUSTOM_CURVE)
        val stored = stored()
        assertEquals("classic", stored["qcy_eq_base"])
        assertEquals(-1, stored["qcy_eq_master_gain"])
        assertEquals(8, stored["qcy_eq_band_31"])
        assertEquals(0, stored["qcy_eq_band_62"])
        assertEquals(-5, stored["qcy_eq_band_125"])
        assertEquals(5, stored["qcy_eq_band_16000"])
    }

    @Test
    fun powerOffAndReset() {
        takeActions()
        support.onPowerOff()
        assertEquals(listOf("1001 ff06140400000000"), takeActions())
        assertEquals(listOf("1001 ff020100"), send("qcy_reset"))
    }

    /** 0 minutes would turn the earbuds off immediately. */
    @Test
    fun customPowerTimerNeedsMinutes() {
        for (minutes in listOf("0", "-5")) {
            store(mapOf("qcy_power_timer" to "custom", "qcy_power_timer_custom" to minutes))
            assertEquals(listOf("1001 ff03fe0114"), send("qcy_power_timer_custom"))
        }

        // The default is used if nothing is entered
        for (values in listOf(emptyMap(), mapOf("qcy_power_timer_custom" to ""))) {
            store(mapOf("qcy_power_timer" to "custom") + values)
            assertEquals(listOf("1001 ff06140478000000"), send("qcy_power_timer"))
        }
    }

    @Test
    fun emptyNameIsNotSent() {
        store(mapOf("qcy_name" to " "))
        assertEquals(listOf("1001 ff03fe0118"), send("qcy_name"))
    }

    private companion object {
        const val WRITE = "1001"
        const val NOTIFY = "1002"
        const val FIRMWARE = "0007"
        const val BATTERY = "0008"
        const val TOUCH = "000d"

        val UUIDS = listOf(
            QcyA001Protocol.UUID_CHARACTERISTIC_WRITE,
            QcyA001Protocol.UUID_CHARACTERISTIC_NOTIFY,
            QcyA001Protocol.UUID_CHARACTERISTIC_FIRMWARE,
            QcyA001Protocol.UUID_CHARACTERISTIC_BATTERY,
            QcyA001Protocol.UUID_CHARACTERISTIC_TOUCH,
        ).associateBy { it.toString().substring(4, 8) }

        /** Made with the official app: Classic, with changes at 31 Hz, 125 Hz and 16 kHz. */
        val CUSTOM_CURVE = "ff91228f" +
            "808eff1f0020036400ff7d000cfe6400ff803ef4016400ff1e0000004600043c00c8003c0000dc000cfe640000" +
            "f00a6400640000b4140cfec80000e02e6400500000" + "000000000000ff".repeat(11)

        val POP_VALUE = "0200001e000000280004dc00e0fc640000f00a5e01640000e02e2c01500000b414d4fec800003c00d4fe320000" +
            "000000000000ff".repeat(14)
    }
}
