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

import android.bluetooth.le.ScanFilter
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.InputType
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_BEEP_VOLUME
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_QCY_DUAL_CONNECTION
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
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsScreen
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingsScope
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingsSpec
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.components.enumList
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.deviceSettings
import nodomain.freeyourgadget.gadgetbridge.activities.qcy.QcyEqualizerActivity
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractBLEDeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.cards.QuickControl
import nodomain.freeyourgadget.gadgetbridge.devices.cards.QuickControls
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate
import nodomain.freeyourgadget.gadgetbridge.model.BatteryConfig
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.btle.BluetoothCompanyIdentifiers
import nodomain.freeyourgadget.gadgetbridge.service.devices.qcy.QcyA001DeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.devices.qcy.QcyA001Protocol
import nodomain.freeyourgadget.gadgetbridge.util.ArrayUtils
import nodomain.freeyourgadget.gadgetbridge.util.Prefs

/**
 * QCY MeloBuds Pro (HT08), WuQi version.
 *
 * The earbuds are controlled over a BLE endpoint that is separate from the Bluetooth Classic audio device, which the
 * user pairs in the system settings. The user can rename the earbuds, and the BLE name is not always known during the
 * discovery, so they are recognized by the manufacturer data.
 */
class QcyMeloBudsProCoordinator : AbstractBLEDeviceCoordinator() {
    override fun supports(candidate: GBDeviceCandidate): Boolean =
        isMeloBudsPro(candidate.manufacturerSpecificData.get(BluetoothCompanyIdentifiers.QCY))

    override fun createBLEScanFilters(): Collection<ScanFilter> = listOf(
        ScanFilter.Builder().setManufacturerData(BluetoothCompanyIdentifiers.QCY, MODEL_ID).build()
    )

    override fun createDevice(candidate: GBDeviceCandidate, deviceType: DeviceType): GBDevice {
        val device = super.createDevice(candidate, deviceType)
        if (!candidate.isNameKnown) {
            device.name = DEFAULT_NAME
        }
        return device
    }

    override fun getManufacturer(): String = "QCY"

    override fun getDeviceNameResource(): Int = R.string.devicetype_qcy_melobuds_pro

    override fun getDefaultIconResource(): Int = R.drawable.ic_device_headphones

    override fun getDeviceKind(device: GBDevice): DeviceCoordinator.DeviceKind = DeviceCoordinator.DeviceKind.EARBUDS

    override fun getBondingStyle(): Int = BONDING_STYLE_NONE

    override fun getPairingHint(context: Context, candidate: GBDeviceCandidate): CharSequence =
        context.getString(R.string.qcy_audio_connection_info)

    override fun createDeviceSupport(device: GBDevice): DeviceSupport = QcyA001DeviceSupport()

    override fun supportsPowerOff(device: GBDevice): Boolean = true

    // The case level was always 0 during testing, so only the earbuds are included
    override fun getBatteryCount(device: GBDevice): Int = 2

    override fun getBatteryConfig(device: GBDevice): Array<BatteryConfig> = arrayOf(
        BatteryConfig(0, R.drawable.ic_buds_pro_left, R.string.left_earbud),
        BatteryConfig(1, R.drawable.ic_buds_pro_right, R.string.right_earbud),
    )

    override fun getQuickControls(device: GBDevice): List<QuickControl> =
        QuickControls.fromDeviceSettings(device = device, keys = listOf(PREF_QCY_NOISE_MODE, PREF_QCY_GAME_MODE))

