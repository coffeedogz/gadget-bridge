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
package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20;

/**
 * Persist timing contract for the 0x60 (HR) and 0x61 (SpO2) streams.
 *
 * <p>Vendor 1.0.11 schedules the persist task 6000 ms after the last report
 * ({@code 0x1770}, {@code g2/i.smali:413,832}), but only persists once at least
 * 5000 ms have elapsed ({@code 0x1388}, {@code g2/h.smali:39,97-105}). These are
 * two distinct values; the timer delay is NOT the eligibility threshold.</p>
 */
final class HscPersistWindow {
    private static final long TIMER_DELAY_MS = 6000L;
    private static final long ELIGIBLE_AFTER_MS = 5000L;

    private HscPersistWindow() {
    }

    static long timerDelayMs() {
        return TIMER_DELAY_MS;
    }

    static boolean windowElapsed(final long lastReceivedAt, final long now) {
        return now - lastReceivedAt >= ELIGIBLE_AFTER_MS;
    }
}
