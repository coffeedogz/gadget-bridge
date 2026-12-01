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
 * Battery parsing for the vendor 0x63 (99) frame.
 *
 * <p>[OSSERVAZIONE] D/j.smali maps 0x63 to 获取电量数据 (battery data) and 0x69 to
 * 同步回复 (sync reply). This test suite validates the 0x63 parser scope only: it must
 * not accept 0x69 frames.</p>
 * <p>[OSSERVAZIONE] 2026-11-29: 0x69 payload "78" vs manual 67% was non-simultaneous
 * ([UNKNOWN]); later 3/3 SSH-correlated couples matched 0x69 ASCII "73","73","74".
 * 0x63 remains unobserved on RX and is not integrated.</p>
 *
 * <p>[OSSERVAZIONE] Vendor TX builders send {@code (battery + "").getBytes()} with
 * key=3, cmd=99. Vendor RX posts the raw String payload to RxBus and the UI does
 * {@code setText(payload + "%")} followed by {@code Integer.parseInt(payload)}.</p>
 */
public class HscH20Battery63ParserTest {
    private static HsportProtocol.Frame frameOf(final int command, final String payload) {
        return frameOf(command, HsportProtocol.KEY_GENERAL, payload);
    }

    private static HsportProtocol.Frame frameOf(final int command, final byte key, final String payload) {
        return frameOf(command, key, payload.getBytes(StandardCharsets.UTF_8));
    }

    private static HsportProtocol.Frame frameOf(final int command, final byte[] payload) {
        return frameOf(command, HsportProtocol.KEY_GENERAL, payload);
    }

    private static HsportProtocol.Frame frameOf(final int command, final byte key, final byte[] payload) {
        return HsportProtocol.parseFrame(HsportProtocol.buildFrame(payload, key, (byte) command));
    }

    @Test
    public void decodesUserBatteryCandidate() {
        final HsportProtocol.Frame frame = frameOf(HscH20Battery63Parser.CMD_BATTERY & 0xff, "67");
        assertNotNull(frame);
        assertTrue(HscH20Battery63Parser.isBatteryFrame(frame));
        assertEquals(67, HscH20Battery63Parser.parseLevel(frame));
    }

    @Test
    public void decodesBothRuntimeReadingsAndTheirDelta() {
        // [OSSERVAZIONE] Ground truth utente: 67% (pochi minuti fa) → 66% (ora), direzione -1.
        // [OSSERVAZIONE] ASCII decimale: '6'='0x36', '7'='0x37', '6'='0x36', '6'='0x36'.
        final int first = HscH20Battery63Parser.parseLevel(frameOf(99, new byte[]{0x36, 0x37}));
        final int second = HscH20Battery63Parser.parseLevel(frameOf(99, new byte[]{0x36, 0x36}));
        assertEquals(67, first);
        assertEquals(66, second);
        assertEquals(-1, second - first);
    }

    @Test
    public void rejectsBinaryCandidatesForBothReadings() {
        // [INFERENZA] 0x43/0x42 come byte singolo verrebbero resi come "C"/"B" dal path String vendor.
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL,
                HscH20Battery63Parser.parseLevel(new byte[]{0x43}));
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL,
                HscH20Battery63Parser.parseLevel(new byte[]{0x42}));
    }

    @Test
    public void acceptsBoundaryAndLeadingZeroPayloads() {
        assertEquals(0, HscH20Battery63Parser.parseLevel(frameOf(99, "0").payload));
        assertEquals(100, HscH20Battery63Parser.parseLevel(frameOf(99, "100").payload));
        assertEquals(67, HscH20Battery63Parser.parseLevel(frameOf(99, "067").payload));
    }

    @Test
    public void ignoresKeyByteBecauseRxKeyIsUnknown() {
        assertEquals(67, HscH20Battery63Parser.parseLevel(frameOf(99, (byte) 3, "67")));
        assertEquals(67, HscH20Battery63Parser.parseLevel(frameOf(99, HsportProtocol.KEY_GENERAL, "67")));
    }

    @Test
    public void rejectsOutOfRangeLevels() {
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL, HscH20Battery63Parser.parseLevel(frameOf(99, "101").payload));
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL, HscH20Battery63Parser.parseLevel(frameOf(99, "999").payload));
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL, HscH20Battery63Parser.parseLevel(frameOf(99, "-1").payload));
    }

    @Test
    public void rejectsNonDecimalAndBinaryPayloads() {
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL, HscH20Battery63Parser.parseLevel(frameOf(99, "67%").payload));
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL, HscH20Battery63Parser.parseLevel(frameOf(99, " 67").payload));
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL, HscH20Battery63Parser.parseLevel(frameOf(99, "67 ").payload));
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL, HscH20Battery63Parser.parseLevel(frameOf(99, "67.0").payload));
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL, HscH20Battery63Parser.parseLevel(frameOf(99, "abc").payload));
        // Binary 0x43 would be rendered as "C" by the vendor String path, not as 67.
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL, HscH20Battery63Parser.parseLevel(new byte[]{0x43}));
    }

    @Test
    public void doesNotMistakeSyncReplyForBattery() {
        final HsportProtocol.Frame syncReply = frameOf(HsportProtocol.RX_SYNC_REPLY & 0xff, "78");
        assertNotNull(syncReply);
        assertFalse(HscH20Battery63Parser.isBatteryFrame(syncReply));
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL, HscH20Battery63Parser.parseLevel(syncReply));
    }

    @Test
    public void doesNotMistakeStepsForBattery() {
        final HsportProtocol.Frame steps = frameOf(HsportProtocol.RX_STEPS & 0xff, "67");
        assertNotNull(steps);
        assertFalse(HscH20Battery63Parser.isBatteryFrame(steps));
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL, HscH20Battery63Parser.parseLevel(steps));
    }

    @Test
    public void rejectsNullAndEmptyInputs() {
        assertFalse(HscH20Battery63Parser.isBatteryFrame(null));
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL, HscH20Battery63Parser.parseLevel((HsportProtocol.Frame) null));
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL, HscH20Battery63Parser.parseLevel((byte[]) null));
        assertEquals(HscH20Battery63Parser.INVALID_LEVEL, HscH20Battery63Parser.parseLevel(new byte[0]));
    }
}
