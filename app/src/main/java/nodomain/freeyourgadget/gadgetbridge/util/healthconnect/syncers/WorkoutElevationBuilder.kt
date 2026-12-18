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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.model.GPSCoordinate
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset

/** Builds summary- and track-derived elevation records for recorded workouts. */
internal object WorkoutElevationBuilder {
    private val LOG = LoggerFactory.getLogger(WorkoutElevationBuilder::class.java)
    private const val MAX_ELEVATION_GAIN_METERS = 1_000_000.0

    /**
     * Returns the first present, valid summary elevation value. A valid zero is authoritative:
     * elevation correction uses it to record an explicitly flat route, so callers must not replace
     * it with a track-derived estimate.
     */
    internal fun summaryElevationGain(summaryData: ActivitySummaryData): Double? {
        for (key in listOf(
            ActivitySummaryEntries.ELEVATION_GAIN,
            ActivitySummaryEntries.TOTAL_ASCENT,
            ActivitySummaryEntries.ASCENT_METERS
        )) {
            if (!summaryData.has(key)) continue
            val elevationGain = summaryData.getNumber(key, Double.NaN).toDouble()
            if (elevationGain.isFinite() &&
                elevationGain >= 0.0 &&
                elevationGain <= MAX_ELEVATION_GAIN_METERS
            ) {
                return elevationGain
            }
        }
        return null
    }

    /** Sums positive altitude deltas, skipping points without known altitude. */
    internal fun cumulativeElevationGain(activityPoints: List<ActivityPoint>): Double {
        var previous: Double? = null
        var gain = 0.0
        for (point in activityPoints) {
            val altitude = point.altitude
            if (!altitude.isFinite() || altitude <= GPSCoordinate.UNKNOWN_ALTITUDE) continue
            val prev = previous
            if (prev != null && altitude > prev) gain += altitude - prev
            previous = altitude
        }
        return gain
    }

    internal fun addSummaryRecord(
        summaryData: ActivitySummaryData,
        startTime: Instant,
        endTime: Instant,
        startOffset: ZoneOffset,
        endOffset: ZoneOffset,
        metadata: Metadata,
        workoutId: Long,
        recordVersion: Long,
        grantedPermissions: Set<String>,
        recordsToInsert: MutableList<Record>,
        deviceName: String
    ) {
        val permission = HealthPermission.getWritePermission(ElevationGainedRecord::class)
        if (permission !in grantedPermissions) return

        val elevationGain = summaryElevationGain(summaryData) ?: return
        if (elevationGain > 0.0) {
            recordsToInsert.add(
                ElevationGainedRecord(
                    startTime = startTime,
                    startZoneOffset = startOffset,
                    endTime = endTime,
                    endZoneOffset = endOffset,
                    elevation = Length.meters(elevationGain),
                    metadata = WorkoutSyncerUtils.workoutRecordMetadata(
                        metadata, WorkoutSyncerUtils.RECORD_TYPE_ELEVATION, workoutId, recordVersion
                    )
                )
            )
            LOG.debug(
                "Added ElevationGainedRecord ({} m) for workout at {} for device '{}'.",
                elevationGain,
                startTime,
                deviceName
            )
        }
    }

    internal fun addFromPoints(
        activityPoints: List<ActivityPoint>,
        startTime: Instant,
        endTime: Instant,
        startOffset: ZoneOffset,
        endOffset: ZoneOffset,
        metadata: Metadata,
        workoutId: Long,
        recordVersion: Long,
        grantedPermissions: Set<String>,
        recordsToInsert: MutableList<Record>,
        deviceName: String
    ) {
        val permission = HealthPermission.getWritePermission(ElevationGainedRecord::class)
        if (permission !in grantedPermissions) return

        val pointsInWindow = activityPoints.mapNotNull { point ->
            val time = point.time?.toInstant() ?: return@mapNotNull null
            if (time.isBefore(startTime) || time.isAfter(endTime)) return@mapNotNull null
            time to point
        }.sortedBy { it.first }.map { it.second }
        val gain = cumulativeElevationGain(pointsInWindow)
        if (gain > 0.0 && gain.isFinite() && gain <= MAX_ELEVATION_GAIN_METERS) {
            recordsToInsert.add(
                ElevationGainedRecord(
                    startTime = startTime,
                    startZoneOffset = startOffset,
                    endTime = endTime,
                    endZoneOffset = endOffset,
                    elevation = Length.meters(gain),
                    metadata = WorkoutSyncerUtils.workoutRecordMetadata(
                        metadata, WorkoutSyncerUtils.RECORD_TYPE_ELEVATION, workoutId, recordVersion
                    )
                )
            )
            LOG.debug(
                "Added ElevationGainedRecord ({} m) derived from {} track points for workout at {} for device '{}'.",
                gain,
                pointsInWindow.size,
                startTime,
                deviceName
            )
        } else if (gain > MAX_ELEVATION_GAIN_METERS || !gain.isFinite()) {
            LOG.skipOutOfRange(
                deviceName, "Workout track elevation", "$gain m", ">0..$MAX_ELEVATION_GAIN_METERS m"
            )
        }
    }
}
