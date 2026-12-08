/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge.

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
package nodomain.freeyourgadget.gadgetbridge.devices.huawei;

import androidx.annotation.NonNull;

import java.util.List;
import java.util.Set;

import de.greenrobot.dao.AbstractDao;
import de.greenrobot.dao.Property;
import de.greenrobot.dao.query.QueryBuilder;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractTimeSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.Device;
import nodomain.freeyourgadget.gadgetbridge.entities.HuaweiArrhythmiaPpgSample;
import nodomain.freeyourgadget.gadgetbridge.entities.HuaweiArrhythmiaPpgSampleDao;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;

public class HuaweiArrhythmiaPpgSampleProvider extends AbstractTimeSampleProvider<HuaweiArrhythmiaPpgSample> {
    public HuaweiArrhythmiaPpgSampleProvider(final GBDevice device, final DaoSession session) {
        super(device, session);
    }

    @NonNull
    @Override
    public AbstractDao<HuaweiArrhythmiaPpgSample, ?> getSampleDao() {
        return getSession().getHuaweiArrhythmiaPpgSampleDao();
    }

    @NonNull
    @Override
    protected Property getTimestampSampleProperty() {
        return HuaweiArrhythmiaPpgSampleDao.Properties.Timestamp;
    }

    @NonNull
    @Override
    protected Property getDeviceIdentifierSampleProperty() {
        return HuaweiArrhythmiaPpgSampleDao.Properties.DeviceId;
    }

    @Override
    public HuaweiArrhythmiaPpgSample createSample() {
        return new HuaweiArrhythmiaPpgSample();
    }

    /**
     * Timestamp of the oldest stored sample without waveform details at or after
     * {@code fromTimestamp}, or 0 if none. Used to heal incomplete history on the next sync.
     */
    public long getFirstIncompleteTimestamp(final long fromTimestamp) {
        Device dbDevice = DBHelper.findDevice(getDevice(), getSession());
        if (dbDevice == null)
            return 0;
        List<HuaweiArrhythmiaPpgSample> samples = getSampleDao().queryBuilder()
                .where(HuaweiArrhythmiaPpgSampleDao.Properties.DeviceId.eq(dbDevice.getId()),
                        HuaweiArrhythmiaPpgSampleDao.Properties.Details.isNull(),
                        HuaweiArrhythmiaPpgSampleDao.Properties.Timestamp.ge(fromTimestamp))
                .orderAsc(HuaweiArrhythmiaPpgSampleDao.Properties.Timestamp)
                .limit(1)
                .list();
        if (samples.isEmpty())
            return 0;
        return samples.get(0).getTimestamp();
    }

    /**
     * Marks the samples without details in the given range that were not received during the
     * last download as attempted (empty details), so they are not requested on every sync.
     *
     * @return the number of marked samples
     */
    public int markUnreceivedIncompleteSamples(final long fromTimestamp, final long toTimestamp,
                                               final Set<Long> receivedTimestamps) {
        Device dbDevice = DBHelper.findDevice(getDevice(), getSession());
        if (dbDevice == null)
            return 0;
        List<HuaweiArrhythmiaPpgSample> samples = getSampleDao().queryBuilder()
                .where(HuaweiArrhythmiaPpgSampleDao.Properties.DeviceId.eq(dbDevice.getId()),
                        HuaweiArrhythmiaPpgSampleDao.Properties.Details.isNull(),
                        HuaweiArrhythmiaPpgSampleDao.Properties.Timestamp.ge(fromTimestamp),
                        HuaweiArrhythmiaPpgSampleDao.Properties.Timestamp.le(toTimestamp))
                .list();
        int marked = 0;
        for (HuaweiArrhythmiaPpgSample sample : samples) {
            if (receivedTimestamps.contains(sample.getTimestamp()))
                continue;
            sample.setDetails(new byte[0]);
            getSampleDao().update(sample);
            marked++;
        }
        return marked;
    }

    public long getLastFetchTimestamp() {
        QueryBuilder<HuaweiArrhythmiaPpgSample> qb = getSampleDao().queryBuilder();
        Device dbDevice = DBHelper.findDevice(getDevice(), getSession());
        if (dbDevice == null)
            return 0;
        final Property deviceProperty = HuaweiArrhythmiaPpgSampleDao.Properties.DeviceId;
        final Property timestampProperty = HuaweiArrhythmiaPpgSampleDao.Properties.LastTimestamp;

        qb.where(deviceProperty.eq(dbDevice.getId()))
                .orderDesc(timestampProperty)
                .limit(1);

        List<HuaweiArrhythmiaPpgSample> samples = qb.build().list();
        if (samples.isEmpty())
            return 0;

        HuaweiArrhythmiaPpgSample sample = samples.get(0);
        return sample.getLastTimestamp();
    }
}
