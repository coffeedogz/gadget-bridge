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

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_BEEP_VOLUME
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_DUAL_CONNECTION
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_BASE
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_CUSTOM_CURVE
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_MASTER_GAIN
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_EQUALIZER_PRESET
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_GAME_MODE
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_LDAC
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_NAME
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_NOISE_LEVEL
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_NOISE_MODE
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_NOISE_SCENE
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_POWER_OFF_ON_DISCONNECT
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_POWER_TIMER
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_POWER_TIMER_CUSTOM
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_RESET
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_SLEEPING_MODE
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_SOUND_BALANCE
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_TRANSPARENCY_LEVEL
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_VOICE_FOCUS
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_WEAR_DETECTION
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_WEAR_MUSIC
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_WEAR_NOISE_CONTROL
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventVersionInfo
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyBeepVolume
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyCustomEq
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyDisconnectPowerOff
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyEqPreset
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyEqSlider
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyMeloBudsProCoordinator.Companion.NOISE_LEVEL_OFFSET
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyNoiseMode
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyNoiseScene
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyPowerTimer
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyTouchAction
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyTouchGesture
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyWearMusic
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState
import nodomain.freeyourgadget.gadgetbridge.service.AbstractHeadphoneBLEDeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder
import nodomain.freeyourgadget.gadgetbridge.service.devices.qcy.QcyA001Protocol.NoiseControl
import nodomain.freeyourgadget.gadgetbridge.service.devices.qcy.QcyA001Protocol.WearDetection
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.slf4j.LoggerFactory

/** Support for QCY earbuds that expose the `0xA001` service. */
class QcyA001DeviceSupport : AbstractHeadphoneBLEDeviceSupport(LOG) {
    /** The last equalizer preset that the earbuds reported or that was sent to them. */
    private var activeEqPreset: QcyEqPreset? = null

    init {
        addSupportedService(QcyA001Protocol.UUID_SERVICE)
    }

    override fun useAutoConnect(): Boolean = true

    override fun initializeDevice(builder: TransactionBuilder): TransactionBuilder {
        builder.setDeviceState(GBDevice.State.INITIALIZING)
        // Avoid a database error if the version is still missing when the device is stored
        if (device.firmwareVersion == null) {
            device.setFirmwareVersion("N/A")
            device.setFirmwareVersion2("N/A")
        }

        builder.requestMtu(REQUESTED_MTU)
        builder.notify(QcyA001Protocol.UUID_CHARACTERISTIC_NOTIFY, true)
        builder.notify(QcyA001Protocol.UUID_CHARACTERISTIC_BATTERY, true)
        builder.read(QcyA001Protocol.UUID_CHARACTERISTIC_FIRMWARE)
        builder.read(QcyA001Protocol.UUID_CHARACTERISTIC_BATTERY)
        builder.read(QcyA001Protocol.UUID_CHARACTERISTIC_TOUCH)
        // Contains most settings
        builder.read(QcyA001Protocol.UUID_CHARACTERISTIC_NOTIFY)
        for (id in listOf(QcyA001Protocol.ID_EQUALIZER, QcyA001Protocol.ID_POWER_TIMER, QcyA001Protocol.ID_NAME)) {
            builder.write(QcyA001Protocol.UUID_CHARACTERISTIC_WRITE, *QcyA001Protocol.encodeRequest(id))
        }

        builder.setDeviceState(GBDevice.State.INITIALIZED)
        return builder
    }

    override fun onCharacteristicRead(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        status: Int,
    ): Boolean {
        if (super.onCharacteristicRead(gatt, characteristic, value, status)) {
            return true
        }
        if (status != BluetoothGatt.GATT_SUCCESS) {
            LOG.warn("Failed to read {}, status {}", characteristic.uuid, status)
            return false
        }
        return handleValue(characteristic, value)
    }

    override fun onCharacteristicChanged(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ): Boolean = super.onCharacteristicChanged(gatt, characteristic, value) || handleValue(characteristic, value)

    private fun handleValue(characteristic: BluetoothGattCharacteristic, value: ByteArray): Boolean {
        when (characteristic.uuid) {
            QcyA001Protocol.UUID_CHARACTERISTIC_NOTIFY -> handleFrame(value)
            QcyA001Protocol.UUID_CHARACTERISTIC_BATTERY -> handleBatteries(value)
            QcyA001Protocol.UUID_CHARACTERISTIC_FIRMWARE -> handleFirmware(value)
            QcyA001Protocol.UUID_CHARACTERISTIC_TOUCH -> handleTouch(value)
            else -> return false
        }
        return true
    }

