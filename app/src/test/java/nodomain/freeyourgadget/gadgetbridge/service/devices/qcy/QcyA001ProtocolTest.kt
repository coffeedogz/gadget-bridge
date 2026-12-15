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

import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyCustomEq
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyEqPreset
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyEqSlider
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyNoiseScene
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyTouchAction
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyTouchGesture
import nodomain.freeyourgadget.gadgetbridge.devices.qcy.QcyWearMusic
import nodomain.freeyourgadget.gadgetbridge.service.devices.qcy.QcyA001Protocol.Battery
import nodomain.freeyourgadget.gadgetbridge.service.devices.qcy.QcyA001Protocol.NoiseControl
import nodomain.freeyourgadget.gadgetbridge.service.devices.qcy.QcyA001Protocol.WearDetection
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The frames were captured between MeloBuds Pro earbuds (firmware 2.0.6) and the official app. */
class QcyA001ProtocolTest {
    private fun bytes(hex: String): ByteArray = GB.hexStringToByteArray(hex)

    private val noiseControlFrames = mapOf(
        "ff051703010500" to NoiseControl.NoiseCancelling(QcyNoiseScene.ADAPTIVE, 0),
        "ff051703010100" to NoiseControl.NoiseCancelling(QcyNoiseScene.INDOOR, 0),
        "ff051703010102" to NoiseControl.NoiseCancelling(QcyNoiseScene.INDOOR, 2),
        "ff051703010202" to NoiseControl.NoiseCancelling(QcyNoiseScene.COMMUTING, 2),
        "ff051703010300" to NoiseControl.NoiseCancelling(QcyNoiseScene.NOISY, 0),
        "ff051703010400" to NoiseControl.NoiseCancelling(QcyNoiseScene.ANTI_WIND, 0),
        "ff051703020000" to NoiseControl.Off,
        "ff051703030101" to NoiseControl.Transparency(voiceFocus = false, level = 1),
        "ff051703030106" to NoiseControl.Transparency(voiceFocus = false, level = 6),
        "ff051703030200" to NoiseControl.Transparency(voiceFocus = true, level = null),
    )

    @Test
    fun noiseControlMatchesTheOfficialApp() {
        for ((hex, noiseControl) in noiseControlFrames) {
            assertArrayEquals(hex, bytes(hex), QcyA001Protocol.encodeNoiseControl(noiseControl))

            val record = QcyA001Protocol.decodeFrame(bytes(hex)).single()
            assertEquals(QcyA001Protocol.ID_NOISE_CONTROL, record.id)
            assertEquals(hex, noiseControl, QcyA001Protocol.decodeNoiseControl(record.value))
        }
    }

    @Test
    fun noiseControlLevelsAreLimited() {
        assertArrayEquals(
            bytes("ff051703010102"),
            QcyA001Protocol.encodeNoiseControl(NoiseControl.NoiseCancelling(QcyNoiseScene.INDOOR, 9)),
        )
        assertArrayEquals(
            bytes("ff051703010500"),
            QcyA001Protocol.encodeNoiseControl(NoiseControl.NoiseCancelling(QcyNoiseScene.ADAPTIVE, 2)),
        )
        assertArrayEquals(
            bytes("ff051703030106"),
            QcyA001Protocol.encodeNoiseControl(NoiseControl.Transparency(voiceFocus = false, level = 9)),
        )
        assertArrayEquals(
            bytes("ff051703030101"),
            QcyA001Protocol.encodeNoiseControl(NoiseControl.Transparency(voiceFocus = false, level = 0)),
        )
    }

    @Test
    fun unknownNoiseControlIsIgnored() {
        assertNull(QcyA001Protocol.decodeNoiseControl(bytes("0105")))
        assertNull(QcyA001Protocol.decodeNoiseControl(bytes("010900")))
        assertNull(QcyA001Protocol.decodeNoiseControl(bytes("030900")))
        assertNull(QcyA001Protocol.decodeNoiseControl(bytes("090000")))
    }

