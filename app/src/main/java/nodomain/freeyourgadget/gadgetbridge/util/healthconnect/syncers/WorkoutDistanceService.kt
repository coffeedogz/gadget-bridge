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

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.*
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** Plans deterministic workout-owned distance records and removes conflicting device minutes. */
internal object WorkoutDistanceService {
    private val log = LoggerFactory.getLogger(WorkoutDistanceService::class.java)
    private const val MAX_WORKOUT_DISTANCE_METERS = 1_000_000.0

    internal data class Plan(
        val records: List<DistanceRecord>,
        val deviceClientRecordIdsToReplace: Set<String>
    )

    internal data class WorkoutDistancePart(
        val start: Instant,
        val end: Instant,
        val meters: Double
    )

    /**
     * Returns the UTC intervals whose distance is owned by the workout. Detailed point distance
     * wins, followed by lap/segment distance. A workout summary is used only when neither sample
     * or lap/segment distance exists.
     */
    internal fun workoutOwnedWindows(
        workout: BaseActivitySummary,
        activityPoints: List<ActivityPoint>,
        activityTrack: ActivityTrack?,
        deviceName: String
    ): List<WorkoutWindow> {
        if (!WorkoutSyncPlanner.isSyncedWorkout(workout)) return emptyList()
        val window = WorkoutWindow(workout.startTime.toInstant(), workout.endTime.toInstant())

        val pointChanges = DistanceSyncer.activityPointDistanceChanges(activityPoints, window)
            .filter { it.meters.isValidDistance() }
        if (pointChanges.isNotEmpty()) {
            return pointChanges.map { WorkoutWindow(it.start, it.end) }
        }

        val parts = lapSegmentDistanceParts(activityTrack, window, deviceName)
        if (parts.isNotEmpty()) {
            return parts.map { WorkoutWindow(it.start, it.end) }
        }

        return if (hasValidSummaryDistance(workout)) {
            listOf(window)
        } else {
            emptyList()
        }
    }

    /**
     * Returns the exact entity keys selected by [planWorkoutDistanceRecords] for this workout.
     * Point samples win over lap/segment samples, which win over the workout summary. This mirrors
     * the publication precedence so deletion targets only records that the workout can own.
     */
    internal fun workoutDistanceRecordKeys(
        workout: BaseActivitySummary,
        activityPoints: List<ActivityPoint>,
        activityTrack: ActivityTrack?,
        deviceName: String
    ): Set<String> {
        val workoutId = workout.id ?: return emptySet()
        if (!WorkoutSyncPlanner.isSyncedWorkout(workout)) return emptySet()
        val window = WorkoutWindow(workout.startTime.toInstant(), workout.endTime.toInstant())
        if (!window.end.isAfter(window.start)) return emptySet()

        val pointChanges = DistanceSyncer.activityPointDistanceChanges(activityPoints, window)
            .filter { it.meters.isValidDistance() }
        if (pointChanges.isNotEmpty()) {
            return pointChanges.mapTo(linkedSetOf()) { change ->
                distanceWorkoutSampleRecordKey(
                    workoutId,
                    change.start.toEpochMilli(),
                    change.end.toEpochMilli()
                )
            }
        }

        val parts = lapSegmentDistanceParts(activityTrack, window, deviceName)
        if (parts.isNotEmpty()) {
            return parts.mapTo(linkedSetOf()) { part ->
                distanceWorkoutPartRecordKey(workoutId, part.start.toEpochMilli())
            }
        }

        return if (hasValidSummaryDistance(workout)) {
            setOf(distanceWorkoutSummaryRecordKey(workoutId))
        } else {
            emptySet()
        }
    }

    /**
     * Raw lap/segment records are workout-owned. Segment bounds are sanitised first so they are
     * sorted, non-overlapping, and contained by the workout window.
     */
    internal fun lapSegmentDistanceParts(
        activityTrack: ActivityTrack?,
        window: WorkoutWindow,
        deviceName: String
    ): List<WorkoutDistancePart> {
        if (activityTrack == null) return emptyList()
        return WorkoutSegmentBuilder.buildSanitisedSegmentBounds(
            activityTrack,
            window.start,
            window.end,
            deviceName
        ).mapNotNull { bound ->
            val meters = bound.info.distanceMeters?.toDouble() ?: return@mapNotNull null
            if (!meters.isValidDistance()) {
                log.skipOutOfRange(
                    deviceName,
                    "Workout lap/segment distance",
                    "$meters m",
                    ">0..$MAX_WORKOUT_DISTANCE_METERS m"
                )
                return@mapNotNull null
            }
            WorkoutDistancePart(bound.start, bound.end, meters)
        }
    }

