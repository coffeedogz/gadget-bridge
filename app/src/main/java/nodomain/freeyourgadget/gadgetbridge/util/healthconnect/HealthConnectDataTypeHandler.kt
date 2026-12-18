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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.*
import java.time.Instant

internal sealed interface SliceComponentResult {
    data class Complete(val checkpoint: Instant?) : SliceComponentResult
    data object CompleteNoData : SliceComponentResult
    data class Skipped(val reason: String) : SliceComponentResult
    data class Partial(val checkpoint: Instant?, val cause: Throwable?) : SliceComponentResult
    data class Failed(val cause: Throwable) : SliceComponentResult
}

internal data class DataTypeSliceResult(
    val checkpoint: Instant?,
    val recordsSyncedByCategory: Map<ReportCategory, Int>,
    val recordsSkipped: Int,
    val componentResults: List<SliceComponentResult>,
    val sliceEnd: Instant? = null
) {
    val failures: List<Throwable>
        get() = componentResults.mapNotNull { result ->
            when (result) {
                is SliceComponentResult.Partial -> result.cause
                is SliceComponentResult.Failed -> result.cause
                is SliceComponentResult.Complete,
                SliceComponentResult.CompleteNoData,
                is SliceComponentResult.Skipped -> null
            }
        }

    val hasUnresolvedComponents: Boolean
        get() = componentResults.any { it is SliceComponentResult.Partial || it is SliceComponentResult.Failed }

    val failure: Throwable?
        get() = componentResults.firstNotNullOfOrNull { result ->
            when (result) {
                is SliceComponentResult.Partial -> result.cause
                    ?: IllegalStateException("A data type component only partially processed its slice")

                is SliceComponentResult.Failed -> result.cause
                is SliceComponentResult.Complete,
                SliceComponentResult.CompleteNoData,
                is SliceComponentResult.Skipped -> null
            }
        }

    fun toSliceResult(currentCheckpoint: Instant): SliceResult {
        val advancedComponentCheckpoint = checkpoint?.takeIf { it.isAfter(currentCheckpoint) }
        val nextCheckpoint = if (hasUnresolvedComponents) {
            advancedComponentCheckpoint ?: currentCheckpoint
        } else {
            advancedComponentCheckpoint ?: sliceEnd?.takeIf { it.isAfter(currentCheckpoint) } ?: currentCheckpoint
        }
        return SliceResult(
            checkpoint = SyncCheckpoint(nextCheckpoint),
            recordsSyncedByCategory = recordsSyncedByCategory,
            recordsSkipped = recordsSkipped,
            failures = failures
        )
    }

    companion object {
        fun fromSyncerResults(syncerResults: List<SyncerStatistics>, sliceEnd: Instant): DataTypeSliceResult {
            val components = componentResults(syncerResults)
            val recordsSynced = syncerResults
                .mapNotNull { statistic ->
                    (statistic.reportCategory
                        ?: statistic.recordKind?.reportCategory)?.let { it to statistic.recordsSynced }
                }
                .groupBy { it.first }
                .mapValues { (_, records) -> records.sumOf { it.second } }
                .filterValues { it > 0 }
            return DataTypeSliceResult(
                checkpoint = completedCheckpoint(components, sliceEnd),
                recordsSyncedByCategory = recordsSynced,
                recordsSkipped = syncerResults.sumOf { it.recordsSkipped },
                componentResults = components,
                sliceEnd = sliceEnd
            )
        }

        private fun completedCheckpoint(components: List<SliceComponentResult>, sliceEnd: Instant): Instant? {
            if (components.any { it is SliceComponentResult.Partial || it is SliceComponentResult.Failed }) return null
            // An empty or intentionally skipped completed slice must not leave the cursor stuck; each run overlaps 24 hours.
            return components.filterIsInstance<SliceComponentResult.Complete>()
                .mapNotNull { it.checkpoint }
                .maxOrNull() ?: sliceEnd
        }

        private fun componentResults(syncerResults: List<SyncerStatistics>): List<SliceComponentResult> =
            if (syncerResults.isEmpty()) {
                listOf(SliceComponentResult.CompleteNoData)
            } else {
                syncerResults.flatMap { statistic ->
                    when {
                        statistic.failures.isNotEmpty() -> buildList {
                            val firstFailure = statistic.failures.first()
                            if (statistic.recordsSynced > 0 || statistic.checkpoint != null) {
                                add(SliceComponentResult.Partial(statistic.checkpoint, firstFailure))
                            } else {
                                add(SliceComponentResult.Failed(firstFailure))
                            }
                            statistic.failures.drop(1).forEach { add(SliceComponentResult.Failed(it)) }
                        }

                        statistic.skippedReason != null -> listOf(SliceComponentResult.Skipped(statistic.skippedReason))
                        statistic.checkpoint != null -> listOf(SliceComponentResult.Complete(statistic.checkpoint))
                        else -> listOf(SliceComponentResult.CompleteNoData)
                    }
                }
            }
    }
}

