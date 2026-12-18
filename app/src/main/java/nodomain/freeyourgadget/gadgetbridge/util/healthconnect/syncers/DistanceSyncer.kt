/*  Copyright (C) 2025-2026 Gideon Zenz, Thomas Kuehne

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
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUserSettings
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectWorkoutRepository
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.reflect.KClass

internal const val DISTANCE_UTC_SLICE_SECONDS = 300L

/**
 * End of the fixed UTC five-minute slice containing a sample whose timestamp is its closing edge.
 * A timestamp exactly on a boundary closes the preceding slice, matching the `(start, end]`
 * interval convention used by [minuteBucketEnd].
 */
internal fun distanceSliceEndForEndTime(endEpochSecond: Long): Long {
    val sliceStart = Math.floorDiv(endEpochSecond, DISTANCE_UTC_SLICE_SECONDS) *
        DISTANCE_UTC_SLICE_SECONDS
    return if (Math.floorMod(endEpochSecond, DISTANCE_UTC_SLICE_SECONDS) == 0L) {
        sliceStart
    } else {
        sliceStart + DISTANCE_UTC_SLICE_SECONDS
    }
}

internal object DistanceSyncer : AbstractActivitySampleSyncer<DistanceRecord>() {
    override val logger: Logger = LoggerFactory.getLogger(DistanceSyncer::class.java)
    override val recordClass: KClass<DistanceRecord> = DistanceRecord::class

    internal data class DistanceChange(val start: Instant, val end: Instant, val meters: Double)

    /** Build DistanceRecords for cumulative-distance changes in an activity track. */
    internal fun buildActivityPointRecords(
        activityPoints: List<ActivityPoint>,
        window: WorkoutWindow,
        zoneId: ZoneId,
        metadata: Metadata,
        deviceName: String,
        version: Long,
        workoutId: Long
    ): List<DistanceRecord> {
        return activityPointDistanceChanges(activityPoints, window).mapNotNull { (startTs, endTs, distanceMeters) ->
            if (distanceMeters <= 0.0) {
                return@mapNotNull null
            }
            if (!distanceMeters.isFinite() || distanceMeters > 1_000_000.0) {
                logger.skipOutOfRange(
                    deviceName,
                    RecordType.DISTANCE.displayName,
                    "$distanceMeters m",
                    "<= 1000000 m per record"
                )
                return@mapNotNull null
            }

            DistanceRecord(
                startTime = startTs,
                startZoneOffset = zoneId.rules.getOffset(startTs),
                endTime = endTs,
                endZoneOffset = zoneId.rules.getOffset(endTs),
                distance = Length.meters(distanceMeters),
                metadata = clientRecordMetadata(
                    metadata,
                    RecordType.DISTANCE,
                    distanceWorkoutSampleRecordKey(
                        workoutId,
                        startTs.toEpochMilli(),
                        endTs.toEpochMilli()
                    ),
                    version
                )
            )
        }
    }

    internal fun activityPointDistanceChanges(
        activityPoints: List<ActivityPoint>,
        window: WorkoutWindow
    ): List<DistanceChange> {
        if (!window.end.isAfter(window.start)) {
            return emptyList()
        }

        val pointsInWindow = activityPoints.mapNotNull { point ->
            val pointTime = point.time?.toInstant() ?: return@mapNotNull null
            if (pointTime.isBefore(window.start) || pointTime.isAfter(window.end)) {
                return@mapNotNull null
            }
            pointTime to point.distance
        }.sortedBy { it.first }

        val distanceChanges = mutableListOf<DistanceChange>()
        var previousDistance = 0.0
        var previousTime = window.start
        var pendingDistance = 0.0
        var pointIndex = 0
        while (pointIndex < pointsInWindow.size) {
            val pointTime = pointsInWindow[pointIndex].first
            var changeMeters = 0.0
            var hasValidDistance = false
            while (pointIndex < pointsInWindow.size && pointsInWindow[pointIndex].first == pointTime) {
                val cumulativeDistance = pointsInWindow[pointIndex].second
                pointIndex++
                if (!cumulativeDistance.isFinite() || cumulativeDistance < 0.0) {
                    continue
                }

                val delta = cumulativeDistance - previousDistance
                if (delta > 0.0) {
                    changeMeters += delta
                }
                // A decreasing cumulative value indicates a reset; establish the new baseline without
                // emitting a negative distance.
                previousDistance = cumulativeDistance
                hasValidDistance = true
            }

            if (hasValidDistance) {
                pendingDistance += changeMeters
                // Health Connect requires start < end, so defer workout-start changes until a positive-duration
                // interval is available.
                if (pointTime.isAfter(previousTime) && pendingDistance > 0.0) {
                    distanceChanges.add(DistanceChange(previousTime, pointTime, pendingDistance))
                    pendingDistance = 0.0
                }
                previousTime = pointTime
            }
        }
        if (pendingDistance > 0.0 && window.end.isAfter(previousTime)) {
            distanceChanges.add(DistanceChange(previousTime, window.end, pendingDistance))
        }

        return distanceChanges
    }