    override fun getDeviceSettings(device: GBDevice): DeviceSettingsSpec = deviceSettings {
        info(
            key = "qcy_audio_connection_info",
            title = R.string.qcy_audio_connection,
            summary = R.string.qcy_audio_connection_info,
            icon = R.drawable.ic_info,
            connectedOnly = false,
        )
        DeviceSpecificSettingsScreen.SOUND.screen {
            enumList<QcyNoiseMode>(
                key = PREF_QCY_NOISE_MODE,
                title = R.string.prefs_noise_control,
                icon = R.drawable.ic_surround,
                defaultValue = QcyNoiseMode.OFF,
            )
            enumList<QcyNoiseScene>(
                key = PREF_QCY_NOISE_SCENE,
                title = R.string.qcy_noise_scene,
                icon = R.drawable.ic_noise_control_on,
                defaultValue = QcyNoiseScene.ADAPTIVE,
                visibleWhen = { noiseMode(it) == QcyNoiseMode.NOISE_CANCELLING },
            )
            seekbar(
                key = PREF_QCY_NOISE_LEVEL,
                title = R.string.prefs_active_noise_cancelling_level,
                min = NOISE_LEVEL_OFFSET + QcyA001Protocol.NOISE_LEVEL_MIN,
                max = NOISE_LEVEL_OFFSET + QcyA001Protocol.NOISE_LEVEL_MAX,
                defaultValue = NOISE_LEVEL_OFFSET + QcyA001Protocol.NOISE_LEVEL_MAX,
                visibleWhen = {
                    noiseMode(it) == QcyNoiseMode.NOISE_CANCELLING &&
                        QcyNoiseScene.fromPreference(it.getString(PREF_QCY_NOISE_SCENE, null)).hasLevel
                },
            )
            switchSetting(
                key = PREF_QCY_VOICE_FOCUS,
                title = R.string.prefs_ambient_voice_focus,
                summary = R.string.prefs_ambient_voice_summary,
                icon = R.drawable.ic_voice,
                defaultValue = false,
                visibleWhen = { noiseMode(it) == QcyNoiseMode.TRANSPARENCY },
            )
            seekbar(
                key = PREF_QCY_TRANSPARENCY_LEVEL,
                title = R.string.pref_transparency_level,
                icon = R.drawable.ic_hearing,
                min = QcyA001Protocol.TRANSPARENCY_LEVEL_MIN,
                max = QcyA001Protocol.TRANSPARENCY_LEVEL_MAX,
                defaultValue = QcyA001Protocol.TRANSPARENCY_LEVEL_MAX,
                visibleWhen = {
                    noiseMode(it) == QcyNoiseMode.TRANSPARENCY && !it.getBoolean(PREF_QCY_VOICE_FOCUS, false)
                },
            )
            enumList<QcyEqPreset>(
                key = PREF_QCY_EQUALIZER_PRESET,
                title = R.string.prefs_equalizer_preset,
                icon = R.drawable.ic_equalizer,
                defaultValue = QcyEqPreset.DEFAULT,
            )
            externalSettings(
                key = "qcy_custom_equalizer",
                title = R.string.soundpeats_custom_eq,
                summary = R.string.qcy_custom_equalizer_summary,
                icon = R.drawable.ic_equalizer,
                connectedOnly = true,
                activityClass = QcyEqualizerActivity::class.java,
            )
            seekbar(
                key = PREF_QCY_SOUND_BALANCE,
                title = R.string.pref_balance,
                icon = R.drawable.ic_balance,
                min = QcyA001Protocol.BALANCE_LEFT - QcyA001Protocol.BALANCE_CENTER,
                max = QcyA001Protocol.BALANCE_RIGHT - QcyA001Protocol.BALANCE_CENTER,
                defaultValue = 0,
            )
            enumList<QcyBeepVolume>(
                key = PREF_QCY_BEEP_VOLUME,
                title = R.string.qcy_beep_volume,
                icon = R.drawable.ic_volume_up,
                defaultValue = QcyBeepVolume.HIGH,
            )
            switchSetting(
                key = PREF_QCY_GAME_MODE,
                title = R.string.prefs_game_mode,
                summary = R.string.earfun_low_latency_mode_hint,
                icon = R.drawable.ic_videogame,
            )
            switchSetting(
                key = PREF_QCY_LDAC,
                title = R.string.soundcore_ldac_mode_title,
                summary = R.string.qcy_ldac_summary,
                icon = R.drawable.ic_music_note,
            )
        }

        DeviceSpecificSettingsScreen.TOUCH_OPTIONS.screen {
            category(key = "pref_header_qcy_touch_left", title = R.string.left_earbud) {
                touchAction(QcyTouchGesture.SINGLE_LEFT, R.string.single_tap, R.drawable.ic_filter_1)
                touchAction(QcyTouchGesture.DOUBLE_LEFT, R.string.double_tap, R.drawable.ic_filter_2)
                touchAction(QcyTouchGesture.TRIPLE_LEFT, R.string.triple_tap, R.drawable.ic_filter_3)
            }
            category(key = "pref_header_qcy_touch_right", title = R.string.right_earbud) {
                touchAction(QcyTouchGesture.SINGLE_RIGHT, R.string.single_tap, R.drawable.ic_filter_1)
                touchAction(QcyTouchGesture.DOUBLE_RIGHT, R.string.double_tap, R.drawable.ic_filter_2)
                touchAction(QcyTouchGesture.TRIPLE_RIGHT, R.string.triple_tap, R.drawable.ic_filter_3)
            }
        }

        DeviceSpecificSettingsScreen.GENERIC.screen {
            switchSetting(
                key = PREF_QCY_WEAR_DETECTION,
                title = R.string.shokz_wearing_detection,
                summary = R.string.qcy_wear_detection_summary,
                icon = R.drawable.ic_hearing,
            )
            enumList<QcyWearMusic>(
                key = PREF_QCY_WEAR_MUSIC,
                title = R.string.qcy_wear_music,
                defaultValue = QcyWearMusic.PAUSE_RESUME,
                dependency = PREF_QCY_WEAR_DETECTION,
            )
            switchSetting(
                key = PREF_QCY_WEAR_NOISE_CONTROL,
                title = R.string.prefs_noise_control,
                summary = R.string.qcy_wear_noise_control_summary,
                defaultValue = true,
                dependency = PREF_QCY_WEAR_DETECTION,
            )
            switchSetting(
                key = PREF_QCY_SLEEPING_MODE,
                title = R.string.pref_sleep_mode_title,
                summary = R.string.qcy_sleeping_mode_summary,
                icon = R.drawable.ic_bedtime_on,
            )
            enumList<QcyPowerTimer>(
                key = PREF_QCY_POWER_TIMER,
                title = R.string.qcy_power_timer,
                icon = R.drawable.ic_timer,
                defaultValue = QcyPowerTimer.OFF,
                onValueChange = { preference, _, timer ->
                    if (timer == QcyPowerTimer.CUSTOM) {
                        showDialog(preference.preferenceManager, PREF_QCY_POWER_TIMER_CUSTOM)
                    }
                },
            )
            text(
                key = PREF_QCY_POWER_TIMER_CUSTOM,
                title = R.string.qcy_power_timer_custom,
                defaultValue = QcyPowerTimer.CUSTOM_DEFAULT_MINUTES,
                maxLength = QcyPowerTimer.CUSTOM_MAX_DIGITS,
                inputType = InputType.TYPE_CLASS_NUMBER,
                onBindEditText = { it.selectAll() },
                visibleWhen = {
                    QcyPowerTimer.fromPreference(it.getString(PREF_QCY_POWER_TIMER, null)) == QcyPowerTimer.CUSTOM
                },
            )
            enumList<QcyDisconnectPowerOff>(
                key = PREF_QCY_POWER_OFF_ON_DISCONNECT,
                title = R.string.qcy_power_off_on_disconnect,
                icon = R.drawable.ic_power_settings_new,
                defaultValue = QcyDisconnectPowerOff.MINUTES_5,
            )
            switchSetting(
                key = PREF_QCY_DUAL_CONNECTION,
                title = R.string.dual_device_mode_title,
                summary = R.string.qcy_dual_connection_summary,
                icon = R.drawable.ic_link,
            )
            text(
                key = PREF_QCY_NAME,
                title = R.string.prefs_device_name,
                icon = R.drawable.ic_edit,
                maxLength = NAME_MAX_LENGTH,
                summaryProvider = { context, prefs ->
                    val name = prefs.getString(PREF_QCY_NAME, "")
                    context.getString(R.string.qcy_name_summary, name)
                },
            )
            action(
                key = PREF_QCY_RESET,
                title = R.string.soundcore_equalizer_reset_title,
                summary = R.string.qcy_reset_summary,
                icon = R.drawable.ic_refresh,
                confirmationMessage = R.string.qcy_reset_confirmation,
                onClick = { _, device ->
                    device?.let { GBApplication.deviceService(it).onSendConfiguration(PREF_QCY_RESET) }
                    true
                },
            )
        }

        xmlScreen(
            DeviceSpecificSettingsScreen.CALLS_AND_NOTIFICATIONS,
            R.xml.devicesettings_headphones,
            connectedOnly = false,
        )
    }

