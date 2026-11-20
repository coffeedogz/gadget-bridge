/*
    Copyright (C) 2026 JPRG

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
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/
package nodomain.freeyourgadget.gadgetbridge.service.devices.coospo

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.TreeMap

/**
 * Tools for the pure protocol logic for the Coospo CS500 (no Android/BLE dependencies).
 *
 * Based on what is visible in Bluetooth HCI snoop captures of the official app talking to a CS500
 * (and on a working prototype that was checked against the device). Some data seems to use
 * the protobuf format but without enough information to write a .proto file I prefer to decode
 * the known data manually.
 *
 * Control channels fda1 / fda2 / fda3 carry frames of this shape:
 *
 *   0x7E | role+seq | 0x00 | LEN | opcode (2 bytes) | payload | CRC16 (2 bytes, big endian) | 0x7F
 *
 *   role+seq  high nibble: role (fixed per channel and direction, see the ROLE_ constants),
 *             low nibble: sequence number 0..15. A response/ack repeats the sequence number
 *             of the message it belongs to.
 *   0x00      always 0x00 in the captures
 *   LEN       number of bytes from role+seq up to and including the CRC, counted BEFORE byte stuffing
 *   opcode    two bytes, see the OP_ constants. Acks have no opcode and no payload (LEN = 5).
 *   payload   a few bytes in a tag/length/value layout, see [buildFileRequest] and [parseFileAnnouncement]
 *   CRC16     CRC-16/CCITT-FALSE over role+seq .. payload, computed BEFORE byte stuffing
 *
 * Byte stuffing: 0x7D, 0x7E and 0x7F must not appear between the start and end marker. They are sent as
 * the pairs 7D 01, 7D 02 and 7D 03 (seen in captures). The code applies this to EVERYTHING between the
 * markers, including the length and the CRC, and has the CRC computed over the unstuffed bytes. That is
 * the usual way to do it; the captures show it for payload bytes, for the CRC it still has to be
 * confirmed with a frame whose CRC contains one of those values (see the test vector in the unit test).
 *
 * The fda4 bulk channel is not framed this way, see [parseChunk].
 */
object CoospoCS500Protocol {

    const val SOF = 0x7E // begin
    const val EOF = 0x7F // end
    const val ESC = 0x7D // encoding for 0x7E, 7F and 7D itself

    // --- role bytes (high nibble), as seen in the captures --------------------------------
    // fda1: request / response channel
    const val ROLE_FDA1_REQUEST = 0x00 // app -> device
    const val ROLE_FDA1_RESPONSE = 0x10 // device -> app
    const val ROLE_FDA1_ACK = 0x20 // app -> device, for every response

    // fda2: second command channel (settings, transfer confirmation)
    const val ROLE_FDA2_REQUEST = 0x40 // app -> device

    // fda3: transfer control channel, here the DEVICE starts the exchange
    const val ROLE_FDA3_NOTICE = 0x80 // device -> app
    const val ROLE_FDA3_ACK = 0xA0 // app -> device, for every notice

    // --- opcodes (two bytes behind LEN), as seen in the captures ---------------------------
    const val OP_FILE_REQUEST = 0x0029 // app -> device on fda1: 0A <len> <file name>
    const val OP_FILE_ANNOUNCEMENT = 0x002B // device -> app on fda3: 0A <len> <file name> 10 <size, doubled>
    const val OP_TRANSFER_END = 0x002E // device -> app on fda3: no payload, bulk transfer is over
    const val OP_TRANSFER_CONFIRM = 0x002F // app -> device on fda2: payload 08 01
    const val OP_PREPARE = 0x0032 // app -> device on fda1, no payload; sent before every file request

    /** fda4 chunks are discarded above this index (guards against garbage allocating huge gap lists). */
    private const val MAX_CHUNK_INDEX = 200_000

    // =======================================================================================
    // CRC / byte stuffing
    // =======================================================================================

