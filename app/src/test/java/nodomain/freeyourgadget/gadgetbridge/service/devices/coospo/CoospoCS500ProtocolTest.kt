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

import nodomain.freeyourgadget.gadgetbridge.service.devices.coospo.CoospoCS500Protocol.Chunk
import nodomain.freeyourgadget.gadgetbridge.service.devices.coospo.CoospoCS500Protocol.ChunkBuffer
import nodomain.freeyourgadget.gadgetbridge.service.devices.coospo.CoospoCS500Protocol.FrameAssembler
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Expected byte sequences were computed with an independent Python implementation of the frame rules
 * described in CoospoCS500Protocol. The "file request filelist.txt" frame (CRC c3 d5) is identical to a
 * frame captured from the official app.
 */
class CoospoCS500ProtocolTest {

    private fun h(s: String): ByteArray = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private val p = CoospoCS500Protocol

    @Test fun crcCheckValue() {
        assertEquals(0x29B1, p.crc16CcittFalse("123456789".toByteArray()))
    }

    @Test fun fitCrcCheckValue() {
        assertEquals(0xBB3D, p.fitCrc16("123456789".toByteArray()))
    }

    @Test fun prepareFrame() {
        assertArrayEquals(h("7e 00 00 07 00 32 82 8d 7f"), p.buildPrepare(0))
    }

    @Test fun fileRequestMatchesRealCapture() {
        assertArrayEquals(h("7e 00 00 15 00 29 0a 0c 66 69 6c 65 6c 69 73 74 2e 74 78 74 c3 d5 7f"), p.buildFileRequest("filelist.txt", 0))
    }

    @Test fun acks() {
        assertArrayEquals(h("7e 21 00 05 2d cf 7f"), p.buildAck(p.ROLE_FDA1_ACK, 1))
        assertArrayEquals(h("7e a0 00 05 21 a5 7f"), p.buildAck(p.ROLE_FDA3_ACK, 0))
    }

    @Test fun transferConfirm() {
        assertArrayEquals(h("7e 45 00 09 00 2f 08 01 ce 86 7f"), p.buildTransferConfirm(5))
    }

    @Test fun byteStuffingPairs() {
        val raw = byteArrayOf(0x7D, 0x7E, 0x7F, 0x00, 0x01)
        assertArrayEquals(h("7d 01 7d 02 7d 03 00 01"), p.escape(raw))
        assertArrayEquals(raw, p.unescape(p.escape(raw)))
    }

    @Test fun unknownStuffingPairIsLeftAlone() {
        // 7D followed by anything but 01..03 was never seen; do not guess
        assertArrayEquals(h("7d 05 41"), p.unescape(h("7d 05 41")))
        assertArrayEquals(h("41 7d"), p.unescape(h("41 7d")))
    }

    @Test fun crcContainingAControlByteIsStuffed() {
        // CRC of this request is ...7D with sequence number 0. LEN stays the UNSTUFFED length (0x1B),
        // and the CRC is computed over the unstuffed bytes.
        // Worth a check against a real device: request this file and see that it is answered.
        val wire = p.buildFileRequest("20260907190033.fit", 0)
        assertArrayEquals(h("7e 00 00 1b 00 29 0a 12 32 30 32 36 30 39 30 37 31 39 30 30 33 33 2e 66 69 74 d3 7d 01 7f"), wire)
        assertEquals(0x1B, wire[3].toInt())

        val f = p.parseFrame(wire)!!
        assertTrue(f.crcOk)
        assertEquals(p.OP_FILE_REQUEST, f.opcode)
    }

    @Test fun payloadWithControlBytesSurvivesARoundTrip() {
        val payload = h("0a 03 7d 7e 7f")
        val wire = p.buildFrame(p.ROLE_FDA1_REQUEST, 2, p.OP_FILE_REQUEST, payload)
        assertArrayEquals(h("7e 02 00 0c 00 29 0a 03 7d 01 7d 02 7d 03 b0 eb 7f"), wire)
        // neither marker may appear inside the frame
        for (i in 1 until wire.size - 1) {
            assertFalse(wire[i].toInt() == 0x7E || wire[i].toInt() == 0x7F)
        }

        val f = p.parseFrame(wire)!!
        assertTrue(f.crcOk)
        assertEquals(2, f.sid)
        assertArrayEquals(payload, f.payload)
    }