    private fun showDialog(preferenceManager: PreferenceManager, key: String) {
        val preference = preferenceManager.findPreference<Preference>(key) ?: return
        // After the current dialog is closed
        Handler(Looper.getMainLooper()).post { preferenceManager.showDialog(preference) }
    }

    private fun DeviceSettingsScope.touchAction(gesture: QcyTouchGesture, title: Int, icon: Int) {
        enumList<QcyTouchAction>(
            key = gesture.preferenceKey,
            title = title,
            icon = icon,
            defaultValue = QcyTouchAction.NONE,
        )
    }

    companion object {
        /** The noise cancelling levels start at 1 in the user interface, like in the official app. */
        const val NOISE_LEVEL_OFFSET = 1

        private const val DEFAULT_NAME = "QCY MeloBuds Pro"
        private const val NAME_MAX_LENGTH = 32

        /** First bytes of the manufacturer data. */
        private val MODEL_ID = byteArrayOf(0x4D, 0x4A)

        fun isMeloBudsPro(manufacturerData: ByteArray?): Boolean =
            manufacturerData != null && ArrayUtils.startsWith(manufacturerData, MODEL_ID)

        private fun noiseMode(prefs: Prefs): QcyNoiseMode =
            QcyNoiseMode.fromPreference(prefs.getString(PREF_QCY_NOISE_MODE, null))
    }
}