    /** CRC-16/CCITT-FALSE (poly 0x1021, init 0xFFFF, no reflect, no xorout). */
    fun crc16CcittFalse(data: ByteArray, length: Int = data.size): Int {
        var crc = 0xFFFF
        for (i in 0 until length) {
            crc = crc xor ((data[i].toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) (crc shl 1) xor 0x1021 else (crc shl 1)
                crc = crc and 0xFFFF
            }
        }
        return crc
    }

    /** 0x7D -> 7D 01, 0x7E -> 7D 02, 0x7F -> 7D 03. */
    fun escape(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(data.size + 8)
        for (b in data) {
            val v = b.toInt() and 0xFF
            if (v == ESC || v == SOF || v == EOF) {
                out.write(ESC)
                out.write(v - 0x7C)
            } else {
                out.write(v)
            }
        }
        return out.toByteArray()
    }

    /**
     * Reverse of [escape]. A 0x7D followed by anything other than 01, 02 or 03 was never seen; it is
     * passed through unchanged, so such a frame shows up as a CRC mismatch in the log instead of being
     * silently "repaired" by a guess.
     */
    fun unescape(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(data.size)
        var i = 0
        while (i < data.size) {
            val v = data[i].toInt() and 0xFF
            val next = if (i + 1 < data.size) data[i + 1].toInt() and 0xFF else -1
            if (v == ESC && next in 1..3) {
                out.write(next + 0x7C)
                i += 2
            } else {
                out.write(v)
                i++
            }
        }
        return out.toByteArray()
    }

    // =======================================================================================
    // Frame building / parsing
    // =======================================================================================

    /**
     * Builds a complete frame including CRC and byte stuffing.
     * @param opcode null for acks
     */
    fun buildFrame(role: Int, sid: Int, opcode: Int?, payload: ByteArray = ByteArray(0)): ByteArray {
        val len = 3 + (if (opcode != null) 2 else 0) + payload.size + 2
        require(len <= 0xFF) { "frame too long for a one byte length field: $len" }

        val raw = ByteArrayOutputStream(len)
        raw.write((role and 0xF0) or (sid and 0x0F))
        raw.write(0x00)
        raw.write(len)
        if (opcode != null) {
            raw.write((opcode shr 8) and 0xFF)
            raw.write(opcode and 0xFF)
        }
        raw.write(payload)
        val withoutCrc = raw.toByteArray()

        val crc = crc16CcittFalse(withoutCrc)
        val unstuffed = ByteArrayOutputStream(len)
        unstuffed.write(withoutCrc)
        unstuffed.write((crc shr 8) and 0xFF)
        unstuffed.write(crc and 0xFF)

        val wire = ByteArrayOutputStream(len + 8)
        wire.write(SOF)
        wire.write(escape(unstuffed.toByteArray()))
        wire.write(EOF)
        return wire.toByteArray()
    }

    /** Ack for a response (use [ROLE_FDA1_ACK]) or a notice (use [ROLE_FDA3_ACK]). Header + CRC only. */
    fun buildAck(ackRole: Int, sid: Int): ByteArray = buildFrame(ackRole, sid, null)

    /** Sent before each file request, no payload. */
    fun buildPrepare(sid: Int): ByteArray = buildFrame(ROLE_FDA1_REQUEST, sid, OP_PREPARE)

    /**
     * Payload: 0A <name length> <name bytes>. The length is one byte, so the name can be 1..127 bytes.
     * @throws IllegalArgumentException if the name has a different length
     */
    fun buildFileRequest(filename: String, sid: Int): ByteArray {
        val name = filename.toByteArray(StandardCharsets.US_ASCII)
        require(name.size in 1..127) { "file name must be 1..127 bytes long" }
        val payload = ByteArray(2 + name.size)
        payload[0] = 0x0A
        payload[1] = name.size.toByte()
        name.copyInto(payload, 2)
        return buildFrame(ROLE_FDA1_REQUEST, sid, OP_FILE_REQUEST, payload)
    }