    @Test fun parseOwnFrame() {
        val f = p.parseFrame(p.buildFileRequest("filelist.txt", 3))!!
        assertTrue(f.crcOk)
        assertEquals(p.ROLE_FDA1_REQUEST, f.role)
        assertEquals(3, f.sid)
        assertEquals(p.OP_FILE_REQUEST, f.opcode)
        assertArrayEquals(h("0a 0c 66 69 6c 65 6c 69 73 74 2e 74 78 74"), f.payload)
    }

    @Test fun parseAckHasNoOpcode() {
        val f = p.parseFrame(p.buildAck(p.ROLE_FDA3_ACK, 7))!!
        assertNull(f.opcode)
        assertEquals(p.ROLE_FDA3_ACK, f.role)
        assertEquals(7, f.sid)
        assertEquals(0, f.payload.size)
        assertTrue(f.crcOk)
    }

    @Test fun announcementFrame() {
        // number on the wire is 80210 (varint d2 f2 04) = 2 x 40105
        val f = p.parseFrame(h("7e 80 00 1f 00 2b 0a 12 32 30 32 36 30 39 30 37 31 39 30 32 30 31 2e 66 69 74 10 d2 f2 04 09 86 7f"))!!
        assertTrue(f.crcOk)
        assertEquals(p.ROLE_FDA3_NOTICE, f.role)
        assertEquals(p.OP_FILE_ANNOUNCEMENT, f.opcode)

        val a = p.parseFileAnnouncement(f.payload)
        assertEquals("20260907190201.fit", a.filename)
        assertEquals(40105L, a.size)
    }

    @Test fun announcementSizeForDifferentMagnitudes() {
        // the number is the last field: the final byte of a multibyte number must not get lost
        assertEquals(1L, p.parseFileAnnouncement(h("0a 05 78 2e 66 69 74 10 02")).size)
        assertEquals(63L, p.parseFileAnnouncement(h("0a 05 78 2e 66 69 74 10 7e")).size)
        assertEquals(64L, p.parseFileAnnouncement(h("0a 05 78 2e 66 69 74 10 80 01")).size)
        assertEquals(127L, p.parseFileAnnouncement(h("0a 05 78 2e 66 69 74 10 fe 01")).size)
        assertEquals(128L, p.parseFileAnnouncement(h("0a 05 78 2e 66 69 74 10 80 02")).size)
        assertEquals(160L, p.parseFileAnnouncement(h("0a 05 78 2e 66 69 74 10 c0 02")).size)
        assertEquals(40105L, p.parseFileAnnouncement(h("0a 05 78 2e 66 69 74 10 d2 f2 04")).size)
        assertEquals(240000L, p.parseFileAnnouncement(h("0a 05 78 2e 66 69 74 10 80 a6 1d")).size)
        assertEquals(2147483647L, p.parseFileAnnouncement(h("0a 05 78 2e 66 69 74 10 fe ff ff ff 0f")).size)
    }

    @Test fun zigzag() {
        assertEquals(40105L, p.zigzagDecode(80210))
        assertEquals(160L, p.zigzagDecode(320))
        assertEquals(0L, p.zigzagDecode(0))
        assertEquals(-1L, p.zigzagDecode(1))
        assertEquals(1L, p.zigzagDecode(2))
    }

