/*  Copyright (C) 2025-2026 Gideon Zenz, Thomas Kuehne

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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Percentage
import nodomain.freeyourgadget.gadgetbridge.model.Spo2Sample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset
import kotlin.reflect.KClass

internal object Spo2Syncer : AbstractTimeSampleSyncer<Spo2Sample, OxygenSaturationRecord>() {
    override val logger: Logger = LoggerFactory.getLogger(Spo2Syncer::class.java)
    override val recordClass: KClass<OxygenSaturationRecord> = OxygenSaturationRecord::class
    override val sampleClass: KClass<Spo2Sample> = Spo2Sample::class


    override fun convertSample(
        sample: Spo2Sample, offset: ZoneOffset, metadata: Metadata, deviceName: String, recordVersion: Long
    ): OxygenSaturationRecord? {
        val spo2AsDouble = sample.spo2.toDouble()

        // 0 means "not measured" in GB (charts filter getSpo2() > 0); exclude it.
        if (spo2AsDouble !in 1.0..100.0 || !spo2AsDouble.isFinite()) {
            logger.skipOutOfRange(deviceName, RecordType.OXYGEN_SATURATION.displayName, spo2AsDouble, "1..100 %")
            return null
        }

        // Create appropriate metadata based on measurement type
        val sampleMetadata = when (sample.type) {
            Spo2Sample.Type.MANUAL -> metadataWithRecordingMethod(metadata, Metadata.RECORDING_METHOD_ACTIVELY_RECORDED)
            Spo2Sample.Type.AUTOMATIC -> metadataWithRecordingMethod(
                metadata,
                Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED
            )
            Spo2Sample.Type.UNKNOWN, null -> metadataWithRecordingMethod(metadata, Metadata.RECORDING_METHOD_UNKNOWN)
        }

        return OxygenSaturationRecord(
            time = Instant.ofEpochMilli(sample.timestamp),
            zoneOffset = offset,
            percentage = Percentage(spo2AsDouble),
            metadata = clientRecordMetadata(
                sampleMetadata,
                RecordType.OXYGEN_SATURATION,
                sample.timestamp,
                recordVersion
            )
        )
    }
}
