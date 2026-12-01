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
 * Accumulates SpO2 values reported by the watch until the vendor persist delay has elapsed.
 *
 * <p>The vendor ignores an exact zero, tracks max and min independently, then saves the
 * rounded average {@code round((min + max) / 2)} ({@code d2/a.smali:46-70}); the same
 * aggregation is used for heart rate ({@code d2/c}). No numeric range cap is applied.</p>
 */
final class Spo2Batch {
    private int max;
    private int min;
    private long lastReceivedAt;
    private boolean hasSample;

    /** Returns false, without changing state, when the vendor would discard the value. */
    boolean add(final int value, final long now) {
        if (value == 0) {
            return false;
        }
        if (!hasSample || value > max) {
            max = value;
        }
        if (!hasSample || value < min) {
            min = value;
        }
        hasSample = true;
        lastReceivedAt = now;
        return true;
    }

    boolean ready(final long now) {
        // g2/h.smali:39,97-105: the 5000 ms eligibility boundary is owned by HscPersistWindow.
        return hasSample && HscPersistWindow.windowElapsed(lastReceivedAt, now);
    }

    int average() {
        return (int) Math.round(((long) min + (long) max) / 2.0);
    }

    int max() {
        return max;
    }

    int min() {
        return min;
    }

    void reset() {
        max = 0;
        min = 0;
        lastReceivedAt = 0;
        hasSample = false;
    }
}
