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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec;
import nodomain.freeyourgadget.gadgetbridge.model.MusicStateSpec;

/** [OSSERVAZIONE] No Android/Robolectric: only pure Java state mapping and a fake transport. */
public class M99ExtensionsMusicInfoBridgeTest {
    @Test
    public void emptyMetadata() {
        final byte[] p = M99ExtensionsMusicInfoBridge.encodeMusicState((byte) 2, null, null);
        assertArrayEquals(new byte[]{2, 0, 0, 0, 0}, p);
    }

    @Test
    public void publishIsNoOpWithoutActiveLink() {
        final M99ExtensionsMusicInfoBridge bridge = new M99ExtensionsMusicInfoBridge();
        final FakeTransport t = new FakeTransport(true);
        final M99ExtensionsGattClient link = new M99ExtensionsGattClient(t);
        final MusicSpec spec = new MusicSpec("Artist", null, "Song", 0, 0, 0);
        final MusicStateSpec state = new MusicStateSpec(
                (byte) MusicStateSpec.STATE_PLAYING, 0, 0, (byte) 0, (byte) 0);

        bridge.publish(spec, state, null);
        bridge.publish(spec, state, link); // link non ancora connesso
        assertFalse(t.openCalled);
        assertEquals(0, t.writes.size());

        link.connect();
        assertEquals(1, t.writes.size()); // solo HELLO su CTRL
        assertEquals(M99ExtensionsConstants.CTRL, t.writes.get(0).uuid);
        link.disconnect(); // [OSSERVAZIONE] cleanup dello statico activeInstance tra test
    }

    @Test
    public void publishMapsGbStateToDedicatedState() {
        final FakeTransport t = new FakeTransport(true);
        final M99ExtensionsGattClient link = new M99ExtensionsGattClient(t);
        link.connect();
        final MusicSpec spec = new MusicSpec("Artist", null, "Song", 0, 0, 0);
        final MusicStateSpec paused = new MusicStateSpec(
                (byte) MusicStateSpec.STATE_PAUSED, 0, 0, (byte) 0, (byte) 0);

        new M99ExtensionsMusicInfoBridge().publish(spec, paused, link);

        final FakeWrite mediaWrite = lastWrite(t, M99ExtensionsConstants.MEDIA_STATE_IN);
        assertNotNull(mediaWrite);
        final M99ExtensionsCodec.Frame frame = M99ExtensionsCodec.decode(mediaWrite.data);
        assertNotNull(frame);
        assertEquals(M99ExtensionsConstants.TYPE_MEDIA_STATE, frame.type);
        final M99ExtensionsPayloads.MediaState decoded =
                M99ExtensionsPayloads.decodeMediaState(frame.payload);
        assertEquals((byte) 1, decoded.state);
        assertEquals("Song", decoded.title);
        assertEquals("Artist", decoded.artist);

        final MusicStateSpec stopped = new MusicStateSpec(
                (byte) MusicStateSpec.STATE_STOPPED, 0, 0, (byte) 0, (byte) 0);
        new M99ExtensionsMusicInfoBridge().publish(null, stopped, link);
        final M99ExtensionsPayloads.MediaState empty =
                M99ExtensionsPayloads.decodeMediaState(
                        lastWrite(t, M99ExtensionsConstants.MEDIA_STATE_IN).data.length > 0
                                ? M99ExtensionsCodec.decode(
                                        lastWrite(t, M99ExtensionsConstants.MEDIA_STATE_IN).data).payload
                                : new byte[0]);
        assertEquals((byte) 2, empty.state);
        assertEquals("", empty.title);
        assertEquals("", empty.artist);

        // [OSSERVAZIONE] state=null deve usare l'ultimo stato valido cached (STOPPED).
        final int writesBeforeNullState = t.writes.size();
        new M99ExtensionsMusicInfoBridge().publish(spec, null, link);
        assertTrue(t.writes.size() > writesBeforeNullState);
        final M99ExtensionsPayloads.MediaState cached = M99ExtensionsPayloads.decodeMediaState(
                M99ExtensionsCodec.decode(
                        lastWrite(t, M99ExtensionsConstants.MEDIA_STATE_IN).data).payload);
        assertEquals((byte) 2, cached.state);
        assertEquals("Song", cached.title);
        assertEquals("Artist", cached.artist);
        assertNull(M99ExtensionsPayloads.decodeMediaState(new byte[]{1}));
        link.disconnect(); // [OSSERVAZIONE] cleanup dello statico activeInstance tra test
    }

    @Test
    public void nullStateWithoutCacheIsNoOp() {
        // [OSSERVAZIONE] Senza alcuno stato valido cached non si pubblica nulla.
        M99ExtensionsMusicInfoBridge.clearCachedState();
        final FakeTransport t = new FakeTransport(true);
        final M99ExtensionsGattClient link = new M99ExtensionsGattClient(t);
        link.connect();
        final int writesAfterHello = t.writes.size();
        new M99ExtensionsMusicInfoBridge().publish(
                new MusicSpec("A", null, "S", 0, 0, 0), null, link);
        assertEquals(writesAfterHello, t.writes.size());
        link.disconnect();
    }

    private static FakeWrite lastWrite(final FakeTransport t, final UUID uuid) {
        FakeWrite found = null;
        for (final FakeWrite w : t.writes) {
            if (uuid.equals(w.uuid)) {
                found = w;
            }
        }
        return found;
    }

    private static final class FakeWrite {
        final UUID uuid;
        final byte[] data;

        FakeWrite(final UUID uuid, final byte[] data) {
            this.uuid = uuid;
            this.data = data;
        }
    }

    private static final class FakeTransport implements M99ExtensionsGattClient.Transport {
        private final boolean openResult;
        private final int attMtu;
        boolean openCalled;
        final List<FakeWrite> writes = new ArrayList<>();

        FakeTransport(final boolean openResult) {
            this(openResult, 512);
        }

        FakeTransport(final boolean openResult, final int attMtu) {
            this.openResult = openResult;
            this.attMtu = attMtu;
        }

        @Override
        public boolean open() {
            openCalled = true;
            return openResult;
        }

        @Override
        public void close() {
            // [OSSERVAZIONE] Nessuna risorsa reale viene toccata dal test.
        }

        @Override
        public int mtu() {
            return attMtu;
        }

        @Override
        public void write(final UUID characteristic, final byte[] packet) {
            writes.add(new FakeWrite(characteristic, packet));
        }
    }
}
