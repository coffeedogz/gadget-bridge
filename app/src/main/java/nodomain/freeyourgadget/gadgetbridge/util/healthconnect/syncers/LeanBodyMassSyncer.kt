/*  Copyright (C) 2026 Thomas Kuehne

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

import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

internal object LeanBodyMassSyncer : HealthConnectSyncer {
    private val logger: Logger = LoggerFactory.getLogger(LeanBodyMassSyncer::class.java)

    private const val MAX_LEAN_BODY_MASS_KG = 1000.0

    internal data class ConversionResult(
        val records: List<LeanBodyMassRecord>,
        val skippedCount: Int
    )

    override suspend fun sync(slice: SyncSliceContext, sampleReader: HealthConnectSampleReader): SyncerStatistics =
        GenericMetricSyncPipeline.sync(
            slice = slice,
            sampleReader = sampleReader,
        recordClass = LeanBodyMassRecord::class,
        metric = MetricSample.Metric.GENERIC_LEAN_BODY_MASS,
        logger = logger,
            convert = ::convertSample
        )

    internal fun convertSamples(
        samples: List<GenericMetricSample>,
        metadata: Metadata,
        offset: ZoneId,
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        version: Long,
        deviceName: String
    ): ConversionResult {
        val records = mutableListOf<LeanBodyMassRecord>()
        var skippedCount = 0

        samplesWithinWriteRange(samples, sliceStartBoundary, sliceEndBoundary).forEach { sample ->
            val record = convertSample(
                sample = sample,
                offset = offset.rules.getOffset(Instant.ofEpochMilli(sample.timestamp)),
                metadata = metadata,
                deviceName = deviceName,
                version = version
            )
            if (record == null) {
                skippedCount++
            } else {
                records.add(record)
            }
        }

        return ConversionResult(records, skippedCount)
    }

    internal fun convertSample(
        sample: GenericMetricSample,
        offset: ZoneOffset,
        metadata: Metadata,
        deviceName: String,
        version: Long
    ): LeanBodyMassRecord? {
        if (sample.metric != MetricSample.Metric.GENERIC_LEAN_BODY_MASS) {
            return null
        }

        val leanBodyMassKg = sample.metricScore
        if (leanBodyMassKg <= 0.0 || leanBodyMassKg > MAX_LEAN_BODY_MASS_KG || !leanBodyMassKg.isFinite()) {
            logger.skipOutOfRange(
                deviceName,
                RecordType.LEAN_BODY_MASS.displayName,
                leanBodyMassKg,
                ">0..$MAX_LEAN_BODY_MASS_KG kg"
            )
            return null
        }

        return LeanBodyMassRecord(
            time = Instant.ofEpochMilli(sample.timestamp),
            zoneOffset = offset,
            mass = Mass.kilograms(leanBodyMassKg),
            metadata = genericMetricClientRecordMetadata(metadata, RecordType.LEAN_BODY_MASS, sample.timestamp, version)
        )
    }
}
