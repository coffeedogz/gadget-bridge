/*  Copyright (C) 2026 GadgetBridge contributors

    This file is part of GadgetBridge.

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

package nodomain.freeyourgadget.gadgetbridge.devices.hsc_h20;

import java.nio.charset.StandardCharsets;

import nodomain.freeyourgadget.gadgetbridge.model.Contact;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Codec for the ASCII-framed BLE protocol used by HiSportPro ("com.hsc.hisport")
 * and the M99 H20 / Rogbid S family.
 *
 * <p>The format was recovered by static analysis of the vendor app:</p>
 * <pre>
 *   '[' | payload length (2 bytes, big endian) | key | command | payload | ']'
 * </pre>
 * <p>Byte order was verified against the vendor builder {@code l5.l.c(payload, key, cmd)}
 * (byte 3 = key, byte 4 = cmd) and its RX dispatcher, which switches on byte 4.
 * The {@code e5.a.toString()} labels are misleading and were not used.</p>
 * <p>The length covers only the payload. Writes are split by the transport into
 * 20-byte chunks (or MTU-6 for MTU &gt; 128).</p>
 */
public final class HsportProtocol {
    public static final byte FRAME_START = 0x5b; // '['
    public static final byte FRAME_END = 0x5d; // ']'

    public static final byte KEY_GENERAL = 0x01;
    public static final byte KEY_NOTIFICATION = 0x05;

    // TX commands
    public static final byte CMD_HEARTBEAT = 0x01;
    // [OSSERVAZIONE] Vendor BleServer.java:874-877 answers this empty-payload request
    // (key=1, cmd=4) with an 0x62 steps frame, then refreshes it every 300 s.
    public static final byte CMD_REQUEST_STEPS = 0x04;
    public static final byte CMD_SET_TIME = 0x09;
    public static final byte CMD_CALL_START = 0x13; // 19
    public static final byte CMD_CALL_END = 0x14; // 20
    public static final byte CMD_SYNC_DATA_TIME = 0x15; // 21
    public static final byte CMD_NOTICE_APP_LIST = 0x18; // 24, vendor KEY_NOTICE_APP list
    public static final byte CMD_NOTICE_SWITCH = 0x20; // 32, vendor KEY_CALL_NOTICE_STATUS
    public static final byte CMD_DND_SCHEDULE = 0x19; // 25
    public static final byte CMD_NOTIFICATION = 0x70; // 112

    // Additional supported TX commands (vendor-observed).
    public static final byte CMD_CONTACTS = 0x10; // 16, rubrica/contacts
    public static final byte CMD_RUBRICA = CMD_CONTACTS;
    public static final byte CMD_UNBIND = 0x17; // 23, unbind/cache clear
    public static final byte CMD_CACHE_CLEAR = CMD_UNBIND;
    public static final byte CMD_FACTORY_RESET = 0x67; // 103

    // RX commands
    public static final byte RX_INFO = 100; // 0x64, vendor info/support-function frame
    public static final byte RX_ACK = 112; // 0x70, vendor no-op acknowledgement
    public static final byte RX_SYNC = 115;
    public static final byte RX_SYNC_REPLY = 105; // 0x69, vendor sync reply event
    public static final byte RX_HEART_RATE = 96;
    public static final byte RX_SPO2 = 97;
    public static final byte RX_STEPS = 98;
    // 0x63 (99): battery data frame (vendor 获取电量数据). GB treats it as a fallback
    // battery source only; 0x69 (RX_SYNC_REPLY) remains primary.
    public static final byte RX_BATTERY_63 = 99; // 0x63
    // 0x65 (101): hangup / call-control event from the watch. Semantics are [UNKNOWN];
    // GB conservatively maps it to GBDeviceEventCallControl END.
    public static final byte RX_HANGUP = 101; // 0x65
    public static final byte RX_DISCONNECT_REQUEST = 113; // 0x71

    private HsportProtocol() {
    }

    /**
     * Parse a sensor payload exactly as the vendor does: {@code Integer.parseInt()} on the
     * whole UTF-8 payload. No trimming, prefix scanning or binary fallback is permitted.
     */
    public static int parseDecimalPayload(final byte[] payload) {
        if (payload == null || payload.length == 0) {
            throw new NumberFormatException("empty payload");
        }
        return Integer.parseInt(new String(payload, StandardCharsets.UTF_8));
    }