internal data class SyncSliceRequest(
    val slice: SyncSliceContext,
    val queryStart: Instant,
    val queryEnd: Instant,
    val initialStartExclusive: Instant = queryStart
)

internal sealed interface HealthConnectDataTypeHandler {
    val dataType: HealthConnectDataType
    val queryLookBackSeconds: Long
        get() = HealthConnectSyncRange.DEFAULT_QUERY_LOOK_BACK_SECONDS
    val queryLookForwardSeconds: Long
        get() = 0L

    interface DataTypeSession {
        suspend fun sync(request: SyncSliceRequest): DataTypeSliceResult
        suspend fun retryPendingWorkouts(execution: SyncDataTypeContext): SyncerStatistics? = null
        suspend fun commit(repository: HealthConnectSyncStateRepository, cursor: Instant)
    }

    data class Standard(
        override val dataType: HealthConnectDataType,
        val syncer: HealthConnectSyncer
    ) : HealthConnectDataTypeHandler {
        suspend fun startSession(
            device: GBDevice,
            dependencies: StandardHandlerDependencies
        ): DataTypeSession {
            return StatelessDataTypeSession(dataType, device, syncSlice = { request ->
                listOf(syncer.sync(request.slice, dependencies.sampleReader, request.queryStart))
            })
        }
    }

    data object Activity : HealthConnectDataTypeHandler {
        override val dataType: HealthConnectDataType = HealthConnectDataType.ACTIVITY
        suspend fun startSession(
            device: GBDevice,
            dependencies: ActivityHandlerDependencies
        ): DataTypeSession {
            return StatelessDataTypeSession(dataType, device, syncSlice = { request ->
                val coordinator = device.deviceCoordinator
                val supportedRecordTypes = HealthConnectDataTypeRegistry.activityRecordTypes(coordinator, device)
                val activityQueryStart = request.queryStart
                    .minusSeconds(ACTIVITY_MINUTE_BUCKET_LOOK_BACK_SECONDS)
                    .coerceAtLeast(HealthConnectSyncRange.MIN_VALID_SAMPLE_INSTANT)
                val heartRateWriteStartExclusive = if (RecordType.HEART_RATE in supportedRecordTypes) {
                    heartRateReplayStartExclusive(request.queryStart, request.initialStartExclusive)
                } else {
                    activityQueryStart
                }
                // Include the complete minute containing the lower write boundary when rebuilding sums.
                val samples = dependencies.sampleReader.activitySamples(
                    request.slice.gbDevice,
                    minOf(activityQueryStart, heartRateWriteStartExclusive)
                        .epochSecond.toInt(),
                    request.queryEnd.epochSecond.toInt()
                )
                if (samples.isEmpty()) {
                    emptyList()
                } else {
                    val activitySlice = request.slice.copy(sliceStartBoundary = request.queryStart)
                    val heartRateSlice = request.slice.copy(sliceStartBoundary = heartRateWriteStartExclusive)
                    buildList {
                        if (RecordType.STEPS in supportedRecordTypes) add(StepsSyncer.sync(activitySlice, samples))
                        if (RecordType.HEART_RATE in supportedRecordTypes) add(
                            HeartRateSyncer.sync(
                                heartRateSlice,
                                samples
                            )
                        )
                        if (RecordType.ACTIVE_CALORIES in supportedRecordTypes) add(
                            ActiveCaloriesSyncer.sync(
                                activitySlice,
                                samples
                            )
                        )
                        if (RecordType.DISTANCE in supportedRecordTypes) {
                            add(
                                DistanceSyncer.sync(
                                    activitySlice,
                                    samples,
                                    dependencies.workoutRepository,
                                    dependencies.userSettings
                                )
                            )
                        }
                    }
                }
            }, aggregate = DataTypeSliceResult::fromSyncerResults)
        }
    }