    /** Sent on fda2 after the device announced the end of the transfer. Payload 08 01 in every capture. */
    fun buildTransferConfirm(sid: Int): ByteArray =
        buildFrame(ROLE_FDA2_REQUEST, sid, OP_TRANSFER_CONFIRM, byteArrayOf(0x08, 0x01))

    /** @param crcOk false if the CRC did not match (the frame is still returned so the caller can decide) */
    class Frame(
        val role: Int,
        val sid: Int,
        val opcode: Int?,
        val payload: ByteArray,
        val crcOk: Boolean
    )

    /** Parses one complete wire frame (SOF ... EOF). Returns null if it is structurally invalid. */
    fun parseFrame(wire: ByteArray): Frame? {
        if (wire.size < 7) return null
        if ((wire[0].toInt() and 0xFF) != SOF || (wire[wire.size - 1].toInt() and 0xFF) != EOF) return null

        val raw = unescape(wire.copyOfRange(1, wire.size - 1))
        if (raw.size < 5) return null

        val first = raw[0].toInt() and 0xFF
        val crcRx = ((raw[raw.size - 2].toInt() and 0xFF) shl 8) or (raw[raw.size - 1].toInt() and 0xFF)
        val crcOk = crc16CcittFalse(raw, raw.size - 2) == crcRx

        val hasOpcode = raw.size >= 7
        val opcode = if (hasOpcode) ((raw[3].toInt() and 0xFF) shl 8) or (raw[4].toInt() and 0xFF) else null
        val payload = if (hasOpcode) raw.copyOfRange(5, raw.size - 2) else ByteArray(0)

        return Frame(
            role = first and 0xF0,
            sid = first and 0x0F,
            opcode = opcode,
            payload = payload,
            crcOk = crcOk
        )
    }

    /**
     * Reassembles frames that are spread over several notifications (or several frames in one
     * notification): everything from a 0x7E up to the next 0x7F is one frame. This is unambiguous
     * because byte stuffing keeps both markers out of the frame body. Use one instance per characteristic.
     */
    class FrameAssembler {
        private val buf = ByteArrayOutputStream()
        private var inFrame = false

        fun feed(chunk: ByteArray): List<ByteArray> {
            val complete = ArrayList<ByteArray>()
            for (b in chunk) {
                val v = b.toInt() and 0xFF
                if (v == SOF) {
                    buf.reset()
                    buf.write(v)
                    inFrame = true
                } else if (inFrame) {
                    buf.write(v)
                    if (v == EOF) {
                        complete.add(buf.toByteArray())
                        buf.reset()
                        inFrame = false
                    }
                }
            }
            return complete
        }

        fun reset() {
            buf.reset()
            inFrame = false
        }
    }

    // =======================================================================================
    // File announcement payload
    // =======================================================================================

    /**
     * Announcement of a file that is about to be sent (opcode 0x2B).
     * [size] is the real size in bytes; null if the field is absent.
     * A malformed payload gives whatever could be read before the damage (possibly nothing).
     */
    class FileAnnouncement(val filename: String?, val size: Long?)

