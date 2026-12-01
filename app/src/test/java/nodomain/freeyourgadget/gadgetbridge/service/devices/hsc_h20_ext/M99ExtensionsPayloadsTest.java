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

import static nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventMusicControl.Event;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Arrays;

/** [OSSERVAZIONE] Length-prefixed payloads and ordinal mapping, no Android runtime. */
public class M99ExtensionsPayloadsTest {
    @Test
    public void iconAndMediaStateRoundTrip() {
        final byte[] png = {1, 2, 3};
        final M99ExtensionsPayloads.IconNotification n =
                M99ExtensionsPayloads.decodeIconNotification(
                        M99ExtensionsPayloads.encodeIconNotification(
                                "Titolo", "com.example.app", "testo", png));
        assertEquals("Titolo", n.title);
        assertEquals("com.example.app", n.pkg);
        assertEquals("testo", n.text);
        assertArrayEquals(png, n.png);
        final M99ExtensionsPayloads.MediaState s =
                M99ExtensionsPayloads.decodeMediaState(
                        M99ExtensionsPayloads.encodeMediaState((byte) 1, "Song", "Artist"));
        assertEquals((byte) 1, s.state);
        assertEquals("Song", s.title);
        assertEquals("Artist", s.artist);
    }

    @Test
    public void ctrlHelloAndInvalidOrdinal() {
        assertArrayEquals(new byte[]{1, 1, 0, 2},
                M99ExtensionsPayloads.encodeCtrl((byte) 1, 512));
        assertArrayEquals(new byte[]{3},
                M99ExtensionsPayloads.encodeMediaCommand(Event.PLAYPAUSE));
        assertNull(M99ExtensionsPayloads.decodeMediaCommand(new byte[]{99}));
    }

    @Test
    public void truncatedPayloadsAreRejected() {
        assertNull(M99ExtensionsPayloads.decodeIconNotification(new byte[]{0, 1, 'x'}));
        assertNull(M99ExtensionsPayloads.decodeMediaState(new byte[]{1, 0}));
        assertNull(M99ExtensionsPayloads.decodeMediaCommand(new byte[0]));
    }

    @Test
    public void trailingBytesAreRejected() {
        // [OSSERVAZIONE] Nessun byte finale in eccesso nei payload LPV.
        final byte[] icon = M99ExtensionsPayloads.encodeIconNotification(
                "T", "p", "x", new byte[]{1});
        assertNull(M99ExtensionsPayloads.decodeIconNotification(
                Arrays.copyOf(icon, icon.length + 1)));
        final byte[] state = M99ExtensionsPayloads.encodeMediaState((byte) 0, "t", "a");
        assertNull(M99ExtensionsPayloads.decodeMediaState(
                Arrays.copyOf(state, state.length + 1)));
    }
}
