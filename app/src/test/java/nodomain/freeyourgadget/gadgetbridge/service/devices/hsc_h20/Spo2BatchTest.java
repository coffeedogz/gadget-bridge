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

public class Spo2BatchTest {
    @Test
    public void spo2Batch_ignoresZeroAndDoesNotStartBatch() {
        final Spo2Batch batch = new Spo2Batch();

        Assert.assertFalse(batch.add(0, 1000L));
        Assert.assertFalse(batch.ready(1000L));
    }

    @Test
    public void spo2Batch_notReadyBeforeFiveSeconds() {
        final Spo2Batch batch = new Spo2Batch();

        Assert.assertTrue(batch.add(97, 1000L));
        Assert.assertFalse(batch.ready(5999L));
        Assert.assertTrue(batch.ready(6000L));
    }

    @Test
    public void spo2Batch_roundsAverageOfMinAndMax() {
        final Spo2Batch batch = new Spo2Batch();

        Assert.assertTrue(batch.add(97, 1000L));
        Assert.assertTrue(batch.add(99, 2000L));

        Assert.assertEquals(98, batch.average());
    }

    @Test
    public void spo2Batch_roundsHalfUpAverage() {
        final Spo2Batch batch = new Spo2Batch();

        Assert.assertTrue(batch.add(97, 1000L));
        Assert.assertTrue(batch.add(98, 2000L));

        Assert.assertEquals(98, batch.average());
    }

    @Test
    public void spo2Batch_tracksMaxAndMinIndependently() {
        final Spo2Batch batch = new Spo2Batch();

        Assert.assertTrue(batch.add(97, 1000L));
        Assert.assertTrue(batch.add(99, 2000L));
        Assert.assertTrue(batch.add(95, 3000L));

        Assert.assertEquals(99, batch.max());
        Assert.assertEquals(95, batch.min());

        batch.reset();
        Assert.assertFalse(batch.ready(4000L));
    }
}
