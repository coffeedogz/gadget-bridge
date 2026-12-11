/*  Copyright (C) 2026 Fabian Pegel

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

import org.junit.Test;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;
import nodomain.freeyourgadget.gadgetbridge.util.GB;

import static org.junit.Assert.*;

public class Freebuds7MultipointTest {
    private final HuaweiPacket.ParamsProvider params = new HuaweiPacket.ParamsProvider();

    private HuaweiPacket packet(final int command, final HuaweiTLV tlv) {
        return Freebuds7Setting.packet(params, 0x2b, command, tlv);
    }

    @Test
    public void readsCapturedDeviceRecordWithAnonymizedIdentity() throws Exception {
        final HuaweiPacket packet = new HuaweiPacket(params).parse(GB.hexStringToByteArray("5A0035002B310201020301000406010000000002050101060101070100080101090A546573742070686F6E650A01010B01000C01FF0D0100E70A"));
        final Freebuds7Multipoint.Device device = Freebuds7Multipoint.readDevice(packet);
        assertEquals(2, device.count());
        assertEquals(0, device.index());
        assertEquals("02:00:00:00:00:01", device.address());
        assertEquals("Test phone", device.name());
        assertTrue(device.connected());
        assertFalse(device.active());
    }

    @Test
    public void readsLocalAddressInBluetoothByteOrder() throws Exception {
        assertEquals("02:00:00:00:00:01", Freebuds7Multipoint.readLocalAddress(
                new HuaweiPacket(params).parse(GB.hexStringToByteArray("5A000B002B350406010000000002643B"))));
    }

    @Test
    public void encodesTargetedActionsWithoutChangingAddressOrder() throws Exception {
        for (int action = 1; action <= 3; action++) {
            final HuaweiPacket packet = Freebuds7Multipoint.deviceAction(params, "02:03:04:05:06:07", action);
            assertEquals(0x33, packet.commandId);
            assertArrayEquals(GB.hexStringToByteArray("070605040302"), packet.getTlv().getBytes(action));
        }
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Multipoint.deviceAction(params, "invalid", 3));
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Multipoint.deviceAction(params, "02:03:04:05:06:07", 4));
    }

    @Test
    public void distinguishesEmptyListsFromMissingAndAcknowledgementData() throws Exception {
        assertEquals(0, Freebuds7Multipoint.readDevice(packet(0x31, new HuaweiTLV().put(2, (byte) 0))).count());
        assertThrows(HuaweiPacket.ParseException.class,
                () -> Freebuds7Multipoint.readDevice(packet(0x31, new HuaweiTLV())));
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Multipoint.readDevice(packet(0x31,
                new HuaweiTLV().put(2, (byte) 0).put(0x7f, 0))));
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Multipoint.readDevice(packet(0x31,
                new HuaweiTLV().put(2, new byte[]{0, 1}))));
    }

    @Test
    public void validatesAddressLengthAndKeepsSparseIndexes() throws Exception {
        final HuaweiTLV tlv = new HuaweiTLV().put(2, (byte) 1).put(3, (byte) 9)
                .put(4, GB.hexStringToByteArray("070605040302")).put(5, (byte) 5);
        final Freebuds7Multipoint.Device device = Freebuds7Multipoint.readDevice(packet(0x31, tlv));
        assertEquals(9, device.index());
        assertTrue(device.active());
        assertNull(device.name());
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Multipoint.readLocalAddress(
                packet(0x35, new HuaweiTLV().put(4, new byte[]{1, 2}))));
    }

    @Test
    public void matchesActionAcknowledgementsAndRejectsOtherCommands() throws Exception {
        final HuaweiPacket response = packet(0x33, new HuaweiTLV().put(0x1e, (byte) 3).put(0x1f, (byte) 0));
        assertEquals(0, Freebuds7Multipoint.readActionResult(response, 3));
        assertThrows(IllegalArgumentException.class, () -> Freebuds7Multipoint.readActionResult(response, 1));
        assertFalse(Freebuds7Multipoint.matches(packet(0x32, new HuaweiTLV())));
        assertFalse(Freebuds7Multipoint.matches(Freebuds7Setting.packet(params, 1, 0x31, new HuaweiTLV())));
    }
}
