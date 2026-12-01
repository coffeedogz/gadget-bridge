/*  Copyright (C) 2026 Freeyourgadget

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext;

import static nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext.M99ExtensionsConstants.TYPE_ICON_NOTIFICATION;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/** [OSSERVAZIONE] Chunking/reassembly tests; 20 bytes = ATT fallback payload. */
public class M99ExtensionsChunkingTest {
    @Test
    public void roundTripMtu23() {
        final byte[] png = new byte[64];
        Arrays.fill(png, (byte) 0xA5);
        final List<byte[]> packets = M99ExtensionsCodec.chunk(
                TYPE_ICON_NOTIFICATION, (byte) 0, 1, png, 20);
        assertEquals(8, packets.size());
        for (final byte[] p : packets) {
            assertTrue(p.length <= 20);
        }
        final M99ExtensionsReassembler r = new M99ExtensionsReassembler(5000);
        byte[] out = null;
        for (final byte[] p : packets) {
            out = r.accept(p, 1000L);
        }
        assertArrayEquals(png, out);
    }

    @Test
    public void roundTripMtu512() {
        // [OSSERVAZIONE] Round-trip reale, non solo conteggio dei chunk.
        final byte[] png = new byte[64];
        Arrays.fill(png, (byte) 0x5a);
        final List<byte[]> packets = M99ExtensionsCodec.chunk(
                TYPE_ICON_NOTIFICATION, (byte) 0, 2, png, 509);
        assertEquals(1, packets.size());
        assertTrue(packets.get(0).length <= 509);
        final M99ExtensionsReassembler r = new M99ExtensionsReassembler(5000);
        byte[] out = null;
        for (final byte[] p : packets) {
            out = r.accept(p, 1000L);
        }
        assertArrayEquals(png, out);
    }

    @Test
    public void duplicateChunkAndReassemblyTimeout() {
        final byte[] message = new byte[64];
        Arrays.fill(message, (byte) 0x3c);
        final List<byte[]> packets = M99ExtensionsCodec.chunk(
                TYPE_ICON_NOTIFICATION, (byte) 0, 3, message, 20);
        final M99ExtensionsReassembler r = new M99ExtensionsReassembler(5000);
        r.accept(packets.get(0), 1000L);
        assertNull(r.accept(packets.get(0), 1001L));
        assertNull(r.accept(packets.get(1), 7000L)); // oltre 5 s dal primo chunk

        // [OSSERVAZIONE] Recupero dopo timeout con un nuovo stream (seq diverso).
        final List<byte[]> fresh = M99ExtensionsCodec.chunk(
                TYPE_ICON_NOTIFICATION, (byte) 0, 4, message, 20);
        byte[] out = null;
        for (final byte[] p : fresh) {
            out = r.accept(p, 7001L);
        }
        assertArrayEquals(message, out);
    }

    @Test
    public void useful509Has498BytePayloadCapacity() {
        // [OSSERVAZIONE] FRAME_OVERHEAD=11: 509-11=498 byte di payload per chunk.
        final byte[] atCapacity = new byte[498];
        Arrays.fill(atCapacity, (byte) 0x7e);
        assertEquals(1, M99ExtensionsCodec.chunk(
                TYPE_ICON_NOTIFICATION, (byte) 0, 6, atCapacity, 509).size());
        final byte[] overCapacity = new byte[499];
        Arrays.fill(overCapacity, (byte) 0x7f);
        assertEquals(2, M99ExtensionsCodec.chunk(
                TYPE_ICON_NOTIFICATION, (byte) 0, 7, overCapacity, 509).size());
    }

    @Test
    public void differentTotalAtSameSeqStartsNewStream() {
        // [OSSERVAZIONE] total diverso a pari (type, seq) => nuovo stream.
        final byte[] two = new byte[18];
        Arrays.fill(two, (byte) 0x11);
        final byte[] three = new byte[27];
        Arrays.fill(three, (byte) 0x22);
        final List<byte[]> first = M99ExtensionsCodec.chunk(
                TYPE_ICON_NOTIFICATION, (byte) 0, 5, two, 20);
        final List<byte[]> second = M99ExtensionsCodec.chunk(
                TYPE_ICON_NOTIFICATION, (byte) 0, 5, three, 20);
        assertEquals(2, first.size());
        assertEquals(3, second.size());
        final M99ExtensionsReassembler r = new M99ExtensionsReassembler(5000);
        r.accept(first.get(0), 1000L);
        byte[] out = null;
        for (int i = 0; i < second.size(); i++) {
            out = r.accept(second.get(i), 1001L + i);
        }
        assertArrayEquals(three, out);
    }
}