    private fun handleFrame(frame: ByteArray) {
        val records = QcyA001Protocol.decodeFrame(frame)
        if (records.isEmpty()) {
            LOG.warn("Ignoring malformed frame {}", GB.hexdump(frame))
            return
        }

        val event = GBDeviceEventUpdatePreferences()
        records.forEach { handleRecord(it, event) }
        if (event.preferences.isNotEmpty()) {
            evaluateGBDeviceEvent(event)
        }
    }

    private fun handleRecord(record: QcyA001Protocol.Record, event: GBDeviceEventUpdatePreferences) {
        val value = record.value
        when (record.id) {
            QcyA001Protocol.ID_NOISE_CONTROL -> handleNoiseControl(value, event)
            QcyA001Protocol.ID_EQUALIZER -> handleEqualizer(value, event)
            QcyA001Protocol.ID_TOUCH -> handleTouch(value)
            QcyA001Protocol.ID_GAME_MODE -> handleSwitch(PREF_QCY_GAME_MODE, value, event)
            QcyA001Protocol.ID_SLEEPING_MODE -> handleSwitch(PREF_QCY_SLEEPING_MODE, value, event)
            QcyA001Protocol.ID_LDAC -> handleSwitch(PREF_QCY_LDAC, value, event)
            QcyA001Protocol.ID_DUAL_CONNECTION -> handleSwitch(PREF_QCY_DUAL_CONNECTION, value, event)

            QcyA001Protocol.ID_BALANCE -> QcyA001Protocol.decodeBalance(value)?.let {
                event.withPreference(PREF_QCY_SOUND_BALANCE, it - QcyA001Protocol.BALANCE_CENTER)
            }

            QcyA001Protocol.ID_BEEP_VOLUME -> value.firstOrNull()?.let { QcyBeepVolume.fromCode(it.toInt()) }?.let {
                event.withPreference(PREF_QCY_BEEP_VOLUME, it.name.lowercase())
            }

            QcyA001Protocol.ID_POWER_TIMER -> if (QcyA001Protocol.hasMinutes(value)) {
                val minutes = QcyA001Protocol.decodeMinutes(value)
                val timer = QcyPowerTimer.fromMinutes(minutes)
                event.withPreference(PREF_QCY_POWER_TIMER, timer.name.lowercase())
                if (timer == QcyPowerTimer.CUSTOM) {
                    event.withPreference(PREF_QCY_POWER_TIMER_CUSTOM, minutes.toString())
                }
            }

            QcyA001Protocol.ID_NAME -> event.withPreference(PREF_QCY_NAME, QcyA001Protocol.decodeName(value))

            QcyA001Protocol.ID_POWER_OFF_ON_DISCONNECT -> if (QcyA001Protocol.hasMinutes(value)) {
                QcyDisconnectPowerOff.fromMinutes(QcyA001Protocol.decodeMinutes(value))?.let {
                    event.withPreference(PREF_QCY_POWER_OFF_ON_DISCONNECT, it.name.lowercase())
                }
            }

            QcyA001Protocol.ID_WEAR_DETECTION -> QcyA001Protocol.decodeWearDetection(value)?.let {
                event.withPreference(PREF_QCY_WEAR_DETECTION, it.enabled)
                event.withPreference(PREF_QCY_WEAR_MUSIC, it.music.name.lowercase())
                event.withPreference(PREF_QCY_WEAR_NOISE_CONTROL, it.noiseControl)
            }

            QcyA001Protocol.ID_NOISE_CONTROL_DONE -> {}

            else -> LOG.debug("Unhandled record {}: {}", "0x%02x".format(record.id), GB.hexdump(value))
        }
    }

    private fun handleSwitch(key: String, value: ByteArray, event: GBDeviceEventUpdatePreferences) {
        QcyA001Protocol.decodeSwitch(value)?.let { event.withPreference(key, it) }
    }

