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

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyCustomEq
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyEqBand
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyEqPreset
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyNoiseMode
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyNoiseScene
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyTouchAction
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyTouchGesture
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyWearMusic
import nodomain.freeyourgadget.gadgetbridge.util.StringUtils

/**
 * Control protocol of QCY earbuds that expose the `0xA001` service, such as the WuQi based MeloBuds Pro.
 *
 * Frames are `FF <payload length> <record>...`, where each record is `<id> <value length> <value>`. A setting is
 * requested with record [ID_REQUEST], and the earbuds answer with a frame containing the requested record. Reading
 * [UUID_CHARACTERISTIC_NOTIFY] returns most settings in one frame, except the equalizer and the power off timer.
 */
object QcyA001Protocol {
    val UUID_SERVICE: UUID = UUID.fromString("0000a001-0000-1000-8000-00805f9b34fb")
    val UUID_CHARACTERISTIC_WRITE: UUID = UUID.fromString("00001001-0000-1000-8000-00805f9b34fb")
    val UUID_CHARACTERISTIC_NOTIFY: UUID = UUID.fromString("00001002-0000-1000-8000-00805f9b34fb")
    val UUID_CHARACTERISTIC_FIRMWARE: UUID = UUID.fromString("00000007-0000-1000-8000-00805f9b34fb")
    val UUID_CHARACTERISTIC_BATTERY: UUID = UUID.fromString("00000008-0000-1000-8000-00805f9b34fb")

    /** Pairs of gesture and action. A single pair is written to change a gesture. */
    val UUID_CHARACTERISTIC_TOUCH: UUID = UUID.fromString("0000000d-0000-1000-8000-00805f9b34fb")

    /** Resets the settings, but not the pairings. The earbuds restart. */
    const val ID_RESET = 0x01
    const val ID_GAME_MODE = 0x09
    const val ID_SLEEPING_MODE = 0x10
    const val ID_POWER_TIMER = 0x14
    const val ID_BALANCE = 0x16
    const val ID_NOISE_CONTROL = 0x17
    const val ID_NAME = 0x18
    const val ID_BEEP_VOLUME = 0x1D
    const val ID_POWER_OFF_ON_DISCONNECT = 0x1F
    const val ID_EQUALIZER = 0x22
    const val ID_LDAC = 0x23
    const val ID_DUAL_CONNECTION = 0x24

    /** Sent by the earbuds with the same value as [UUID_CHARACTERISTIC_TOUCH]. */
    const val ID_TOUCH = 0x2B
    const val ID_WEAR_DETECTION = 0x2C

    /** Sent by the earbuds when they finish changing the noise control mode. */
    const val ID_NOISE_CONTROL_DONE = 0x28
    const val ID_REQUEST = 0xFE

    const val NOISE_LEVEL_MIN = 0
    const val NOISE_LEVEL_MAX = 2
    const val TRANSPARENCY_LEVEL_MIN = 1
    const val TRANSPARENCY_LEVEL_MAX = 6

    /** Only the left earbud plays. */
    const val BALANCE_LEFT = 0
    const val BALANCE_CENTER = 50

    /** Only the right earbud plays. */
    const val BALANCE_RIGHT = 100

    private const val FRAME_START = 0xFF
    private const val TRANSPARENCY_NORMAL = 0x01
    private const val TRANSPARENCY_VOICE = 0x02
    private const val FIRMWARE_VERSION_LENGTH = 3
    private const val NAME_MAX_BYTES = 32
    private const val SWITCH_ON = 0x01
    private const val SWITCH_OFF = 0x02
    private const val MINUTES_OFF = 0xFFFF
    private const val EQUALIZER_BANDS = 20
    private const val EQUALIZER_VALUE_LENGTH = 3 + EQUALIZER_BANDS * 7
    private val UNUSED_BAND = QcyEqBand(0, 0, 0, 0xFF)

