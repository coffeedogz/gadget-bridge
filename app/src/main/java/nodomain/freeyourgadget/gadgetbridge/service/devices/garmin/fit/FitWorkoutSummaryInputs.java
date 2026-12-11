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
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitSession;

/**
 * Inputs for formatting the parser's primary (first) session, or a sessionless activity.
 * This is a partial input model, not a complete workout summary. Message objects are read-only
 * by convention; the message list is defensively copied.
 */
public record FitWorkoutSummaryInputs(
        @Nullable FitSession primarySession,
        ActivityKind activityKind,
        long startTimeMillis,
        long endTimeMillis,
        @Nullable Double averageHeartRate,
        @Nullable Double distanceMeters,
        List<RecordData> messages
) {
    public FitWorkoutSummaryInputs {
        Objects.requireNonNull(activityKind);
        messages = List.copyOf(messages);
        final List<FitSession> sessions = messages.stream()
                .filter(FitSession.class::isInstance).map(FitSession.class::cast).toList();
        if (primarySession == null ? !sessions.isEmpty() :
                sessions.size() != 1 || sessions.get(0) != primarySession) {
            throw new IllegalArgumentException("Inputs must contain only the supplied primary session");
        }
        if (endTimeMillis < startTimeMillis ||
                (averageHeartRate != null && (!Double.isFinite(averageHeartRate) || averageHeartRate <= 0)) ||
                (distanceMeters != null && (!Double.isFinite(distanceMeters) || distanceMeters < 0))) {
            throw new IllegalArgumentException("Invalid resolved workout summary");
        }
    }

    /**
     * An opt-in policy for the supplied primary session; it cannot select another session.
     * The returned messages must exclude session-specific data that cannot be attributed to it.
     * Returning null preserves the stored summary when no workout is present.
     */
    public interface Resolver {
        @Nullable
        FitWorkoutSummaryInputs resolve(List<RecordData> records,
                                        @Nullable FitSession primarySession,
                                        ActivityKind fallbackKind,
                                        long fallbackStartMillis,
                                        long fallbackEndMillis);
    }
}
