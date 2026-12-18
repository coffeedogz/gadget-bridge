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
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Velocity
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncException
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncFailureKind
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.deleteClientRecordIds
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.hasCause
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.isMissingHealthConnectRecordException
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

internal enum class WorkoutProcessingMode {
    DETAILED,
    AGGREGATE
}

internal data class WorkoutSessionRecordContext(
    val startTime: Instant,
    val endTime: Instant,
    val startOffset: ZoneOffset,
    val endOffset: ZoneOffset,
    val metadata: Metadata,
    val workoutId: Long,
    val recordVersion: Long
)

/** Assembles the shared exercise-session record for detailed and aggregate workout flows. */
internal object WorkoutRecordAssembler {
    internal fun buildExerciseSession(
        context: WorkoutSessionRecordContext,
        exerciseType: Int,
        title: String,
        route: ExerciseRoute? = null,
        laps: List<ExerciseLap> = emptyList(),
        segments: List<ExerciseSegment> = emptyList()
    ): ExerciseSessionRecord = ExerciseSessionRecord(
        startTime = context.startTime,
        startZoneOffset = context.startOffset,
        endTime = context.endTime,
        endZoneOffset = context.endOffset,
        exerciseType = exerciseType,
        title = title,
        laps = laps,
        segments = segments,
        exerciseRoute = route,
        metadata = WorkoutSyncerUtils.workoutRecordMetadata(
            context.metadata,
            WorkoutSyncerUtils.RECORD_TYPE_SESSION,
            context.workoutId,
            context.recordVersion
        )
    )
}

internal data class WorkoutTrackBuildContext(
    val startTime: Instant,
    val endTime: Instant,
    val metadata: Metadata,
    val workoutId: Long,
    val recordVersion: Long,
    val grantedPermissions: Set<String>,
    val deviceName: String,
    val zoneId: ZoneId
)

/** Builds track-derived metric records without depending on orchestration or mutable output lists. */
internal object WorkoutTrackRecordBuilder {
    private val log = LoggerFactory.getLogger(WorkoutTrackRecordBuilder::class.java)
    private const val METRIC_CHUNK_INTERVAL_SECONDS = WorkoutSyncerUtils.METRIC_CHUNK_INTERVAL_SECONDS
    private const val MAX_SPEED_METERS_PER_SECOND = 1_000_000f
    private const val MAX_POWER_WATTS = 100_000f
    private const val MAX_CADENCE_PER_MINUTE = 10_000

    private data class MetricSampleChunk<T>(
        val startTime: Instant,
        val endTime: Instant,
        val windowStartEpochSeconds: Long,
        val samples: List<T>
    )

    internal fun buildDetailedMetricRecords(
        points: List<ActivityPoint>,
        activityKind: ActivityKind,
        context: WorkoutTrackBuildContext
    ): List<Record> = buildList {
        addAll(heartRateRecords(points, context))
        addAll(speedRecords(points, context))
        addAll(powerRecords(points, context))
        addAll(cadenceRecord(points, activityKind, context))
    }

    internal fun cadenceSamples(
        activityPoints: List<ActivityPoint>,
        cycleUnit: ActivityKind.CycleUnit,
        startTime: Instant,
        endTime: Instant
    ): List<Pair<Instant, Double>> {
        if (cycleUnit != ActivityKind.CycleUnit.STEPS && cycleUnit != ActivityKind.CycleUnit.REVOLUTIONS) {
            return emptyList()
        }
        return activityPoints
            .filter { it.cadence in 1..MAX_CADENCE_PER_MINUTE && it.time != null }
            .map { it.time.toInstant() to it.cadence.toDouble() }
            .filter { (time, _) -> !time.isBefore(startTime) && !time.isAfter(endTime) }
    }