    @Test
    fun requestMatchesTheOfficialApp() {
        assertArrayEquals(bytes("ff03fe0117"), QcyA001Protocol.encodeRequest(QcyA001Protocol.ID_NOISE_CONTROL))
    }

    @Test
    fun frameWithMultipleRecords() {
        val records = QcyA001Protocol.decodeFrame(
            bytes(
                "ff302c0400010101080319190f09010217030105001001001601320401022301002401011f0205001d02080f190457513030"
            )
        )

        assertEquals(
            listOf(0x2c, 0x08, 0x09, 0x17, 0x10, 0x16, 0x04, 0x23, 0x24, 0x1f, 0x1d, 0x19),
            records.map { it.id },
        )
        assertEquals("WQ00", String(records.last().value, Charsets.US_ASCII))
    }

    @Test
    fun malformedFramesAreIgnored() {
        for (hex in listOf("", "ff", "fe051703010500", "ff0517030105", "ff05170301050000", "ff051704010500", "ff0117")) {
            assertTrue(hex, QcyA001Protocol.decodeFrame(bytes(hex)).isEmpty())
        }
        // A valid record followed by a truncated one
        assertTrue(QcyA001Protocol.decodeFrame(bytes("ff051601321703")).isEmpty())
    }

    @Test
    fun batteries() {
        assertEquals(
            listOf(Battery(98, false), Battery(97, false), null),
            QcyA001Protocol.decodeBatteries(bytes("626100")),
        )
        // Left earbud restarting
        assertEquals(listOf(null, Battery(95, false), null), QcyA001Protocol.decodeBatteries(bytes("005f00")))
        // Charging in the case
        assertEquals(
            listOf(Battery(90, true), Battery(89, true), null),
            QcyA001Protocol.decodeBatteries(bytes("dad900")),
        )
        // Only percentages are valid
        assertEquals(listOf(Battery(100, true), null, null), QcyA001Protocol.decodeBatteries(bytes("e465ff")))
    }

    @Test
    fun firmwareVersions() {
        assertEquals(listOf("2.0.6", "2.0.6"), QcyA001Protocol.decodeFirmwareVersions(bytes("020006020006")))
        assertEquals(listOf("2.0.6"), QcyA001Protocol.decodeFirmwareVersions(bytes("0200060200")))
        assertTrue(QcyA001Protocol.decodeFirmwareVersions(bytes("")).isEmpty())
    }

    @Test
    fun equalizerPresetsMatchTheOfficialApp() {
        val curves = mapOf(
            QcyEqPreset.SPATIAL to "0a00001e000000460004dc00e0fc640000840338ff960000f00a9001640000e02e2c01500000b414d4fec80000",
            QcyEqPreset.DEFAULT to "0100001e000000460004dc00e0fc640000840338ff960000f00a9001640000e02e2c01500000b414d4fec80000",
            QcyEqPreset.POP to "0200001e000000280004dc00e0fc640000f00a5e01640000e02e2c01500000b414d4fec800003c00d4fe320000",
            QcyEqPreset.HEAVY_BASS to "0300001e000000460004dc00e0fc640000f00a6400640000e02e2003500000b4140cfec800003c00f4013c0000",
            QcyEqPreset.ROCK to "0400001e000000460004dc0018fc640000f00ac800640000e02e2c01500000b4149cffc800003c002c013c0000",
            QcyEqPreset.SOFT to "0500001e000000280004dc00e0fc640000f00a6400640000e02e6400500000b414d4fec800003c0038ff320000",
            QcyEqPreset.CLASSIC to "0600001e000000460004dc000cfe640000f00a6400640000e02e6400500000b4140cfec800003c00c8003c0000",
        )
        assertEquals(QcyEqPreset.entries.toSet() - QcyEqPreset.CUSTOM, curves.keys)

        for ((preset, curve) in curves) {
            val frame = bytes("ff91228f" + curve + "000000000000ff".repeat(14))
            assertEquals(147, frame.size)
            assertArrayEquals(preset.name, frame, QcyA001Protocol.encodeEqualizer(preset))

            val value = QcyA001Protocol.decodeFrame(frame).single().value
            assertEquals(preset, QcyA001Protocol.decodeEqualizerPreset(value))
            assertArrayEquals(preset.name, frame, QcyA001Protocol.encodeEqualizer(value))
        }
        assertNull(QcyA001Protocol.decodeEqualizerPreset(bytes("010000")))
    }