    /**
     * The payload is a sequence of fields, each starting with a tag byte:
     *   0A <len> <text>     the file name
     *   10 <number>         the size, as a variable length number (7 bits per byte, high bit = more follows)
     *
     * In every capture the number is exactly twice the real size (80210 for a 40105 byte file, 320 for a
     * 160 byte file). That is the "zigzag" mapping of signed numbers ((n shl 1) xor (n shr 63)), so the real
     * size is [zigzagDecode] of the number. Unknown fields are skipped.
     */
    fun parseFileAnnouncement(payload: ByteArray): FileAnnouncement {
        var name: String? = null
        var size: Long? = null
        var i = 0
        loop@ while (i < payload.size) {
            val tag = payload[i].toInt() and 0xFF
            i++
            if ((tag and 0x80) != 0) break@loop // multi byte tags never seen
            when (tag and 0x07) {
                0 -> { // number
                    val n = readVarint(payload, i) ?: break@loop
                    i = n.second
                    if (tag == 0x10) size = zigzagDecode(n.first)
                }
                2 -> { // length + bytes
                    val l = readVarint(payload, i) ?: break@loop
                    i = l.second
                    val len = l.first.toInt()
                    if (len < 0 || i + len > payload.size) break@loop
                    if (tag == 0x0A) name = String(payload, i, len, StandardCharsets.US_ASCII)
                    i += len
                }
                1 -> i += 8 // 8 fixed bytes
                5 -> i += 4 // 4 fixed bytes
                else -> break@loop
            }
        }
        return FileAnnouncement(name, size)
    }

    /** Returns (value, index after the number) or null if the number is cut off. */
    private fun readVarint(data: ByteArray, start: Int): Pair<Long, Int>? {
        var result = 0L
        var shift = 0
        var i = start
        while (i < data.size && shift < 64) {
            val b = data[i].toInt() and 0xFF
            i++
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return Pair(result, i)
            shift += 7
        }
        return null
    }

    /** Maps 0, 1, 2, 3, 4 ... back to 0, -1, 1, -2, 2 ... (80210 -> 40105). */
    fun zigzagDecode(v: Long): Long = (v ushr 1) xor -(v and 1L)

    // =======================================================================================
    // filelist.txt
    // =======================================================================================

    /**
     * One line of filelist.txt: "<YYYYMMDDHHMMSS>.fit <size in bytes>".
     * [startTimeMillis] comes from the file name (null if the name does not have that form).
     */
    class ActivityFileEntry(val filename: String, val size: Int, val startTimeMillis: Long?)

    private val FILENAME_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")

    /**
     * The filename is the start date and time of the activity using the device time zone.
     * Let's assume that it is local time so [zone] should be the phone's zone.
     * (The device doesn't seem to offer automatic daylight saving but as the device display
     * the current time on the start page, the user will probably always set the correct time zone)
     */
    fun startTimeMillisFromName(filename: String, zone: ZoneId): Long? =
        try {
            LocalDateTime.parse(filename.removeSuffix(".fit"), FILENAME_TIME_FORMAT)
                .atZone(zone).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            null
        }

    fun parseFilelist(content: ByteArray, zone: ZoneId): List<ActivityFileEntry> {
        val entries = ArrayList<ActivityFileEntry>()
        for (line in String(content, StandardCharsets.US_ASCII).split(Regex("\\r?\\n"))) {
            if (line.isBlank()) continue
            val parts = line.trim().split(Regex("\\s+"))
            val size = if (parts.size == 2) parts[1].toIntOrNull() else null
            if (size == null) {
                continue
            }
            entries.add(ActivityFileEntry(parts[0], size, startTimeMillisFromName(parts[0], zone)))
        }
        return entries
    }

    // =======================================================================================
    // fda4 bulk chunks
    // =======================================================================================

    class Chunk(val index: Int, val content: ByteArray, val checksumValid: Boolean)

    /**
     * fda4 notification: (4 bytes chunk index, big-endian) (content...) (1 byte checksum)
     *
     * checksum = (sum of the content bytes + the four index bytes, each added separately) & 0xFF,
     * i.e. the sum of every byte in front of the checksum.
     * For an index below 256 this is the same as (sum(content) + index) & 0xFF, which is all that a
     * capture of a file with fewer than 256 chunks (about 48 KB) can show. For larger indices the two
     * differ, and the byte sum is what the first working Kotlin implementation used.
     */
    fun parseChunk(raw: ByteArray): Chunk? {
        if (raw.size < 5) return null
        val index = ((raw[0].toInt() and 0xFF) shl 24) or
                ((raw[1].toInt() and 0xFF) shl 16) or
                ((raw[2].toInt() and 0xFF) shl 8) or
                (raw[3].toInt() and 0xFF)
        if (index < 0 || index > MAX_CHUNK_INDEX) return null

        var sum = 0
        for (i in 0 until raw.size - 1) sum += raw[i].toInt() and 0xFF
        val valid = (sum and 0xFF) == (raw[raw.size - 1].toInt() and 0xFF)

        return Chunk(index, raw.copyOfRange(4, raw.size - 1), valid)
    }