    data object Hydration : HealthConnectDataTypeHandler {
        override val dataType: HealthConnectDataType = HealthConnectDataType.HYDRATION

        suspend fun startSession(
            device: GBDevice,
            dependencies: StandardHandlerDependencies
        ): DataTypeSession {
            return StatelessDataTypeSession(dataType, device, syncSlice = { request ->
                val writeStartExclusive = hydrationReplayStartExclusive(
                    request.queryStart,
                    request.initialStartExclusive
                )
                listOf(
                    HydrationSyncer.sync(
                        request.slice.copy(sliceStartBoundary = writeStartExclusive),
                        dependencies.sampleReader
                    )
                )
            })
        }
    }

    data object Sleep : HealthConnectDataTypeHandler {
        override val dataType: HealthConnectDataType = HealthConnectDataType.SLEEP
        override val queryLookForwardSeconds: Long = SLEEP_QUERY_LOOK_FORWARD_SECONDS

        suspend fun startSession(
            device: GBDevice,
            repository: HealthConnectSyncStateRepository,
            dependencies: SleepHandlerDependencies
        ): DataTypeSession {
            var rows = repository.loadSleepRows(device)
            return object : DataTypeSession {
                override suspend fun sync(
                    request: SyncSliceRequest
                ): DataTypeSliceResult {
                    val sessions = dependencies.sampleReader.sleepSessions(
                        device,
                        request.queryStart.epochSecond.toInt(),
                        request.queryEnd.epochSecond.toInt()
                    )
                    if (sessions.isEmpty()) return DataTypeSliceResult.fromSyncerResults(
                        emptyList(),
                        request.slice.sliceEndBoundary
                    )
                    val result = SleepSyncer.sync(request.slice, sessions, rows, dependencies.stringProvider)
                    rows = result.rows
                    return DataTypeSliceResult.fromSyncerResults(listOf(result.statistics), request.slice.sliceEndBoundary)
                }

                override suspend fun commit(repository: HealthConnectSyncStateRepository, cursor: Instant) {
                    repository.commitProgress(
                        gbDevice = device,
                        dataType = dataType,
                        timestamp = cursor,
                        sleepRows = SleepSyncer.pruneSleepRows(
                            rows,
                            cursor.minusSeconds(queryLookBackSeconds)
                        )
                    )
                }
            }
        }
    }

    data object Temperature : HealthConnectDataTypeHandler {
        override val dataType: HealthConnectDataType = HealthConnectDataType.TEMPERATURE

        suspend fun startSession(
            device: GBDevice,
            dependencies: TemperatureHandlerDependencies
        ): DataTypeSession {
            return StatelessDataTypeSession(dataType, device, syncSlice = { request ->
                listOf(
                    TemperatureSyncer.sync(
                        request.slice.copy(sliceStartBoundary = request.queryStart),
                        dependencies.sampleReader
                    )
                )
            }, aggregate = DataTypeSliceResult::fromSyncerResults)
        }
    }

