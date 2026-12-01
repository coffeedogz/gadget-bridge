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
 * Minimal, evidence-based battery decoder for the HSC H20 ASCII-framed protocol.
 *
 * <p>[OSSERVAZIONE] 2026-11-29 18:25-18:27 CET correlation (SSH ground truth,
 * {@code cat /sys/class/power_supply/battery/capacity}, RC=0): 3/3 close couples
 * matched ASCII {@code Sync reply} payloads "73","73","74" (raw frames
 * 5B0002036937335D, 5B0002036937345D). The ACK "74" was fresh (SSH read 75 ~24 s later).</p>
 * <p>[OSSERVAZIONE] Historical 2026-11-29 case: payload "78" was observed while the
 * watch was manually read as 67%; readings were not simultaneous and context differed.
 * That case is [UNKNOWN], not used as ground truth, and does not override the 3/3
 * correlated window.</p>
 * <p>[OSSERVAZIONE] Vendor SecShell decompiled sources:
 * {@code com/hsc/bluetooth/ble/BleServer.java:725} sends
 * {@code d((e.b() + "").getBytes(), 3, 105)}, i.e. the battery percentage as an
 * ASCII decimal string on command 105 (0x69). The vendor UI appends "%" and uses
 * {@code Integer.parseInt()} on the same string.</p>
 * <p>[OSSERVAZIONE] D/j.smali labels 0x69 as 同步回复 (sync reply); this parser only
 * interprets the decimal payload when present, it does not rename the event.</p>
 * <p>[INFERENZA] The watch-to-phone 0x69 frame can carry the level as a strict decimal
 * payload in the observed window. No charging flag or voltage field is evidenced in this
 * frame: both remain unknown and are intentionally not invented here.</p>
 * <p>[UNKNOWN] Validity in discharge/below 20%/after reboot/other firmware, and the
 * historical "78" vs manual 67% mismatch, still require runtime confirmation; this
 * decoder deliberately ignores the key byte.</p>
 */
public final class HscH20BatteryParser {
    /** Returned when no valid battery level can be decoded. */
    public static final int INVALID_LEVEL = -1;

    private HscH20BatteryParser() {
    }

    /**
     * True only for the observed battery/sync-reply command (0x69). The key byte is
     * intentionally not checked: its RX value is not evidenced statically.
     */
    public static boolean isBatteryFrame(final HsportProtocol.Frame frame) {
        return frame != null && (frame.command & 0xff) == (HsportProtocol.RX_SYNC_REPLY & 0xff);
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

    /** Convenience overload: decode only when the frame is the 0x69 battery frame. */
    public static int parseLevel(final HsportProtocol.Frame frame) {
        if (!isBatteryFrame(frame)) {
            return INVALID_LEVEL;
        }
        return parseLevel(frame.payload);
    }
}
