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

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.clientRecordId
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.distanceWorkoutSummaryRecordKey
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.WorkoutSyncerUtils
import org.slf4j.LoggerFactory
import kotlin.reflect.KClass

internal class WorkoutRecordDeleter(
    private val healthConnectClient: HealthConnectClient
) {
    private val log = LoggerFactory.getLogger(WorkoutRecordDeleter::class.java)

    internal suspend fun delete(
        grantedPermissions: Set<String>,
        snapshot: WorkoutSummarySnapshot
    ): WorkoutRecordDeletionResult {
        if (HealthPermission.getWritePermission(ExerciseSessionRecord::class) !in grantedPermissions) {
            return WorkoutRecordDeletionResult.Failed(
                listOf(ExerciseSessionRecord::class.simpleName ?: "ExerciseSessionRecord")
            )
        }

        var deletedAnyRecord = false
        val failedRecordTypes = mutableListOf<String>()
        val childRecordTypes = WorkoutSyncerUtils.WORKOUT_RECORD_TYPES
            .filter { it.kind != WorkoutSyncerUtils.RECORD_TYPE_SESSION }

        for (recordType in childRecordTypes) {
            if (recordType.kind.writePermissions.none { it in grantedPermissions }) {
                log.debug(
                    "Skipping Health Connect {} deletion for workout {}: permission not granted.",
                    recordType.recordClass.simpleName,
                    snapshot.summaryId
                )
                continue
            }

            when (
                deleteRecordByClientRecordId(
                    recordClass = recordType.recordClass,
                    recordKind = recordType.kind,
                    snapshot = snapshot
                )
            ) {
                ClientRecordDeleteResult.DELETED -> deletedAnyRecord = true
                ClientRecordDeleteResult.NOT_FOUND -> Unit
                ClientRecordDeleteResult.FAILED -> failedRecordTypes.add(
                    recordType.recordClass.simpleName ?: recordType.kind.name
                )
            }
        }

        if (failedRecordTypes.isNotEmpty()) {
            log.warn(
                "Skipping Health Connect ExerciseSessionRecord deletion for workout {} because some child records could not be deleted.",
                snapshot.summaryId
            )
            return WorkoutRecordDeletionResult.Failed(failedRecordTypes)
        }

        return when (deleteExerciseSessionByClientRecordId(snapshot)) {
            ClientRecordDeleteResult.DELETED -> WorkoutRecordDeletionResult.Deleted
            ClientRecordDeleteResult.NOT_FOUND -> if (deletedAnyRecord) {
                WorkoutRecordDeletionResult.Deleted
            } else {
                WorkoutRecordDeletionResult.NotFound
            }

            ClientRecordDeleteResult.FAILED -> WorkoutRecordDeletionResult.Failed(
                listOf(ExerciseSessionRecord::class.simpleName ?: "ExerciseSessionRecord")
            )
        }
    }

    private suspend fun deleteExerciseSessionByClientRecordId(
        snapshot: WorkoutSummarySnapshot
    ): ClientRecordDeleteResult {
        return deleteRecordByClientRecordId(
            recordClass = ExerciseSessionRecord::class,
            recordKind = WorkoutSyncerUtils.RECORD_TYPE_SESSION,
            snapshot = snapshot
        )
    }

    private suspend fun deleteRecordByClientRecordId(
        recordClass: KClass<out Record>,
        recordKind: RecordType,
        snapshot: WorkoutSummarySnapshot
    ): ClientRecordDeleteResult {
        val clientRecordIds = if (recordKind == WorkoutSyncerUtils.RECORD_TYPE_DISTANCE) {
            val entityKeys = snapshot.distanceRecordKeys.ifEmpty {
                setOf(distanceWorkoutSummaryRecordKey(snapshot.summaryId))
            }
            entityKeys.mapTo(linkedSetOf()) { entityKey ->
                clientRecordId(
                    snapshot.deviceNamespace,
                    RecordType.DISTANCE,
                    entityKey
                )
            }.toList()
        } else {
            buildList {
                add(
                    WorkoutSyncerUtils.workoutClientRecordId(
                        snapshot.deviceNamespace,
                        recordKind,
                        snapshot.summaryId
                    )
                )
                if (recordKind in WorkoutSyncerUtils.WORKOUT_METRIC_CHUNK_RECORD_TYPES) {
                    WorkoutSyncerUtils.workoutMetricChunkWindowStarts(snapshot.startTime, snapshot.endTime)
                        .forEach { windowStartEpochSeconds ->
                            add(
                                WorkoutSyncerUtils.workoutMetricChunkClientRecordId(
                                    snapshot.deviceNamespace,
                                    recordKind,
                                    snapshot.summaryId,
                                    windowStartEpochSeconds
                                )
                            )
                        }
                }
            }.distinct()
        }
        return deleteRecordsByClientRecordIds(recordClass, clientRecordIds, snapshot)
    }

    private suspend fun deleteRecordsByClientRecordIds(
        recordClass: KClass<out Record>,
        clientRecordIds: List<String>,
        snapshot: WorkoutSummarySnapshot
    ): ClientRecordDeleteResult {
        val deletedClientRecordIds = try {
            deleteClientRecordIds(
                healthConnectClient = healthConnectClient,
                recordClass = recordClass,
                clientRecordIds = clientRecordIds,
                isMissing = ::isMissingHealthConnectRecordException
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn(
                "Failed to delete Health Connect {} with clientRecordIds={} for workout {}.",
                recordClass.simpleName,
                clientRecordIds,
                snapshot.summaryId,
                e
            )
            return ClientRecordDeleteResult.FAILED
        }

        if (deletedClientRecordIds.isNotEmpty()) {
            log.debug(
                "Deleted Health Connect {} with clientRecordIds={} for workout {}.",
                recordClass.simpleName,
                deletedClientRecordIds,
                snapshot.summaryId
            )
            return ClientRecordDeleteResult.DELETED
        }

        log.debug(
            "No Health Connect {} found with clientRecordIds={} for workout {}; treating as already absent.",
            recordClass.simpleName,
            clientRecordIds,
            snapshot.summaryId
        )
        return ClientRecordDeleteResult.NOT_FOUND
    }

    private enum class ClientRecordDeleteResult {
        DELETED,
        NOT_FOUND,
        FAILED
    }
}
