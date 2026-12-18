/*  Copyright (C) 2025-2026 LLan, Gideon Zenz, Thomas Kuehne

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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.R
import org.slf4j.LoggerFactory

/** Runs a serialized Health Connect sync and translates failures into worker outcomes. */
internal class HealthConnectSyncRunner(
    private val healthConnectClientFactory: HealthConnectClientFactory,
    private val permissionChangeChecker: HealthConnectPermissionChangeChecker,
    private val runConfiguration: SyncRunConfiguration,
    private val services: HealthConnectSyncServices,
    private val stateRepository: HealthConnectSyncStateRepository,
    private val executionFactory: HealthConnectDataTypeExecutionFactory
) {
    private val log = LoggerFactory.getLogger(HealthConnectSyncRunner::class.java)

    internal suspend fun sync(
        summaryCallback: (suspend (String, Boolean) -> Unit)?,
        deviceAddress: String?
    ): HealthConnectSyncOutcome {
        return HealthConnectSyncCoordinator.runSerialized {
            refreshPermissions()
            performSync(
                summaryCallback = summaryCallback,
                deviceAddress = deviceAddress
            )
        }
    }

    private suspend fun refreshPermissions() {
        try {
            permissionChangeChecker.checkPermissionChange()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Failed to refresh Health Connect permissions before sync.", e)
        }
    }

    private suspend fun performSync(
        summaryCallback: (suspend (String, Boolean) -> Unit)?,
        deviceAddress: String?
    ): HealthConnectSyncOutcome {
        val runContext = SyncRunContext.create(
            zoneId = runConfiguration.zoneId,
            recordWriter = services.recordWriter,
            clock = runConfiguration.clock
        )
        val statusReporter = HealthConnectSyncStatusReporter(
            summaryCallback = summaryCallback,
            statusStore = services.statusStore,
            clock = runContext.clock,
            zoneId = runContext.zoneId
        )
        return withContext(Dispatchers.IO) {
            var statusStarted = false
            try {
                if (!deviceAddress.isNullOrEmpty() && !services.userSettings.isDeviceSelected(deviceAddress)) {
                    log.error("Attempting to sync {}, which is not configured for HC - refusing", deviceAddress)
                    return@withContext HealthConnectSyncOutcome.Success()
                }

                statusStarted = true
                statusReporter.report(services.stringProvider.getString(R.string.health_connect_syncing), true)

                val healthConnectClient = healthConnectClientFactory.create()
                if (healthConnectClient == null) {
                    log.error("HealthConnectClient is unavailable, cannot perform Health Connect sync")
                    val message = services.stringProvider.getString(R.string.health_connect_unavailable_summary)
                    statusReporter.report(message, false)
                    return@withContext HealthConnectSyncOutcome.PermanentFailure(message)
                }

                val grantedPermissions = services.permissionStore.lastGrantedPermissions()
                val selectedDevices = if (!deviceAddress.isNullOrEmpty()) {
                    setOf(deviceAddress)
                } else {
                    services.userSettings.selectedDeviceAddresses()
                }

                if (selectedDevices.isEmpty()) {
                    val message = services.stringProvider.getString(R.string.health_connect_no_devices_selected)
                    statusReporter.report(message, false)
                    HealthConnectSyncOutcome.Success()
                } else if (grantedPermissions.isEmpty()) {
                    val message = services.stringProvider.getString(R.string.health_connect_no_permissions)
                    statusReporter.report(message, false)
                    HealthConnectSyncOutcome.PermanentFailure(message)
                } else {
                    try {
                        val stats = HealthConnectSyncOrchestrator(services, executionFactory).sync(
                            selectedDevices = selectedDevices,
                            healthConnectClient = healthConnectClient,
                            statusReporter = statusReporter,
                            grantedPermissions = grantedPermissions,
                            runContext = runContext
                        )

                        val finalMessage = HealthConnectSyncMessageFormatter.formatCompletionMessage(
                            stats,
                            services.stringProvider
                        )
                        log.info("$HC_SYNC_TAG Final sync status: {}", finalMessage)
                        statusReporter.report(finalMessage, false)

                        if (stats.status == SyncRunStatus.COMPLETED_WITH_ERRORS) {
                            SyncFailurePolicy.classify(
                                finalMessage,
                                stats.failedResults.mapNotNull { (it.status as? DataTypeRunStatus.Failed)?.cause }
                            )
                        } else {
                            HealthConnectSyncOutcome.Success(stats)
                        }
                    } catch (e: SyncException) {
                        log.error("Sync failed: ${e.message}", e)
                        val message =
                            e.message ?: services.stringProvider.getString(R.string.health_connect_sync_failed)
                        failureOutcome(statusReporter, message, e)
                    }
                }
            } catch (e: CancellationException) {
                if (statusStarted) {
                    withContext(NonCancellable) {
                        try {
                            statusReporter.report(
                                services.stringProvider.getString(R.string.health_connect_sync_cancelled),
                                false
                            )
                        } catch (statusFailure: Exception) {
                            log.warn("Failed to clear Health Connect sync status after cancellation.", statusFailure)
                        }
                    }
                }
                throw e
            } catch (e: Exception) {
                log.error("Error during Health Connect sync", e)
                val message = services.stringProvider.getString(R.string.health_connect_exception) +
                    (e.localizedMessage ?: e.message.orEmpty())
                failureOutcome(statusReporter, message, e)
            }
        }
    }

    private suspend fun failureOutcome(
        statusReporter: HealthConnectSyncStatusReporter,
        message: String,
        cause: Throwable
    ): HealthConnectSyncOutcome {
        val outcome = SyncFailurePolicy.classify(message, listOf(cause))
        statusReporter.report(message, false)
        return outcome
    }
}
