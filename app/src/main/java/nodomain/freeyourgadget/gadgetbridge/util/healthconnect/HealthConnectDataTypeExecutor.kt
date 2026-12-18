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
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.*
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SyncerStatistics
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.clientRecordNamespaceForDeviceAddress
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SyncSliceContext
import org.slf4j.LoggerFactory
import java.time.Instant

internal class HealthConnectDataTypeExecutor(
    private val executionFactory: HealthConnectDataTypeExecutionFactory,
    private val stringProvider: HealthConnectStringProvider,
    private val deviceNamespaceProvider: (GBDevice) -> String = {
        clientRecordNamespaceForDeviceAddress(it.address)
    }
) {
    private val log = LoggerFactory.getLogger(HealthConnectDataTypeExecutor::class.java)
    private val sliceSyncLoop = HealthConnectSliceSyncLoop()

    internal suspend fun execute(
        address: String,
        device: GBDevice,
        healthConnectDevice: Device,
        dataType: HealthConnectDataType,
        healthConnectClient: HealthConnectClient,
        statusReporter: HealthConnectSyncStatusReporter,
        grantedPermissions: Set<String>,
        runContext: SyncRunContext
    ): DataTypeRunResult {
        currentCoroutineContext().ensureActive()
        log.debug("{} Checking data type {} for device {}", HC_SYNC_TAG, dataType.name, device.aliasOrName)
        val requiredPermissions = HealthConnectPermissionPolicy.requiredPermissions(dataType)
        val gatingPermissions = when (dataType) {
            HealthConnectDataType.ACTIVITY -> {
                val supportedRecordTypes =
                    HealthConnectDataTypeRegistry.activityRecordTypes(device.deviceCoordinator, device)
                if (supportedRecordTypes.isEmpty()) {
                    log.info(
                        "{} Skipping unsupported data type {} for device {}",
                        HC_SYNC_TAG,
                        dataType.name,
                        device.aliasOrName
                    )
                    return DataTypeRunResult.skipped(address, dataType, DataTypeSkipReason.UNSUPPORTED_DEVICE)
                }
                supportedRecordTypes.flatMapTo(mutableSetOf()) { it.writePermissions }
            }

            HealthConnectDataType.WORKOUTS ->
                setOf(HealthPermission.getWritePermission(ExerciseSessionRecord::class))

            else -> requiredPermissions
        }
        if (gatingPermissions.none { it in grantedPermissions }) {
            log.info(
                "{} Skipping sync for HealthConnectDataType '{}' on device {}: None of the required Health Connect permissions are granted. Needed: {}, Have: {}",
                HC_SYNC_TAG,
                dataType.name,
                device.aliasOrName,
                gatingPermissions,
                grantedPermissions.intersect(gatingPermissions)
            )
            return DataTypeRunResult.skipped(address, dataType, DataTypeSkipReason.NO_PERMISSION)
        }

        val rangeResolution = executionFactory.resolveRange(device, dataType, runContext)
        val availableRange = (rangeResolution as? SyncRangeResolution.Available)?.range
        val hasNewRange = availableRange?.let { it.endInclusive.isAfter(it.startExclusive) } == true
        val shouldStartSession = (dataType == HealthConnectDataType.WORKOUTS &&
            rangeResolution !is SyncRangeResolution.UnsupportedDevice) || hasNewRange
        val startedSession = if (shouldStartSession) {
            try {
                executionFactory.startSession(dataType, device)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return DataTypeRunResult(
                    deviceAddress = address,
                    dataType = dataType,
                    recordsByCategory = emptyMap(),
                    status = DataTypeRunStatus.Failed(e)
                )
            }
        } else {
            null
        }
        val execution = startedSession?.let {
            createExecutionContext(
                device,
                healthConnectDevice,
                dataType,
                healthConnectClient,
                grantedPermissions,
                runContext,
                it
            )
        }
        val retryStatistics = if (dataType == HealthConnectDataType.WORKOUTS && execution != null) {
            try {
                execution.session.retryPendingWorkouts(execution)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return DataTypeRunResult(
                    deviceAddress = address,
                    dataType = dataType,
                    recordsByCategory = emptyMap(),
                    status = DataTypeRunStatus.Failed(e)
                )
            }
        } else {
            null
        }
        val retryFailures = retryStatistics?.failures.orEmpty()
        val timestampRange = when (rangeResolution) {
            is SyncRangeResolution.Available -> rangeResolution.range
            SyncRangeResolution.UnsupportedDevice -> return retryStatistics?.let {
                retryOnlyResult(address, dataType, it, null)
            } ?: DataTypeRunResult.skipped(address, dataType, DataTypeSkipReason.UNSUPPORTED_DEVICE)

            SyncRangeResolution.MissingStart -> return retryStatistics?.let {
                retryOnlyResult(address, dataType, it, null)
            } ?: DataTypeRunResult.skipped(address, dataType, DataTypeSkipReason.NO_STARTING_SAMPLES)

            SyncRangeResolution.MissingEnd -> return retryStatistics?.let {
                retryOnlyResult(address, dataType, it, null)
            } ?: DataTypeRunResult.skipped(address, dataType, DataTypeSkipReason.NO_ENDING_SAMPLES)

            SyncRangeResolution.DataUnavailable -> return retryStatistics?.let {
                retryOnlyResult(address, dataType, it, null)
            } ?: DataTypeRunResult.skipped(address, dataType, DataTypeSkipReason.DATA_UNAVAILABLE)

            is SyncRangeResolution.Failed -> {
                val failure = rangeResolution.cause
                suppressFailures(failure, retryFailures)
                return DataTypeRunResult(
                    deviceAddress = address,
                    dataType = dataType,
                    recordsByCategory = retryStatistics?.let(::recordsByCategory).orEmpty(),
                    status = DataTypeRunStatus.Failed(failure),
                    recordsSkipped = retryStatistics?.recordsSkipped ?: 0
                )
            }
        }
        if (!timestampRange.endInclusive.isAfter(timestampRange.startExclusive)) {
            return retryStatistics?.let {
                retryOnlyResult(address, dataType, it, timestampRange.startExclusive)
            } ?: DataTypeRunResult.skipped(address, dataType, DataTypeSkipReason.NO_NEW_DATA)
        }

        val activeExecution = checkNotNull(execution) {
            "Expected a data type session for non-empty ${dataType.name} range."
        }
        val hadPriorCursor = availableRange?.replayLookback == true
        val canAdvanceCursor = gatingPermissions.any { it in grantedPermissions }
        fun cursorToCommit(cursor: Instant): Instant =
            if (canAdvanceCursor && availableRange?.isLookBackOnly != true) cursor else timestampRange.startExclusive
        fun shouldCommit(cursor: Instant): Boolean =
            hadPriorCursor || cursor.isAfter(timestampRange.startExclusive)
        val checkpointProgress = SyncCheckpointProgress(timestampRange.startExclusive)
        retryStatistics?.let {
            checkpointProgress.recordAdditionalResults(recordsByCategory(it), it.recordsSkipped)
        }
        val outcome = try {
            sliceSyncLoop.run(
                execution = activeExecution,
                rangeStart = timestampRange.startExclusive,
                rangeEnd = timestampRange.endInclusive,
                checkpointProgress = checkpointProgress,
                eventSink = HealthConnectSliceProgressReporter(
                    statusReporter = statusReporter,
                    deviceName = device.aliasOrName,
                    stringProvider = stringProvider,
                    runContext = runContext
                ),
                replayLookback = availableRange?.replayLookback == true,
                initialStartExclusive = timestampRange.initialStartExclusive
            )
        } catch (e: CancellationException) {
            val commitError = try {
                if (shouldCommit(checkpointProgress.cursor)) {
                    withContext(NonCancellable) {
                        commitDataType(activeExecution, cursorToCommit(checkpointProgress.cursor))
                    }
                } else {
                    null
                }
            } catch (commitCancellation: CancellationException) {
                e.addSuppressed(commitCancellation)
                null
            }
            if (commitError != null && commitError !== e) e.addSuppressed(commitError)
            throw e
        } catch (e: Exception) {
            val persistenceError = if (shouldCommit(checkpointProgress.cursor)) {
                withContext(NonCancellable) {
                    commitDataType(activeExecution, cursorToCommit(checkpointProgress.cursor))
                }
            } else {
                null
            }
            suppressFailures(e, listOfNotNull(persistenceError) + retryFailures)
            log.error(
                "{} Unexpected failure processing {}({}); preserving completed slice progress and continuing other data types.",
                HC_SYNC_TAG,
                device.aliasOrName,
                dataType.name,
                e
            )
            return DataTypeRunResult(
                deviceAddress = address,
                dataType = dataType,
                recordsByCategory = checkpointProgress.recordsByCategory,
                status = DataTypeRunStatus.Failed(e),
                recordsSkipped = checkpointProgress.recordsSkipped
            )
        }
        val checkpointToCommit = cursorToCommit(outcome.checkpoint)
        val persistenceError = if (shouldCommit(checkpointToCommit)) {
            withContext(NonCancellable) {
                commitDataType(activeExecution, checkpointToCommit)
            }
        } else {
            null
        }
        val error = mergeFailures(
            retryFailures + listOfNotNull(outcome.failure, persistenceError)
        )
        return DataTypeRunResult(
            deviceAddress = address,
            dataType = dataType,
            recordsByCategory = outcome.recordsByCategory,
            recordsSkipped = outcome.recordsSkipped,
            status = when {
                error != null -> DataTypeRunStatus.Failed(error)
                else -> DataTypeRunStatus.Completed(checkpointToCommit)
            }
        )
    }

    private fun mergeFailures(failures: List<Throwable>): Throwable? {
        val primary = failures.firstOrNull() ?: return null
        suppressFailures(primary, failures)
        return primary
    }

    private fun suppressFailures(primary: Throwable, failures: List<Throwable>) {
        failures.forEach { failure ->
            if (failure !== primary && primary.suppressed.none { it === failure }) {
                primary.addSuppressed(failure)
            }
        }
    }

    private fun createExecutionContext(
        device: GBDevice,
        healthConnectDevice: Device,
        dataType: HealthConnectDataType,
        healthConnectClient: HealthConnectClient,
        grantedPermissions: Set<String>,
        runContext: SyncRunContext,
        startedSession: StartedDataTypeSession
    ) = SyncDataTypeContext(
        device = device,
        dataType = dataType,
        healthConnectClient = healthConnectClient,
        metadata = SyncMetadataFactory.forDataType(
            healthConnectDevice,
            deviceNamespaceProvider(device),
            dataType
        ),
        grantedPermissions = grantedPermissions,
        runContext = runContext,
        handler = startedSession.handler,
        session = startedSession.session
    )

    private fun retryOnlyResult(
        address: String,
        dataType: HealthConnectDataType,
        statistics: SyncerStatistics,
        cursor: Instant?
    ) = DataTypeRunResult(
        deviceAddress = address,
        dataType = dataType,
        recordsByCategory = recordsByCategory(statistics),
        status = mergeFailures(statistics.failures)?.let(DataTypeRunStatus::Failed)
            ?: DataTypeRunStatus.Completed(cursor),
        recordsSkipped = statistics.recordsSkipped
    )

    private fun recordsByCategory(statistics: SyncerStatistics): Map<ReportCategory, Int> =
        (statistics.reportCategory ?: statistics.recordKind?.reportCategory)
            ?.takeIf { statistics.recordsSynced > 0 }
            ?.let { mapOf(it to statistics.recordsSynced) }
            .orEmpty()

    private suspend fun commitDataType(execution: SyncDataTypeContext, cursor: Instant): Throwable? {
        log.info(
            "{} Updating Health Connect sync state for device {}, data type {} to timestamp: {}",
            HC_SYNC_TAG,
            execution.device.aliasOrName,
            execution.dataType.name,
            cursor
        )
        val error = captureSyncPersistenceFailure {
            execution.session.commit(executionFactory.stateRepository, cursor)
        }
        if (error != null) {
            log.error(
                "{} Error committing Health Connect sync state for device {}, data type {}: {}",
                HC_SYNC_TAG,
                execution.device.aliasOrName,
                execution.dataType.name,
                error.localizedMessage,
                error
            )
        }
        return error
    }
}

internal data class SyncDataTypeContext(
    val device: GBDevice,
    val dataType: HealthConnectDataType,
    val healthConnectClient: HealthConnectClient,
    val metadata: Metadata,
    val grantedPermissions: Set<String>,
    val runContext: SyncRunContext,
    val handler: HealthConnectDataTypeHandler,
    val session: HealthConnectDataTypeHandler.DataTypeSession
) {
    fun toSliceContext(start: Instant, end: Instant) = SyncSliceContext(
        healthConnectClient = healthConnectClient,
        gbDevice = device,
        metadata = metadata,
        sliceStartBoundary = start,
        sliceEndBoundary = end,
        grantedPermissions = grantedPermissions,
        runContext = runContext
    )
}

internal data class DataTypeRunOutcome(
    val recordsByCategory: Map<ReportCategory, Int>,
    val recordsSkipped: Int,
    val checkpoint: Instant,
    val failure: Throwable?
)
