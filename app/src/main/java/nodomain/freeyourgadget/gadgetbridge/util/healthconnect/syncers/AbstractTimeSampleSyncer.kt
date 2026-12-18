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

import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.model.TimeSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.slf4j.Logger
import java.time.ZoneOffset
import kotlin.reflect.KClass

/**
 * A base class for synchronizing generic Gadgetbridge TimeSample samples to Health Connect.
 * This class provides common logic for fetching samples and converting them to records.
 *
 * Note: We need recordClass as an abstract property due to JVM type erasure - generic type
 * information is not available at runtime, so we can't automatically derive TRecord.
 */
internal abstract class AbstractTimeSampleSyncer<TSample : TimeSample, TRecord : Record> : HealthConnectSyncer {
    protected abstract val logger: Logger
    protected abstract val recordClass: KClass<TRecord>
    protected abstract val sampleClass: KClass<TSample>

    protected open val genericMetric: MetricSample.Metric? = null

    internal abstract fun convertSample(
        sample: TSample,
        offset: ZoneOffset,
        metadata: Metadata,
        deviceName: String,
        recordVersion: Long
    ): TRecord?

    protected open fun clientRecordVersionFor(
        sample: TSample,
        syncVersion: Long
    ): Long = syncVersion

    override suspend fun sync(
        slice: SyncSliceContext,
        sampleReader: HealthConnectSampleReader
    ): SyncerStatistics {
        val recordType = RecordType.forGenericRecordClass(recordClass)
        return TimeSeriesSyncPipeline.sync(
            recordType = recordType,
            gbDevice = slice.gbDevice,
            healthConnectClient = slice.healthConnectClient,
            metadata = slice.metadata,
            zoneId = slice.runContext.zoneId,
            sliceStartBoundary = slice.sliceStartBoundary,
            sliceEndBoundary = slice.sliceEndBoundary,
            grantedPermissions = slice.grantedPermissions,
            runContext = slice.runContext,
            logger = logger,
            fetchSamples = {
                val metric = genericMetric
                if (metric == null) {
                    sampleReader.timeSamples(
                        slice.gbDevice,
                        recordType,
                        sampleClass,
                        slice.sliceStartBoundary.toEpochMilli(),
                        slice.sliceEndBoundary.toEpochMilli()
                    )
                } else {
                    sampleReader.genericMetricSamples(
                        slice.gbDevice,
                        metric,
                        sampleClass,
                        slice.sliceStartBoundary.toEpochMilli(),
                        slice.sliceEndBoundary.toEpochMilli()
                    )
                }
            },
            clientRecordVersionFor = ::clientRecordVersionFor,
            convert = ::convertSample
        )
    }
}
