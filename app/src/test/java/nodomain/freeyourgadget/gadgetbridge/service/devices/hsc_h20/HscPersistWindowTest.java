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

import org.junit.Assert;
import org.junit.Test;

public class HscPersistWindowTest {
    @Test
    public void persistWindowStaysOpenUntilFiveSecondsAfterLastSample() {
        final long lastSampleAt = 1000L;

        Assert.assertFalse(HscPersistWindow.windowElapsed(lastSampleAt, lastSampleAt + 4999L));
        Assert.assertTrue(HscPersistWindow.windowElapsed(lastSampleAt, lastSampleAt + 5000L));
    }

    @Test
    public void timerDelayIsSixSecondsAndEligibilityOpensAtFiveSeconds() {
        final long delay = HscPersistWindow.timerDelayMs();
        final long lastSampleAt = 1000L;

        // g2/i.smali:413,832: timer delay is 6000 ms. Eligibility opens at 5000 ms
        // (g2/h.smali:39,97-105), so it is already open when the timer fires.
        Assert.assertEquals(6000L, delay);
        Assert.assertFalse(HscPersistWindow.windowElapsed(lastSampleAt, lastSampleAt + delay - 1001L));
        Assert.assertTrue(HscPersistWindow.windowElapsed(lastSampleAt, lastSampleAt + delay - 1000L));
        Assert.assertTrue(HscPersistWindow.windowElapsed(lastSampleAt, lastSampleAt + delay));
    }
}
