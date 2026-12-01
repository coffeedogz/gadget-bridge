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

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventMusicControl;

/**
 * [OSSERVAZIONE] Payload length-prefixed (u16 LE + UTF-8), non separatori '|'.
 * [OSSERVAZIONE] Ruling del ledger su CTRL: tag=0x01, ctrl, mtu LE.
 */
public final class M99ExtensionsPayloads {
    private static final int CTRL_TAG = 0x01;

    private M99ExtensionsPayloads() {
    }

    /** [OSSERVAZIONE] Codifica title/pkg/text/PNG come LPV u16 LE + UTF-8. */
    public static byte[] encodeIconNotification(final String title, final String pkg,
                                                final String text, final byte[] png) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeLpv(out, title);
        writeLpv(out, pkg);
        writeLpv(out, text);
        final byte[] icon = png == null ? new byte[0] : png;
        writeU16(out, icon.length);
        out.write(icon, 0, icon.length);
        return out.toByteArray();
    }

    /**
     * [OSSERVAZIONE] Decodifica la notifica icona.
     * @return null se il payload e' troncato o contiene byte finali in eccesso.
     */
    public static IconNotification decodeIconNotification(final byte[] payload) {
        if (payload == null) {
            return null;
        }
        final Cursor cursor = new Cursor(payload);
        final String title = cursor.readLpv();
        final String pkg = cursor.readLpv();
        final String text = cursor.readLpv();
        final byte[] png = cursor.readBytes();
        if (title == null || pkg == null || text == null || png == null || !cursor.atEnd()) {
            return null;
        }
        return new IconNotification(title, pkg, text, png);
    }

    /** [OSSERVAZIONE] Codifica stato dedicato + titolo/artista length-prefixed. */
    public static byte[] encodeMediaState(final byte state, final String title, final String artist) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(state & 0xff);
        writeLpv(out, title);
        writeLpv(out, artist);
        return out.toByteArray();
    }

    /**
     * [OSSERVAZIONE] Decodifica lo stato media.
     * @return null se il payload e' troncato o contiene byte finali in eccesso.
     */
    public static MediaState decodeMediaState(final byte[] payload) {
        if (payload == null || payload.length == 0) {
            return null;
        }
        final Cursor cursor = new Cursor(payload, 1);
        final byte state = payload[0];
        final String title = cursor.readLpv();
        final String artist = cursor.readLpv();
        if (title == null || artist == null || !cursor.atEnd()) {
            return null;
        }
        return new MediaState(state, title, artist);
    }

    /** [OSSERVAZIONE] Codifica CTRL: tag=0x01, ctrl, valore LE a 16 bit. */
    public static byte[] encodeCtrl(final byte ctrl, final int mtu) {
        return new byte[]{
                (byte) CTRL_TAG,
                ctrl,
                (byte) (mtu & 0xff),
                (byte) ((mtu >>> 8) & 0xff)
        };
    }

    /** [OSSERVAZIONE] Codifica l'ordinale GB come single byte. */
    public static byte[] encodeMediaCommand(final GBDeviceEventMusicControl.Event event) {
        if (event == null) {
            return new byte[0];
        }
        return new byte[]{(byte) event.ordinal()};
    }

    /**
     * [OSSERVAZIONE] Decodifica l'ordinale del comando media.
     * @return null se il payload non contiene un ordinale valido dell'enum GB.
     */
    public static GBDeviceEventMusicControl.Event decodeMediaCommand(final byte[] payload) {
        if (payload == null || payload.length != 1) {
            return null;
        }
        final int ordinal = payload[0] & 0xff;
        final GBDeviceEventMusicControl.Event[] values = GBDeviceEventMusicControl.Event.values();
        if (ordinal >= values.length) {
            return null;
        }
        return values[ordinal];
    }

    private static void writeLpv(final ByteArrayOutputStream out, final String value) {
        final byte[] bytes = (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
        writeU16(out, bytes.length);
        out.write(bytes, 0, bytes.length);
    }

    private static void writeU16(final ByteArrayOutputStream out, final int value) {
        out.write(value & 0xff);
        out.write((value >>> 8) & 0xff);
    }

    private static final class Cursor {
        private final byte[] data;
        private int offset;

        Cursor(final byte[] data) {
            this(data, 0);
        }

        Cursor(final byte[] data, final int start) {
            this.data = data;
            this.offset = start;
        }

        String readLpv() {
            final byte[] bytes = readBytes();
            return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
        }

        byte[] readBytes() {
            if (offset + 2 > data.length) {
                return null;
            }
            final int len = (data[offset] & 0xff) | ((data[offset + 1] & 0xff) << 8);
            offset += 2;
            if (len < 0 || offset + len > data.length) {
                return null;
            }
            final byte[] result = new byte[len];
            System.arraycopy(data, offset, result, 0, len);
            offset += len;
            return result;
        }

        /** [OSSERVAZIONE] @return true quando tutti i byte del payload sono stati consumati. */
        boolean atEnd() {
            return offset == data.length;
        }
    }

    /** [OSSERVAZIONE] Notifica icona decodificata. */
    public static final class IconNotification {
        /** [OSSERVAZIONE] Titolo. */
        public final String title;
        /** [OSSERVAZIONE] Pacchetto sorgente. */
        public final String pkg;
        /** [OSSERVAZIONE] Testo. */
        public final String text;
        /** [OSSERVAZIONE] Icona PNG. */
        public final byte[] png;

        /** [OSSERVAZIONE] Costruttore value-object dei campi decodificati. */
        IconNotification(final String title, final String pkg, final String text, final byte[] png) {
            this.title = title;
            this.pkg = pkg;
            this.text = text;
            this.png = png;
        }
    }

    /** [OSSERVAZIONE] Stato media decodificato. */
    public static final class MediaState {
        /** [OSSERVAZIONE] Stato dedicato (0=playing, 1=paused, 2=stopped, 3=unknown). */
        public final byte state;
        /** [OSSERVAZIONE] Titolo. */
        public final String title;
        /** [OSSERVAZIONE] Artista. */
        public final String artist;

        /** [OSSERVAZIONE] Costruttore value-object dei campi decodificati. */
        MediaState(final byte state, final String title, final String artist) {
            this.state = state;
            this.title = title;
            this.artist = artist;
        }
    }
}