    class Record(val id: Int, val value: ByteArray)

    data class Battery(val level: Int, val charging: Boolean)

    data class WearDetection(val enabled: Boolean, val music: QcyWearMusic, val noiseControl: Boolean)

    sealed interface NoiseControl {
        data object Off : NoiseControl

        /** [level] goes from [NOISE_LEVEL_MIN] to [NOISE_LEVEL_MAX]. It is 0 for scenes without levels. */
        data class NoiseCancelling(val scene: QcyNoiseScene, val level: Int) : NoiseControl

        /** [level] goes from [TRANSPARENCY_LEVEL_MIN] to [TRANSPARENCY_LEVEL_MAX]. It is null with [voiceFocus]. */
        data class Transparency(val voiceFocus: Boolean, val level: Int?) : NoiseControl
    }

    fun encodeRequest(id: Int): ByteArray = encodeFrame(ID_REQUEST, byteArrayOf(id.toByte()))

    fun encodeNoiseControl(noiseControl: NoiseControl): ByteArray {
        val (mode, type, level) = when (noiseControl) {
            NoiseControl.Off -> Triple(QcyNoiseMode.OFF, 0, 0)

            is NoiseControl.NoiseCancelling -> Triple(
                QcyNoiseMode.NOISE_CANCELLING,
                noiseControl.scene.code,
                if (noiseControl.scene.hasLevel) {
                    noiseControl.level.coerceIn(NOISE_LEVEL_MIN, NOISE_LEVEL_MAX)
                } else {
                    0
                },
            )

            is NoiseControl.Transparency -> if (noiseControl.voiceFocus) {
                Triple(QcyNoiseMode.TRANSPARENCY, TRANSPARENCY_VOICE, 0)
            } else {
                Triple(
                    QcyNoiseMode.TRANSPARENCY,
                    TRANSPARENCY_NORMAL,
                    (noiseControl.level ?: TRANSPARENCY_LEVEL_MIN)
                        .coerceIn(TRANSPARENCY_LEVEL_MIN, TRANSPARENCY_LEVEL_MAX),
                )
            }
        }

        return encodeFrame(ID_NOISE_CONTROL, byteArrayOf(mode.code.toByte(), type.toByte(), level.toByte()))
    }

    /** Returns the noise control state, or null if it is malformed or not known. */
    fun decodeNoiseControl(value: ByteArray): NoiseControl? {
        if (value.size < 3) {
            return null
        }

        val type = value[1].toInt() and 0xFF
        val level = value[2].toInt()

        return when (QcyNoiseMode.fromCode(value[0].toInt() and 0xFF)) {
            QcyNoiseMode.OFF -> NoiseControl.Off
            QcyNoiseMode.NOISE_CANCELLING -> QcyNoiseScene.fromCode(type)
                ?.takeIf { level in NOISE_LEVEL_MIN..NOISE_LEVEL_MAX }
                ?.let { NoiseControl.NoiseCancelling(it, level) }

            QcyNoiseMode.TRANSPARENCY -> when (type) {
                TRANSPARENCY_NORMAL -> level.takeIf { it in TRANSPARENCY_LEVEL_MIN..TRANSPARENCY_LEVEL_MAX }
                    ?.let { NoiseControl.Transparency(voiceFocus = false, level = it) }

                TRANSPARENCY_VOICE -> NoiseControl.Transparency(voiceFocus = true, level = null)
                else -> null
            }

            null -> null
        }
    }

    fun encodeSwitch(id: Int, enabled: Boolean): ByteArray =
        encodeFrame(id, byteArrayOf((if (enabled) SWITCH_ON else SWITCH_OFF).toByte()))

    /** Returns the state of a setting that was set with [encodeSwitch]. Some settings use 0 instead of 2 for off. */
    fun decodeSwitch(value: ByteArray): Boolean? = when (value.firstOrNull()?.toInt()) {
        SWITCH_ON -> true
        SWITCH_OFF, 0 -> false
        else -> null
    }

