/*  Copyright (C) 2026 fds2610, Yeia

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.ninebot

import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.LabeledEntry

/**
 * Frame layout of the Ninebot BLE-UART protocol, before encryption (see [NinebotCrypto]):
 * `5A A5 <len> <src> <dst> <cmd> <index> <data...>`, where `len` is the number of data bytes. An encrypted
 * frame carries 6 more bytes (MAC / checksum and counter), i.e. is `len + 13` bytes long.
 */
object NinebotProtocol {
    /** Old addressing of the boards, see [NinebotModel] for the per family addresses. */
    const val ID_BLE_F2 = 0x21
    const val ID_BLE_MOPED = 0x04
    const val ID_PHONE = 0x3E

    const val CMD_READ = 0x01
    const val CMD_WRITE = 0x02
    const val CMD_WRITE_NOREPLY = 0x03
    const val CMD_READ_ACK = 0x04
    const val CMD_WRITE_ACK = 0x05
    const val CMD_INIT = 0x5B
    const val CMD_PING = 0x5C
    const val CMD_PAIR = 0x5D

    /** Length of the start of the frame (`5A A5 <len>`). */
    const val HEADER_SIZE = 3

    /** Number of bytes added by [NinebotCrypto] to the frame. */
    const val TRAILER_SIZE = 6

    private const val SYNC_1 = 0x5A
    const val SYNC_GEN2 = 0xA5
    const val SYNC_GEN3 = 0xB5

    /** Whether the two bytes are a frame start of either generation. */
    fun isSync(a: Byte, b: Byte): Boolean =
        a.toInt() and 0xff == SYNC_1 && ((b.toInt() and 0xff) == SYNC_GEN2 || (b.toInt() and 0xff) == SYNC_GEN3)

    /** A decoded frame. */
    class Message(val src: Int, val dst: Int, val cmd: Int, val index: Int, val data: ByteArray) {
        /** Little endian value of the first [size] data bytes. */
        fun uint(size: Int = data.size): Int {
            var result = 0
            for (i in 0 until minOf(size, data.size, 4)) {
                result = result or ((data[i].toInt() and 0xff) shl (8 * i))
            }
            return result
        }

        override fun toString() =
            "Message(src=0x%02x, dst=0x%02x, cmd=0x%02x, index=0x%02x, data=%s)".format(
                src, dst, cmd, index, data.joinToString("") { "%02x".format(it) }
            )
    }

    /** Builds a clear frame from the phone to [dst] with the sync byte of the generation ([SYNC_GEN2] or [SYNC_GEN3]). */
    fun build(dst: Int, cmd: Int, index: Int, data: ByteArray = ByteArray(0), sync: Int = SYNC_GEN2): ByteArray {
        return byteArrayOf(SYNC_1.toByte(), sync.toByte(), data.size.toByte(), ID_PHONE.toByte(), dst.toByte(), cmd.toByte(), index.toByte()) + data
    }

    fun read(dst: Int, register: Int, size: Int): ByteArray =
        build(dst, CMD_READ, register, byteArrayOf(size.toByte()))

    /** The original app writes the battery and the mode register with an answer and everything else without one. */
    fun write(dst: Int, register: Int, value: Int, size: Int = 2, reply: Boolean = false): ByteArray =
        build(
            dst, if (reply) CMD_WRITE else CMD_WRITE_NOREPLY, register,
            ByteArray(size) { (value shr (8 * it)).toByte() }
        )

    /** Parses a clear frame, null if it is not one. */
    fun parse(frame: ByteArray): Message? {
        if (frame.size < HEADER_SIZE + 4 || !isSync(frame[0], frame[1])) return null
        val len = frame[2].toInt() and 0xff
        if (frame.size < HEADER_SIZE + 4 + len) return null
        return Message(
            src = frame[3].toInt() and 0xff,
            dst = frame[4].toInt() and 0xff,
            cmd = frame[5].toInt() and 0xff,
            index = frame[6].toInt() and 0xff,
            data = frame.copyOfRange(7, 7 + len),
        )
    }