    internal suspend fun planWorkoutDistanceRecords(
        device: GBDevice,
        workout: BaseActivitySummary,
        window: WorkoutWindow,
        activityPoints: List<ActivityPoint>,
        activityTrack: ActivityTrack?,
        zoneId: ZoneId,
        startOffset: ZoneOffset,
        endOffset: ZoneOffset,
        metadata: Metadata,
        workoutId: Long,
        recordVersion: Long,
        grantedPermissions: Set<String>,
        sampleReader: HealthConnectSampleReader
    ): Plan {
        val deviceName = device.aliasOrName
        if (RecordType.WORKOUT_DISTANCE.writePermissions.none { it in grantedPermissions } ||
            !window.end.isAfter(window.start)
        ) {
            return Plan(emptyList(), emptySet())
        }

        val pointRecords = DistanceSyncer.buildActivityPointRecords(
            activityPoints,
            window,
            zoneId,
            metadata,
            deviceName,
            recordVersion,
            workoutId
        )
        val partRecords = buildPartRecords(
            lapSegmentDistanceParts(activityTrack, window, deviceName),
            zoneId,
            metadata,
            workoutId,
            recordVersion
        )
        val summaryRecord = if (hasValidSummaryDistance(workout)) {
            buildSummaryRecord(
                workout,
                window,
                startOffset,
                endOffset,
                metadata,
                workoutId,
                recordVersion
            )
        } else {
            null
        }

        val records: List<DistanceRecord> = when {
            pointRecords.isNotEmpty() -> pointRecords
            partRecords.isNotEmpty() -> partRecords
            summaryRecord != null -> listOf(summaryRecord)
            else -> emptyList()
        }
        if (records.isEmpty()) return Plan(emptyList(), emptySet())

        val deviceRecordIds = if (metadata.device != null &&
            device.deviceCoordinator.supportsActivityDistance(device)
        ) {
            val samples = try {
                val (queryStart, queryEnd) = workoutDistanceSampleQueryBounds(window)
                sampleReader.activitySamples(device, queryStart, queryEnd)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw SyncException(
                    kind = SyncFailureKind.DATA_UNAVAILABLE,
                    message = "Error loading activity samples for workout at ${window.start} on device '$deviceName'.",
                    cause = e
                )
            }
            deviceMinuteRecordIdsOverlapping(
                samples = samples,
                deviceNamespace = clientRecordNamespace(metadata),
                workoutRecords = records
            )
        } else {
            emptySet()
        }

        if (pointRecords.isNotEmpty()) {
            log.debug(
                "Added {} raw DistanceRecord(s) from activity points for workout at {} for device '{}'.",
                pointRecords.size,
                window.start,
                deviceName
            )
        } else if (partRecords.isNotEmpty()) {
            log.debug(
                "Added {} raw DistanceRecord(s) from laps/segments for workout at {} for device '{}'.",
                partRecords.size,
                window.start,
                deviceName
            )
        } else {
            log.debug(
                "Added summary DistanceRecord for workout at {} for device '{}'.",
                window.start,
                deviceName
            )
        }

        return Plan(records, deviceRecordIds)
    }

    /**
     * Deletes the deterministic device-minute records claimed by workout-owned intervals.
     * Call this after the ExerciseSession was accepted and before workout distance records are
     * inserted, so rejection cannot destroy device-owned history.
     */
    internal suspend fun deleteReplacedDeviceRecords(
        healthConnectClient: HealthConnectClient,
        plan: Plan,
        workoutWindow: WorkoutWindow,
        deviceName: String
    ): Boolean {
        if (plan.deviceClientRecordIdsToReplace.isEmpty()) return true
        return WorkoutPublisher.deleteStaleDistanceRecords(
            healthConnectClient,
            plan.deviceClientRecordIdsToReplace.toList(),
            workoutWindow.start,
            workoutWindow.end,
            deviceName
        )
    }