    internal fun heartRateRecords(
        points: List<ActivityPoint>,
        context: WorkoutTrackBuildContext
    ): List<HeartRateRecord> {
        if (HealthPermission.getWritePermission(HeartRateRecord::class) !in context.grantedPermissions) return emptyList()
        val samples = points.mapNotNull { point ->
            val time = point.time?.toInstant() ?: return@mapNotNull null
            if (point.heartRate !in 1..300 || point.heartRate == 255 ||
                time.isBefore(context.startTime) || time.isAfter(context.endTime)
            ) {
                return@mapNotNull null
            }
            time to HeartRateRecord.Sample(time, point.heartRate.toLong())
        }
        return metricSampleChunks(samples, context).map { chunk ->
            log.debug(
                "Added detailed HeartRateRecord with {} samples for workout on device '{}'.",
                chunk.samples.size,
                context.deviceName
            )
            HeartRateRecord(
                startTime = chunk.startTime,
                startZoneOffset = context.zoneId.rules.getOffset(chunk.startTime),
                endTime = chunk.endTime,
                endZoneOffset = context.zoneId.rules.getOffset(chunk.endTime),
                samples = chunk.samples,
                metadata = workoutMetadata(
                    context,
                    WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE,
                    chunk.windowStartEpochSeconds
                )
            )
        }
    }

    internal fun speedRecords(points: List<ActivityPoint>, context: WorkoutTrackBuildContext): List<SpeedRecord> {
        if (HealthPermission.getWritePermission(SpeedRecord::class) !in context.grantedPermissions) return emptyList()
        val samples = points.mapNotNull { point ->
            val time = point.time?.toInstant() ?: return@mapNotNull null
            if (!point.speed.isFinite() || point.speed <= 0 || point.speed > MAX_SPEED_METERS_PER_SECOND ||
                time.isBefore(context.startTime) || time.isAfter(context.endTime)
            ) return@mapNotNull null
            time to SpeedRecord.Sample(time, Velocity.metersPerSecond(point.speed.toDouble()))
        }
        return metricSampleChunks(samples, context).map { chunk ->
            log.debug(
                "Added detailed SpeedRecord with {} samples for workout on device '{}'.",
                chunk.samples.size,
                context.deviceName
            )
            SpeedRecord(
                startTime = chunk.startTime,
                startZoneOffset = context.zoneId.rules.getOffset(chunk.startTime),
                endTime = chunk.endTime,
                endZoneOffset = context.zoneId.rules.getOffset(chunk.endTime),
                samples = chunk.samples,
                metadata = workoutMetadata(context, WorkoutSyncerUtils.RECORD_TYPE_SPEED, chunk.windowStartEpochSeconds)
            )
        }
    }

    internal fun powerRecords(points: List<ActivityPoint>, context: WorkoutTrackBuildContext): List<PowerRecord> {
        if (HealthPermission.getWritePermission(PowerRecord::class) !in context.grantedPermissions) return emptyList()
        val samples = points.mapNotNull { point ->
            val time = point.time?.toInstant() ?: return@mapNotNull null
            if (!point.power.isFinite() || point.power <= 0 || point.power > MAX_POWER_WATTS ||
                time.isBefore(context.startTime) || time.isAfter(context.endTime)
            ) return@mapNotNull null
            time to PowerRecord.Sample(time, Power.watts(point.power.toDouble()))
        }
        return metricSampleChunks(samples, context).map { chunk ->
            log.debug(
                "Added detailed PowerRecord with {} samples for workout on device '{}'.",
                chunk.samples.size,
                context.deviceName
            )
            PowerRecord(
                startTime = chunk.startTime,
                startZoneOffset = context.zoneId.rules.getOffset(chunk.startTime),
                endTime = chunk.endTime,
                endZoneOffset = context.zoneId.rules.getOffset(chunk.endTime),
                samples = chunk.samples,
                metadata = workoutMetadata(context, WorkoutSyncerUtils.RECORD_TYPE_POWER, chunk.windowStartEpochSeconds)
            )
        }
    }

