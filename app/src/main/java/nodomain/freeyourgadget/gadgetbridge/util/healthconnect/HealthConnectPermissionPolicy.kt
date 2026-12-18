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

/** Registry-backed Health Connect permission and recording metadata policy. */
object HealthConnectPermissionPolicy {
    private val cachedRequiredHealthConnectPermissions by lazy {
        HealthConnectDataType.entries.flatMap(::requiredPermissions).toSet()
    }

    internal fun requiredPermissions(dataType: HealthConnectDataType): Set<String> =
        HealthConnectDataTypeRegistry.definition(dataType).requiredPermissions

    internal fun recordingMethod(dataType: HealthConnectDataType): RecordingMethod =
        HealthConnectDataTypeRegistry.definition(dataType).recordingMethod

    @JvmStatic
    fun getRequiredHealthConnectPermissions(): Set<String> = cachedRequiredHealthConnectPermissions
}
