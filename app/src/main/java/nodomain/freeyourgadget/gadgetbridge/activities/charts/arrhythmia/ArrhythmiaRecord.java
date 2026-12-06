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

public class ArrhythmiaRecord {
    private final long timestamp;
    private final long lastTimestamp;
    private final int measureType;
    private final int irregularHeartbeat;

    public ArrhythmiaRecord(final long timestamp, final long lastTimestamp,
                            final int measureType, final int irregularHeartbeat) {
        this.timestamp = timestamp;
        this.lastTimestamp = lastTimestamp;
        this.measureType = measureType;
        this.irregularHeartbeat = irregularHeartbeat;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public long getLastTimestamp() {
        return lastTimestamp;
    }

    public int getMeasureType() {
        return measureType;
    }

    public int getIrregularHeartbeat() {
        return irregularHeartbeat;
    }

    @NonNull
    public ArrhythmiaType getType() {
        return ArrhythmiaType.fromValue(irregularHeartbeat);
    }

    public boolean isAutomatic() {
        return measureType == 0;
    }

    @NonNull
    @Override
    public String toString() {
        return "ArrhythmiaRecord{timestamp=" + timestamp +
                ", measureType=" + measureType +
                ", irregularHeartbeat=" + irregularHeartbeat +
                '}';
    }
}
