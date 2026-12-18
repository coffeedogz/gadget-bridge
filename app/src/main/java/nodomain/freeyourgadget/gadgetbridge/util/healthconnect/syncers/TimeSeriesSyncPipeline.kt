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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.TimeSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectRecordWriter
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncException
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncFailureKind
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import org.slf4j.Logger
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

internal fun <T : TimeSample> samplesWithinWriteRange(
    samples: List<T>, sliceStartBoundary: Instant, sliceEndBoundary: Instant
): List<T> = samples.filter {
    isWithinSliceWriteRange(Instant.ofEpochMilli(it.timestamp), sliceStartBoundary, sliceEndBoundary)
}

/** Shared fetch, range-validation, conversion, insertion, and statistics lifecycle for time series. */
internal object TimeSeriesSyncPipeline {
    internal suspend fun <TSample : TimeSample, TRecord : Record> sync(
        recordType: RecordType,
        gbDevice: GBDevice,
        healthConnectClient: HealthConnectClient,
        metadata: Metadata,
        zoneId: ZoneId,
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        grantedPermissions: Set<String>,
        runContext: SyncRunContext,
        logger: Logger,
        fetchSamples: suspend () -> List<TSample>,
        clientRecordVersionFor: (TSample, Long) -> Long = { _, syncVersion -> syncVersion },
        convert: (TSample, ZoneOffset, Metadata, String, Long) -> TRecord?
    ): SyncerStatistics {
        val recordTypeName = recordType.displayName
        val deviceName = gbDevice.aliasOrName
        if (recordType.writePermissions.none { it in grantedPermissions }) {
            logger.info("Skipping $recordTypeName sync for device '$deviceName'; $recordTypeName permission not granted.")
            return SyncerStatistics(
                recordKind = recordType,
                skippedReason = "Missing write permission for $recordTypeName"
            )
        }

        val samples = try {
            fetchSamples()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw SyncException(
                kind = SyncFailureKind.DATA_UNAVAILABLE,
                message = "Error fetching $recordTypeName samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.",
                cause = e
            )
        }
        if (samples.isEmpty()) {
            logger.info("No $recordTypeName samples found by provider for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
            return SyncerStatistics(recordKind = recordType)
        }

        val relevantSamples = samplesWithinWriteRange(samples, sliceStartBoundary, sliceEndBoundary)
        if (relevantSamples.size != samples.size) {
            logger.trace(
                "Skipped {} sample(s) outside the write range ({} - {}].",
                samples.size - relevantSamples.size,
                sliceStartBoundary,
                sliceEndBoundary
            )
        }

        var skippedCount = 0
        var latestSyncedTimestamp: Instant? = null
        val syncVersion = runContext.nextRecordVersion()
        val recordsToInsert = relevantSamples.mapNotNull { sample ->
            val timestamp = Instant.ofEpochMilli(sample.timestamp)
            convert(
                sample,
                zoneId.rules.getOffset(timestamp),
                metadata,
                deviceName,
                clientRecordVersionFor(sample, syncVersion)
            )?.also {
                if (latestSyncedTimestamp == null || timestamp.isAfter(latestSyncedTimestamp)) {
                    latestSyncedTimestamp = timestamp
                }
            } ?: run {
                skippedCount++
                null
            }
        }

        if (recordsToInsert.isEmpty()) {
            logger.info("No valid $recordTypeName records to insert for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary after processing samples.")
            return SyncerStatistics(recordsSkipped = skippedCount, recordKind = recordType)
        }

        // Multiple providers can yield the same client identity (notably generic VO2 max and a
        // workout summary at the same timestamp). Health Connect keeps one version, so count the
        // same deduplicated set the record writer actually inserts.
        val uniqueRecords = HealthConnectRecordWriter.deduplicateClientRecords(recordsToInsert)
        logger.info("Attempting to insert ${uniqueRecords.size} $recordTypeName(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        val invalidRecords = runContext.recordWriter.insertRecords(uniqueRecords, healthConnectClient)
        logger.info("Successfully inserted ${uniqueRecords.size - invalidRecords} $recordTypeName(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary; skipped $invalidRecords invalid.")
        return SyncerStatistics(
            recordsSynced = uniqueRecords.size - invalidRecords,
            recordsSkipped = skippedCount + invalidRecords,
            recordKind = recordType,
            checkpoint = latestSyncedTimestamp
        )
    }
}
