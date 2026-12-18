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

import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.RecordedWorkoutSyncer
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.WorkoutDistanceService
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.WorkoutSyncerUtils
import org.slf4j.LoggerFactory
import java.time.Instant

internal data class WorkoutSummarySnapshot(
    val summaryId: Long,
    val deviceNamespace: String,
    val startTime: Instant,
    val endTime: Instant,
    val deviceDatabaseId: Long? = null,
    /**
     * Unhashed entity keys for the workout's currently published DistanceRecord representation.
     * Empty means that the summary-only clientRecordId is used as the fallback.
     */
    val distanceRecordKeys: Set<String> = emptySet()
)

private val log = LoggerFactory.getLogger(WorkoutDeletionResult::class.java)

internal fun snapshotWorkoutSummary(summary: BaseActivitySummary): WorkoutSummarySnapshot? {
    val summaryId = summary.id
    if (summaryId == null) {
        log.warn("Unable to snapshot workout for Health Connect deletion: no database id.")
        return null
    }
    val deviceDatabaseId = summary.deviceId.takeIf { it > 0L }
    if (deviceDatabaseId == null) {
        log.warn("Unable to snapshot workout for Health Connect deletion: no source device id.")
        return null
    }
    val startTime = summary.startTime.toInstant()
    val endTime = summary.endTime.toInstant()
    if (!startTime.isBefore(endTime) ||
        endTime.isAfter(startTime.plusSeconds(WorkoutSyncerUtils.MAX_WORKOUT_DURATION_SECONDS))
    ) {
        log.warn(
            "Unable to snapshot workout {} for Health Connect deletion: invalid span {} to {}.",
            summaryId,
            startTime,
            endTime
        )
        return null
    }
    return WorkoutSummarySnapshot(
        summaryId = summaryId,
        // Resolve the preference-backed namespace off the UI thread in WorkoutDeletionUseCase.
        deviceNamespace = "",
        startTime = startTime,
        endTime = endTime,
        deviceDatabaseId = deviceDatabaseId
    )
}

/**
 * Captures the identity of the workout-owned DistanceRecords before the local workout row is
 * deleted. Point and lap/segment records are derived from the activity track, so they cannot be
 * reconstructed once a caller schedules deletion and removes the local row.
 */
internal suspend fun snapshotWorkoutSummaryForDeletion(
    summary: BaseActivitySummary,
    device: GBDevice,
    workoutRepository: HealthConnectWorkoutRepository,
    userSettings: HealthConnectUserSettings
): WorkoutSummarySnapshot? {
    val snapshot = snapshotWorkoutSummary(summary) ?: return null
    return try {
        workoutRepository.parseWorkoutSummaries(listOf(summary), device)
        val useDetailedSync = userSettings.detailedWorkoutSyncEnabled()
        val activityTrack = if (
            RecordedWorkoutSyncer.shouldLoadActivityTrack(summary, useDetailedSync)
        ) {
            try {
                workoutRepository.loadActivityTrack(summary, device)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn(
                    "Unable to load activity track while preparing Health Connect deletion for workout {}.",
                    snapshot.summaryId,
                    e
                )
                null
            }
        } else {
            null
        }
        val activityPoints = if (useDetailedSync) {
            activityTrack?.allPoints.orEmpty()
        } else {
            emptyList()
        }
        snapshot.copy(
            distanceRecordKeys = WorkoutDistanceService.workoutDistanceRecordKeys(
                workout = summary,
                activityPoints = activityPoints,
                activityTrack = activityTrack,
                deviceName = device.aliasOrName
            )
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn(
            "Unable to derive Health Connect distance record IDs while preparing deletion for workout {}.",
            snapshot.summaryId,
            e
        )
        snapshot
    }
}

internal sealed interface WorkoutDeletionResult {
    data class Deleted(val count: Int) : WorkoutDeletionResult
    data class NotFound(val count: Int) : WorkoutDeletionResult
    data class Skipped(val reason: SkipReason) : WorkoutDeletionResult
    data class Failed(
        val deletedCount: Int, val notFoundCount: Int, val failures: List<Failure>
    ) : WorkoutDeletionResult

    enum class SkipReason {
        HEALTH_CONNECT_DISABLED, CLIENT_UNAVAILABLE
    }

    data class Failure(
        val summaryId: Long?, val recordTypes: List<String>, val cause: Throwable?
    )
}

internal sealed interface WorkoutRecordDeletionResult {
    data object Deleted : WorkoutRecordDeletionResult
    data object NotFound : WorkoutRecordDeletionResult
    data class Failed(val recordTypes: List<String>, val cause: Throwable? = null) : WorkoutRecordDeletionResult
}
