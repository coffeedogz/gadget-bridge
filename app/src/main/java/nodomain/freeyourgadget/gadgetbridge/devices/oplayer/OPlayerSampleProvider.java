/*  Copyright (C) 2026 Daniel Vergien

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
package nodomain.freeyourgadget.gadgetbridge.devices.oplayer;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import de.greenrobot.dao.AbstractDao;
import de.greenrobot.dao.Property;
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.OPlayerActivitySample;
import nodomain.freeyourgadget.gadgetbridge.entities.OPlayerActivitySampleDao;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind;

/** Hourly step samples, see OPlayerDeviceSupport for how they are fetched. */
public class OPlayerSampleProvider extends AbstractSampleProvider<OPlayerActivitySample> {
    public OPlayerSampleProvider(final GBDevice device, final DaoSession session) {
        super(device, session);
    }

    @Override
    public ActivityKind normalizeType(final int rawType) {
        return ActivityKind.fromCode(rawType);
    }

    @Override
    public int toRawActivityKind(final ActivityKind activityKind) {
        return activityKind.getCode();
    }

    @Override
    public float normalizeIntensity(final int rawIntensity) {
        // the watch reports no intensity, samples keep NOT_MEASURED
        return rawIntensity;
    }

    @Override
    public OPlayerActivitySample createActivitySample() {
        return new OPlayerActivitySample();
    }

    @Override
    public AbstractDao<OPlayerActivitySample, ?> getSampleDao() {
        return getSession().getOPlayerActivitySampleDao();
    }

    @Nullable
    @Override
    protected Property getRawKindSampleProperty() {
        return OPlayerActivitySampleDao.Properties.RawKind;
    }

    @NonNull
    @Override
    protected Property getTimestampSampleProperty() {
        return OPlayerActivitySampleDao.Properties.Timestamp;
    }

    @NonNull
    @Override
    protected Property getDeviceIdentifierSampleProperty() {
        return OPlayerActivitySampleDao.Properties.DeviceId;
    }
}