    internal fun deviceMinuteRecordIdsOverlapping(
        samples: List<ActivitySample>,
        deviceNamespace: String,
        workoutRecords: List<DistanceRecord>
    ): Set<String> {
        val windows = workoutRecords.map {
            WorkoutWindow(it.startTime, it.endTime)
        }
        return samples
            .groupBy { distanceSliceEndForEndTime(it.timestamp.toLong()) }
            .values
            .flatMap { sliceSamples ->
                sliceSamples
                    .filter { it.distanceCm > 0 }
                    .map { minuteBucketEnd(it.timestamp.toLong()) }
            }
            .distinct()
            .filter { minuteEnd ->
                val minuteWindow = WorkoutWindow(
                    Instant.ofEpochSecond(minuteEnd - 60),
                    Instant.ofEpochSecond(minuteEnd)
                )
                windows.any { workout ->
                    minuteWindow.end.isAfter(workout.start) &&
                        minuteWindow.start.isBefore(workout.end)
                }
            }
            .mapTo(linkedSetOf()) { minuteEnd ->
                distanceClientRecordId(deviceNamespace, minuteEnd - 60)
            }
    }

    private fun buildPartRecords(
        parts: List<WorkoutDistancePart>,
        zoneId: ZoneId,
        metadata: Metadata,
        workoutId: Long,
        recordVersion: Long
    ): List<DistanceRecord> = parts.map { part ->
        DistanceRecord(
            startTime = part.start,
            startZoneOffset = zoneId.rules.getOffset(part.start),
            endTime = part.end,
            endZoneOffset = zoneId.rules.getOffset(part.end),
            distance = Length.meters(part.meters),
            metadata = clientRecordMetadata(
                metadata,
                RecordType.DISTANCE,
                distanceWorkoutPartRecordKey(workoutId, part.start.toEpochMilli()),
                recordVersion
            )
        )
    }

    private fun buildSummaryRecord(
        workout: BaseActivitySummary,
        window: WorkoutWindow,
        startOffset: ZoneOffset,
        endOffset: ZoneOffset,
        metadata: Metadata,
        workoutId: Long,
        recordVersion: Long
    ): DistanceRecord = DistanceRecord(
        startTime = window.start,
        startZoneOffset = startOffset,
        endTime = window.end,
        endZoneOffset = endOffset,
        distance = Length.meters(summaryDistanceMeters(workout)),
        metadata = clientRecordMetadata(
            metadata,
            RecordType.DISTANCE,
            distanceWorkoutSummaryRecordKey(workoutId),
            recordVersion
        )
    )

    private fun Double.isValidDistance(): Boolean =
        isFinite() && this > 0.0 && this <= MAX_WORKOUT_DISTANCE_METERS

    private fun summaryDistanceMeters(workout: BaseActivitySummary): Double =
        summaryDistanceMeters(workout.summaryData?.let {
            try {
                ActivitySummaryData.fromJson(it)
            } catch (e: Exception) {
                log.warn("Failed to parse summary distance for workout {}.", workout.id, e)
                null
            }
        })

    internal fun summaryDistanceMeters(summaryData: ActivitySummaryData?): Double =
        try {
            val calibratedDistanceMeters = summaryData
                ?.getNumber(ActivitySummaryEntries.DISTANCE_METERS_CALIBRATED, 0.0)
                ?.toDouble()
            if (calibratedDistanceMeters != null && calibratedDistanceMeters.isValidDistance()) {
                calibratedDistanceMeters
            } else {
                summaryData
                    ?.getNumber(ActivitySummaryEntries.DISTANCE_METERS, 0.0)
                    ?.toDouble() ?: 0.0
            }
        } catch (e: Exception) {
            log.warn("Failed to read summary distance.", e)
            0.0
        }

    internal fun hasValidSummaryDistance(workout: BaseActivitySummary): Boolean =
        summaryDistanceMeters(workout).isValidDistance()
}

internal fun workoutDistanceSampleQueryBounds(window: WorkoutWindow): Pair<Int, Int> {
    // A one-minute bucket can contain a sample up to 59 seconds outside the workout while still
    // overlapping it.
    val start = (window.start.epochSecond - 59L)
        .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
        .toInt()
    val end = (window.end.epochSecond + 59L)
        .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
        .toInt()
    return start to end
}
