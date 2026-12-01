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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** [OSSERVAZIONE] Pure-Java codec tests: no device, no intent, no service. */
public class M99ExtensionsCodecTest {
    @Test
    public void wrapHasExactHeaderAndRejectsCorruptCrc() {
        final byte[] p = M99ExtensionsCodec.wrap(
                M99ExtensionsConstants.TYPE_CTRL, (byte) 0, 7, 1, 0, new byte[]{0x01});
        assertEquals(0x01, p[0]);
        assertEquals(M99ExtensionsConstants.TYPE_CTRL, p[1]);
        assertEquals(7, p[3] & 0xff);
        assertEquals(1, p[4] & 0xff);
        assertEquals(0, p[6] & 0xff);
        assertEquals(1, p[8] & 0xff);
        assertEquals(12, p.length);
        assertEquals(0x01, M99ExtensionsCodec.decode(p).payload[0] & 0xff);
        p[11] ^= 0x01;
        assertNull(M99ExtensionsCodec.decode(p));
    }

    @Test
    public void truncatedFrame() {
        assertNull(M99ExtensionsCodec.decode(new byte[]{0x01, 0x04, 0x00, 0x07}));
    }

    @Test
    public void wrongVersionAndDeclaredLengthAreRejected() {
        final byte[] p = M99ExtensionsCodec.wrap(
                M99ExtensionsConstants.TYPE_MEDIA_STATE, (byte) 0, 1, 1, 0, new byte[]{0x02});
        p[0] = 0x02;
        assertNull(M99ExtensionsCodec.decode(p));
        final byte[] q = M99ExtensionsCodec.wrap(
                M99ExtensionsConstants.TYPE_MEDIA_STATE, (byte) 0, 1, 1, 0, new byte[]{0x02});
        q[9] = 0x02;
        assertNull(M99ExtensionsCodec.decode(q));
    }

    @Test
    public void frameRoundTripPreservesAllFields() {
        final byte[] payload = new byte[]{0x0a, 0x0b, 0x0c};
        final M99ExtensionsCodec.Frame f = M99ExtensionsCodec.decode(M99ExtensionsCodec.wrap(
                M99ExtensionsConstants.TYPE_ICON_NOTIFICATION, (byte) 3, 255, 4, 2, payload));
        assertEquals(M99ExtensionsConstants.VER, f.version);
        assertEquals(M99ExtensionsConstants.TYPE_ICON_NOTIFICATION, f.type);
        assertEquals((byte) 3, f.flags);
        assertEquals(255, f.seq);
        assertEquals(4, f.total);
        assertEquals(2, f.index);
        assertArrayEquals(payload, f.payload);
    }
}
