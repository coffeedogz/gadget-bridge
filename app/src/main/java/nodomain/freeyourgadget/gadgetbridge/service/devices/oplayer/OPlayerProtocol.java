/*  Copyright (C) 2026 Daniel Vergien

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.oplayer;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Calendar;

import nodomain.freeyourgadget.gadgetbridge.model.NotificationType;

/**
 * Frame format of the OPlayer watches (BAA1 write / BAA2 notify).
 *
 * <pre>
 * offset len field
 * 0      1   0xBA
 * 1      1   direction: 0x20 phone -> watch, 0x30 watch -> phone
 * 2      2   length of everything from offset 8 on (big endian)
 * 4      1   0x00
 * 5      1   CRC-8 over everything from offset 8 on
 * 6      2   sequence, echoed back by the watch
 * 8      1   group
 * 9      1   0x00
 * 10     1   command
 * 11     2   payload length (big endian)
 * 13     n   payload
 * </pre>
 */
public final class OPlayerProtocol {
    public static final byte MAGIC = (byte) 0xBA;
    public static final byte DIR_TO_WATCH = 0x20;
    public static final byte DIR_FROM_WATCH = 0x30;

    static final int HEADER_LEN = 8;     // up to and including the sequence
    static final int BODY_HEADER_LEN = 5; // group, 0x00, command, payload length

    public static final int GROUP_SETTINGS = 0x02;
    public static final int GROUP_DEVICE = 0x04;
    public static final int GROUP_FIND = 0x05;
    public static final int GROUP_NOTIFICATION = 0x06;
    public static final int GROUP_DATA = 0x0a;
    public static final int GROUP_BIND = 0x83;

    public static final int CMD_SET_TIME = 0x20;          // group 0x02
    public static final int CMD_BATTERY_REQUEST = 0x40;   // group 0x04
    public static final int CMD_BATTERY_RESPONSE = 0x41;  // group 0x04
    public static final int CMD_FIND_DEVICE = 0x50;       // group 0x05
    public static final int CMD_BIND_REQUEST = 0x01;      // group 0x83
    public static final int CMD_BIND_RESPONSE = 0x02;     // group 0x83
    public static final int CMD_BIND_CONFIRM = 0x44;      // group 0x04
    public static final int CMD_BIND_CONFIRM_RESPONSE = 0x45; // group 0x04
    public static final int CMD_UNBIND = 0x42;            // group 0x04, answered with 0x43

    public static final int CMD_NOTIFICATION = 0x60;      // group 0x06

    public static final int CMD_DAY_DATA_REQUEST = 0xa0;  // group 0x0a, answer depends on the type
    public static final int CMD_HOURLY_STEPS = 0xa3;      // group 0x0a, answer to type 0x03
    public static final int CMD_LIVE_REQUEST = 0xa6;      // group 0x0a, answered with 0xac
    public static final int CMD_LIVE_DATA = 0xac;         // group 0x0a, also sent unrequested

    /** Type byte of 0x0a/0xa0: steps of one day, per hour (answer 0x0a/0xa3). */
    public static final int DATA_TYPE_STEPS = 0x03;

    public static final int BIND_ID_LENGTH = 6;

    // Type byte of 0x06/0x60, selects the icon on the watch (own test, see docs/oplayer-protocol.md)
    /** Red phone; the vendor app uses it for incoming calls (and for the "missed calls" notification). */
    public static final int NOTIFICATION_TYPE_CALL = 0x00;
    /** Generic speech bubble; also shown for the unknown types 0x0a-0x0e. */
    public static final int NOTIFICATION_TYPE_GENERIC = 0x01;
    public static final int NOTIFICATION_TYPE_SMS = 0x03;
    public static final int NOTIFICATION_TYPE_FACEBOOK = 0x04;
    public static final int NOTIFICATION_TYPE_MESSENGER = 0x05;
    public static final int NOTIFICATION_TYPE_TWITTER = 0x06;
    public static final int NOTIFICATION_TYPE_WHATSAPP = 0x07;
    public static final int NOTIFICATION_TYPE_INSTAGRAM = 0x08;
    public static final int NOTIFICATION_TYPE_LINKEDIN = 0x09;

    /**
     * Longest text we send. Keeps the frame (13 + 1 + 2 * 80 = 174 bytes) below the
     * negotiated MTU of 185. How much the watch can display is not known yet.
     */
    public static final int NOTIFICATION_MAX_CHARS = 80;

    private OPlayerProtocol() {}

    /** A parsed frame. */
    public static final class Frame {
        public final byte direction;
        public final int sequence;
        public final int group;
        public final int command;
        public final byte[] payload;