    /**
     * Split the vendor 0x64 support-function frame into its 7 fields. The vendor reads exactly
     * seven pipe-separated fields, so the last field may itself contain a pipe.
     */
    public static List<String> splitInfoPayload(final String payload) {
        if (payload == null || payload.isEmpty()) {
            return Collections.emptyList();
        }
        return Arrays.asList(payload.split("\\|", 7));
    }

    /**
     * Parse field 5 of the vendor 0x64 support frame. The vendor binds bit 0x4 to the SpO2 card
     * (cl_blood) and bit 0x2 to the heart-rate card (cl_heart_rate); other bits are not decoded.
     */
    public static int parseSupportMask(final String field) {
        return Integer.parseInt(field);
    }

    public static boolean supportsSpo2Card(final int mask) {
        return (mask & 0x4) != 0;
    }

    public static boolean supportsHeartRateCard(final int mask) {
        return (mask & 0x2) != 0;
    }

    public static byte[] buildFrame(final byte[] payload, final byte key, final byte command) {
        if (payload == null) {
            throw new IllegalArgumentException("payload must not be null");
        }
        if (payload.length > 0xffff) {
            throw new IllegalArgumentException("payload too long");
        }
        final byte[] frame = new byte[payload.length + 6];
        frame[0] = FRAME_START;
        frame[1] = (byte) ((payload.length >> 8) & 0xff);
        frame[2] = (byte) (payload.length & 0xff);
        frame[3] = key;
        frame[4] = command;
        System.arraycopy(payload, 0, frame, 5, payload.length);
        frame[frame.length - 1] = FRAME_END;
        return frame;
    }

    /** Decoded frame, or null when the byte stream does not contain a valid frame. */
    public static final class Frame {
        public final byte command;
        public final byte key;
        public final byte[] payload;

        public Frame(final byte command, final byte key, final byte[] payload) {
            this.command = command;
            this.key = key;
            this.payload = payload;
        }

        public String payloadAsString() {
            return new String(payload, StandardCharsets.UTF_8);
        }
    }

    public static Frame parseFrame(final byte[] frame) {
        if (frame == null || frame.length < 7) {
            return null;
        }
        if (frame[0] != FRAME_START || frame[frame.length - 1] != FRAME_END) {
            return null;
        }
        final int length = ((frame[1] & 0xff) << 8) | (frame[2] & 0xff);
        // '[', 2 length bytes, key, command, payload, ']' => length + 6 bytes.
        if (frame.length < length + 6) {
            return null;
        }
        final byte[] payload = Arrays.copyOfRange(frame, 5, 5 + length);
        return new Frame(frame[4], frame[3], payload);
    }

    /** Split a frame into GATT writes, mirroring the vendor transport. */
    public static List<byte[]> chunkForGatt(final byte[] frame, final int mtu) {
        final int size = (mtu > 128) ? mtu - 6 : 20;
        final List<byte[]> chunks = new ArrayList<>();
        for (int offset = 0; offset < frame.length; offset += size) {
            chunks.add(Arrays.copyOfRange(frame, offset, Math.min(offset + size, frame.length)));
        }
        return chunks;
    }

    /** Reassemble chunked writes into a single frame. */
    public static byte[] reassemble(final List<byte[]> chunks) {
        int length = 0;
        for (final byte[] chunk : chunks) {
            length += chunk.length;
        }
        final byte[] frame = new byte[length];
        int offset = 0;
        for (final byte[] chunk : chunks) {
            System.arraycopy(chunk, 0, frame, offset, chunk.length);
            offset += chunk.length;
        }
        return frame;
    }

    /** Escape square brackets as done by the vendor notification listener. */
    public static String escapeNotificationText(final String text) {
        return text.replace("[", "#?01$@").replace("]", "#?01@@");
    }

    /**
     * Vendor KEY_NOTICE_APP upload: key=1, cmd=0x18, payload {@code pkg1|pkg2|...}.
     * The vendor sends this from the app-list setting screen. Package names are
     * passed through unchanged; callers supply the full dynamic list.
     */
    public static byte[] buildNoticeAppList(final List<String> packageNames) {
        if (packageNames == null) {
            throw new IllegalArgumentException("packageNames must not be null");
        }
        final StringBuilder payload = new StringBuilder();
        for (final String packageName : packageNames) {
            if (payload.length() > 0) {
                payload.append('|');
            }
            payload.append(packageName);
        }
        return buildFrame(payload.toString().getBytes(StandardCharsets.UTF_8), KEY_GENERAL, CMD_NOTICE_APP_LIST);
    }

