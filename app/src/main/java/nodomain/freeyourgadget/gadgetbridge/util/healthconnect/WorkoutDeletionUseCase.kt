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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.clientRecordNamespaceForDeviceAddress
import org.slf4j.LoggerFactory

internal class WorkoutDeletionUseCase(
    private val clientFactory: HealthConnectClientFactory,
    private val userSettings: HealthConnectUserSettings,
    private val permissionStore: HealthConnectPermissionStore,
    private val deviceLookup: HealthConnectDeviceLookup? = null,
    private val permissionRefresher: suspend () -> Unit = {},
    private val namespaceProvider: (String) -> String = ::clientRecordNamespaceForDeviceAddress
) {
    private val log = LoggerFactory.getLogger(WorkoutDeletionUseCase::class.java)

    suspend fun delete(snapshots: List<WorkoutSummarySnapshot>): WorkoutDeletionResult {
        if (snapshots.isEmpty()) return WorkoutDeletionResult.Deleted(0)

        return HealthConnectSyncCoordinator.runSerialized {
            withContext(Dispatchers.IO) {
                try {
                    if (!userSettings.isHealthConnectEnabled()) {
                        log.debug(
                            "Skipping Health Connect workout deletion for {} workout(s): Health Connect is disabled.",
                            snapshots.size
                        )
                        return@withContext WorkoutDeletionResult.Skipped(WorkoutDeletionResult.SkipReason.HEALTH_CONNECT_DISABLED)
                    }
                    permissionRefresher()
                    val healthConnectClient = clientFactory.create()
                        ?: return@withContext WorkoutDeletionResult.Skipped(WorkoutDeletionResult.SkipReason.CLIENT_UNAVAILABLE)
                    val grantedPermissions = permissionStore.lastGrantedPermissions()
                    val deleter = WorkoutRecordDeleter(healthConnectClient)
                    var deletedCount = 0
                    var notFoundCount = 0
                    val failures = mutableListOf<WorkoutDeletionResult.Failure>()

                    for (snapshot in snapshots) {
                        try {
                            val resolvedSnapshot = resolveDeviceNamespace(snapshot)
                            when (val result = deleter.delete(grantedPermissions, resolvedSnapshot)) {
                                WorkoutRecordDeletionResult.Deleted -> deletedCount++
                                WorkoutRecordDeletionResult.NotFound -> notFoundCount++
                                is WorkoutRecordDeletionResult.Failed -> failures.add(
                                    WorkoutDeletionResult.Failure(
                                        summaryId = snapshot.summaryId,
                                        recordTypes = result.recordTypes,
                                        cause = result.cause
                                    )
                                )
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            log.warn("Failed to delete workout {} from Health Connect.", snapshot.summaryId, e)
                            failures.add(
                                WorkoutDeletionResult.Failure(
                                    summaryId = snapshot.summaryId,
                                    recordTypes = emptyList(),
                                    cause = e
                                )
                            )
                        }
                    }

                    when {
                        failures.isNotEmpty() -> WorkoutDeletionResult.Failed(
                            deletedCount = deletedCount,
                            notFoundCount = notFoundCount,
                            failures = failures
                        )

                        deletedCount == 0 -> WorkoutDeletionResult.NotFound(notFoundCount)
                        else -> WorkoutDeletionResult.Deleted(deletedCount)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.warn("Failed to delete {} workout(s) from Health Connect.", snapshots.size, e)
                    WorkoutDeletionResult.Failed(
                        deletedCount = 0,
                        notFoundCount = 0,
                        failures = listOf(
                            WorkoutDeletionResult.Failure(
                                summaryId = null,
                                recordTypes = emptyList(),
                                cause = e
                            )
                        )
                    )
                }
            }
        }
    }

    private suspend fun resolveDeviceNamespace(
        snapshot: WorkoutSummarySnapshot
    ): WorkoutSummarySnapshot {
        if (snapshot.deviceNamespace.isNotBlank()) return snapshot
        val databaseId = snapshot.deviceDatabaseId
            ?: error("Workout ${snapshot.summaryId} has no database device id.")
        val deviceAddress = deviceLookup?.deviceAddressByDatabaseId(databaseId)
            ?: error("Unable to resolve device for database id $databaseId.")
        return snapshot.copy(
            deviceNamespace = namespaceProvider(deviceAddress)
        )
    }
}