    fun encodeBalance(balance: Int): ByteArray =
        encodeFrame(ID_BALANCE, byteArrayOf(balance.coerceIn(BALANCE_LEFT, BALANCE_RIGHT).toByte()))

    fun decodeBalance(value: ByteArray): Int? =
        value.firstOrNull()?.toInt()?.takeIf { it in BALANCE_LEFT..BALANCE_RIGHT }

    fun encodeBeepVolume(code: Int): ByteArray = encodeFrame(ID_BEEP_VOLUME, byteArrayOf(code.toByte(), 0))

    /** Starts the timer, or stops it if [minutes] is null. The earbuds turn off immediately if [minutes] is 0. */
    fun encodePowerTimer(minutes: Int?): ByteArray = encodeFrame(
        ID_POWER_TIMER,
        encodeMinutes(minutes) + byteArrayOf(0, 0),
    )

    fun encodeReset(): ByteArray = encodeFrame(ID_RESET, byteArrayOf())

    /** The earbuds use the new name after they restart. */
    fun encodeName(name: String): ByteArray =
        encodeFrame(ID_NAME, StringUtils.truncateToBytes(name, NAME_MAX_BYTES))

    fun decodeName(value: ByteArray): String = String(value).trimEnd('\u0000')

    fun encodePowerOffOnDisconnect(minutes: Int?): ByteArray =
        encodeFrame(ID_POWER_OFF_ON_DISCONNECT, encodeMinutes(minutes))

    private fun encodeMinutes(minutes: Int?): ByteArray {
        val value = minutes ?: MINUTES_OFF
        return byteArrayOf(value.toByte(), (value shr 8).toByte())
    }

    /** Whether [value] starts with a valid duration, which [decodeMinutes] returns. */
    fun hasMinutes(value: ByteArray): Boolean = value.size >= 2

    /** Returns the duration at the start of [value], or null if it is off. */
    fun decodeMinutes(value: ByteArray): Int? =
        ((value[0].toInt() and 0xFF) or ((value[1].toInt() and 0xFF) shl 8)).takeIf { it != MINUTES_OFF }

    fun encodeWearDetection(wearDetection: WearDetection): ByteArray = encodeFrame(
        ID_WEAR_DETECTION,
        byteArrayOf(
            if (wearDetection.enabled) 1 else 0,
            wearDetection.music.code.toByte(),
            if (wearDetection.noiseControl) 1 else 0,
        ),
    )

    fun decodeWearDetection(value: ByteArray): WearDetection? {
        if (value.size < 3) {
            return null
        }
        val music = QcyWearMusic.fromCode(value[1].toInt()) ?: return null
        return WearDetection(value[0].toInt() != 0, music, value[2].toInt() != 0)
    }

    fun encodeTouch(gesture: QcyTouchGesture, action: QcyTouchAction): ByteArray =
        byteArrayOf(gesture.code.toByte(), action.code.toByte())

    /** Returns the known gestures that have a known action. */
    fun decodeTouch(value: ByteArray): Map<QcyTouchGesture, QcyTouchAction> = buildMap {
        for (i in 0 until value.size - 1 step 2) {
            val gesture = QcyTouchGesture.fromCode(value[i].toInt()) ?: continue
            val action = QcyTouchAction.fromCode(value[i + 1].toInt()) ?: continue
            put(gesture, action)
        }
    }

    fun encodeEqualizer(preset: QcyEqPreset): ByteArray =
        encodeFrame(ID_EQUALIZER, encodeEqualizerValue(preset, 0, preset.bands))

    /** Returns the value of an equalizer record. Use [encodeEqualizer] to get a frame. */
    fun encodeCustomEqualizerValue(customEq: QcyCustomEq): ByteArray =
        encodeEqualizerValue(QcyEqPreset.CUSTOM, customEq.masterGain, customEq.bands)

