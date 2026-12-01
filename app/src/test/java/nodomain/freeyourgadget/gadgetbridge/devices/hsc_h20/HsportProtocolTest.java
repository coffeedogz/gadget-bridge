/*  Copyright (C) 2026 Freeyourgadget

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

import org.junit.Assert;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

public class HsportProtocolTest {
    @Test
    public void usesVerifiedVendorAckCommand() {
        Assert.assertEquals(112, HsportProtocol.RX_ACK & 0xff);
        Assert.assertEquals(100, HsportProtocol.RX_INFO & 0xff);
    }

    @Test
    public void buildsAndParsesHeartbeat() {
        final byte[] frame = HsportProtocol.buildFrame(
                new byte[]{'2'}, HsportProtocol.KEY_GENERAL, HsportProtocol.CMD_HEARTBEAT
        );
        Assert.assertArrayEquals(new byte[]{0x5b, 0x00, 0x01, 0x01, 0x01, '2', 0x5d}, frame);

        final HsportProtocol.Frame parsed = HsportProtocol.parseFrame(frame);
        Assert.assertNotNull(parsed);
        Assert.assertEquals(HsportProtocol.CMD_HEARTBEAT, parsed.command);
        Assert.assertEquals(HsportProtocol.KEY_GENERAL, parsed.key);
        Assert.assertEquals("2", parsed.payloadAsString());
    }

    @Test
    public void buildsAndParsesNotificationWithEscapedBrackets() {
        final byte[] frame = HsportProtocol.buildNotification("Allarme", "com.example", "test[1]");
        Assert.assertEquals(HsportProtocol.KEY_NOTIFICATION, frame[3] & 0xff);
        Assert.assertEquals(HsportProtocol.CMD_NOTIFICATION & 0xff, frame[4] & 0xff);
        final HsportProtocol.Frame parsed = HsportProtocol.parseFrame(frame);
        Assert.assertNotNull(parsed);
        Assert.assertEquals(HsportProtocol.CMD_NOTIFICATION, parsed.command);
        Assert.assertEquals(HsportProtocol.KEY_NOTIFICATION, parsed.key);
        Assert.assertEquals("Allarme|com.example|test#?01$@1#?01@@", parsed.payloadAsString());
    }

    @Test
    public void buildsNoticeSwitch() {
        final byte[] on = HsportProtocol.buildNoticeSwitch(true);
        Assert.assertArrayEquals(new byte[]{0x5b, 0x00, 0x01, 0x01, 0x20, '1', 0x5d}, on);
        final HsportProtocol.Frame parsedOn = HsportProtocol.parseFrame(on);
        Assert.assertNotNull(parsedOn);
        Assert.assertEquals(HsportProtocol.KEY_GENERAL, parsedOn.key);
        Assert.assertEquals(HsportProtocol.CMD_NOTICE_SWITCH, parsedOn.command);
        Assert.assertEquals("1", parsedOn.payloadAsString());

        final byte[] off = HsportProtocol.buildNoticeSwitch(false);
        Assert.assertArrayEquals(new byte[]{0x5b, 0x00, 0x01, 0x01, 0x20, '0', 0x5d}, off);
    }

    @Test
    public void buildsCallFrames() {
        final byte[] incoming = HsportProtocol.buildCallStart("12345", "Mario");
        Assert.assertEquals(HsportProtocol.KEY_GENERAL, incoming[3] & 0xff);
        Assert.assertEquals(HsportProtocol.CMD_CALL_START & 0xff, incoming[4] & 0xff);
        Assert.assertEquals("12345|Mario", HsportProtocol.parseFrame(incoming).payloadAsString());

        final byte[] end = HsportProtocol.buildCallEnd();
        Assert.assertArrayEquals(new byte[]{0x5b, 0x00, 0x00, 0x01, 0x14, 0x5d}, end);
    }

    @Test
    public void chunksAndReassemblesLongFrame() {
        final byte[] payload = new byte[60];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) i;
        }
        final byte[] frame = HsportProtocol.buildFrame(payload, HsportProtocol.KEY_GENERAL, HsportProtocol.CMD_DND_SCHEDULE);
        final List<byte[]> chunks = HsportProtocol.chunkForGatt(frame, 23);
        Assert.assertEquals(4, chunks.size());
        for (final byte[] chunk : chunks) {
            Assert.assertTrue(chunk.length <= 20);
        }
        Assert.assertArrayEquals(frame, HsportProtocol.reassemble(chunks));

        final HsportProtocol.Frame parsed = HsportProtocol.parseFrame(HsportProtocol.reassemble(chunks));
        Assert.assertNotNull(parsed);
        Assert.assertEquals(HsportProtocol.CMD_DND_SCHEDULE, parsed.command);
        Assert.assertArrayEquals(payload, parsed.payload);
    }

    @Test
    public void rejectsMalformedFrames() {
        Assert.assertNull(HsportProtocol.parseFrame(new byte[]{0x5b, 0x00, 0x00, 0x01, 0x01, 0x5d}));
        Assert.assertNull(HsportProtocol.parseFrame(new byte[]{0x00, 0x00, 0x01, 0x01, 0x01, '2', 0x5d}));
        Assert.assertNull(HsportProtocol.parseFrame(new byte[]{0x5b, 0x00, 0x01, 0x01, 0x01, '2', 0x00}));
        Assert.assertNull(HsportProtocol.parseFrame(new byte[]{0x5b, 0x00, (byte) 0xff, 0x01, 0x01, '2', 0x5d}));
    }

    @Test
    public void parsesStrictDecimalSensorPayloads() {
        Assert.assertEquals(72, HsportProtocol.parseDecimalPayload("72".getBytes(StandardCharsets.UTF_8)));
        Assert.assertEquals(12345, HsportProtocol.parseDecimalPayload("12345".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void rejectsNonDecimalSensorPayloads() {
        final byte[][] invalid = {
                "".getBytes(StandardCharsets.UTF_8),
                " 72".getBytes(StandardCharsets.UTF_8),
                "72 ".getBytes(StandardCharsets.UTF_8),
                "hr=72".getBytes(StandardCharsets.UTF_8),
                {0x00, 0x00, 0x00, 0x48}
        };
        for (final byte[] payload : invalid) {
            try {
                HsportProtocol.parseDecimalPayload(payload);
                Assert.fail("Expected NumberFormatException for " + Arrays.toString(payload));
            } catch (final NumberFormatException expected) {
                // expected: no trimming, prefix scan or binary fallback
            }
        }
    }

    @Test
    public void parsesUtf8Payload() {
        final byte[] payload = "temperatura 20°C".getBytes(StandardCharsets.UTF_8);
        final HsportProtocol.Frame parsed = HsportProtocol.parseFrame(
                HsportProtocol.buildFrame(payload, HsportProtocol.KEY_GENERAL, HsportProtocol.RX_INFO)
        );
        Assert.assertNotNull(parsed);
        Assert.assertArrayEquals(payload, parsed.payload);
        Assert.assertEquals("temperatura 20°C", parsed.payloadAsString());
    }

    @Test
    public void usesVendorMtuLimitForLargeMtu() {
        final byte[] frame = HsportProtocol.buildFrame(new byte[600], HsportProtocol.KEY_GENERAL, HsportProtocol.CMD_DND_SCHEDULE);
        final List<byte[]> chunks = HsportProtocol.chunkForGatt(frame, 517);
        Assert.assertEquals(2, chunks.size());
        Assert.assertEquals(511, chunks.get(0).length);
        Assert.assertEquals(95, chunks.get(1).length);
        Assert.assertArrayEquals(frame, HsportProtocol.reassemble(chunks));
        Assert.assertFalse(Arrays.equals(chunks.get(0), chunks.get(1)));
    }

    @Test
    public void buildsNoticeAppList() {
        final byte[] frame = HsportProtocol.buildNoticeAppList(
                Arrays.asList("com.whatsapp", "com.linkedin.android")
        );
        final HsportProtocol.Frame parsed = HsportProtocol.parseFrame(frame);
        Assert.assertNotNull(parsed);
        Assert.assertEquals(HsportProtocol.KEY_GENERAL, parsed.key);
        Assert.assertEquals(HsportProtocol.CMD_NOTICE_APP_LIST, parsed.command);
        Assert.assertEquals("com.whatsapp|com.linkedin.android", parsed.payloadAsString());
        Assert.assertArrayEquals(
                new byte[]{0x5b, 0x00, 0x21, 0x01, 0x18},
                Arrays.copyOfRange(frame, 0, 5)
        );
    }

    @Test
    public void parseFrame_ignoresBytesAfterDeclaredLength() {
        final HsportProtocol.Frame parsed = HsportProtocol.parseFrame(
                new byte[]{0x5b, 0x00, 0x01, 0x01, 0x01, '2', 'X', 'Y', 0x5d}
        );
        Assert.assertNotNull(parsed);
        Assert.assertEquals("2", parsed.payloadAsString());
    }

    @Test
    public void parseFrame_rejectsDeclaredLengthWithNoPayload() {
        // The vendor parser rejects arrays shorter than 7 bytes (f2/j.smali:196-205).
        Assert.assertNull(HsportProtocol.parseFrame(
                new byte[]{0x5b, 0x00, 0x00, 0x01, 0x70, 0x5d}
        ));
    }

    @Test
    public void splitsInfoPayloadIntoExactlySevenFields() {
        final List<String> fields = HsportProtocol.splitInfoPayload(
                "480x480|861495070921002|27|1|en-us|7|45|1"
        );
        Assert.assertEquals(7, fields.size());
        Assert.assertTrue(fields.get(6).contains("45|1"));
        Assert.assertEquals(2, HsportProtocol.splitInfoPayload("a|b").size());
    }

    @Test
    public void supportMaskMapsToHealthCards() {
        // Vendor binding: field 5 of 0x64, bit 0x4 -> cl_blood (SpO2), bit 0x2 -> cl_heart_rate.
        // Evidence: n.smali:578-993, g2/i.smali:3272-3474 (cross-version 1.0.10/1.0.11).
        final List<String> fields = HsportProtocol.splitInfoPayload(
                "480x480|861495070921002|27|1|en-us|7|45|1"
        );
        final int mask = HsportProtocol.parseSupportMask(fields.get(5));
        Assert.assertEquals(7, mask);
        Assert.assertTrue(HsportProtocol.supportsSpo2Card(mask));
        Assert.assertTrue(HsportProtocol.supportsHeartRateCard(mask));

        Assert.assertFalse(HsportProtocol.supportsSpo2Card(2));
        Assert.assertTrue(HsportProtocol.supportsHeartRateCard(2));
        Assert.assertTrue(HsportProtocol.supportsSpo2Card(4));
        Assert.assertFalse(HsportProtocol.supportsHeartRateCard(4));
        Assert.assertFalse(HsportProtocol.supportsSpo2Card(0));
        Assert.assertFalse(HsportProtocol.supportsHeartRateCard(0));
    }

    @Test(expected = NumberFormatException.class)
    public void supportMaskRejectsNonNumericField() {
        HsportProtocol.parseSupportMask("en-us");
    }

    @Test
    public void buildsRequestSteps() {
        final byte[] frame = HsportProtocol.buildRequestSteps();
        Assert.assertArrayEquals(new byte[]{0x5b, 0x00, 0x00, 0x01, 0x04, 0x5d}, frame);
    }

    @Test
    public void buildsContacts() {
        final java.util.List<String> entries = java.util.Arrays.asList("123,Mario", "456,Luigi");
        final byte[] frame = HsportProtocol.buildContacts(entries);
        final HsportProtocol.Frame parsed = HsportProtocol.parseFrame(frame);
        Assert.assertNotNull(parsed);
        Assert.assertEquals(HsportProtocol.KEY_GENERAL, parsed.key);
        Assert.assertEquals(HsportProtocol.CMD_CONTACTS, parsed.command);
        Assert.assertEquals("123,Mario|456,Luigi", parsed.payloadAsString());
    }

    @Test
    public void buildsContactsFromContactLike() {
        // Escaping check
        final byte[] frame = HsportProtocol.buildContacts("a[b],c");
        final HsportProtocol.Frame parsed = HsportProtocol.parseFrame(frame);
        Assert.assertNotNull(parsed);
        Assert.assertEquals("a#?01$@b#?01@@,c", parsed.payloadAsString());
    }

    @Test
    public void buildsUnbindEmpty() {
        final byte[] frame = HsportProtocol.buildUnbind();
        Assert.assertArrayEquals(new byte[]{0x5b, 0x00, 0x00, 0x01, 0x17, 0x5d}, frame);
    }

    @Test
    public void buildsDndSchedule() {
        final byte[] frame = HsportProtocol.buildDndSchedule("hello");
        final HsportProtocol.Frame parsed = HsportProtocol.parseFrame(frame);
        Assert.assertNotNull(parsed);
        Assert.assertEquals(HsportProtocol.CMD_DND_SCHEDULE, parsed.command);
        Assert.assertEquals("hello", parsed.payloadAsString());
    }

    @Test
    public void buildsFactoryResetEmpty() {
        final byte[] frame = HsportProtocol.buildFactoryReset();
        Assert.assertArrayEquals(new byte[]{0x5b, 0x00, 0x00, 0x01, 0x67, 0x5d}, frame);
    }
}