    internal fun cadenceRecord(
        points: List<ActivityPoint>,
        activityKind: ActivityKind,
        context: WorkoutTrackBuildContext
    ): List<Record> {
        return when (val cycleUnit = ActivityKind.getCycleUnit(activityKind)) {
            ActivityKind.CycleUnit.STEPS -> {
                if (HealthPermission.getWritePermission(StepsCadenceRecord::class) !in context.grantedPermissions) {
                    return emptyList()
                }
                val samples = cadenceSamples(points, cycleUnit, context.startTime, context.endTime)
                    .map { (time, rate) -> time to StepsCadenceRecord.Sample(time, rate) }
                val chunks = metricSampleChunks(samples, context)
                chunks.map { chunk ->
                    StepsCadenceRecord(
                        chunk.startTime,
                        context.zoneId.rules.getOffset(chunk.startTime),
                        chunk.endTime,
                        context.zoneId.rules.getOffset(chunk.endTime),
                        chunk.samples,
                        workoutMetadata(
                            context,
                            WorkoutSyncerUtils.RECORD_TYPE_STEPS_CADENCE,
                            chunk.windowStartEpochSeconds
                        )
                    )
                }
            }

            ActivityKind.CycleUnit.REVOLUTIONS -> {
                if (HealthPermission.getWritePermission(CyclingPedalingCadenceRecord::class) !in context.grantedPermissions) {
                    return emptyList()
                }
                val samples = cadenceSamples(points, cycleUnit, context.startTime, context.endTime)
                    .map { (time, rpm) -> time to CyclingPedalingCadenceRecord.Sample(time, rpm) }
                val chunks = metricSampleChunks(samples, context)
                chunks.map { chunk ->
                    CyclingPedalingCadenceRecord(
                        chunk.startTime,
                        context.zoneId.rules.getOffset(chunk.startTime),
                        chunk.endTime,
                        context.zoneId.rules.getOffset(chunk.endTime),
                        chunk.samples,
                        workoutMetadata(
                            context,
                            WorkoutSyncerUtils.RECORD_TYPE_CYCLING_CADENCE,
                            chunk.windowStartEpochSeconds
                        )
                    )
                }
            }

            else -> emptyList()
        }
    }

    private fun <T> metricSampleChunks(
        samples: List<Pair<Instant, T>>,
        context: WorkoutTrackBuildContext
    ): List<MetricSampleChunk<T>> {
        if (!context.startTime.isBefore(context.endTime)) return emptyList()
        val samplesByWindow = samples.groupBy { (time, _) ->
            WorkoutSyncerUtils.workoutMetricChunkWindowStartEpochSeconds(time, context.endTime)
        }
        return samplesByWindow.toSortedMap().mapNotNull { (windowStartEpochSeconds, timedSamples) ->
            val windowStart = Instant.ofEpochSecond(windowStartEpochSeconds)
            val windowEnd = windowStart.plusSeconds(METRIC_CHUNK_INTERVAL_SECONDS)
            val chunkStart = maxOf(context.startTime, windowStart)
            val chunkEnd = minOf(context.endTime, windowEnd)
            if (!chunkStart.isBefore(chunkEnd)) return@mapNotNull null
            MetricSampleChunk(
                startTime = chunkStart,
                endTime = chunkEnd,
                windowStartEpochSeconds = windowStartEpochSeconds,
                samples = timedSamples.sortedBy { it.first }.map { it.second }
            )
        }
    }

    private fun workoutMetadata(
        context: WorkoutTrackBuildContext,
        recordType: RecordType,
        windowStartEpochSeconds: Long
    ): Metadata = WorkoutSyncerUtils.workoutChunkRecordMetadata(
        context.metadata,
        recordType,
        context.workoutId,
        windowStartEpochSeconds,
        context.recordVersion
    )
}

