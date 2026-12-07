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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiArrhythmiaPpgSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiArrhythmiaSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.HuaweiArrhythmiaPpgSample;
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

        // Attach the pulse wave data synced for the same events
        final List<HuaweiArrhythmiaPpgSample> ppgSamples =
                new HuaweiArrhythmiaPpgSampleProvider(device, session).getAllSamples(from, to);
        if (!ppgSamples.isEmpty()) {
            final Map<Long, ArrhythmiaPpgParser.PpgData> ppgByTimestamp = new HashMap<>(ppgSamples.size());
            for (final HuaweiArrhythmiaPpgSample ppgSample : ppgSamples) {
                ppgByTimestamp.put(ppgSample.getTimestamp(), ArrhythmiaPpgParser.fromStored(
                        ppgSample.getRriArray(),
                        ppgSample.getWaveClass(),
                        ppgSample.getRriArrayLen(),
                        ppgSample.getFirstValley(),
                        ppgSample.getAccStatus(),
                        ppgSample.getDetails()
                ));
            }
            for (final ArrhythmiaRecord record : records) {
                record.setPpg(ppgByTimestamp.get(record.getTimestamp()));
            }
        }

        return records.isEmpty() ? Collections.emptyList() : records;
    }
}
