/* Copyright (C) 2026 Fabian Pegel

   This file is part of Gadgetbridge.

   Gadgetbridge is free software: you can redistribute it and/or modify
   it under the terms of the GNU Affero General Public License as published
   by the Free Software Foundation, either version 3 of the License, or
   (at your option) any later version.

   Gadgetbridge is distributed in the hope that it will be useful,
   but WITHOUT ANY WARRANTY; without even the implied warranty of
   MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
   GNU Affero General Public License for more details.

   You should have received a copy of the GNU Affero General Public License
   along with this program. If not, see <https://www.gnu.org/licenses/>. */

package nodomain.freeyourgadget.gadgetbridge.devices.huawei.freebuds7;

import java.util.Locale;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;

public final class Freebuds7Multipoint {
    public static final int LIST = 0x31;
    public static final int ACTION = 0x33;
    public static final int LOCAL_ADDRESS = 0x35;
    public static final int CHANGED = 0x36;
    public static final int CONNECT = 1;
    public static final int DISCONNECT = 2;
    public static final int FORGET = 3;

    private Freebuds7Multipoint() {
    }

    public record Device(int count, int index, String address, String name, boolean connected, boolean active) {
    }

    public static boolean matches(final HuaweiPacket packet) {
        return packet.serviceId == 0x2b && (packet.commandId == LIST || packet.commandId == ACTION
                || packet.commandId == LOCAL_ADDRESS || packet.commandId == CHANGED);
    }

    public static HuaweiPacket requestDevices(final HuaweiPacket.ParamsProvider params) {
        return Freebuds7Setting.packet(params, 0x2b, LIST, new HuaweiTLV().put(1));
    }

    public static HuaweiPacket requestLocalAddress(final HuaweiPacket.ParamsProvider params) {
        return Freebuds7Setting.packet(params, 0x2b, LOCAL_ADDRESS, new HuaweiTLV().put(3));
    }

    public static HuaweiPacket deviceAction(final HuaweiPacket.ParamsProvider params, final String address,
                                           final int action) {
        if (action < CONNECT || action > FORGET || address == null
                || !address.matches("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}")) {
            throw new IllegalArgumentException("Invalid multipoint device action");
        }
        final String[] parts = address.split(":");
        final byte[] bytes = new byte[6];
        for (int i = 0; i < bytes.length; i++) {
            bytes[5 - i] = (byte) Integer.parseInt(parts[i], 16);
        }
        return Freebuds7Setting.packet(params, 0x2b, ACTION, new HuaweiTLV().put(action, bytes));
    }

    public static Device readDevice(final HuaweiPacket packet) throws HuaweiPacket.ParseException {
        final HuaweiTLV tlv = state(packet, LIST);
        final int count = byteValue(tlv, 2);
        if (count == 0) {
            return new Device(0, 0, null, null, false, false);
        }
        final int index = byteValue(tlv, 3);
        final String address = address(tlv.getBytes(4));
        final int status = byteValue(tlv, 5);
        final String name = tlv.contains(9) ? tlv.getString(9) : null;
        final boolean connected = (status & 1) != 0;
        return new Device(count, index, address, name, connected, connected && ((status >> 1) & 7) > 1);
    }

    public static String readLocalAddress(final HuaweiPacket packet) throws HuaweiPacket.ParseException {
        return address(state(packet, LOCAL_ADDRESS).getBytes(4));
    }

    public static String readDeletedAddress(final HuaweiPacket packet) throws HuaweiPacket.ParseException {
        return address(state(packet, CHANGED).getBytes(7));
    }

    public static int readActionResult(final HuaweiPacket packet, final int action) throws HuaweiPacket.ParseException {
        final HuaweiTLV tlv = state(packet, ACTION);
        if (byteValue(tlv, 0x1e) != action) {
            throw new IllegalArgumentException("Unexpected multipoint action acknowledgement");
        }
        return byteValue(tlv, 0x1f);
    }

    private static HuaweiTLV state(final HuaweiPacket packet, final int command) {
        if (packet.serviceId != 0x2b || packet.commandId != command || packet.getTlv() == null
                || packet.getTlv().contains(0x7f)) {
            throw new IllegalArgumentException("Unexpected multipoint response");
        }
        return packet.getTlv();
    }

    private static int byteValue(final HuaweiTLV tlv, final int tag) throws HuaweiPacket.ParseException {
        final byte[] bytes = tlv.getBytes(tag);
        if (bytes.length != 1) {
            throw new IllegalArgumentException("Invalid multipoint field length");
        }
        return bytes[0] & 0xff;
    }

    private static String address(final byte[] bytes) {
        if (bytes.length != 6) {
            throw new IllegalArgumentException("Invalid multipoint address length");
        }
        // The earbuds transmit Bluetooth addresses least significant byte first.
        return String.format(Locale.ROOT, "%02X:%02X:%02X:%02X:%02X:%02X",
                bytes[5], bytes[4], bytes[3], bytes[2], bytes[1], bytes[0]);
    }
}