/** Pure selection rules for eligible workouts and detailed-versus-summary conversion. */
internal object WorkoutSyncPlanner {
    internal fun isSyncedWorkout(workout: BaseActivitySummary): Boolean {
        if (!workout.endTime.after(workout.startTime)) return false
        val activityKind = ActivityKind.fromCode(workout.activityKind)
        return activityKind != ActivityKind.NOT_MEASURED &&
            activityKind != ActivityKind.NOT_WORN &&
            !ActivityKind.isSleep(activityKind)
    }

    internal fun processingMode(useDetailedSync: Boolean, hasActivityPoints: Boolean): WorkoutProcessingMode =
        if (useDetailedSync && hasActivityPoints) WorkoutProcessingMode.DETAILED else WorkoutProcessingMode.AGGREGATE
}

/** Publishes a fully built workout with its exercise session written before its metric records. */
internal object WorkoutPublisher {
    private val log = LoggerFactory.getLogger(WorkoutPublisher::class.java)

    internal sealed interface PublishOutcome {
        data class Published(
            val insertedMetricRecords: Int,
            val skippedMetricRecords: Int
        ) : PublishOutcome

        data class SessionRejected(
            val skippedSessionRecords: Int,
            val metricRecordsNotAttempted: Int
        ) : PublishOutcome
    }

    internal suspend fun deleteStaleDistanceRecords(
        healthConnectClient: HealthConnectClient,
        recordIds: List<String>,
        workoutStart: Instant,
        workoutEnd: Instant,
        deviceName: String
    ): Boolean {
        if (recordIds.isEmpty()) return true
        return try {
            deleteClientRecordIds(
                healthConnectClient = healthConnectClient,
                recordClass = DistanceRecord::class,
                clientRecordIds = recordIds,
                isMissing = ::isMissingHealthConnectRecordException
            )
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: SecurityException) {
            throw SyncException(
                kind = SyncFailureKind.PERMISSION_DENIED,
                message = "Missing permission to replace prior Health Connect distance records for workout at $workoutStart.",
                cause = e
            )
        } catch (e: Exception) {
            if (e.hasCause<SecurityException>()) {
                throw SyncException(
                    kind = SyncFailureKind.PERMISSION_DENIED,
                    message = "Missing permission to replace prior Health Connect distance records for workout at $workoutStart.",
                    cause = e
                )
            }
            log.warn(
                "Failed to delete prior DistanceRecords inside workout at {} for device '{}'",
                workoutStart,
                deviceName,
                e
            )
            false
        }
    }

    internal suspend fun publish(
        records: List<Record>,
        healthConnectClient: HealthConnectClient,
        runContext: SyncRunContext,
        beforeMetricPublish: suspend () -> Unit = {}
    ): PublishOutcome {
        val sessions = records.filterIsInstance<ExerciseSessionRecord>()
        require(sessions.size == 1) {
            "Workout publish requires exactly one ExerciseSessionRecord, found ${sessions.size}."
        }

        val session = sessions.single()
        val metricRecords = records.filterNot { it is ExerciseSessionRecord }
        val skippedSessionRecords = runContext.recordWriter.insertRecords(listOf(session), healthConnectClient)
        if (skippedSessionRecords > 0) {
            return PublishOutcome.SessionRejected(
                skippedSessionRecords = skippedSessionRecords,
                metricRecordsNotAttempted = metricRecords.size
            )
        }

        // Workout-owned distance intervals replace deterministic device-minute records. The
        // cleanup runs only after session acceptance and before metric insertion so rejection
        // cannot delete existing device-owned history.
        beforeMetricPublish()

        val skippedMetricRecords = if (metricRecords.isEmpty()) {
            0
        } else {
            runContext.recordWriter.insertRecords(metricRecords, healthConnectClient)
        }
        return PublishOutcome.Published(
            insertedMetricRecords = metricRecords.size - skippedMetricRecords,
            skippedMetricRecords = skippedMetricRecords
        )
    }
}
