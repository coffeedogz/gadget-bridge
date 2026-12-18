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

internal fun interface HealthConnectSyncRangeResolver {
    suspend fun resolve(
        device: GBDevice,
        dataType: HealthConnectDataType,
        runContext: SyncRunContext
    ): SyncRangeResolution
}

internal data class StartedDataTypeSession(
    val handler: HealthConnectDataTypeHandler,
    val session: HealthConnectDataTypeHandler.DataTypeSession
)

internal fun interface HealthConnectDataTypeSessionProvider {
    suspend fun start(
        dataType: HealthConnectDataType,
        device: GBDevice,
        repository: HealthConnectSyncStateRepository
    ): StartedDataTypeSession
}

internal class HealthConnectDataTypeExecutionFactory(
    internal val stateRepository: HealthConnectSyncStateRepository,
    private val rangeResolver: HealthConnectSyncRangeResolver,
    private val sessionProvider: HealthConnectDataTypeSessionProvider
) {
    internal suspend fun resolveRange(
        device: GBDevice,
        dataType: HealthConnectDataType,
        runContext: SyncRunContext
    ): SyncRangeResolution = rangeResolver.resolve(device, dataType, runContext)

    internal suspend fun startSession(
        dataType: HealthConnectDataType,
        device: GBDevice
    ): StartedDataTypeSession = sessionProvider.start(dataType, device, stateRepository)
}