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

import androidx.health.connect.client.permission.HealthPermission.Companion.PERMISSION_WRITE_EXERCISE_ROUTE
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectStringProvider
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

internal data class WorkoutBuildContext(
    val workout: BaseActivitySummary,
    val activityTrack: ActivityTrack?,
    val activityPoints: List<ActivityPoint>,
    val sets: List<ActivityTrack.SetInfo>,
    val startTime: Instant,
    val endTime: Instant,
    val startOffset: ZoneOffset,
    val endOffset: ZoneOffset,
    val metadata: Metadata,
    val workoutId: Long,
    val recordVersion: Long,
    val grantedPermissions: Set<String>,
    val device: GBDevice,
    val activityKind: ActivityKind,
    val exerciseType: Int,
    val stringProvider: HealthConnectStringProvider,
    val zoneId: ZoneId = ZoneOffset.UTC
) {
    val deviceName: String get() = device.aliasOrName
}

internal object WorkoutRecordBuilder {
    private val LOG = LoggerFactory.getLogger(WorkoutRecordBuilder::class.java)

    internal fun buildDetailed(context: WorkoutBuildContext): List<Record> = buildList {
        val exerciseRoute = if (PERMISSION_WRITE_EXERCISE_ROUTE in context.grantedPermissions) {
            WorkoutRouteBuilder.buildSanitisedRoute(
                context.activityPoints,
                context.startTime,
                context.endTime,
                context.deviceName
            )
        } else {
            null
        }
        val setSegments = WorkoutSyncerUtils.buildExerciseSegments(
            context.sets,
            context.startTime,
            context.endTime,
            context.exerciseType
        )
        val segmentBounds = context.activityTrack?.let {
            WorkoutSegmentBuilder.buildSanitisedSegmentBounds(
                it,
                context.startTime,
                context.endTime,
                context.deviceName
            )
        }.orEmpty()
        val laps = WorkoutSegmentBuilder.buildLaps(segmentBounds).takeIf { it.size >= 2 }.orEmpty()
        val segments = setSegments.ifEmpty {
            WorkoutSegmentBuilder.buildSegments(segmentBounds, context.exerciseType).takeIf { it.size >= 2 }.orEmpty()
        }
        add(
            WorkoutRecordAssembler.buildExerciseSession(
                context = context.recordContext(),
                exerciseType = context.exerciseType,
                title = context.workout.name?.takeIf { it.isNotBlank() }
                    ?: context.stringProvider.getString(context.activityKind.label),
                route = exerciseRoute,
                laps = laps,
                segments = segments
            )
        )
        val trackContext = context.trackContext()
        val detailedMetricRecords = WorkoutTrackRecordBuilder.buildDetailedMetricRecords(
            context.activityPoints,
            context.activityKind,
            trackContext
        )
        addAll(detailedMetricRecords)
        val summaryData = context.summaryData()
        if (summaryData != null) {
            val includeSummaryCadence = detailedMetricRecords.none {
                it is androidx.health.connect.client.records.StepsCadenceRecord ||
                    it is androidx.health.connect.client.records.CyclingPedalingCadenceRecord
            }
            addAll(
                WorkoutSummaryRecordBuilder.buildDetailed(
                    summaryData,
                    context.summaryContext(),
                    includeSummaryCadence
                )
            )
            WorkoutElevationBuilder.addSummaryRecord(
                summaryData,
                context.startTime,
                context.endTime,
                context.startOffset,
                context.endOffset,
                context.metadata,
                context.workoutId,
                context.recordVersion,
                context.grantedPermissions,
                this,
                context.deviceName
            )
        }
        if (summaryData == null || WorkoutElevationBuilder.summaryElevationGain(summaryData) == null) {
            WorkoutElevationBuilder.addFromPoints(
                context.activityPoints,
                context.startTime,
                context.endTime,
                context.startOffset,
                context.endOffset,
                context.metadata,
                context.workoutId,
                context.recordVersion,
                context.grantedPermissions,
                this,
                context.deviceName
            )
        }
    }

    internal fun buildAggregate(context: WorkoutBuildContext): List<Record> = buildList {
        add(
            WorkoutRecordAssembler.buildExerciseSession(
                context = context.recordContext(),
                exerciseType = context.exerciseType,
                title = context.workout.name?.takeIf { it.isNotBlank() }
                    ?: context.stringProvider.getString(context.activityKind.label),
                segments = WorkoutSyncerUtils.buildExerciseSegments(
                    context.sets,
                    context.startTime,
                    context.endTime,
                    context.exerciseType
                )
            )
        )
        val summaryData = context.summaryData()
        if (summaryData == null) {
            LOG.warn(
                "No summary data available for workout on device '{}' at {}",
                context.deviceName,
                context.startTime
            )
            return@buildList
        }
        addAll(WorkoutSummaryRecordBuilder.buildAggregate(summaryData, context.summaryContext()))
        WorkoutElevationBuilder.addSummaryRecord(
            summaryData,
            context.startTime,
            context.endTime,
            context.startOffset,
            context.endOffset,
            context.metadata,
            context.workoutId,
            context.recordVersion,
            context.grantedPermissions,
            this,
            context.deviceName
        )
    }

    private fun WorkoutBuildContext.summaryData(): ActivitySummaryData? =
        workout.summaryData?.takeIf(String::isNotBlank)?.let { summaryData ->
            try {
                ActivitySummaryData.fromJson(summaryData)
            } catch (e: Exception) {
                LOG.warn("Failed to parse summaryData JSON", e)
                null
            }
        }

    private fun WorkoutBuildContext.recordContext() = WorkoutSessionRecordContext(
        startTime,
        endTime,
        startOffset,
        endOffset,
        metadata,
        workoutId,
        recordVersion
    )

    private fun WorkoutBuildContext.trackContext() = WorkoutTrackBuildContext(
        startTime = startTime,
        endTime = endTime,
        metadata = metadata,
        workoutId = workoutId,
        recordVersion = recordVersion,
        grantedPermissions = grantedPermissions,
        deviceName = deviceName,
        zoneId = zoneId
    )

    private fun WorkoutBuildContext.summaryContext() = WorkoutSummaryRecordContext(
        startTime = startTime,
        endTime = endTime,
        startOffset = startOffset,
        endOffset = endOffset,
        zoneId = zoneId,
        metadata = metadata,
        workoutId = workoutId,
        recordVersion = recordVersion,
        grantedPermissions = grantedPermissions,
        deviceName = deviceName,
        activityKind = activityKind,
        includeActiveCalories = !device.deviceCoordinator.supportsActiveCalories(device)
    )
}