    private fun handleEqualizer(value: ByteArray, event: GBDeviceEventUpdatePreferences) {
        val preset = QcyA001Protocol.decodeEqualizerPreset(value)
        if (preset == null) {
            LOG.warn("Unknown equalizer {}", GB.hexdump(value))
            return
        }
        activeEqPreset = preset
        event.withPreference(PREF_QCY_EQUALIZER_PRESET, preset.name.lowercase())
        if (preset == QcyEqPreset.CUSTOM) {
            event.withPreference(PREF_QCY_EQUALIZER_CUSTOM_CURVE, GB.hexdump(value))
            QcyA001Protocol.decodeCustomEqualizer(value)?.let { addCustomEqualizer(it, event) }
        }
    }

    private fun addCustomEqualizer(customEq: QcyCustomEq, event: GBDeviceEventUpdatePreferences) {
        event.withPreference(PREF_QCY_EQUALIZER_BASE, customEq.base.name.lowercase())
        event.withPreference(PREF_QCY_EQUALIZER_MASTER_GAIN, Math.round(customEq.masterGain / 100f))
        for (slider in QcyEqSlider.entries) {
            event.withPreference(slider.preferenceKey, customEq.gains[slider] ?: 0)
        }
    }

    private fun handleTouch(value: ByteArray) {
        val event = GBDeviceEventUpdatePreferences()
        QcyA001Protocol.decodeTouch(value).forEach { (gesture, action) ->
            event.withPreference(gesture.preferenceKey, action.name.lowercase())
        }
        if (event.preferences.isNotEmpty()) {
            evaluateGBDeviceEvent(event)
        }
    }

    private fun handleNoiseControl(value: ByteArray, event: GBDeviceEventUpdatePreferences) {
        when (val noiseControl = QcyA001Protocol.decodeNoiseControl(value)) {
            null -> {
                LOG.warn("Unknown noise control state {}", GB.hexdump(value))
            }

            NoiseControl.Off -> event.withPreference(PREF_QCY_NOISE_MODE, QcyNoiseMode.OFF.name.lowercase())

            is NoiseControl.NoiseCancelling -> {
                event.withPreference(PREF_QCY_NOISE_MODE, QcyNoiseMode.NOISE_CANCELLING.name.lowercase())
                event.withPreference(PREF_QCY_NOISE_SCENE, noiseControl.scene.name.lowercase())
                if (noiseControl.scene.hasLevel) {
                    event.withPreference(PREF_QCY_NOISE_LEVEL, noiseControl.level + NOISE_LEVEL_OFFSET)
                }
            }

            is NoiseControl.Transparency -> {
                event.withPreference(PREF_QCY_NOISE_MODE, QcyNoiseMode.TRANSPARENCY.name.lowercase())
                event.withPreference(PREF_QCY_VOICE_FOCUS, noiseControl.voiceFocus)
                noiseControl.level?.let { event.withPreference(PREF_QCY_TRANSPARENCY_LEVEL, it) }
            }
        }
    }

    private fun handleBatteries(value: ByteArray) {
        val count = device.deviceCoordinator.getBatteryCount(device)
        QcyA001Protocol.decodeBatteries(value).take(count).forEachIndexed { index, battery ->
            evaluateGBDeviceEvent(GBDeviceEventBatteryInfo().apply {
                batteryIndex = index
                level = battery?.level ?: GBDevice.BATTERY_UNKNOWN.toInt()
                state = when {
                    battery == null -> BatteryState.UNKNOWN
                    battery.charging -> BatteryState.BATTERY_CHARGING
                    else -> BatteryState.BATTERY_NORMAL
                }
            })
        }
    }

    private fun handleFirmware(value: ByteArray) {
        val versions = QcyA001Protocol.decodeFirmwareVersions(value)
        if (versions.isEmpty()) {
            LOG.warn("Unknown firmware version {}", GB.hexdump(value))
            return
        }
        evaluateGBDeviceEvent(GBDeviceEventVersionInfo().apply {
            fwVersion = versions[0]
            fwVersion2 = versions.getOrNull(1)
        })
    }