    data object Workouts : HealthConnectDataTypeHandler {
        override val dataType: HealthConnectDataType = HealthConnectDataType.WORKOUTS
        suspend fun startSession(
            device: GBDevice,
            dependencies: WorkoutHandlerDependencies
        ): DataTypeSession {
            var retryWorkoutIds: Set<Long> = emptySet()
            var retriesLoaded = false
            return object : DataTypeSession {
                override suspend fun retryPendingWorkouts(execution: SyncDataTypeContext): SyncerStatistics? {
                    if (retriesLoaded) return null
                    val retryPermission = androidx.health.connect.client.permission.HealthPermission
                        .getWritePermission(androidx.health.connect.client.records.ExerciseSessionRecord::class)
                    if (retryPermission !in execution.grantedPermissions) return null

                    retriesLoaded = true
                    val retryBeforeMillis = execution.runContext.clock.millis() - WORKOUT_RETRY_BACKOFF_MS
                    val workouts = dependencies.workoutRepository.findFailedWorkouts(device, retryBeforeMillis)
                    retryWorkoutIds = workouts.mapNotNullTo(HashSet()) { it.id }
                    if (workouts.isEmpty()) return null
                    val sliceStart = workouts.minOf { it.startTime.toInstant() }
                    val sliceEnd = workouts.maxOf { it.endTime.toInstant() }
                    return RecordedWorkoutSyncer.sync(
                        slice = execution.toSliceContext(sliceStart, sliceEnd),
                        workoutRepository = dependencies.workoutRepository,
                        userSettings = dependencies.userSettings,
                        sampleReader = dependencies.sampleReader,
                        workoutFailureRepository = dependencies.workoutFailureRepository,
                        stringProvider = dependencies.stringProvider,
                        workoutsOverride = workouts,
                        excludePreviouslyFailedWorkouts = false,
                        checkpoint = null
                    )
                }

                override suspend fun sync(request: SyncSliceRequest): DataTypeSliceResult =
                    DataTypeSliceResult.fromSyncerResults(
                        listOf(
                            RecordedWorkoutSyncer.sync(
                                slice = request.slice.copy(sliceStartBoundary = request.queryStart),
                                workoutRepository = dependencies.workoutRepository,
                                userSettings = dependencies.userSettings,
                                sampleReader = dependencies.sampleReader,
                                workoutFailureRepository = dependencies.workoutFailureRepository,
                                stringProvider = dependencies.stringProvider,
                                excludedWorkoutIds = retryWorkoutIds,
                                excludePreviouslyFailedWorkouts = true
                            )
                        ),
                        request.slice.sliceEndBoundary
                    )

                override suspend fun commit(repository: HealthConnectSyncStateRepository, cursor: Instant) {
                    repository.commitProgress(device, dataType, cursor)
                }
            }
        }
    }
}

private class StatelessDataTypeSession(
    private val dataType: HealthConnectDataType,
    private val device: GBDevice,
    private val syncSlice: suspend (SyncSliceRequest) -> List<SyncerStatistics>,
    private val aggregate: (List<SyncerStatistics>, Instant) -> DataTypeSliceResult = DataTypeSliceResult::fromSyncerResults
) : HealthConnectDataTypeHandler.DataTypeSession {

    override suspend fun sync(request: SyncSliceRequest): DataTypeSliceResult =
        aggregate(syncSlice(request), request.slice.sliceEndBoundary)

    override suspend fun commit(repository: HealthConnectSyncStateRepository, cursor: Instant) {
        repository.commitProgress(device, dataType, cursor)
    }
}

private const val SLEEP_QUERY_LOOK_FORWARD_SECONDS = 12 * 60 * 60L
private const val ACTIVITY_MINUTE_BUCKET_LOOK_BACK_SECONDS = 60L
