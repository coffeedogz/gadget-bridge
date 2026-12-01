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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventMusicControl;

/** [OSSERVAZIONE] Handshake puro: nessun dispositivo, nessuna connessione reale. */
public class M99ExtensionsHandshakeTest {
    @Test
    public void helloAndAckCarryMtu() {
        // [OSSERVAZIONE] HELLO porta la MTU ATT richiesta (512), non la useful.
        final byte[] hello = M99ExtensionsHandshake.hello(M99ExtensionsConstants.MTU_MAX);
        assertArrayEquals(new byte[]{1, 1, 0, 2}, hello);
        assertArrayEquals(new byte[]{1, 2, 20, 0}, M99ExtensionsHandshake.ack(20));

        final FakeTransport t512 = new FakeTransport(512);
        final M99ExtensionsGattClient link512 = new M99ExtensionsGattClient(t512);
        link512.connect();
        link512.onCtrlNotification(M99ExtensionsHandshake.hello(512));
        assertArrayEquals(M99ExtensionsHandshake.ack(509),
                M99ExtensionsCodec.decode(t512.writes.get(1).data).payload);
        link512.disconnect();

        final FakeTransport t23 = new FakeTransport(23);
        final M99ExtensionsGattClient link23 = new M99ExtensionsGattClient(t23);
        link23.connect();
        assertArrayEquals(M99ExtensionsHandshake.hello(M99ExtensionsConstants.MTU_MAX),
                M99ExtensionsCodec.decode(t23.writes.get(0).data).payload);
        link23.onCtrlNotification(M99ExtensionsHandshake.hello(23));
        assertArrayEquals(M99ExtensionsHandshake.ack(20),
                M99ExtensionsCodec.decode(t23.writes.get(1).data).payload);
        link23.disconnect();
    }

    @Test
    public void resetAndParsing() {
        assertArrayEquals(new byte[]{1, 3, 20, 0}, M99ExtensionsHandshake.reset(20));
        final M99ExtensionsHandshake.Message hello =
                M99ExtensionsHandshake.parse(M99ExtensionsHandshake.hello(512));
        assertNotNull(hello);
        assertEquals(M99ExtensionsHandshake.CTRL_HELLO, hello.ctrl);
        assertEquals(512, hello.mtu);
        assertTrue(hello.isHello());
        final M99ExtensionsHandshake.Message reset =
                M99ExtensionsHandshake.parse(M99ExtensionsHandshake.reset(20));
        assertNotNull(reset);
        assertTrue(reset.isReset());
        assertNull(M99ExtensionsHandshake.parse(null));
        assertNull(M99ExtensionsHandshake.parse(new byte[]{2, 1, 0, 2}));
        assertNull(M99ExtensionsHandshake.parse(new byte[]{1, 1, 0}));
    }

    @Test
    public void gattClientHandlesCtrlAndDisconnect() {
        final FakeTransport t = new FakeTransport(512);
        final M99ExtensionsGattClient link = new M99ExtensionsGattClient(t);
        assertNull(M99ExtensionsGattClient.getActiveInstance());
        link.connect();
        assertEquals(M99ExtensionsConstants.CTRL, t.writes.get(0).uuid);
        assertArrayEquals(M99ExtensionsHandshake.hello(M99ExtensionsConstants.MTU_MAX),
                M99ExtensionsCodec.decode(t.writes.get(0).data).payload);
        assertEquals(link, M99ExtensionsGattClient.getActiveInstance());

        link.onCtrlNotification(M99ExtensionsHandshake.hello(512));
        assertEquals(2, t.writes.size());
        assertArrayEquals(M99ExtensionsHandshake.ack(509),
                M99ExtensionsCodec.decode(t.writes.get(1).data).payload);

        link.disconnect();
        assertTrue(t.closed);
        assertNull(M99ExtensionsGattClient.getActiveInstance());
        assertArrayEquals(M99ExtensionsHandshake.reset(509),
                M99ExtensionsCodec.decode(t.writes.get(2).data).payload);
    }

