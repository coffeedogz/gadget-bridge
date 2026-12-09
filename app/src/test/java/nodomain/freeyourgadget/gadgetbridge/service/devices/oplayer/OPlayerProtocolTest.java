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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Calendar;
import java.util.GregorianCalendar;

import nodomain.freeyourgadget.gadgetbridge.model.NotificationType;
import nodomain.freeyourgadget.gadgetbridge.util.GB;

/**
 * All expected frames were captured from the vendor app (HCI snoop log), except
 * the ones marked "own test", which were built from the spec and accepted by the watch.
 */
public class OPlayerProtocolTest {
    private static byte[] hex(final String s) {
        return GB.hexStringToByteArray(s);
    }

    @Test
    public void findDevice() {
        // vendor app, sequence 1c 03
        assertArrayEquals(hex("ba20000500401c030500500000"), OPlayerProtocol.buildFindDevice(0x1c03));
        // own test T1 and T2, watch vibrated
        assertArrayEquals(hex("ba200005004000010500500000"), OPlayerProtocol.buildFindDevice(0x0001));
        assertArrayEquals(hex("ba200005004012340500500000"), OPlayerProtocol.buildFindDevice(0x1234));
    }

    @Test
    public void setTime24h() {
        final Calendar time = new GregorianCalendar(2026, Calendar.DECEMBER, 9, 11, 26, 18);
        assertArrayEquals(hex("ba20000d00c1000502002000081a0c090b1a12000a"),
                OPlayerProtocol.buildSetTime(time, false, 0x0005));
    }

    @Test
    public void setTime12h() {
        // vendor app with its "12 hour format" setting switched on
        final Calendar time = new GregorianCalendar(2026, Calendar.DECEMBER, 9, 12, 2, 18);
        assertArrayEquals(hex("ba20000d0071230302002000081a0c090c0212010a"),
                OPlayerProtocol.buildSetTime(time, true, 0x2303));
    }

    @Test
    public void batteryRequest() {
        assertArrayEquals(hex("ba20000500b400060400400000"), OPlayerProtocol.buildBatteryRequest(0x0006));
    }

    @Test
    public void bind() {
        // vendor app, identical on pairing and on every reconnect
        final byte[] id = hex("533652cb314a");
        final byte[] mac = OPlayerProtocol.macToBytes("CE:66:3C:70:4C:00");
        assertArrayEquals(hex("ba200012008f0000830001000d533652cb314ace663c704c0000"),
                OPlayerProtocol.buildBind(id, mac, 0x0000));
        assertArrayEquals(hex("ba20001200ef0001040044000d533652cb314ace663c704c0001"),
                OPlayerProtocol.buildBindConfirm(id, mac, 0x0001));
    }

    @Test
    public void notificationMissedCalls() {
        // vendor app on Pixel 8a, "missed calls" notification of the phone app
        assertArrayEquals(
                hex("ba2000280011008506006000230045006e007400670061006e00670065006e006500200041006e007200750066006500"),
                OPlayerProtocol.buildNotification(OPlayerProtocol.NOTIFICATION_TYPE_CALL, "Entgangene Anrufe", 0x0085));
    }

    @Test
    public void notificationIsShortened() {
        final String longText = "x".repeat(200);
        final byte[] frame = OPlayerProtocol.buildNotification(0, longText, 1);
        assertEquals(13 + 1 + 2 * OPlayerProtocol.NOTIFICATION_MAX_CHARS, frame.length);
        assertNotNull(OPlayerProtocol.parse(frame));
    }

    @Test
    public void notificationTypes() {
        assertEquals(0x07, OPlayerProtocol.notificationTypeFor(NotificationType.WHATSAPP));
        assertEquals(0x03, OPlayerProtocol.notificationTypeFor(NotificationType.GENERIC_SMS));
        assertEquals(0x03, OPlayerProtocol.notificationTypeFor(NotificationType.GOOGLE_MESSENGER));
        assertEquals(0x01, OPlayerProtocol.notificationTypeFor(NotificationType.GENERIC_EMAIL));
        assertEquals(0x01, OPlayerProtocol.notificationTypeFor(null));
        // type 0x07 frame as sent in own test N2 (text "Typ 07")
        assertArrayEquals(hex("ba200012007e0007060060000d07540079007000200030003700"),
                OPlayerProtocol.buildNotification(0x07, "Typ 07", 0x0007));
    }

    @Test
    public void unbind() {
        // vendor app, "remove watch"
        assertArrayEquals(hex("ba20000500b2006a0400420000"), OPlayerProtocol.buildUnbind(0x006a));
    }

    @Test
    public void parseBindResponse() {
        // reconnect: the watch reports the stored id + mac
        final OPlayerProtocol.Frame frame = OPlayerProtocol.parse(hex("ba30001100da0000830002000c533652cb314ace663c704c00"));
        assertNotNull(frame);
        assertEquals(OPlayerProtocol.GROUP_BIND, frame.group);
        assertEquals(OPlayerProtocol.CMD_BIND_RESPONSE, frame.command);
        assertArrayEquals(hex("533652cb314ace663c704c00"), frame.payload);
    }

    @Test
    public void bindConfirmAnswer() {
        // M1: watch was unbound and took the id
        assertFalse(OPlayerProtocol.isBindRejected(OPlayerProtocol.parse(hex("ba300006000d0001040045000100"))));
        // G2: watch bound to the vendor app, Gadgetbridge sent its own id
        assertTrue(OPlayerProtocol.isBindRejected(OPlayerProtocol.parse(hex("ba30000600690001040045000101"))));
        // other frames are never a rejection
        assertFalse(OPlayerProtocol.isBindRejected(OPlayerProtocol.parse(hex("ba300006007b0002020020000100"))));
    }

    @Test
    public void sequenceOfBuiltFrame() {
        assertEquals(0x1234, OPlayerProtocol.sequenceOf(OPlayerProtocol.buildFindDevice(0x1234)));
        // the watch echoes it: answer to T2 would carry the same sequence
        assertEquals(0x1c03, OPlayerProtocol.parse(hex("ba30000600cf1c03050050000100")).sequence);
    }

    @Test
    public void parseBatteryResponse() {
        // app showed 94 %
        final OPlayerProtocol.Frame frame = OPlayerProtocol.parse(hex("ba300007002700f704004100025e00"));
        assertNotNull(frame);
        assertEquals(OPlayerProtocol.DIR_FROM_WATCH, frame.direction);
        assertEquals(0x00f7, frame.sequence);
        assertEquals(94, OPlayerProtocol.parseBatteryLevel(frame));
    }

    @Test
    public void parseLongResponse() {
        // 0x0a/0xa3, 100 byte payload, largest frame seen so far
        final OPlayerProtocol.Frame frame = OPlayerProtocol.parse(hex(
                "ba30006900e900150a00a300641a0c09" + "00".repeat(97)));
        assertNotNull(frame);
        assertEquals(0x0a, frame.group);
        assertEquals(0xa3, frame.command);
        assertEquals(100, frame.payload.length);
        assertEquals(-1, OPlayerProtocol.parseBatteryLevel(frame));
    }

    @Test
    public void parseRejectsBrokenFrames() {
        assertNull(OPlayerProtocol.parse(null));
        assertNull(OPlayerProtocol.parse(hex("ba3000")));
        // wrong CRC
        assertNull(OPlayerProtocol.parse(hex("ba300007002800f704004100025e00")));
        // truncated
        assertNull(OPlayerProtocol.parse(hex("ba300007002700f704004100025e")));
        // wrong magic
        assertNull(OPlayerProtocol.parse(hex("bb300007002700f704004100025e00")));
    }
}