    @Test
    fun customEqualizerMatchesTheOfficialApp() {
        val customEq = QcyCustomEq(
            base = QcyEqPreset.CLASSIC,
            gains = mapOf(QcyEqSlider.HZ_31 to 8, QcyEqSlider.HZ_125 to -5, QcyEqSlider.HZ_16000 to 5),
            masterGain = -114,
        )
        val value = bytes(
            "808eff1f0020036400ff7d000cfe6400ff803ef4016400ff1e0000004600043c00c8003c0000dc000cfe640000" +
                "f00a6400640000b4140cfec80000e02e6400500000" + "000000000000ff".repeat(11)
        )

        assertArrayEquals(value, QcyA001Protocol.encodeCustomEqualizerValue(customEq))
        assertEquals(customEq, QcyA001Protocol.decodeCustomEqualizer(value))
        assertEquals(QcyEqPreset.CUSTOM, QcyA001Protocol.decodeEqualizerPreset(value))
    }

    @Test
    fun customEqualizerKeepsEachPresetAndBand() {
        for (base in QcyEqPreset.entries - QcyEqPreset.CUSTOM - QcyEqPreset.SPATIAL) {
            val unchanged = QcyCustomEq(base, QcyEqSlider.entries.associateWith { 0 }, 0)
            assertEquals(
                QcyCustomEq(base, emptyMap(), 0),
                QcyA001Protocol.decodeCustomEqualizer(QcyA001Protocol.encodeCustomEqualizerValue(unchanged)),
            )

            val changed = QcyCustomEq(base, QcyEqSlider.entries.associateWith { it.ordinal - 10 }, -1200)
            assertEquals(
                changed,
                QcyA001Protocol.decodeCustomEqualizer(QcyA001Protocol.encodeCustomEqualizerValue(changed)),
            )
        }
    }

    @Test
    fun customEqualizerThatCannotBeShown() {
        val value = QcyA001Protocol.encodeCustomEqualizerValue(
            QcyCustomEq(QcyEqPreset.POP, mapOf(QcyEqSlider.HZ_31 to 3), 0)
        )
        // Unknown frequency of the changed band
        assertNull(QcyA001Protocol.decodeCustomEqualizer(value.clone().also { it[3] = 40 }))
        // Unknown base curve
        assertNull(QcyA001Protocol.decodeCustomEqualizer(value.clone().also { it[10] = 40 }))
        // Not a custom curve
        assertNull(QcyA001Protocol.decodeCustomEqualizer(value.clone().also { it[0] = 1 }))
        assertNull(QcyA001Protocol.decodeCustomEqualizer(bytes("80")))
    }

    @Test
    fun switches() {
        assertEquals(true, QcyA001Protocol.decodeSwitch(bytes("01")))
        assertEquals(false, QcyA001Protocol.decodeSwitch(bytes("02")))
        assertEquals(false, QcyA001Protocol.decodeSwitch(bytes("00")))
        assertNull(QcyA001Protocol.decodeSwitch(bytes("")))
    }

    @Test
    fun balance() {
        assertEquals(QcyA001Protocol.BALANCE_CENTER, QcyA001Protocol.decodeBalance(bytes("32")))
        assertNull(QcyA001Protocol.decodeBalance(bytes("65")))
        assertNull(QcyA001Protocol.decodeBalance(bytes("ff")))
    }

