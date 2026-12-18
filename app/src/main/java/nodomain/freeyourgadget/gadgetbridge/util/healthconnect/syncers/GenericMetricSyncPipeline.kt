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
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import org.slf4j.Logger
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.reflect.KClass

/** Shared fetch, validation-window, write, and statistics lifecycle for generic metric records. */
internal object GenericMetricSyncPipeline {
    internal suspend fun <TRecord : Record> sync(
        slice: SyncSliceContext,
        sampleReader: HealthConnectSampleReader,
        recordClass: KClass<TRecord>,
        metric: MetricSample.Metric,
        logger: Logger,
        convert: (GenericMetricSample, ZoneOffset, Metadata, String, Long) -> TRecord?
    ): SyncerStatistics = sync(
        recordClass = recordClass,
        metric = metric,
        gbDevice = slice.gbDevice,
        healthConnectClient = slice.healthConnectClient,
        metadata = slice.metadata,
        zoneId = slice.runContext.zoneId,
        sliceStartBoundary = slice.sliceStartBoundary,
        sliceEndBoundary = slice.sliceEndBoundary,
        grantedPermissions = slice.grantedPermissions,
        runContext = slice.runContext,
        sampleReader = sampleReader,
        logger = logger,
        convert = convert
    )

    internal suspend fun <TRecord : Record> sync(
        recordClass: KClass<TRecord>,
        metric: MetricSample.Metric,
        gbDevice: GBDevice,
        healthConnectClient: HealthConnectClient,
        metadata: Metadata,
        zoneId: ZoneId,
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        grantedPermissions: Set<String>,
        runContext: SyncRunContext,
        sampleReader: HealthConnectSampleReader,
        logger: Logger,
        convert: (GenericMetricSample, ZoneOffset, Metadata, String, Long) -> TRecord?
    ): SyncerStatistics {
        val recordType = RecordType.forGenericRecordClass(recordClass)
        return TimeSeriesSyncPipeline.sync(
            recordType = recordType,
            gbDevice = gbDevice,
            healthConnectClient = healthConnectClient,
            metadata = metadata,
            zoneId = zoneId,
            sliceStartBoundary = sliceStartBoundary,
            sliceEndBoundary = sliceEndBoundary,
            grantedPermissions = grantedPermissions,
            runContext = runContext,
            logger = logger,
            fetchSamples = {
                sampleReader.genericMetricSamples(
                    gbDevice,
                    metric,
                    GenericMetricSample::class,
                    sliceStartBoundary.toEpochMilli(),
                    sliceEndBoundary.toEpochMilli()
                )
            },
            convert = convert
        )
    }
}
