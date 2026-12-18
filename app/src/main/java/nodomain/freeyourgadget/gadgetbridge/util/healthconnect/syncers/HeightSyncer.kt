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

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

internal object HeightSyncer : HealthConnectSyncer {
    private val logger: Logger = LoggerFactory.getLogger(HeightSyncer::class.java)

    private const val MAX_HEIGHT_METERS = 3.0

    override suspend fun sync(slice: SyncSliceContext, sampleReader: HealthConnectSampleReader): SyncerStatistics =
        syncWithRunContext(
            slice.healthConnectClient,
            slice.gbDevice,
            slice.metadata,
            slice.runContext.zoneId,
            slice.sliceStartBoundary,
            slice.sliceEndBoundary,
            slice.grantedPermissions,
            slice.runContext,
            sampleReader
        )

    private suspend fun syncWithRunContext(
        healthConnectClient: HealthConnectClient,
        gbDevice: GBDevice,
        metadata: Metadata,
        offset: ZoneId,
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        grantedPermissions: Set<String>,
        runContext: SyncRunContext,
        sampleReader: HealthConnectSampleReader
    ): SyncerStatistics = GenericMetricSyncPipeline.sync(
        recordClass = HeightRecord::class,
        metric = MetricSample.Metric.GENERIC_USER_HEIGHT,
        gbDevice = gbDevice,
        healthConnectClient = healthConnectClient,
        metadata = metadata,
        zoneId = offset,
        sliceStartBoundary = sliceStartBoundary,
        sliceEndBoundary = sliceEndBoundary,
        grantedPermissions = grantedPermissions,
        runContext = runContext,
        sampleReader = sampleReader,
        logger = logger,
        convert = { sample, sampleOffset, baseMetadata, deviceName, version ->
            convertSample(sample, sampleOffset, baseMetadata, deviceName, version)
        }
    )

    internal fun convertSample(
        sample: GenericMetricSample,
        offset: ZoneOffset,
        metadata: Metadata,
        deviceName: String,
        version: Long
    ): HeightRecord? {
        if (sample.metric != MetricSample.Metric.GENERIC_USER_HEIGHT) {
            return null
        }

        val heightMeters = sample.metricScore
        if (heightMeters <= 0.0 || heightMeters > MAX_HEIGHT_METERS || !heightMeters.isFinite()) {
            logger.skipOutOfRange(deviceName, RecordType.HEIGHT.displayName, heightMeters, ">0..$MAX_HEIGHT_METERS m")
            return null
        }

        return HeightRecord(
            time = Instant.ofEpochMilli(sample.timestamp),
            zoneOffset = offset,
            height = Length.meters(heightMeters),
            metadata = genericMetricClientRecordMetadata(metadata, RecordType.HEIGHT, sample.timestamp, version)
        )
    }
}