    /** Vendor KEY_CALL_NOTICE_STATUS switch: key=1, cmd=0x20, payload "1" or "0". */
    public static byte[] buildNoticeSwitch(final boolean enabled) {
        return buildFrame(
                (enabled ? "1" : "0").getBytes(StandardCharsets.UTF_8),
                KEY_GENERAL,
                CMD_NOTICE_SWITCH
        );
    }

    public static byte[] buildNotification(final String title, final String pkg, final String text) {
        final String payload = escapeNotificationText(title) + "|" + escapeNotificationText(pkg) + "|" + escapeNotificationText(text);
        return buildFrame(payload.getBytes(StandardCharsets.UTF_8), KEY_NOTIFICATION, CMD_NOTIFICATION);
    }

    /** Incoming-call frame observed in the vendor phone-state receiver: {@code number|name}. */
    public static byte[] buildCallStart(final String number, final String name) {
        final String payload = String.valueOf(number) + "|" + String.valueOf(name);
        return buildFrame(payload.getBytes(StandardCharsets.UTF_8), KEY_GENERAL, CMD_CALL_START);
    }

    /** Call-end frame observed in the vendor phone-state receiver: empty payload. */
    public static byte[] buildCallEnd() {
        return buildFrame(new byte[0], KEY_GENERAL, CMD_CALL_END);
    }

    /** Convenience builder for the periodic steps request (empty payload). */
    public static byte[] buildRequestSteps() {
        return buildFrame(new byte[0], KEY_GENERAL, CMD_REQUEST_STEPS);
    }

    public static byte[] buildStepsRequest() {
        return buildRequestSteps();
    }

    public static byte[] buildRequestStepsFrame() {
        return buildRequestSteps();
    }

    // ------------------------------------------------------------------
    // 0x10 contacts / rubrica. Vendor format (u2/a.smali): each contact is
    // "number,name", contacts joined by "|", with the same bracket escaping
    // used for notifications. Payload shape beyond this is [UNKNOWN].
    // ------------------------------------------------------------------
    public static byte[] buildContacts(final Object contacts) {
        return buildContactsPayload(formatContacts(contacts));
    }

    public static byte[] buildContacts(final String number, final String name) {
        return buildContacts((Object) (String.valueOf(number) + "," + String.valueOf(name)));
    }

    public static byte[] buildContacts(final Object first, final Object second) {
        if (first instanceof Iterable && second instanceof Iterable) {
            final java.util.Iterator<?> it1 = ((Iterable<?>) first).iterator();
            final java.util.Iterator<?> it2 = ((Iterable<?>) second).iterator();
            final StringBuilder sb = new StringBuilder();
            boolean firstEntry = true;
            while (it1.hasNext() && it2.hasNext()) {
                if (!firstEntry) {
                    sb.append("|");
                }
                firstEntry = false;
                sb.append(String.valueOf(it1.next())).append(",").append(String.valueOf(it2.next()));
            }
            return buildContacts((Object) sb.toString());
        }
        return buildContacts((Object) (String.valueOf(first) + "," + String.valueOf(second)));
    }

    public static byte[] buildContactList(final Object contacts) {
        return buildContacts(contacts);
    }

    public static byte[] buildContactsList(final Object contacts) {
        return buildContacts(contacts);
    }

    public static byte[] buildRubrica(final Object contacts) {
        return buildContacts(contacts);
    }

    public static byte[] buildSetContacts(final Object contacts) {
        return buildContacts(contacts);
    }

    public static byte[] buildContactsPayload(final Object contacts) {
        return buildContacts(contacts);
    }

    public static byte[] buildContactsFrame(final Object contacts) {
        return buildContacts(contacts);
    }

    private static byte[] buildContactsPayload(final String payload) {
        return buildFrame(escapeNotificationText(payload).getBytes(StandardCharsets.UTF_8), KEY_GENERAL, CMD_CONTACTS);
    }

