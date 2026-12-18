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

import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.model.RespiratoryRateSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset
import kotlin.reflect.KClass

internal object RespiratoryRateSyncer : AbstractTimeSampleSyncer<RespiratoryRateSample, RespiratoryRateRecord>() {
    override val logger: Logger = LoggerFactory.getLogger(RespiratoryRateSyncer::class.java)
    override val recordClass: KClass<RespiratoryRateRecord> = RespiratoryRateRecord::class
    override val sampleClass: KClass<RespiratoryRateSample> = RespiratoryRateSample::class


    override fun convertSample(
        sample: RespiratoryRateSample, offset: ZoneOffset, metadata: Metadata, deviceName: String, recordVersion: Long
    ): RespiratoryRateRecord? {
        val rate = sample.respiratoryRate.toDouble()
        if (rate <= 0.0 || rate > 1000.0 || !rate.isFinite()) {
            logger.skipOutOfRange(deviceName, RecordType.RESPIRATORY_RATE.displayName, rate, ">0..1000 breaths/min")
            return null
        }

        return RespiratoryRateRecord(
            time = Instant.ofEpochMilli(sample.timestamp),
            zoneOffset = offset,
            rate = rate,
            metadata = clientRecordMetadata(metadata, RecordType.RESPIRATORY_RATE, sample.timestamp, recordVersion)
        )
    }
}