    @Test
    fun minutes() {
        assertEquals(90, QcyA001Protocol.decodeMinutes(bytes("5a005a00")))
        assertNull(QcyA001Protocol.decodeMinutes(bytes("ffff0000")))
        assertFalse(QcyA001Protocol.hasMinutes(bytes("5a")))
    }

    @Test
    fun wearDetection() {
        val states = mapOf(
            "010101" to WearDetection(true, QcyWearMusic.PAUSE_RESUME, true),
            "010100" to WearDetection(true, QcyWearMusic.PAUSE_RESUME, false),
            "010301" to WearDetection(true, QcyWearMusic.PAUSE_RESUME_BOTH, true),
            "010201" to WearDetection(true, QcyWearMusic.PAUSE, true),
            "000001" to WearDetection(false, QcyWearMusic.OFF, true),
        )
        for ((hex, state) in states) {
            assertArrayEquals(hex, bytes("ff052c03$hex"), QcyA001Protocol.encodeWearDetection(state))
        }
        // The earbuds report an additional byte
        assertEquals(
            WearDetection(true, QcyWearMusic.PAUSE_RESUME_BOTH, true),
            QcyA001Protocol.decodeWearDetection(bytes("01030100")),
        )
        assertNull(QcyA001Protocol.decodeWearDetection(bytes("0103")))
        assertNull(QcyA001Protocol.decodeWearDetection(bytes("01040100")))
    }

    @Test
    fun touch() {
        assertArrayEquals(
            bytes("050b"),
            QcyA001Protocol.encodeTouch(QcyTouchGesture.TRIPLE_LEFT, QcyTouchAction.NOISE_CONTROL),
        )
        assertEquals(
            mapOf(
                QcyTouchGesture.SINGLE_LEFT to QcyTouchAction.NONE,
                QcyTouchGesture.SINGLE_RIGHT to QcyTouchAction.NONE,
                QcyTouchGesture.DOUBLE_LEFT to QcyTouchAction.VOLUME_DOWN,
                QcyTouchGesture.DOUBLE_RIGHT to QcyTouchAction.VOLUME_UP,
                QcyTouchGesture.TRIPLE_LEFT to QcyTouchAction.GAME_MODE,
                QcyTouchGesture.TRIPLE_RIGHT to QcyTouchAction.NEXT,
            ),
            QcyA001Protocol.decodeTouch(bytes("0100020003060405050706030700080000000000")),
        )
        // The action of the first gesture is not known, and the last pair is incomplete
        assertEquals(
            mapOf(QcyTouchGesture.SINGLE_RIGHT to QcyTouchAction.NEXT),
            QcyA001Protocol.decodeTouch(bytes("0109020303")),
        )
    }

    @Test
    fun name() {
        assertArrayEquals(bytes("ff0718057465737431"), QcyA001Protocol.encodeName("test1"))
        assertEquals("test1", QcyA001Protocol.decodeName(bytes("7465737431" + "00".repeat(27))))

        // At most 32 bytes, without splitting a character
        assertEquals("a".repeat(32), nameOf(QcyA001Protocol.encodeName("a".repeat(40))))
        assertEquals("a".repeat(31), nameOf(QcyA001Protocol.encodeName("a".repeat(31) + "é")))
        assertEquals("a".repeat(28) + "\uD83C\uDFA7", nameOf(QcyA001Protocol.encodeName("a".repeat(28) + "\uD83C\uDFA7b")))
    }

    private fun nameOf(frame: ByteArray): String =
        QcyA001Protocol.decodeName(QcyA001Protocol.decodeFrame(frame).single { it.id == QcyA001Protocol.ID_NAME }.value)

    @Test
    fun impossibleNoiseLevelsAreIgnored() {
        for (value in listOf("010103", "0101ff", "030100", "030107", "0301ff")) {
            assertNull(value, QcyA001Protocol.decodeNoiseControl(bytes(value)))
        }
    }
}