    private fun encodeEqualizerValue(preset: QcyEqPreset, masterGain: Int, bands: List<QcyEqBand>): ByteArray {
        val buffer = ByteBuffer.allocate(EQUALIZER_VALUE_LENGTH).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(preset.code.toByte())
        buffer.putShort(masterGain.toShort())
        for (i in 0 until EQUALIZER_BANDS) {
            val band = bands.getOrElse(i) { UNUSED_BAND }
            buffer.putShort(band.frequency.toShort())
            buffer.putShort(band.gain.toShort())
            buffer.putShort(band.q.toShort())
            buffer.put(band.type.toByte())
        }
        return buffer.array()
    }

    /** Encodes the value of an equalizer record, for example one that the earbuds reported before. */
    fun encodeEqualizer(value: ByteArray): ByteArray = encodeFrame(ID_EQUALIZER, value)

    /** Returns the active preset, or null if the value is malformed or the preset is not known. */
    fun decodeEqualizerPreset(value: ByteArray): QcyEqPreset? =
        if (value.size == EQUALIZER_VALUE_LENGTH) QcyEqPreset.fromCode(value[0].toInt() and 0xFF) else null

    /** Returns the custom curve, or null if the value is malformed or the user interface can not show the curve. */
    fun decodeCustomEqualizer(value: ByteArray): QcyCustomEq? {
        if (decodeEqualizerPreset(value) != QcyEqPreset.CUSTOM) {
            return null
        }
        val buffer = ByteBuffer.wrap(value, 1, value.size - 1).order(ByteOrder.LITTLE_ENDIAN)
        val masterGain = buffer.short.toInt()
        val bands = List(EQUALIZER_BANDS) {
            QcyEqBand(
                frequency = buffer.short.toInt() and 0xFFFF,
                gain = buffer.short.toInt(),
                q = buffer.short.toInt() and 0xFFFF,
                type = buffer.get().toInt() and 0xFF,
            )
        }
        return QcyCustomEq.fromBands(bands.filter { it.frequency != 0 }, masterGain)
    }

    /** Returns the records in a frame, or an empty list if the frame is malformed. */
    fun decodeFrame(frame: ByteArray): List<Record> {
        if (frame.size < 2 || (frame[0].toInt() and 0xFF) != FRAME_START ||
            (frame[1].toInt() and 0xFF) != frame.size - 2
        ) {
            return emptyList()
        }

        val records = mutableListOf<Record>()
        var pos = 2
        while (pos < frame.size) {
            if (pos + 2 > frame.size) {
                return emptyList()
            }
            val id = frame[pos].toInt() and 0xFF
            val end = pos + 2 + (frame[pos + 1].toInt() and 0xFF)
            if (end > frame.size) {
                return emptyList()
            }
            records.add(Record(id, frame.copyOfRange(pos + 2, end)))
            pos = end
        }
        return records
    }

    /**
     * Returns the batteries in the order left, right, case. An entry is null if the earbuds do not know its level,
     * for example because that earbud is not connected.
     */
    fun decodeBatteries(value: ByteArray): List<Battery?> = value.map {
        val level = it.toInt() and 0x7F
        if (level in 1..100) Battery(level, (it.toInt() and 0x80) != 0) else null
    }

    /** Returns the firmware version of each earbud, left first. */
    fun decodeFirmwareVersions(value: ByteArray): List<String> = value.toList()
        .chunked(FIRMWARE_VERSION_LENGTH)
        .filter { it.size == FIRMWARE_VERSION_LENGTH }
        .map { version -> version.joinToString(".") { (it.toInt() and 0xFF).toString() } }

    private fun encodeFrame(id: Int, value: ByteArray): ByteArray =
        byteArrayOf(FRAME_START.toByte(), (value.size + 2).toByte(), id.toByte(), value.size.toByte()) + value
}
