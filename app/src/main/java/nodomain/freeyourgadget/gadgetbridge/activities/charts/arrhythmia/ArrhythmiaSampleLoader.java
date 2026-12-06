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
package nodomain.freeyourgadget.gadgetbridge.activities.charts.arrhythmia;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiArrhythmiaSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.HuaweiArrhythmiaSample;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;

public final class ArrhythmiaSampleLoader {
    private ArrhythmiaSampleLoader() {
    }

    /**
     * All arrhythmia records for the device between {@code from} and {@code to} (milliseconds),
     * sorted from the most recent to the oldest.
     */
    @NonNull
    public static List<ArrhythmiaRecord> load(@NonNull final GBDevice device,
                                              @NonNull final DaoSession session,
                                              final long from, final long to) {
        final HuaweiArrhythmiaSampleProvider provider = new HuaweiArrhythmiaSampleProvider(device, session);
        final List<HuaweiArrhythmiaSample> samples = provider.getAllSamples(from, to);
        final List<ArrhythmiaRecord> records = new ArrayList<>(samples.size());
        for (final HuaweiArrhythmiaSample sample : samples) {
            records.add(new ArrhythmiaRecord(
                    sample.getTimestamp(),
                    sample.getLastTimestamp(),
                    sample.getMeasureType(),
                    sample.getIrregularHeartbeat()
            ));
        }
        records.sort((a, b) -> Long.compare(b.getTimestamp(), a.getTimestamp()));
        return records.isEmpty() ? Collections.emptyList() : records;
    }
}