    private static String formatContacts(final Object contacts) {
        if (contacts == null) {
            throw new IllegalArgumentException("contacts must not be null");
        }
        if (contacts instanceof Contact) {
            final Contact c = (Contact) contacts;
            return String.valueOf(c.getNumber()) + "," + String.valueOf(c.getName());
        }
        if (contacts instanceof String) {
            return (String) contacts;
        }
        if (contacts instanceof Iterable) {
            final StringBuilder sb = new StringBuilder();
            boolean first = true;
            for (final Object o : (Iterable<?>) contacts) {
                if (!first) {
                    sb.append("|");
                }
                first = false;
                sb.append(formatSingleContact(o));
            }
            return sb.toString();
        }
        if (contacts.getClass().isArray()) {
            final StringBuilder sb = new StringBuilder();
            boolean first = true;
            final int length = java.lang.reflect.Array.getLength(contacts);
            for (int i = 0; i < length; i++) {
                if (!first) {
                    sb.append("|");
                }
                first = false;
                sb.append(formatSingleContact(java.lang.reflect.Array.get(contacts, i)));
            }
            return sb.toString();
        }
        return String.valueOf(contacts);
    }

    private static String formatSingleContact(final Object o) {
        if (o == null) {
            return "";
        }
        if (o instanceof Contact) {
            final Contact c = (Contact) o;
            return String.valueOf(c.getNumber()) + "," + String.valueOf(c.getName());
        }
        return String.valueOf(o);
    }

    // ------------------------------------------------------------------
    // 0x17 unbind / cache clear. Vendor payload is empty.
    // ------------------------------------------------------------------
    public static byte[] buildUnbind() {
        return buildFrame(new byte[0], KEY_GENERAL, CMD_UNBIND);
    }

    public static byte[] buildUnbind(final byte[] payload) {
        return buildFrame(payload == null ? new byte[0] : payload, KEY_GENERAL, CMD_UNBIND);
    }

    public static byte[] buildCacheClear() {
        return buildUnbind();
    }

    public static byte[] buildClearCache() {
        return buildUnbind();
    }

    public static byte[] buildUnbindCacheClear() {
        return buildUnbind();
    }

    public static byte[] buildPrepareDeviceForDeletion() {
        return buildUnbind();
    }

    public static byte[] buildUnbindFrame() {
        return buildUnbind();
    }

    public static byte[] buildUnbindFrame(final byte[] payload) {
        return buildUnbind(payload);
    }

    // ------------------------------------------------------------------
    // 0x19 DND schedule. Vendor sends a caller-provided string payload.
    // Schema of that string is [UNKNOWN]; this builder only frames it.
    // ------------------------------------------------------------------
    public static byte[] buildDndSchedule(final String schedule) {
        return buildFrame((schedule == null ? "" : schedule).getBytes(StandardCharsets.UTF_8), KEY_GENERAL, CMD_DND_SCHEDULE);
    }

    public static byte[] buildDndSchedule(final Object schedule) {
        return buildDndSchedule(String.valueOf(schedule));
    }

    public static byte[] buildDndSchedule(final int startHour, final int startMinute, final int endHour, final int endMinute) {
        return buildDndSchedule(String.format(java.util.Locale.ROOT, "%02d:%02d-%02d:%02d", startHour, startMinute, endHour, endMinute));
    }

    public static byte[] buildDnd(final Object schedule) {
        return buildDndSchedule(schedule);
    }

    public static byte[] buildDoNotDisturb(final Object schedule) {
        return buildDndSchedule(schedule);
    }

    public static byte[] buildDndScheduleFrame(final Object schedule) {
        return buildDndSchedule(schedule);
    }

    // ------------------------------------------------------------------
    // 0x67 factory reset. No vendor TX payload is documented; conservative
    // empty payload. Frame/payload shape is [UNKNOWN].
    // ------------------------------------------------------------------
    public static byte[] buildFactoryReset() {
        return buildFrame(new byte[0], KEY_GENERAL, CMD_FACTORY_RESET);
    }

    public static byte[] buildFactoryReset(final byte[] payload) {
        return buildFrame(payload == null ? new byte[0] : payload, KEY_GENERAL, CMD_FACTORY_RESET);
    }

    public static byte[] buildReset() {
        return buildFactoryReset();
    }

    public static byte[] buildFactoryResetFrame() {
        return buildFactoryReset();
    }

    public static byte[] buildFactoryResetFrame(final byte[] payload) {
        return buildFactoryReset(payload);
    }
}
