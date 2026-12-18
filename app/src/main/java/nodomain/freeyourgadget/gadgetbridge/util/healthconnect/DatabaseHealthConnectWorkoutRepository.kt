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

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummaryDao
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectWorkoutSyncFailureDao
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack
import nodomain.freeyourgadget.gadgetbridge.util.elevation.ElevationTiles
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.RecordedWorkoutSyncer
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.WorkoutDistanceService
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.WorkoutSyncPlanner
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.WorkoutWindow
import org.slf4j.LoggerFactory
import java.time.Instant
import java.util.*

internal class DatabaseHealthConnectWorkoutRepository(private val context: Context) : HealthConnectWorkoutRepository {
    private val log = LoggerFactory.getLogger(DatabaseHealthConnectWorkoutRepository::class.java)

    override suspend fun findWorkouts(device: GBDevice, start: Instant, end: Instant): List<BaseActivitySummary> =
        withContext(Dispatchers.IO) {
            try {
                GBApplication.acquireDbReadOnly().use { db ->
                    val deviceEntity = DBHelper.findDevice(device, db.daoSession)
                        ?: return@use emptyList()
                    db.daoSession.baseActivitySummaryDao.queryBuilder()
                        .where(
                            BaseActivitySummaryDao.Properties.DeviceId.eq(deviceEntity.id),
                            BaseActivitySummaryDao.Properties.StartTime.ge(Date.from(start)),
                            BaseActivitySummaryDao.Properties.StartTime.lt(Date.from(end))
                        )
                        .build()
                        .list()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw SyncException(
                    kind = SyncFailureKind.DATA_UNAVAILABLE,
                    message = "Error querying workouts for device '${device.aliasOrName}'.",
                    cause = e
                )
            }
        }

    override suspend fun findFailedWorkouts(device: GBDevice, retryBeforeMillis: Long): List<BaseActivitySummary> =
        withContext(Dispatchers.IO) {
            GBApplication.acquireDB().use { db ->
                try {
                    val deviceEntity = DBHelper.findDevice(device, db.daoSession)
                        ?: return@use emptyList()
                    val failures = db.daoSession.healthConnectWorkoutSyncFailureDao.queryBuilder()
                        .where(
                            HealthConnectWorkoutSyncFailureDao.Properties.DeviceId.eq(deviceEntity.id),
                            HealthConnectWorkoutSyncFailureDao.Properties.FailedAt.le(retryBeforeMillis)
                        )
                        .orderAsc(HealthConnectWorkoutSyncFailureDao.Properties.FailedAt)
                        .list()
                    if (failures.isEmpty()) return@use emptyList()

                    val summariesById = mutableMapOf<Long, BaseActivitySummary>()
                    failures.map { it.summaryId }.distinct().chunked(500).forEach { summaryIds ->
                        db.daoSession.baseActivitySummaryDao.queryBuilder()
                            .where(
                                BaseActivitySummaryDao.Properties.DeviceId.eq(deviceEntity.id),
                                BaseActivitySummaryDao.Properties.Id.`in`(summaryIds)
                            )
                            .list()
                            .forEach { summary -> summary.id?.let { summariesById[it] = summary } }
                    }

                    val orphanIds = failures.map { it.summaryId }.filterNot(summariesById::containsKey)
                    if (orphanIds.isNotEmpty()) {
                        db.daoSession.healthConnectWorkoutSyncFailureDao.deleteByKeyInTx(orphanIds)
                    }

                    failures.mapNotNull { summariesById[it.summaryId] }
                        .take(WORKOUT_RETRY_BATCH_SIZE)
                        .sortedBy { it.startTime }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw SyncException(
                        kind = SyncFailureKind.DATA_UNAVAILABLE,
                        message = "Error querying failed workouts for device '${device.aliasOrName}'.",
                        cause = e
                    )
                }
            }
        }

    override suspend fun loadActivityTrack(workout: BaseActivitySummary, device: GBDevice): ActivityTrack? =
        withContext(Dispatchers.IO) {
            val provider = device.deviceCoordinator.getActivityTrackProvider(device, context)
            if (provider == null) {
                log.debug("No activity track provider available for device '{}'.", device)
                return@withContext null
            }
            provider.getActivityTrack(workout)?.also { track ->
                if (track.allPoints.isEmpty()) log.debug(
                    "Track file for workout {} contains no activity points",
                    workout.id
                )
            }
        }

    override suspend fun correctElevation(
        workout: BaseActivitySummary,
        device: GBDevice,
        points: List<ActivityPoint>
    ) = withContext(Dispatchers.IO) {
        if (ElevationTiles.correct(context, device, ActivityKind.fromCode(workout.activityKind), points)) {
            try {
                workout.summaryData?.let(ActivitySummaryData::fromJson)?.let { summaryData ->
                    ElevationTiles.applyToSummary(summaryData, points)
                    workout.summaryData = summaryData.toString()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Failed to update elevation in workout summary {}", workout.id, e)
            }
        }
    }

    override suspend fun parseWorkoutSummaries(workouts: List<BaseActivitySummary>, device: GBDevice) =
        withContext(Dispatchers.IO) {
            val parser = device.deviceCoordinator.getActivitySummaryParser(device, context)
            if (parser == null) {
                log.warn("No ActivitySummaryParser available for device '{}'", device.aliasOrName)
                return@withContext
            }
            for (workout in workouts) {
                try {
                    parser.parseWorkout(workout, true, false)
                    log.debug("Parsed workout summary for device '{}' at {}", device.aliasOrName, workout.startTime)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.error(
                        "Error parsing workout summary for device '{}' at {}",
                        device.aliasOrName,
                        workout.startTime,
                        e
                    )
                }
            }
        }

    override suspend fun workoutWindows(
        device: GBDevice,
        from: Instant,
        to: Instant,
        useDetailedSync: Boolean
    ): List<WorkoutWindow> = withContext(Dispatchers.IO) {
        val workouts = try {
            GBApplication.acquireDbReadOnly().use { db ->
                val deviceEntity = DBHelper.findDevice(device, db.daoSession)
                    ?: return@use emptyList()
                db.daoSession.baseActivitySummaryDao.queryBuilder()
                    .where(
                        BaseActivitySummaryDao.Properties.DeviceId.eq(deviceEntity.id),
                        BaseActivitySummaryDao.Properties.StartTime.lt(Date.from(to)),
                        BaseActivitySummaryDao.Properties.EndTime.gt(Date.from(from))
                    )
                    .build()
                    .list()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw SyncException(
                kind = SyncFailureKind.DATA_UNAVAILABLE,
                message = "Error querying workout windows for device '${device.aliasOrName}'.",
                cause = e
            )
        }
        val eligibleWorkouts = workouts.filter(WorkoutSyncPlanner::isSyncedWorkout)
        parseWorkoutSummaries(eligibleWorkouts, device)

        val windows = mutableListOf<WorkoutWindow>()
        for (workout in eligibleWorkouts) {
            val window = WorkoutWindow(workout.startTime.toInstant(), workout.endTime.toInstant())
            val track = if (RecordedWorkoutSyncer.shouldLoadActivityTrack(workout, useDetailedSync)) {
                try {
                    loadActivityTrack(workout, device)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw SyncException(
                        kind = SyncFailureKind.DATA_UNAVAILABLE,
                        message = "Failed to inspect activity track distance for workout at ${window.start} on device '${device.aliasOrName}'.",
                        cause = e
                    )
                }
            } else {
                null
            }
            val points = if (useDetailedSync) track?.allPoints.orEmpty() else emptyList()
            windows.addAll(
                WorkoutDistanceService.workoutOwnedWindows(
                    workout,
                    points,
                    track,
                    device.aliasOrName
                )
            )
        }
        windows.sortedBy { it.start }
    }
}