    @Test fun reorder() {
        // size field before the name field
        val a = p.parseFileAnnouncement(h("10 c0 02 0a 05 61 2e 66 69 74"))
        assertEquals("a.fit", a.filename)
        assertEquals(160L, a.size)
    }
    @Test fun unknown_skipped() {
        // an unknown field (tag 18) is skipped
        val a = p.parseFileAnnouncement(h("0a 05 61 2e 66 69 74 18 05 10 c0 02"))
        assertEquals("a.fit", a.filename)
        assertEquals(160L, a.size)
    }
    @Test fun fixed32_skipped() {
        // an unknown 4 byte field (tag 0d) is skipped
        val a = p.parseFileAnnouncement(h("0d 01 02 03 04 0a 05 61 2e 66 69 74"))
        assertEquals("a.fit", a.filename)
        assertEquals(null, a.size)
    }
    @Test fun zero_size_present() {
        // a size of 0 that is present stays 0
        val a = p.parseFileAnnouncement(h("0a 05 61 2e 66 69 74 10 00"))
        assertEquals("a.fit", a.filename)
        assertEquals(0L, a.size)
    }
    @Test fun truncated_varint() {
        // number is cut off: name is kept, size stays null
        val a = p.parseFileAnnouncement(h("0a 01 78 10 80"))
        assertEquals("x", a.filename)
        assertEquals(null, a.size)
    }
    @Test fun len_beyond() {
        // length points far beyond the data
        val a = p.parseFileAnnouncement(h("0a 7f"))
        assertEquals(null, a.filename)
        assertEquals(null, a.size)
    }
    @Test fun empty() {
        // nothing at all
        val a = p.parseFileAnnouncement(h(""))
        assertEquals(null, a.filename)
        assertEquals(null, a.size)
    }
    @Test fun no_size() {
        // the size field is absent: stays null
        val a = p.parseFileAnnouncement(h("0a 05 78 2e 66 69 74"))
        assertEquals("x.fit", a.filename)
        assertEquals(null, a.size)
    }

