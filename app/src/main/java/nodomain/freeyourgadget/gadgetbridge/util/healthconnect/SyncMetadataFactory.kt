/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details. */
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.metadataWithClientRecordNamespace

internal object SyncMetadataFactory {
    internal fun forDataType(device: Device, deviceNamespace: String, dataType: HealthConnectDataType): Metadata =
        metadataWithClientRecordNamespace(baseMetadata(device, dataType), deviceNamespace)

    private fun baseMetadata(device: Device, dataType: HealthConnectDataType): Metadata =
        when (HealthConnectPermissionPolicy.recordingMethod(dataType)) {
            RecordingMethod.AUTOMATIC -> Metadata.autoRecorded(device)
            RecordingMethod.ACTIVELY_RECORDED -> Metadata.activelyRecorded(device)
            RecordingMethod.MANUAL_ENTRY -> Metadata.manualEntry(device)
        }
}