    override fun onSendConfiguration(config: String) {
        val gesture = QcyTouchGesture.fromPreferenceKey(config)
        if (gesture != null) {
            val action = QcyTouchAction.fromPreference(devicePrefs.getString(config, null))
            createTransactionBuilder("set touch control")
                .write(QcyA001Protocol.UUID_CHARACTERISTIC_TOUCH, *QcyA001Protocol.encodeTouch(gesture, action))
                .queue()
            return
        }

        when (config) {
            PREF_QCY_NOISE_MODE,
            PREF_QCY_NOISE_SCENE,
            PREF_QCY_NOISE_LEVEL,
            PREF_QCY_VOICE_FOCUS,
            PREF_QCY_TRANSPARENCY_LEVEL -> sendNoiseControl()

            PREF_QCY_EQUALIZER_PRESET -> sendEqualizer()

            // Sent for each change in the equalizer editor
            PREF_QCY_EQUALIZER_BASE -> sendCustomEqualizer(customEqualizerFromPreferences())

            PREF_QCY_GAME_MODE -> sendSwitch(QcyA001Protocol.ID_GAME_MODE, config)
            PREF_QCY_SLEEPING_MODE -> sendSwitch(QcyA001Protocol.ID_SLEEPING_MODE, config)
            PREF_QCY_LDAC -> sendSwitch(QcyA001Protocol.ID_LDAC, config)
            PREF_QCY_DUAL_CONNECTION -> sendSwitch(QcyA001Protocol.ID_DUAL_CONNECTION, config)

            PREF_QCY_SOUND_BALANCE -> send(
                "set balance",
                QcyA001Protocol.encodeBalance(devicePrefs.getInt(config, 0) + QcyA001Protocol.BALANCE_CENTER),
            )

            PREF_QCY_BEEP_VOLUME -> send(
                "set beep volume",
                QcyA001Protocol.encodeBeepVolume(
                    QcyBeepVolume.fromPreference(devicePrefs.getString(config, null)).code
                ),
            )

            PREF_QCY_POWER_TIMER,
            PREF_QCY_POWER_TIMER_CUSTOM -> sendPowerTimer()

            PREF_QCY_NAME -> sendName()
            PREF_QCY_RESET -> send("reset", QcyA001Protocol.encodeReset())

            PREF_QCY_POWER_OFF_ON_DISCONNECT -> send(
                "set power off on disconnect",
                QcyA001Protocol.encodePowerOffOnDisconnect(
                    QcyDisconnectPowerOff.fromPreference(devicePrefs.getString(config, null)).minutes
                ),
            )

            PREF_QCY_WEAR_DETECTION,
            PREF_QCY_WEAR_MUSIC,
            PREF_QCY_WEAR_NOISE_CONTROL -> send(
                "set wear detection",
                QcyA001Protocol.encodeWearDetection(
                    WearDetection(
                        enabled = devicePrefs.getBoolean(PREF_QCY_WEAR_DETECTION, false),
                        music = QcyWearMusic.fromPreference(devicePrefs.getString(PREF_QCY_WEAR_MUSIC, null)),
                        noiseControl = devicePrefs.getBoolean(PREF_QCY_WEAR_NOISE_CONTROL, true),
                    )
                ),
            )

            else -> super.onSendConfiguration(config)
        }
    }

    private fun sendPowerTimer() {
        val timer = QcyPowerTimer.fromPreference(devicePrefs.getString(PREF_QCY_POWER_TIMER, null))
        val minutes = if (timer == QcyPowerTimer.CUSTOM) {
            val custom = devicePrefs.getString(PREF_QCY_POWER_TIMER_CUSTOM, QcyPowerTimer.CUSTOM_DEFAULT_MINUTES)
                ?.toIntOrNull() ?: 0
            if (custom <= 0) {
                // 0 minutes would turn the earbuds off immediately. Show the current timer again instead.
                send("get power off timer", QcyA001Protocol.encodeRequest(QcyA001Protocol.ID_POWER_TIMER))
                return
            }
            custom
        } else {
            timer.minutes
        }
        send("set power off timer", QcyA001Protocol.encodePowerTimer(minutes))
    }

    private fun sendName() {
        val name = devicePrefs.getString(PREF_QCY_NAME, null)?.trim()
        if (name.isNullOrEmpty()) {
            // Show the current name again
            send("get name", QcyA001Protocol.encodeRequest(QcyA001Protocol.ID_NAME))
        } else {
            send("set name", QcyA001Protocol.encodeName(name))
        }
    }

    override fun onPowerOff() = send("power off", QcyA001Protocol.encodePowerTimer(0))

    private fun send(taskName: String, frame: ByteArray) {
        createTransactionBuilder(taskName)
            .write(QcyA001Protocol.UUID_CHARACTERISTIC_WRITE, *frame)
            .queue()
    }

