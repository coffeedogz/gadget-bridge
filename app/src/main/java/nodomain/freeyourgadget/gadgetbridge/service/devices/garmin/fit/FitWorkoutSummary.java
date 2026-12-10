/*  Copyright (C) 2026 Toby Murray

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.Objects;

import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind;
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitLap;
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitRecord;

/** Resolved source values and session scope, before display filtering or JSON serialization. */
public record FitWorkoutSummary(ActivityKind activityKind,
                                long startTimeMillis,
                                long endTimeMillis,
                                @Nullable Double averageHeartRate,
                                @Nullable Double distanceMeters,
                                List<FitRecord> records,
                                List<FitLap> laps) {
    public FitWorkoutSummary {
        Objects.requireNonNull(activityKind);
        records = List.copyOf(records);
        laps = List.copyOf(laps);
        if (endTimeMillis < startTimeMillis ||
                (averageHeartRate != null && (!Double.isFinite(averageHeartRate) || averageHeartRate <= 0)) ||
                (distanceMeters != null && (!Double.isFinite(distanceMeters) || distanceMeters < 0))) {
            throw new IllegalArgumentException("Invalid resolved workout summary");
        }
    }

    /** An opt-in policy. Returning null preserves the stored summary when no workout is present. */
    public interface Resolver {
        @Nullable
        FitWorkoutSummary resolve(List<RecordData> records,
                                  ActivityKind fallbackKind,
                                  long fallbackStartMillis,
                                  long fallbackEndMillis);
    }
}