        Frame(final byte direction, final int sequence, final int group, final int command, final byte[] payload) {
            this.direction = direction;
            this.sequence = sequence;
            this.group = group;
            this.command = command;
            this.payload = payload;
        }

        public boolean is(final int group, final int command) {
            return this.group == group && this.command == command;
        }
    }

    /** CRC-8, polynomial 0x1D in reflected form (0xB8), init 0xFF, no final XOR. */
    static int crc8(final byte[] data, final int offset, final int length) {
        int crc = 0xFF;
        for (int i = offset; i < offset + length; i++) {
            crc ^= data[i] & 0xFF;
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc & 1) != 0 ? (crc >>> 1) ^ 0xB8 : crc >>> 1;
            }
        }
        return crc;
    }

    /**
     * Builds a frame from the phone to the watch.
     *
     * @param sequence 16 bit, written as the two sequence bytes; the watch only echoes it
     */
    public static byte[] buildFrame(final int group, final int command, final byte[] payload, final int sequence) {
        final int bodyLen = BODY_HEADER_LEN + payload.length;
        final byte[] frame = new byte[HEADER_LEN + bodyLen];
        frame[0] = MAGIC;
        frame[1] = DIR_TO_WATCH;
        frame[2] = (byte) (bodyLen >> 8);
        frame[3] = (byte) bodyLen;
        frame[4] = 0x00;
        // frame[5]: CRC, filled in below
        frame[6] = (byte) (sequence >> 8);
        frame[7] = (byte) sequence;
        frame[8] = (byte) group;
        frame[9] = 0x00;
        frame[10] = (byte) command;
        frame[11] = (byte) (payload.length >> 8);
        frame[12] = (byte) payload.length;
        System.arraycopy(payload, 0, frame, HEADER_LEN + BODY_HEADER_LEN, payload.length);
        frame[5] = (byte) crc8(frame, HEADER_LEN, bodyLen);
        return frame;
    }

    /** The sequence of a frame built with {@link #buildFrame}; the watch echoes it in its answer. */
    public static int sequenceOf(final byte[] frame) {
        return ((frame[6] & 0xFF) << 8) | (frame[7] & 0xFF);
    }

    /** 0x04/0x45 answer to {@link #buildBindConfirm}: true if the watch rejected our id (bound to someone else). */
    public static boolean isBindRejected(final Frame frame) {
        return frame.is(GROUP_DEVICE, CMD_BIND_CONFIRM_RESPONSE) && frame.payload.length >= 1 && frame.payload[0] != 0;
    }

    /**
     * Parses one complete frame (either direction).
     *
     * @return null if magic, lengths or CRC do not match
     */
    @Nullable
    public static Frame parse(@Nullable final byte[] data) {
        if (data == null || data.length < HEADER_LEN + BODY_HEADER_LEN || data[0] != MAGIC) {
            return null;
        }
        final int bodyLen = ((data[2] & 0xFF) << 8) | (data[3] & 0xFF);
        if (data.length != HEADER_LEN + bodyLen) {
            return null;
        }
        if ((data[5] & 0xFF) != crc8(data, HEADER_LEN, bodyLen)) {
            return null;
        }
        final int payloadLen = ((data[11] & 0xFF) << 8) | (data[12] & 0xFF);
        if (payloadLen != bodyLen - BODY_HEADER_LEN) {
            return null;
        }
        final int sequence = ((data[6] & 0xFF) << 8) | (data[7] & 0xFF);
        final byte[] payload = Arrays.copyOfRange(data, HEADER_LEN + BODY_HEADER_LEN, data.length);
        return new Frame(data[1], sequence, data[8] & 0xFF, data[10] & 0xFF, payload);
    }

    /**
     * Set time (group 0x02, command 0x20).
     * Payload: year-2000, month (1-12), day, hour (0-23), minute, second, 12h flag, 0x0a.
     * The meaning of the last byte is unknown, the vendor app always sends 0x0a.
     */
    public static byte[] buildSetTime(final Calendar time, final boolean use12h, final int sequence) {
        final byte[] payload = new byte[]{
                (byte) (time.get(Calendar.YEAR) - 2000),
                (byte) (time.get(Calendar.MONTH) + 1),
                (byte) time.get(Calendar.DAY_OF_MONTH),
                (byte) time.get(Calendar.HOUR_OF_DAY),
                (byte) time.get(Calendar.MINUTE),
                (byte) time.get(Calendar.SECOND),
                (byte) (use12h ? 1 : 0),
                0x0a,
        };
        return buildFrame(GROUP_SETTINGS, CMD_SET_TIME, payload, sequence);
    }

    /** Request the battery level (group 0x04, command 0x40); answered with 0x41. */
    public static byte[] buildBatteryRequest(final int sequence) {
        return buildFrame(GROUP_DEVICE, CMD_BATTERY_REQUEST, new byte[0], sequence);
    }

    /**
     * @return battery level in percent from a 0x04/0x41 frame, or -1 if the frame is not one
     */
    public static int parseBatteryLevel(final Frame frame) {
        if (!frame.is(GROUP_DEVICE, CMD_BATTERY_RESPONSE) || frame.payload.length < 1) {
            return -1;
        }
        return frame.payload[0] & 0xFF;
    }

    /**
     * Bind (group 0x83, command 0x01), the first command of the vendor app on every connection.
     * Without it the watch does not seem to send answers.
     * Payload: 6 byte id chosen by the phone, 6 byte MAC address of the watch, 0x00.
     * The watch answers with 0x83/0x02 and the 12 bytes it has stored (all zero if not bound yet).
     */
    public static byte[] buildBind(final byte[] id, final byte[] watchMac, final int sequence) {
        return buildFrame(GROUP_BIND, CMD_BIND_REQUEST, bindPayload(id, watchMac, (byte) 0x00), sequence);
    }

    /**
     * Sent by the vendor app right after the bind answer (group 0x04, command 0x44),
     * same payload as the bind request but with 0x01 as last byte. Answered with 0x04/0x45 0x00.
     */
    public static byte[] buildBindConfirm(final byte[] id, final byte[] watchMac, final int sequence) {
        return buildFrame(GROUP_DEVICE, CMD_BIND_CONFIRM, bindPayload(id, watchMac, (byte) 0x01), sequence);
    }

    private static byte[] bindPayload(final byte[] id, final byte[] watchMac, final byte last) {
        if (id.length != BIND_ID_LENGTH || watchMac.length != 6) {
            throw new IllegalArgumentException("id and mac must be 6 bytes each");
        }
        final byte[] payload = new byte[13];
        System.arraycopy(id, 0, payload, 0, 6);
        System.arraycopy(watchMac, 0, payload, 6, 6);
        payload[12] = last;
        return payload;
    }

    /**
     * Release the binding (group 0x04, command 0x42), sent by the vendor app when the watch is removed.
     * Afterwards the watch reports no stored id and accepts a new one.
     */
    public static byte[] buildUnbind(final int sequence) {
        return buildFrame(GROUP_DEVICE, CMD_UNBIND, new byte[0], sequence);
    }

    /**
     * Notification or incoming call (group 0x06, command 0x60), answered with an empty 0x06/0x60.
     * Payload: 1 type byte, then the text as UTF-16LE without terminator.
     */
    public static byte[] buildNotification(final int type, final String text, final int sequence) {
        final String shortened = text.length() > NOTIFICATION_MAX_CHARS
                ? text.substring(0, NOTIFICATION_MAX_CHARS)
                : text;
        final byte[] utf16 = shortened.getBytes(StandardCharsets.UTF_16LE);
        final byte[] payload = new byte[1 + utf16.length];
        payload[0] = (byte) type;
        System.arraycopy(utf16, 0, payload, 1, utf16.length);
        return buildFrame(GROUP_NOTIFICATION, CMD_NOTIFICATION, payload, sequence);
    }

    /** Icon type for a Gadgetbridge notification type; everything without its own icon gets the generic one. */
    public static int notificationTypeFor(final NotificationType type) {
        if (type == null) {
            return NOTIFICATION_TYPE_GENERIC;
        }
        switch (type) {
            case GENERIC_SMS:
            case GOOGLE_MESSENGER: // Google Messages, the SMS app on many phones
                return NOTIFICATION_TYPE_SMS;
            case FACEBOOK:
                return NOTIFICATION_TYPE_FACEBOOK;
            case FACEBOOK_MESSENGER:
                return NOTIFICATION_TYPE_MESSENGER;
            case TWITTER:
                return NOTIFICATION_TYPE_TWITTER;
            case WHATSAPP:
                return NOTIFICATION_TYPE_WHATSAPP;
            case INSTAGRAM:
                return NOTIFICATION_TYPE_INSTAGRAM;
            case LINKEDIN:
                return NOTIFICATION_TYPE_LINKEDIN;
            default:
                return NOTIFICATION_TYPE_GENERIC;
        }
    }

    /** "CE:66:3C:70:4C:00" -> ce 66 3c 70 4c 00 */
    public static byte[] macToBytes(final String mac) {
        final String[] parts = mac.split(":");
        if (parts.length != 6) {
            throw new IllegalArgumentException("Invalid MAC address: " + mac);
        }
        final byte[] bytes = new byte[6];
        for (int i = 0; i < 6; i++) {
            bytes[i] = (byte) Integer.parseInt(parts[i], 16);
        }
        return bytes;
    }

    /** Find device: the watch shows a green screen and vibrates (group 0x05, command 0x50). */
    public static byte[] buildFindDevice(final int sequence) {
        return buildFrame(GROUP_FIND, CMD_FIND_DEVICE, new byte[0], sequence);
    }

    /**
     * Request the data of one day (group 0x0a, command 0xa0).
     * Payload: type, date of the wanted day (year-2000, month, day), current time (hour, minute, second), 0x01.
     * The vendor app sends the current time for every day and always 0x01 as last byte.
     */
    public static byte[] buildDayDataRequest(final int type, final Calendar day, final Calendar now, final int sequence) {
        final byte[] payload = new byte[]{
                (byte) type,
                (byte) (day.get(Calendar.YEAR) - 2000),
                (byte) (day.get(Calendar.MONTH) + 1),
                (byte) day.get(Calendar.DAY_OF_MONTH),
                (byte) now.get(Calendar.HOUR_OF_DAY),
                (byte) now.get(Calendar.MINUTE),
                (byte) now.get(Calendar.SECOND),
                0x01,
        };
        return buildFrame(GROUP_DATA, CMD_DAY_DATA_REQUEST, payload, sequence);
    }

    /** Steps of one day as reported by the watch in 0x0a/0xa3. */
    public static final class HourlySteps {
        public final int year;
        /** 1-12 */
        public final int month;
        public final int day;
        /** Steps since midnight up to the end of each hour (index = hour 0-23). */
        public final int[] cumulative;

        HourlySteps(final int year, final int month, final int day, final int[] cumulative) {
            this.year = year;
            this.month = month;
            this.day = day;
            this.cumulative = cumulative;
        }

        /**
         * Steps within each hour, for the hours 0 to {@code lastHour}.
         * The watch keeps old values in the hours after the current one (seen after changing the clock),
         * so for today only the hours up to now are valid. A decreasing total counts as 0.
         */
        public int[] stepsPerHour(final int lastHour) {
            final int[] steps = new int[lastHour + 1];
            int previous = 0;
            for (int hour = 0; hour <= lastHour; hour++) {
                steps[hour] = Math.max(0, cumulative[hour] - previous);
                previous = Math.max(previous, cumulative[hour]);
            }
            return steps;
        }
    }

    /**
     * Parses 0x0a/0xa3. Payload: year-2000, month, day, one byte (always 0 so far),
     * then 24 times u32 big endian: steps since midnight up to the end of that hour.
     *
     * @return null if the frame is not 0x0a/0xa3 or the watch has no data for that day (empty payload)
     */
    @Nullable
    public static HourlySteps parseHourlySteps(final Frame frame) {
        if (!frame.is(GROUP_DATA, CMD_HOURLY_STEPS) || frame.payload.length < 4 + 24 * 4) {
            return null;
        }
        final byte[] p = frame.payload;
        final int[] cumulative = new int[24];
        for (int hour = 0; hour < 24; hour++) {
            cumulative[hour] = u32be(p, 4 + 4 * hour);
        }
        return new HourlySteps(2000 + (p[0] & 0xFF), p[1] & 0xFF, p[2] & 0xFF, cumulative);
    }

    /** Request the current totals of today (group 0x0a, command 0xa6, payload 0x03); answered with 0x0a/0xac. */
    public static byte[] buildLiveRequest(final int sequence) {
        return buildFrame(GROUP_DATA, CMD_LIVE_REQUEST, new byte[]{DATA_TYPE_STEPS}, sequence);
    }

    /** Totals of today from 0x0a/0xac. Distance and calories are computed by the watch from the steps. */
    public static final class LiveData {
        public final int steps;
        public final float kcal;
        public final float distanceKm;

        LiveData(final int steps, final float kcal, final float distanceKm) {
            this.steps = steps;
            this.kcal = kcal;
            this.distanceKm = distanceKm;
        }
    }

    /**
     * Parses 0x0a/0xac: u32 big endian steps, float32 big endian kcal, float32 big endian distance in km.
     *
     * @return null if the frame is not 0x0a/0xac
     */
    @Nullable
    public static LiveData parseLiveData(final Frame frame) {
        if (!frame.is(GROUP_DATA, CMD_LIVE_DATA) || frame.payload.length < 12) {
            return null;
        }
        final byte[] p = frame.payload;
        return new LiveData(u32be(p, 0), Float.intBitsToFloat(u32be(p, 4)), Float.intBitsToFloat(u32be(p, 8)));
    }

    private static int u32be(final byte[] b, final int off) {
        return (b[off] & 0xFF) << 24 | (b[off + 1] & 0xFF) << 16 | (b[off + 2] & 0xFF) << 8 | (b[off + 3] & 0xFF);
    }
}
