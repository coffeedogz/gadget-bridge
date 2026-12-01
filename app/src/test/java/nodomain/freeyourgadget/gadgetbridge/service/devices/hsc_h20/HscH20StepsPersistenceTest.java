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

import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.devices.GloryFitStepsSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.GloryFitStepsSample;
import nodomain.freeyourgadget.gadgetbridge.entities.User;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.service.AbstractDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class HscH20StepsPersistenceTest extends TestBase {
    private GBDevice device;
    private HscH20DeviceSupport support;
    private GloryFitStepsSampleProvider provider;

    @Before
    public void setUpSteps() throws Exception {
        device = new GBDevice("00:11:22:33:44:55", "H20", null, null, DeviceType.HSC_H20);
        DBHelper.getDevice(device, daoSession);
        final User user = DBHelper.getUser(daoSession);
        assert user != null;

        support = new HscH20DeviceSupport();
        final Field deviceField = AbstractDeviceSupport.class.getDeclaredField("gbDevice");
        deviceField.setAccessible(true);
        deviceField.set(support, device);

        provider = new GloryFitStepsSampleProvider(device, daoSession);
    }

    @Test
    public void absoluteStepTotalAlsoPersistsMidnightAnchorSample() throws Exception {
        final long midnight = midnightMillis();
        final long before = System.currentTimeMillis();

        invokeHandleSteps("509");

        final List<GloryFitStepsSample> samples = provider.getAllSamples(midnight, System.currentTimeMillis());
        assertEquals("expected a midnight anchor and the total sample", 2, samples.size());
        assertEquals("anchor must sit at local midnight", midnight, samples.get(0).getTimestamp());
        assertEquals("anchor must carry zero steps", 0, samples.get(0).getTotalSteps());
        assertEquals("total sample must carry the absolute total", 509, samples.get(1).getTotalSteps());
        assertTrue("total sample must be timestamped at reception", samples.get(1).getTimestamp() >= before);
    }

    @Test
    public void newDayPushDoesNotDeletePreviousDaySample() throws Exception {
        final long midnight = midnightMillis();
        final long yesterday = midnight - 60_000L;
        final long deviceId = DBHelper.findDevice(device, daoSession).getId();
        final long userId = DBHelper.getUser(daoSession).getId();
        provider.addSample(new GloryFitStepsSample(
                yesterday, deviceId, userId, 1200, 0, 0, 0, 0, 0, 0
        ));

        invokeHandleSteps("662");

        final List<GloryFitStepsSample> yesterdaySamples = provider.getAllSamples(yesterday, yesterday);
        assertEquals("previous-day sample must survive the new-day push", 1, yesterdaySamples.size());
        assertEquals(1200, yesterdaySamples.get(0).getTotalSteps());

        final List<GloryFitStepsSample> todaySamples = provider.getAllSamples(midnight, System.currentTimeMillis());
        assertEquals("new day must start with anchor plus current total", 2, todaySamples.size());
        assertEquals(0, todaySamples.get(0).getTotalSteps());
        assertEquals("absolute total must be the current watch value, not an offset", 662, todaySamples.get(1).getTotalSteps());
    }

    private void invokeHandleSteps(final String payload) throws Exception {
        final Method handleSteps = HscH20DeviceSupport.class.getDeclaredMethod("handleSteps", byte[].class);
        handleSteps.setAccessible(true);
        handleSteps.invoke(support, (Object) payload.getBytes(StandardCharsets.UTF_8));
    }

    private static long midnightMillis() {
        final Calendar midnight = GregorianCalendar.getInstance();
        midnight.set(Calendar.HOUR_OF_DAY, 0);
        midnight.set(Calendar.MINUTE, 0);
        midnight.set(Calendar.SECOND, 0);
        midnight.set(Calendar.MILLISECOND, 0);
        return midnight.getTimeInMillis();
    }
}