    /** Collects chunks, detects gaps and reassembles the file. */
    class ChunkBuffer {
        private val chunks = TreeMap<Int, ByteArray>()

        var checksumErrors = 0
            private set

        val count: Int get() = chunks.size

        /** sum of received data for a progress bar */
        var totalBytes = 0L
            private set

        fun clear() {
            chunks.clear()
            checksumErrors = 0
            totalBytes = 0
        }

        fun add(chunk: Chunk) {
            if (!chunk.checksumValid) checksumErrors++
            val replaced = chunks.put(chunk.index, chunk.content)
            totalBytes += chunk.content.size - (replaced?.size ?: 0)
        }

        /** Indices missing between 0 and the highest index received. (A lost TAIL is only detectable via the file size.) */
        fun missingIndices(): List<Int> {
            if (chunks.isEmpty()) return emptyList()
            val missing = ArrayList<Int>()
            for (i in 0..chunks.lastKey()) {
                if (!chunks.containsKey(i)) missing.add(i)
            }
            return missing
        }

        fun assemble(): ByteArray {
            val out = ByteArrayOutputStream()
            for (v in chunks.values) out.write(v)
            return out.toByteArray()
        }
    }

    // =======================================================================================
    // FIT sanity check (diagnostic, the FIT file format is public)
    // =======================================================================================

    /** FIT CRC-16 as defined by the public FIT SDK (poly 0xA001 reflected, init 0). */
    fun fitCrc16(data: ByteArray, length: Int = data.size): Int {
        var crc = 0
        for (i in 0 until length) {
            crc = crc xor (data[i].toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 1) != 0) (crc ushr 1) xor 0xA001 else (crc ushr 1)
            }
        }
        return crc and 0xFFFF
    }

    /**
     * Checks FIT header (size, ".FIT" signature, data_size) and the trailing file CRC.
     * @return null if the file looks like a complete FIT file, otherwise a short reason
     */
    fun validateFit(bytes: ByteArray): String? {
        if (bytes.size < 14) return "file too short (${bytes.size} bytes)"
        val headerSize = bytes[0].toInt() and 0xFF
        if (headerSize != 12 && headerSize != 14) return "unexpected FIT header size $headerSize"
        if ((bytes[8].toInt() and 0xFF) != 0x2E || (bytes[9].toInt() and 0xFF) != 0x46 ||
            (bytes[10].toInt() and 0xFF) != 0x49 || (bytes[11].toInt() and 0xFF) != 0x54
        ) return "missing .FIT signature"

        val dataSize = (bytes[4].toLong() and 0xFF) or
                ((bytes[5].toLong() and 0xFF) shl 8) or
                ((bytes[6].toLong() and 0xFF) shl 16) or
                ((bytes[7].toLong() and 0xFF) shl 24)
        val expected = headerSize + dataSize + 2
        if (bytes.size.toLong() != expected) return "size ${bytes.size} != header+data+crc ($expected)"

        val crcFile = (bytes[bytes.size - 2].toInt() and 0xFF) or ((bytes[bytes.size - 1].toInt() and 0xFF) shl 8)
        if (fitCrc16(bytes, bytes.size - 2) != crcFile) return "FIT file CRC mismatch"
        return null
    }

    fun hex(data: ByteArray): String = data.joinToString("") { "%02X".format(it) }
}
