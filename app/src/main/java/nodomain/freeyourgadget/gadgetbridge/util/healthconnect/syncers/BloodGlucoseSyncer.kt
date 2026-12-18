/*  Copyright (C) 2026 José Rebelo, Thomas Kuehne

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

import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.BloodGlucose
import nodomain.freeyourgadget.gadgetbridge.entities.GlucoseSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset
import kotlin.reflect.KClass

internal object BloodGlucoseSyncer : AbstractTimeSampleSyncer<GlucoseSample, BloodGlucoseRecord>() {
    override val logger: Logger = LoggerFactory.getLogger(BloodGlucoseSyncer::class.java)
    override val recordClass: KClass<BloodGlucoseRecord> = BloodGlucoseRecord::class
    override val sampleClass: KClass<GlucoseSample> = GlucoseSample::class


    override fun convertSample(
        sample: GlucoseSample,
        offset: ZoneOffset,
        metadata: Metadata,
        deviceName: String,
        recordVersion: Long
    ): BloodGlucoseRecord? {
        // HC's BloodGlucoseRecord caps level at 50 mmol/L = 900.0 mg/dL (HC uses factor 18.0 and not 18.0182)
        val mgDl = sample.valueMgDl
        if (!mgDl.isFinite() || mgDl !in 0.0..900.0) {
            logger.skipOutOfRange(deviceName, RecordType.BLOOD_GLUCOSE.displayName, "$mgDl mg/dL", "0..900.91 mg/dL (50 mmol/L)")
            return null
        }
        return BloodGlucoseRecord(
            time = Instant.ofEpochMilli(sample.timestamp),
            zoneOffset = offset,
            level = BloodGlucose.milligramsPerDeciliter(mgDl),
            metadata = clientRecordMetadata(metadata, RecordType.BLOOD_GLUCOSE, sample.timestamp, recordVersion)
        )
    }
}
