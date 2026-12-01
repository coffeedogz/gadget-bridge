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

import java.util.ArrayList;
import java.util.List;

/**
 * [OSSERVAZIONE] Framing del canale dedicato:
 * ver(1) | type(1) | flags(1) | seq(1) | total(2 LE) | index(2 LE) | len(2 LE) | payload | crc8(1).
 * Header 10 byte + CRC = 11 byte di overhead. [INFERENZA] CRC su header+payload.
 */
public final class M99ExtensionsCodec {
    private M99ExtensionsCodec() {
    }

    /** [OSSERVAZIONE] Costruisce un frame completo con CRC calcolato su header+payload. */
    public static byte[] wrap(final byte type, final byte flags, final int seq,
                              final int total, final int index, final byte[] payload) {
        final byte[] body = payload == null ? new byte[0] : payload;
        if (body.length > 0xffff) {
            throw new IllegalArgumentException("payload too long");
        }
        final byte[] frame = new byte[M99ExtensionsConstants.FRAME_OVERHEAD + body.length];
        frame[0] = M99ExtensionsConstants.VER;
        frame[1] = type;
        frame[2] = flags;
        frame[3] = (byte) seq;
        frame[4] = (byte) total;
        frame[5] = (byte) (total >>> 8);
        frame[6] = (byte) index;
        frame[7] = (byte) (index >>> 8);
        frame[8] = (byte) body.length;
        frame[9] = (byte) (body.length >>> 8);
        System.arraycopy(body, 0, frame, 10, body.length);
        frame[frame.length - 1] = crc8(frame, 0, frame.length - 1);
        return frame;
    }

    /**
     * [OSSERVAZIONE] Decodifica un frame.
     * @return null se versione, lunghezza dichiarata o CRC non corrispondono.
     */
    public static Frame decode(final byte[] packet) {
        if (packet == null || packet.length < M99ExtensionsConstants.FRAME_OVERHEAD) {
            return null;
        }
        if (packet[0] != M99ExtensionsConstants.VER) {
            return null;
        }
        final int len = (packet[8] & 0xff) | ((packet[9] & 0xff) << 8);
        if (packet.length != M99ExtensionsConstants.FRAME_OVERHEAD + len) {
            return null;
        }
        final byte expectedCrc = crc8(packet, 0, packet.length - 1);
        if (expectedCrc != packet[packet.length - 1]) {
            return null;
        }
        final byte[] payload = new byte[len];
        System.arraycopy(packet, 10, payload, 0, len);
        return new Frame(
                packet[0], packet[1], packet[2],
                packet[3] & 0xff,
                (packet[4] & 0xff) | ((packet[5] & 0xff) << 8),
                (packet[6] & 0xff) | ((packet[7] & 0xff) << 8),
                payload);
    }

    /**
     * [OSSERVAZIONE] Capacita' payload per chunk = attPayloadSize - FRAME_OVERHEAD.
     * [INFERENZA] Con useful=20 la capacita' e' 9 byte; con useful=509 e' 498 byte.
     */
    public static List<byte[]> chunk(final byte type, final byte flags, final int seq,
                                     final byte[] message, final int attPayloadSize) {
        final int capacity = attPayloadSize - M99ExtensionsConstants.FRAME_OVERHEAD;
        if (capacity <= 0) {
            throw new IllegalArgumentException("attPayloadSize too small");
        }
        final byte[] body = message == null ? new byte[0] : message;
        final int total = Math.max(1, (body.length + capacity - 1) / capacity);
        final List<byte[]> frames = new ArrayList<>(total);
        for (int index = 0; index < total; index++) {
            final int from = index * capacity;
            final int to = Math.min(body.length, from + capacity);
            final byte[] part = new byte[Math.max(0, to - from)];
            if (to > from) {
                System.arraycopy(body, from, part, 0, to - from);
            }
            frames.add(wrap(type, flags, seq, total, index, part));
        }
        return frames;
    }

    /** [OSSERVAZIONE] CRC-8 polinomio 0x07, init 0x00, su [from, toExclusive). */
    public static byte crc8(final byte[] data, final int from, final int toExclusive) {
        int crc = 0x00;
        for (int i = from; i < toExclusive; i++) {
            crc ^= data[i] & 0xff;
            for (int bit = 0; bit < 8; bit++) {
                if ((crc & 0x80) != 0) {
                    crc = ((crc << 1) ^ M99ExtensionsConstants.CRC8_POLYNOMIAL) & 0xff;
                } else {
                    crc = (crc << 1) & 0xff;
                }
            }
        }
        return (byte) crc;
    }

    /** [OSSERVAZIONE] Rappresentazione decodificata di un frame. */
    public static final class Frame {
        /** [OSSERVAZIONE] Versione del protocollo. */
        public final byte version;
        /** [OSSERVAZIONE] Tipo di payload. */
        public final byte type;
        /** [OSSERVAZIONE] Flag di framing. */
        public final byte flags;
        /** [OSSERVAZIONE] Numero di sequenza mod 256. */
        public final int seq;
        /** [OSSERVAZIONE] Numero totale di chunk. */
        public final int total;
        /** [OSSERVAZIONE] Indice del chunk. */
        public final int index;
        /** [OSSERVAZIONE] Payload utile. */
        public final byte[] payload;

        /** [OSSERVAZIONE] Costruttore value-object dei campi decodificati. */
        public Frame(final byte version, final byte type, final byte flags, final int seq,
                     final int total, final int index, final byte[] payload) {
            this.version = version;
            this.type = type;
            this.flags = flags;
            this.seq = seq;
            this.total = total;
            this.index = index;
            this.payload = payload;
        }
    }
}
