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

/**
 * Evidence-based battery decoder for vendor event 0x63 (99).
 *
 * <p>[OSSERVAZIONE] {@code D/j.smali:d(I)} maps 0x63 to 获取电量数据 (battery data)
 * and 0x69 to 同步回复 (sync reply). This parser only accepts cmd 0x63; it does not
 * decode 0x69 frames.</p>
 * <p>[OSSERVAZIONE] 2026-11-29: a non-simultaneous case showed 0x69 payload "78" while
 * watch was manually read as 67%, but later 18:25-18:27 CET 3/3 SSH-correlated couples
 * matched 0x69 ASCII payloads "73","73","74". Therefore 0x69 battery semantics are
 * [UNKNOWN] in general but now evidence-supported in that window; 0x63 remains a
 * separate, still-unobserved RX candidate and is not integrated.</p>
 *
 * <p>[OSSERVAZIONE] TX: {@code com/hsc/bluetooth/d/a.d(payload, 3, 99)} builds
 * {@code '[' len key cmd payload ']'}; callers in BleServer.java send
 * {@code (battery + "").getBytes()}, i.e. an ASCII decimal string.</p>
 *
 * <p>[OSSERVAZIONE] RX: {@code g2/i.smali:a(LZ1/a)} dispatches on {@code LZ1/a.b}
 * (command); 0x63 has no dedicated branch and falls through to the default path
 * that posts {@code LZ1/a.d} (the raw payload String) on RxBus under the key
 * 获取电量数据. {@code E.smali:176-180} subscribes {@code B} to exactly that key,
 * {@code B.smali:43} casts the event to String, and {@code b.smali:55-70} does
 * {@code setText(payload + "%")} then {@code Integer.parseInt(payload)} with a
 * 20% low-battery threshold. The "%" is added by the UI, not carried in the frame.</p>
 *
 * <p>[OSSERVAZIONE] Ground truth utente: 67% (pochi minuti fa) → 66% (ora), cioe'
 * un delta -1. La coppia dimostra che il canale reale e' dinamico; da sola non
 * distingue la codifica, perche' sia ASCII "67"/"66" sia binario 0x43/0x42
 * possono rappresentare gli stessi numeri.</p>
 *
 * <p>[INFERENZA] Candidate encoding: strict decimal ASCII ("67" = 0x36 0x37,
 * "66" = 0x36 0x36), the same representation used on TX and consumed by the vendor
 * UI as a String. Binary 0x43/0x42 would be rendered as "C"/"B" by that String
 * path and is therefore not plausible; it is rejected explicitly by the tests.</p>
 *
 * <p>[UNKNOWN] No RX 0x63 frame has been captured in the available logs: the exact
 * on-air bytes, the RX key byte and any charging/voltage field still need runtime
 * confirmation. The 67→66 pair is evidence of variation, not of encoding.
 * Charging and voltage are deliberately not invented here.</p>
 */
public final class HscH20Battery63Parser {
    /** Vendor RX/TX command for battery data (0x63). */
    public static final byte CMD_BATTERY = 99;

    /** Returned when no valid battery level can be decoded. */
    public static final int INVALID_LEVEL = -1;

    private HscH20Battery63Parser() {
    }

    /** True only for the battery command (0x63). The key byte is not checked. */
    public static boolean isBatteryFrame(final HsportProtocol.Frame frame) {
        return frame != null && (frame.command & 0xff) == (CMD_BATTERY & 0xff);
    }

    /**
     * Parse a strict decimal battery percentage from the raw frame payload.
     * No trimming, prefix scan or binary fallback is permitted; values outside
     * 0..100 are rejected instead of being clamped or reported as a level.
     *
     * @return the level 0..100, or {@link #INVALID_LEVEL} when not decodable
     */
    public static int parseLevel(final byte[] payload) {
        if (payload == null || payload.length == 0) {
            return INVALID_LEVEL;
        }
        final int level;
        try {
            level = HsportProtocol.parseDecimalPayload(payload);
        } catch (final NumberFormatException e) {
            return INVALID_LEVEL;
        }
        if (level < 0 || level > 100) {
            return INVALID_LEVEL;
        }
        return level;
    }

    /** Convenience overload: decode only when the frame is the 0x63 battery frame. */
    public static int parseLevel(final HsportProtocol.Frame frame) {
        if (!isBatteryFrame(frame)) {
            return INVALID_LEVEL;
        }
        return parseLevel(frame.payload);
    }
}
