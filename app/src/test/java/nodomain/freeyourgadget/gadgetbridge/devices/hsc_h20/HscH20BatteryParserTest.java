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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

/**
 * Battery parsing for the vendor 0x69 (105) frame.
 *
 * <p>[OSSERVAZIONE] 2026-11-29 18:25-18:27 CET: 3/3 SSH-correlated couples matched
 * ASCII payloads "73","73","74" (raw 5B0002036937335D, 5B0002036937345D). Charging state
 * and voltage are NOT evidenced in this frame and are deliberately left unimplemented.</p>
 * <p>[OSSERVAZIONE] Historical non-simultaneous case: payload "78" vs manual 67% remains
 * [UNKNOWN] and is not used as ground truth.</p>
 */
public class HscH20BatteryParserTest {
    private static HsportProtocol.Frame frameOf(final int command, final String payload) {
        return HsportProtocol.parseFrame(HsportProtocol.buildFrame(
                payload.getBytes(StandardCharsets.UTF_8),
                HsportProtocol.KEY_GENERAL,
                (byte) command
        ));
    }

    @Test
    public void decodesRawCorrelatedFrames() {
        // [OSSERVAZIONE] 2026-11-29 18:25-18:27 CET, 3/3 SSH-correlated couples.
        final HsportProtocol.Frame frame73 = HsportProtocol.parseFrame(new byte[]{
                0x5b, 0x00, 0x02, 0x03, 0x69, 0x37, 0x33, 0x5d
        });
        final HsportProtocol.Frame frame74 = HsportProtocol.parseFrame(new byte[]{
                0x5b, 0x00, 0x02, 0x03, 0x69, 0x37, 0x34, 0x5d
        });
        assertNotNull(frame73);
        assertNotNull(frame74);
        assertEquals(HsportProtocol.RX_SYNC_REPLY & 0xff, frame73.command & 0xff);
        assertEquals(0x03, frame73.key & 0xff);
        assertEquals("73", frame73.payloadAsString());
        assertEquals("74", frame74.payloadAsString());
        assertTrue(HscH20BatteryParser.isBatteryFrame(frame73));
        assertEquals(73, HscH20BatteryParser.parseLevel(frame73));
        assertEquals(74, HscH20BatteryParser.parseLevel(frame74));
    }

    @Test
    public void acceptsObservedKeyButStaysKeyAgnostic() {
        final HsportProtocol.Frame observedKey = frameOf(HsportProtocol.RX_SYNC_REPLY & 0xff, "73");
        final HsportProtocol.Frame otherKey = HsportProtocol.parseFrame(HsportProtocol.buildFrame(
                "73".getBytes(StandardCharsets.UTF_8),
                HsportProtocol.KEY_GENERAL,
                HsportProtocol.RX_SYNC_REPLY
        ));
        assertNotNull(otherKey);
        assertEquals(73, HscH20BatteryParser.parseLevel(observedKey));
        assertEquals(73, HscH20BatteryParser.parseLevel(otherKey));
    }

    @Test
    public void acceptsBoundaryAndLeadingZeroPayloads() {
        assertEquals(0, HscH20BatteryParser.parseLevel(frameOf(105, "0").payload));
        assertEquals(100, HscH20BatteryParser.parseLevel(frameOf(105, "100").payload));
        assertEquals(78, HscH20BatteryParser.parseLevel(frameOf(105, "078").payload));
    }

    @Test
    public void rejectsOutOfRangeLevels() {
        assertEquals(HscH20BatteryParser.INVALID_LEVEL, HscH20BatteryParser.parseLevel(frameOf(105, "101").payload));
        assertEquals(HscH20BatteryParser.INVALID_LEVEL, HscH20BatteryParser.parseLevel(frameOf(105, "999").payload));
        assertEquals(HscH20BatteryParser.INVALID_LEVEL, HscH20BatteryParser.parseLevel(frameOf(105, "-1").payload));
    }

    @Test
    public void rejectsNonDecimalAndEmptyPayloads() {
        // An empty payload yields a 6-byte frame, which the codec itself rejects.
        assertEquals(HscH20BatteryParser.INVALID_LEVEL, HscH20BatteryParser.parseLevel(new byte[0]));
        assertEquals(HscH20BatteryParser.INVALID_LEVEL, HscH20BatteryParser.parseLevel(frameOf(105, "73%").payload));
        assertEquals(HscH20BatteryParser.INVALID_LEVEL, HscH20BatteryParser.parseLevel(frameOf(105, " 73").payload));
        assertEquals(HscH20BatteryParser.INVALID_LEVEL, HscH20BatteryParser.parseLevel(frameOf(105, "73 ").payload));
        assertEquals(HscH20BatteryParser.INVALID_LEVEL, HscH20BatteryParser.parseLevel(frameOf(105, "73.0").payload));
        assertEquals(HscH20BatteryParser.INVALID_LEVEL, HscH20BatteryParser.parseLevel(frameOf(105, "abc").payload));
        assertEquals(HscH20BatteryParser.INVALID_LEVEL, HscH20BatteryParser.parseLevel(
                new byte[]{0x00, 0x00, 0x00, 0x48}
        ));
    }

    @Test
    public void onlyTreatsSyncReplyCommandAsBattery() {
        assertFalse(HscH20BatteryParser.isBatteryFrame(frameOf(HsportProtocol.RX_STEPS & 0xff, "78")));
        assertEquals(HscH20BatteryParser.INVALID_LEVEL, HscH20BatteryParser.parseLevel(frameOf(98, "78")));
        assertFalse(HscH20BatteryParser.isBatteryFrame(frameOf(HsportProtocol.RX_ACK & 0xff, "78")));
    }

    @Test
    public void rejectsNullAndMalformedFrames() {
        assertFalse(HscH20BatteryParser.isBatteryFrame(null));
        assertEquals(HscH20BatteryParser.INVALID_LEVEL, HscH20BatteryParser.parseLevel((HsportProtocol.Frame) null));
        assertEquals(HscH20BatteryParser.INVALID_LEVEL, HscH20BatteryParser.parseLevel((byte[]) null));
        assertEquals(HscH20BatteryParser.INVALID_LEVEL, HscH20BatteryParser.parseLevel(new byte[0]));
    }
}