    private fun sendSwitch(id: Int, key: String) =
        send("set $key", QcyA001Protocol.encodeSwitch(id, devicePrefs.getBoolean(key, false)))

    private fun sendEqualizer() {
        val preset = QcyEqPreset.fromPreference(devicePrefs.getString(PREF_QCY_EQUALIZER_PRESET, null))
        if (preset != QcyEqPreset.CUSTOM) {
            sendEqualizer(preset, QcyA001Protocol.encodeEqualizer(preset))
            return
        }

        // Prefer the exact curve, since the official app can create curves that the sliders can not show
        val curve = devicePrefs.getString(PREF_QCY_EQUALIZER_CUSTOM_CURVE, null)
        if (curve != null) {
            sendEqualizer(preset, QcyA001Protocol.encodeEqualizer(GB.hexStringToByteArray(curve)))
        } else {
            sendCustomEqualizer(customEqualizerFromPreferences())
        }
    }

    private fun customEqualizerFromPreferences() = QcyCustomEq(
        base = QcyEqPreset.fromPreference(devicePrefs.getString(PREF_QCY_EQUALIZER_BASE, null)),
        gains = QcyEqSlider.entries.associateWith { devicePrefs.getInt(it.preferenceKey, 0) },
        masterGain = devicePrefs.getInt(PREF_QCY_EQUALIZER_MASTER_GAIN, 0) * 100,
    )

    private fun sendCustomEqualizer(customEq: QcyCustomEq) {
        val value = QcyA001Protocol.encodeCustomEqualizerValue(customEq)
        if (!sendEqualizer(QcyEqPreset.CUSTOM, QcyA001Protocol.encodeEqualizer(value))) {
            return
        }

        // The earbuds do not confirm a new curve. The sliders are not updated, since the user may still drag them.
        val event = GBDeviceEventUpdatePreferences()
        event.withPreference(PREF_QCY_EQUALIZER_PRESET, QcyEqPreset.CUSTOM.name.lowercase())
        event.withPreference(PREF_QCY_EQUALIZER_CUSTOM_CURVE, GB.hexdump(value))
        evaluateGBDeviceEvent(event)
    }

    /** Returns whether the frame fits in a single write. If not, the active preset is shown again. */
    private fun sendEqualizer(preset: QcyEqPreset, frame: ByteArray): Boolean {
        if (calcMaxWriteChunk(MTU) < frame.size) {
            LOG.warn("Cannot set the equalizer to {}, MTU is {}", preset, MTU)
            activeEqPreset?.let {
                evaluateGBDeviceEvent(GBDeviceEventUpdatePreferences(PREF_QCY_EQUALIZER_PRESET, it.name.lowercase()))
            }
            return false
        }
        send("set equalizer", frame)
        activeEqPreset = preset
        return true
    }

    private fun sendNoiseControl() {
        val prefs = devicePrefs
        val noiseControl = when (QcyNoiseMode.fromPreference(prefs.getString(PREF_QCY_NOISE_MODE, null))) {
            QcyNoiseMode.OFF -> NoiseControl.Off

            QcyNoiseMode.NOISE_CANCELLING -> NoiseControl.NoiseCancelling(
                scene = QcyNoiseScene.fromPreference(prefs.getString(PREF_QCY_NOISE_SCENE, null)),
                level = prefs.getInt(
                    PREF_QCY_NOISE_LEVEL,
                    QcyA001Protocol.NOISE_LEVEL_MAX + NOISE_LEVEL_OFFSET,
                ) - NOISE_LEVEL_OFFSET,
            )

            QcyNoiseMode.TRANSPARENCY -> NoiseControl.Transparency(
                voiceFocus = prefs.getBoolean(PREF_QCY_VOICE_FOCUS, false),
                level = prefs.getInt(PREF_QCY_TRANSPARENCY_LEVEL, QcyA001Protocol.TRANSPARENCY_LEVEL_MAX),
            )
        }

        LOG.debug("Setting noise control to {}", noiseControl)
        send("set noise control", QcyA001Protocol.encodeNoiseControl(noiseControl))
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(QcyA001DeviceSupport::class.java)

        /** An equalizer frame has to fit in a single write. */
        private const val REQUESTED_MTU = 247
    }
}