    /**
     * Collects the notification chunks (20 bytes at a time) to complete encrypted frames. The buffer is
     * scanned for the frame sync of either generation, so a frame survives arbitrary chunk boundaries,
     * leading garbage and several frames in one chunk.
     */
    class Reassembler {
        private var buffer = ByteArray(0)

        /** Adds [chunk] and returns every frame it completes (the rest stays buffered). */
        fun feed(chunk: ByteArray): List<ByteArray> {
            buffer += chunk
            val frames = ArrayList<ByteArray>()
            while (true) {
                var start = -1
                for (i in 0 until buffer.size - 1) {
                    if (isSync(buffer[i], buffer[i + 1])) {
                        start = i
                        break
                    }
                }
                if (start < 0) {
                    // Keep a trailing sync byte, it may be the first half of a cut frame start
                    buffer = buffer.takeLast(if (buffer.size > 0 && buffer.last().toInt() == 0x5A) 1 else 0).toByteArray()
                    break
                }
                if (start > 0) {
                    // Drop what came before the frame, e.g. stale bytes of a lost one
                    buffer = buffer.copyOfRange(start, buffer.size)
                }
                if (buffer.size < HEADER_SIZE + 1) break
                val total = (buffer[2].toInt() and 0xff) + HEADER_SIZE + 4 + TRAILER_SIZE
                if (buffer.size < total) break
                frames.add(buffer.copyOf(total))
                buffer = buffer.copyOfRange(total, buffer.size)
            }
            return frames
        }

        fun reset() {
            buffer = ByteArray(0)
        }
    }
}

/** Behavior of the kinetic energy recovery system (`CTRL 0x7B`). */
enum class NinebotKers(val code: Int, override val label: Int) : LabeledEntry {
    WEAK(0, R.string.ninebot_kers_weak),
    MEDIUM(1, R.string.ninebot_kers_medium),
    STRONG(2, R.string.ninebot_kers_strong),
    ;

    companion object {
        fun fromCode(code: Int): NinebotKers? = entries.find { it.code == code }
    }
}

/** A selectable value of the mode register of a scooter family ([NinebotModel.modes]). */
interface NinebotModeEntry : LabeledEntry {
    val code: Int
    val shortName: String

    /** Lowercase name of the entry, as stored in the preferences. */
    val prefName: String
}

/** Riding mode of the scooter (`CTRL 0x75`). */
enum class NinebotRideMode(override val code: Int, override val label: Int, override val shortName: String) :
    NinebotModeEntry {
    DYNAMIC(0, R.string.ninebot_mode_dynamic, "D"),
    ECO(1, R.string.ninebot_mode_eco, "Eco"),
    SPORT(2, R.string.ninebot_mode_sport, "S"),
    ;

    override val prefName: String get() = name.lowercase()

    companion object {
        fun fromCode(code: Int): NinebotRideMode? = entries.find { it.code == code }
    }
}

/**
 * Sport acceleration level of the MAX G3 (`VCU 0x6E`), written only while the scooter stands
 * still. Which level is "eco", "standard" or "max" is not confirmed, so they are plain numbers.
 */
enum class NinebotAcceleration(override val code: Int, override val label: Int, override val shortName: String) :
    NinebotModeEntry {
    LEVEL_1(1, R.string.ninebot_acceleration_1, "1"),
    LEVEL_2(2, R.string.ninebot_acceleration_2, "2"),
    LEVEL_3(3, R.string.ninebot_acceleration_3, "3"),
    ;

    override val prefName: String get() = name.lowercase()

    companion object {
        fun fromCode(code: Int): NinebotAcceleration? = entries.find { it.code == code }
    }
}

/** Charge limit of the battery (`BATT 0x3F`). */
enum class NinebotChargeLimit(val percent: Int, override val label: Int) : LabeledEntry {
    LIMIT_95(95, R.string.ninebot_charge_limit_95),
    LIMIT_100(100, R.string.ninebot_charge_limit_100),
    ;

    companion object {
        fun fromPercent(percent: Int): NinebotChargeLimit? = entries.find { it.percent == percent }
    }
}