    /**
     * Group samples by fixed UTC five-minute reconciliation slices, then into fixed UTC minute
     * buckets. Sample timestamps are closing edges, so (start, end] semantics apply.
     */
    override fun bucketByMinute(
        samples: List<ActivitySample>
    ): List<Pair<Instant, List<ActivitySample>>> {
        val slices = samples.groupBy {
            distanceSliceEndForEndTime(it.timestamp.toLong())
        }.toSortedMap()
        return buildList {
            slices.values.forEach { sliceSamples ->
                sliceSamples.groupBy {
                    minuteBucketEnd(it.timestamp.toLong())
                }.toSortedMap().forEach { (minuteEnd, minuteSamples) ->
                    add(Instant.ofEpochSecond(minuteEnd) to minuteSamples)
                }
            }
        }
    }

    /** Drops minutes covered by workouts whose distance is exported from their summary or track. */
    internal fun excludeWorkoutWindows(
        samples: List<ActivitySample>,
        windows: List<WorkoutWindow>
    ): List<ActivitySample> {
        if (windows.isEmpty()) {
            return samples
        }
        return samples.filter { sample ->
            val endTs = Instant.ofEpochSecond(minuteBucketEnd(sample.timestamp.toLong()))
            windows.none { it.overlapsMinuteEndingAt(endTs) }
        }
    }

    override suspend fun sync(slice: SyncSliceContext, deviceSamples: List<ActivitySample>): SyncerStatistics =
        super.sync(slice, deviceSamples)

    internal suspend fun sync(
        slice: SyncSliceContext,
        deviceSamples: List<ActivitySample>,
        workoutRepository: HealthConnectWorkoutRepository,
        userSettings: HealthConnectUserSettings
    ): SyncerStatistics {
        val gbDevice = slice.gbDevice
        val grantedPermissions = slice.grantedPermissions
        if (RecordType.DISTANCE.writePermissions.none { it in grantedPermissions }) {
            // Let the shared syncer report the permission skip without querying workouts.
            return super.sync(slice, deviceSamples)
        }
        // Workouts are synced only with the ExerciseSession permission; without it these
        // minutes keep their per-minute records.
        val workoutsSynced = gbDevice.deviceCoordinator.supportsRecordedActivities(gbDevice) &&
            HealthPermission.getWritePermission(ExerciseSessionRecord::class) in grantedPermissions
        val samples = if (workoutsSynced && deviceSamples.isNotEmpty()) {
            val from = Instant.ofEpochSecond(deviceSamples.minOf { it.timestamp }.toLong() - 60)
            val to = Instant.ofEpochSecond(
                minuteBucketEnd(deviceSamples.maxOf { it.timestamp }.toLong())
            )
            excludeWorkoutWindows(
                deviceSamples,
                workoutRepository.workoutWindows(
                    gbDevice,
                    from,
                    to,
                    userSettings.detailedWorkoutSyncEnabled()
                )
            )
        } else {
            deviceSamples
        }
        return super.sync(slice, samples)
    }

    override fun convertMinute(
        endTs: Instant,
        minuteSamples: List<ActivitySample>,
        startOffset: ZoneOffset,
        endOffset: ZoneOffset,
        metadata: Metadata,
        deviceName: String,
        version: Long
    ): DistanceRecord? {
        // Sum the minute's samples; NOT_MEASURED (-1) and 0 both mean "no distance" and contribute nothing.
        val distanceCm = minuteSamples.sumOf { if (it.distanceCm > 0) it.distanceCm.toLong() else 0L }
        if (distanceCm <= 0) {
            return null
        }
        // HC's DistanceRecord caps distance at 1_000_000 m (= 1e8 cm).
        if (distanceCm > 100_000_000) {
            logger.skipOutOfRange(
                deviceName,
                RecordType.DISTANCE.displayName,
                "$distanceCm cm",
                "<= 1000000 m per record"
            )
            return null
        }

        val startTs = endTs.minus(1, ChronoUnit.MINUTES)

        return DistanceRecord(
            startTime = startTs,
            startZoneOffset = startOffset,
            endTime = endTs,
            endZoneOffset = endOffset,
            distance = Length.meters(distanceCm / 100.0),
            metadata = clientRecordMetadata(
                metadata,
                RecordType.DISTANCE,
                distanceMinuteRecordKey(startTs.epochSecond),
                version
            )
        )
    }
}
