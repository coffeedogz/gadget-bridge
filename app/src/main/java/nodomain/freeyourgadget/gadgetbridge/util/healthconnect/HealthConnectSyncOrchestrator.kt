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
import androidx.health.connect.client.records.metadata.Device
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import org.slf4j.LoggerFactory

/** Coordinates device/category/slice iteration; record conversion remains in each syncer. */
internal class HealthConnectSyncOrchestrator(
    private val syncServices: HealthConnectSyncServices,
    executionFactory: HealthConnectDataTypeExecutionFactory
) {
    private val LOG = LoggerFactory.getLogger(HealthConnectSyncOrchestrator::class.java)
    private val dataTypeExecutor = HealthConnectDataTypeExecutor(
        executionFactory = executionFactory,
        stringProvider = syncServices.stringProvider
    )

    internal suspend fun sync(
        selectedDevices: Set<String>,
        healthConnectClient: HealthConnectClient,
        statusReporter: HealthConnectSyncStatusReporter,
        grantedPermissions: Set<String>,
        runContext: SyncRunContext
    ): SyncRunResult {
        val selectedDeviceList = selectedDevices.toList()
        val dataTypeResults = mutableListOf<DataTypeRunResult>()
        for (address in selectedDeviceList) {
            currentCoroutineContext().ensureActive()
            dataTypeResults.addAll(
                syncDevice(
                    address = address,
                    healthConnectClient = healthConnectClient,
                    statusReporter = statusReporter,
                    grantedPermissions = grantedPermissions,
                    runContext = runContext
                )
            )
        }
        val statistics = SyncRunResult(dataTypeResults.toList())
        if (statistics.dataTypesProcessed == 0 && statistics.dataTypesSkipped > 0) {
            LOG.info(
                "{} Health Connect sync completed. No data was available to sync. {} data types were skipped (no data in Gadgetbridge database or no permission).",
                HC_SYNC_TAG,
                statistics.dataTypesSkipped
            )
        } else {
            LOG.info(
                "{} Health Connect sync completed. Processed: {}, Skipped: {}",
                HC_SYNC_TAG,
                statistics.dataTypesProcessed,
                statistics.dataTypesSkipped
            )
        }

        LOG.info(
            "{} Sync statistics - Status: {}, Processed: {}, Skipped data types: {}, Skipped records: {}, Errors: {}, Records by type: {}",
            HC_SYNC_TAG,
            statistics.status,
            statistics.dataTypesProcessed,
            statistics.dataTypesSkipped,
            statistics.recordsSkipped,
            statistics.failedResults.size,
            statistics.recordsByCategory
        )
        return statistics
    }

    private suspend fun syncDevice(
        address: String,
        healthConnectClient: HealthConnectClient,
        statusReporter: HealthConnectSyncStatusReporter,
        grantedPermissions: Set<String>,
        runContext: SyncRunContext
    ): List<DataTypeRunResult> {
        val device = syncServices.deviceLookup.findByAddress(address)
            ?: return skippedResults(address, HealthConnectDataType.entries, DataTypeSkipReason.DEVICE_NOT_FOUND)
                .also { LOG.error("{} Device for address {} not found during sync", HC_SYNC_TAG, address) }
        val healthConnectDevice = healthConnectDevice(device)
        val results = mutableListOf<DataTypeRunResult>()

        for (dataType in HealthConnectDataType.entries) {
            currentCoroutineContext().ensureActive()
            results.add(
                dataTypeExecutor.execute(
                    address = address,
                    device = device,
                    healthConnectDevice = healthConnectDevice,
                    dataType = dataType,
                    healthConnectClient = healthConnectClient,
                    statusReporter = statusReporter,
                    grantedPermissions = grantedPermissions,
                    runContext = runContext
                )
            )
        }
        return results
    }

    internal suspend fun healthConnectDevice(device: GBDevice): Device {
        val coordinator = device.deviceCoordinator
        val manufacturer = coordinator.manufacturer
        val deviceName = syncServices.stringProvider.getString(coordinator.deviceNameResource)
            .let { name ->
                if (name.startsWith(manufacturer) && name != manufacturer) {
                    name.removePrefix(manufacturer).trim()
                } else {
                    name
                }
            }
        val databaseId = syncServices.deviceLookup.databaseId(device)
        val modelName = if (databaseId != null) "$deviceName [$databaseId]" else deviceName
        val type = when (coordinator.getDeviceKind(device)) {
            DeviceCoordinator.DeviceKind.WATCH -> Device.TYPE_WATCH
            DeviceCoordinator.DeviceKind.PHONE -> Device.TYPE_PHONE
            DeviceCoordinator.DeviceKind.SCALE -> Device.TYPE_SCALE
            DeviceCoordinator.DeviceKind.RING -> Device.TYPE_RING
            DeviceCoordinator.DeviceKind.HEAD_MOUNTED -> Device.TYPE_HEAD_MOUNTED
            DeviceCoordinator.DeviceKind.FITNESS_BAND -> Device.TYPE_FITNESS_BAND
            DeviceCoordinator.DeviceKind.CHEST_STRAP -> Device.TYPE_CHEST_STRAP
            DeviceCoordinator.DeviceKind.SMART_DISPLAY -> Device.TYPE_SMART_DISPLAY
            else -> Device.TYPE_UNKNOWN
        }
        return Device(type = type, manufacturer = manufacturer, model = modelName)
    }


    private fun skippedResults(
        address: String,
        dataTypes: Iterable<HealthConnectDataType>,
        reason: DataTypeSkipReason
    ): List<DataTypeRunResult> = dataTypes.map { DataTypeRunResult.skipped(address, it, reason) }

}