    @Test
    public void ackOverflowIsClampedTo509() {
        // [OSSERVAZIONE] Qualsiasi valore ricevuto > 509 deve essere clampato a MAX_USEFUL.
        assertEquals(509, M99ExtensionsConstants.usefulFrom(65535));
        assertEquals(20, M99ExtensionsConstants.clampUseful(1));
        final FakeTransport t = new FakeTransport(512);
        final M99ExtensionsGattClient link = new M99ExtensionsGattClient(t);
        link.connect();
        link.onCtrlNotification(M99ExtensionsHandshake.ack(65535));
        assertEquals(509, link.getNegotiatedUseful());
        link.disconnect();
        assertArrayEquals(M99ExtensionsHandshake.reset(509),
                M99ExtensionsCodec.decode(t.writes.get(1).data).payload);
    }

    @Test
    public void ack20ProducesNineByteChunks() {
        // [OSSERVAZIONE] Nessuna doppia sottrazione: useful=20 => capacita' 9 byte/chunk.
        final FakeTransport t = new FakeTransport(23);
        final M99ExtensionsGattClient link = new M99ExtensionsGattClient(t);
        link.connect();
        link.onCtrlNotification(M99ExtensionsHandshake.ack(20));
        assertEquals(20, link.getNegotiatedUseful());

        final byte[] message = new byte[19];
        Arrays.fill(message, (byte) 0x5a);
        link.sendIconNotification(message);
        assertEquals(4, t.writes.size()); // HELLO + 3 chunk
        final M99ExtensionsReassembler r = new M99ExtensionsReassembler(5000);
        byte[] out = null;
        for (int i = 1; i < t.writes.size(); i++) {
            final M99ExtensionsCodec.Frame frame = M99ExtensionsCodec.decode(t.writes.get(i).data);
            assertNotNull(frame);
            assertTrue(frame.payload.length <= 9);
            assertTrue(t.writes.get(i).data.length <= 20);
            if (i == 1) {
                assertEquals(9, frame.payload.length);
                assertEquals(20, t.writes.get(i).data.length);
            }
            out = r.accept(t.writes.get(i).data, 1000L);
        }
        assertArrayEquals(message, out);
        link.disconnect();
    }

    @Test
    public void mediaCmdNotificationRoutedToHandler() {
        // [OSSERVAZIONE] Verifica l'instradamento MEDIA_CMD_OUT via onNotification.
        final FakeTransport t = new FakeTransport(512);
        final M99ExtensionsGattClient link = new M99ExtensionsGattClient(t);
        link.connect();
        final List<GBDeviceEventMusicControl.Event> seen = new ArrayList<>();
        link.setCommandHandler(seen::add);
        final byte[] cmd = M99ExtensionsPayloads.encodeMediaCommand(
                GBDeviceEventMusicControl.Event.PLAYPAUSE);
        link.onNotification(M99ExtensionsConstants.MEDIA_CMD_OUT,
                M99ExtensionsCodec.wrap(M99ExtensionsConstants.TYPE_MEDIA_CMD,
                        (byte) 0, 1, 1, 0, cmd));
        assertEquals(1, seen.size());
        assertEquals(GBDeviceEventMusicControl.Event.PLAYPAUSE, seen.get(0));
        link.disconnect();
    }

    private static final class FakeTransport implements M99ExtensionsGattClient.Transport {
        final List<FakeWrite> writes = new ArrayList<>();
        final int attMtu;
        boolean closed;

        FakeTransport(final int attMtu) {
            this.attMtu = attMtu;
        }

        @Override
        public boolean open() {
            return true;
        }

        @Override
        public void close() {
            closed = true;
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

    private static final class FakeWrite {
        final UUID uuid;
        final byte[] data;

        FakeWrite(final UUID uuid, final byte[] data) {
            this.uuid = uuid;
            this.data = data;
        }
    }
}
