/*  Copyright (C) 2026 Yeia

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

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reassembler has to survive arbitrary notification chunking: frames split over chunks, junk
 * before a frame and several frames inside one chunk. The encrypted frames are the
 * hardware-verified G3 vectors of g3-connect (name 1CGBC2510C0000).
 */
class NinebotReassemblerTest {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test
    fun split_junked_and_combined_notifications() {
        val a = hex("5aa5026a8e1f7a51ce808f068b0002")
        val c = hex("5aa520ede325e06c50e51a624d1169cffb7afe741ab87fa8995b383de7dd336ab4817c1d85231e6dcf88340003")
        val reassembler = NinebotProtocol.Reassembler()

        // Junk before the frame and the first half of the frame split off
        assertTrue(reassembler.feed(byteArrayOf(0, 5, 0x5a) + a.copyOfRange(0, 8)).isEmpty())
        // Rest of the first frame plus a complete second frame in one chunk
        val frames = reassembler.feed(a.copyOfRange(8, a.size) + c)
        assertEquals(2, frames.size)
        assertArrayEquals(a, frames[0])
        assertArrayEquals(c, frames[1])
    }

    @Test
    fun gen3_sync_is_recognized() {
        val b = hex("5ab500f7991b58000062ff0000")
        val frames = NinebotProtocol.Reassembler().feed(b)
        assertEquals(1, frames.size)
        assertArrayEquals(b, frames[0])
    }

    @Test
    fun partial_sync_byte_is_kept() {
        val reassembler = NinebotProtocol.Reassembler()
        assertTrue(reassembler.feed(byteArrayOf(0x33, 0x5a)).isEmpty())
        val a = hex("5aa500aac9c778000062ff0000")
        val frames = reassembler.feed(byteArrayOf(0xa5.toByte()) + a.copyOfRange(2, a.size))
        assertEquals(1, frames.size)
        assertArrayEquals(a, frames[0])
    }
}