    @Test fun fileNameLengthIsLimitedToOneByte() {
        for (name in listOf("", "a".repeat(128))) {
            try {
                p.buildFileRequest(name, 0)
                fail("expected IllegalArgumentException for '$name'")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
        assertNotNull(p.buildFileRequest("a".repeat(127), 0)) // fits: LEN = 3 + 2 + 129 + 2 = 136
    }

    @Test fun tooLongFrameIsRejected() {
        try {
            p.buildFrame(p.ROLE_FDA1_REQUEST, 0, p.OP_FILE_REQUEST, ByteArray(300))
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // expected: the length field has one byte
        }
    }

    @Test fun frameAssemblerJoinsFragmentsAndSplitsMultipleFrames() {
        val wire = h("7e 80 00 1f 00 2b 0a 12 32 30 32 36 30 39 30 37 31 39 30 32 30 31 2e 66 69 74 10 d2 f2 04 09 86 7f")
        val asm = FrameAssembler()
        var frames = emptyList<ByteArray>()
        for (piece in wire.toList().chunked(5)) {
            frames = frames + asm.feed(piece.toByteArray())
        }
        assertEquals(1, frames.size)
        assertArrayEquals(wire, frames[0])

        val two = asm.feed(wire + p.buildAck(p.ROLE_FDA1_ACK, 1))
        assertEquals(2, two.size)
    }

    @Test fun chunkChecksumIsSumOfAllBytesIncludingTheFourIndexBytes() {
        // index 300 > 255: the four index bytes are added separately (211 here)
        val content = ByteArray(188) { ((it * 7) and 0xFF).toByte() }
        val head = byteArrayOf(0, 0, 0x01, 0x2C)
        val good = head + content + byteArrayOf(211.toByte())
        val bad = head + content + byteArrayOf(212.toByte())

        val c = p.parseChunk(good)!!
        assertEquals(300, c.index)
        assertTrue(c.checksumValid)
        assertArrayEquals(content, c.content)
        assertFalse(p.parseChunk(bad)!!.checksumValid)
    }

    @Test fun chunkBufferDetectsGapsAndReassembles() {
        fun chunk(i: Int, b: Int): Chunk {
            val raw = byteArrayOf(0, 0, 0, i.toByte(), b.toByte())
            val sum = raw.sumOf { it.toInt() and 0xFF } and 0xFF
            return p.parseChunk(raw + byteArrayOf(sum.toByte()))!!
        }
        val buf = ChunkBuffer()
        buf.add(chunk(0, 10)); buf.add(chunk(1, 11)); buf.add(chunk(3, 13))
        assertEquals(listOf(2), buf.missingIndices())
        assertEquals(3L, buf.totalBytes)

        buf.add(chunk(2, 12))
        assertTrue(buf.missingIndices().isEmpty())
        assertArrayEquals(byteArrayOf(10, 11, 12, 13), buf.assemble())
        assertEquals(0, buf.checksumErrors)
    }

    @Test fun chunkBufferKeepsARunningByteTotal() {
        fun chunk(i: Int, content: ByteArray): Chunk {
            val head = byteArrayOf(0, 0, 0, i.toByte())
            val sum = (head + content).sumOf { it.toInt() and 0xFF } and 0xFF
            return p.parseChunk(head + content + byteArrayOf(sum.toByte()))!!
        }
        val buf = ChunkBuffer()
        buf.add(chunk(0, ByteArray(10)))
        buf.add(chunk(1, ByteArray(5)))
        assertEquals(15L, buf.totalBytes)

        buf.add(chunk(0, ByteArray(3))) // same index again: replaces the old content, does not add to it
        assertEquals(8L, buf.totalBytes)

        buf.clear()
        assertEquals(0L, buf.totalBytes)
    }

    @Test fun validFitPasses() {
        assertNull(p.validateFit(h("0e 20 08 0a 28 00 00 00 2e 46 49 54 60 71 00 01 02 03 04 05 06 07 08 09 0a 0b 0c 0d 0e 0f 10 11 12 13 14 15 16 17 18 19 1a 1b 1c 1d 1e 1f 20 21 22 23 24 25 26 27 c4 45")))
    }

    @Test fun corruptedFitIsReported() {
        val bytes = h("0e 20 08 0a 28 00 00 00 2e 46 49 54 60 71 00 01 02 03 04 05 06 07 08 09 0a 0b 0c 0d 0e 0f 10 11 12 13 14 15 16 17 18 19 1a 1b 1c 1d 1e 1f 20 21 22 23 24 25 26 27 c4 45")
        bytes[20] = (bytes[20] + 1).toByte()
        assertNotNull(p.validateFit(bytes))
        assertNotNull(p.validateFit(bytes.copyOf(bytes.size - 5))) // truncated
    }

    // --- filelist.txt ----------------------------------------------------------------------

    private val berlin = java.time.ZoneId.of("Europe/Berlin")
    private val utc = java.time.ZoneId.of("UTC")

    @Test fun filelistEntriesAndTimes() {
        val list = p.parseFilelist("20260907190201.fit 40105\r\n20260908070000.fit 160\r\n".toByteArray(), berlin)
        assertEquals(2, list.size)
        assertEquals("20260907190201.fit", list[0].filename)
        assertEquals(40105, list[0].size)
        assertEquals(1788800521000L, list[0].startTimeMillis) // 19:02:01 local time (UTC+2 in September)
        assertEquals("20260908070000.fit", list[1].filename)
        assertEquals(160, list[1].size)
        assertEquals(1788843600000L, list[1].startTimeMillis)
    }

    @Test fun filelistNameIsReadInTheGivenZone() {
        val inBerlin = p.parseFilelist("20260907190201.fit 1".toByteArray(), berlin)[0].startTimeMillis
        val inUtc = p.parseFilelist("20260907190201.fit 1".toByteArray(), utc)[0].startTimeMillis
        assertEquals(1788807721000L, inUtc)
        assertEquals(2L * 3600 * 1000, inUtc!! - inBerlin!!)
    }

    @Test fun filelistAcceptsPlainNewlinesBlankLinesAndExtraSpaces() {
        val list = p.parseFilelist("20260907190201.fit   40105\n\n  \n20260908070000.fit 160".toByteArray(), berlin)
        assertEquals(listOf("20260907190201.fit", "20260908070000.fit"), list.map { it.filename })
    }

    @Test fun filelistCountsBrokenLines() {
        val text = "garbage\n20260907190201.fit abc\n20260907190201.fit 40105 extra\n20260908070000.fit 160\n"
        val list = p.parseFilelist(text.toByteArray(), berlin)
        assertEquals(listOf("20260908070000.fit"), list.map { it.filename })
    }

    @Test fun filelistNameWithoutATimeKeepsTheEntryButHasNoTime() {
        val e = p.parseFilelist("notes.txt 12".toByteArray(), berlin).single()
        assertEquals("notes.txt", e.filename)
        assertEquals(12, e.size)
        assertNull(e.startTimeMillis)
    }
}
