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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.List;

import de.greenrobot.dao.DaoException;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.devices.GloryFitStepsSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.GloryFitStepsSample;
import nodomain.freeyourgadget.gadgetbridge.entities.GloryFitStepsSampleDao;
import nodomain.freeyourgadget.gadgetbridge.entities.User;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.service.AbstractDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/**
 * Fase 3 - test minimo, senza dispositivo: la PK composita (TIMESTAMP, DEVICE_ID) di
 * GLORY_FIT_STEPS_SAMPLE fa fallire deleteInTx, mentre la delete-by-query filtra
 * direttamente sulla PK composita senza invocare assertSinglePk().
 */
public class GloryFitStepsDeleteQueryTest extends TestBase {
    private GBDevice device;
    private GloryFitStepsSampleProvider provider;
    private long midnight;
    private long now;
    private long deviceId;
    private long userId;

    @Before
    public void setUpCompositePkSamples() {
        device = new GBDevice("00:11:22:33:44:66", "H20", null, null, DeviceType.HSC_H20);
        DBHelper.getDevice(device, daoSession);
        final User user = DBHelper.getUser(daoSession);
        deviceId = DBHelper.findDevice(device, daoSession).getId();
        userId = user.getId();

        final Calendar calendar = GregorianCalendar.getInstance();
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        midnight = calendar.getTimeInMillis();
        // keep the two same-day rows distinct even if the test starts exactly at midnight
        now = Math.max(System.currentTimeMillis(), midnight + 1_000L);

        provider = new GloryFitStepsSampleProvider(device, daoSession);
        provider.addSample(new GloryFitStepsSample(midnight, deviceId, userId, 0, 0, 0, 0, 0, 0, 0));
        provider.addSample(new GloryFitStepsSample(now, deviceId, userId, 123, 0, 0, 0, 0, 0, 0));
        provider.addSample(new GloryFitStepsSample(midnight - 60_000L, deviceId, userId, 999, 0, 0, 0, 0, 0, 0));
    }

    @Test
    public void deleteInTxReproducesDaoExceptionOnCompositePrimaryKey() {
        final List<GloryFitStepsSample> existing = provider.getAllSamples(midnight, now);
        assertEquals("expected the two same-day samples", 2, existing.size());

        final DaoException thrown = assertThrows(DaoException.class,
                () -> provider.getSampleDao().deleteInTx(existing));
        assertTrue("expected the single-column primary key assertion",
                thrown.getMessage().contains("does not have a single-column primary key"));

        // the failed delete must not have removed anything
        assertEquals(3, provider.getSampleDao().count());
    }

    /**
     * RED on the unmodified production code: with same-day samples present, handleSteps()
     * swallows the DaoException from deleteInTx and stores no new total.
     */
    @Test
    public void handleStepsStillReplacesSameDaySamples() throws Exception {
        final Method handleSteps = HscH20DeviceSupport.class.getDeclaredMethod("handleSteps", byte[].class);
        handleSteps.setAccessible(true);
        final Field deviceField = AbstractDeviceSupport.class.getDeclaredField("gbDevice");
        deviceField.setAccessible(true);
        final HscH20DeviceSupport support = new HscH20DeviceSupport();
        deviceField.set(support, device);

        handleSteps.invoke(support, (Object) "509".getBytes(StandardCharsets.UTF_8));
        daoSession.clear();

        final List<GloryFitStepsSample> samples = provider.getAllSamples(midnight, System.currentTimeMillis());
        assertEquals("the push must replace the two samples of the day", 2, samples.size());
        assertEquals("the absolute total must be the freshly received value", 509,
                samples.get(samples.size() - 1).getTotalSteps());
    }

    @Test
    public void deleteByQueryRemovesOnlyTheSamplesInTheDayInterval() {
        assertEquals(3, provider.getSampleDao().count());

        provider.getSampleDao().queryBuilder()
                .where(
                        GloryFitStepsSampleDao.Properties.DeviceId.eq(deviceId),
                        GloryFitStepsSampleDao.Properties.Timestamp.ge(midnight),
                        GloryFitStepsSampleDao.Properties.Timestamp.le(now)
                )
                .buildDelete()
                .executeDeleteWithoutDetachingEntities();
        daoSession.clear();

        assertEquals("only the previous-day sample must survive", 1, provider.getSampleDao().count());
        final List<GloryFitStepsSample> remaining = provider.getAllSamples(midnight - 120_000L, now);
        assertEquals(1, remaining.size());
        assertEquals(midnight - 60_000L, remaining.get(0).getTimestamp());
        assertEquals(999, remaining.get(0).getTotalSteps());
    }
}
