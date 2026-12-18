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

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Volume
import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.*
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant

internal const val HYDRATION_BUCKET_SECONDS = 15L * 60L
private const val HYDRATION_BUCKET_MILLIS = HYDRATION_BUCKET_SECONDS * 1000L

/**
 * Syncs hydration entries to Health Connect, as one [HydrationRecord] for each non-empty
 * 15-minute UTC bucket.
 */
internal object HydrationSyncer : HealthConnectSyncer {
    private val LOG: Logger = LoggerFactory.getLogger(HydrationSyncer::class.java)

    private val recordType = RecordType.HYDRATION
    private const val MAX_VOLUME_ML = 100_000.0

    private data class BucketTotal(
        val startMillis: Long,
        val totalMl: Double
    )

    override suspend fun sync(slice: SyncSliceContext, sampleReader: HealthConnectSampleReader): SyncerStatistics =
        syncWithRunContext(
            slice.healthConnectClient,
            slice.gbDevice,
            slice.metadata,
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
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        grantedPermissions: Set<String>,
        runContext: SyncRunContext,
        sampleReader: HealthConnectSampleReader
    ): SyncerStatistics {
        val deviceName = gbDevice.aliasOrName

        if (recordType.writePermissions.none { it in grantedPermissions }) {
            LOG.info("Skipping ${recordType.displayName} sync for device '$deviceName'; ${recordType.displayName} permission not granted.")
            return SyncerStatistics(
                recordKind = recordType,
                skippedReason = "Missing write permission for ${recordType.displayName}"
            )
        }

        val entries = try {
            sampleReader.hydrationEntries(
                gbDevice,
                sliceStartBoundary.toEpochMilli(),
                sliceEndBoundary.toEpochMilli()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw SyncException(
                kind = SyncFailureKind.DATA_UNAVAILABLE,
                message = "Error fetching ${recordType.displayName} samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.",
                cause = e
            )
        }
        val writeStartMillis = sliceStartBoundary.toEpochMilli()
        val writeEndMillis = sliceEndBoundary.toEpochMilli()
        val relevantEntries = entries.filter { entry ->
            entry.timestamp > writeStartMillis && entry.timestamp <= writeEndMillis
        }
        val latestEntryTimestamp = relevantEntries.maxOfOrNull { it.timestamp }

        if (relevantEntries.isEmpty()) {
            LOG.info("No ${recordType.displayName} samples found by provider for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
            return SyncerStatistics(recordKind = recordType)
        }

        val invalidEntries = relevantEntries.filterNot { it.volumeMl.isFinite() }
        invalidEntries.forEach { entry ->
            LOG.skipOutOfRange(deviceName, "Hydration", entry.volumeMl, "finite")
        }
        val bucketTotals = relevantEntries
            .filter { it.volumeMl.isFinite() }
            .groupBy { hydrationBucketStartMillis(it.timestamp) }
            .toSortedMap()
            .map { (bucketStartMillis, bucketEntries) ->
                BucketTotal(
                    startMillis = bucketStartMillis,
                    totalMl = bucketEntries.sumOf { it.volumeMl }
                )
            }

        val recordVersion = runContext.nextRecordVersion()
        val recordsToInsert = mutableListOf<Record>()
        val clientRecordIdsToDelete = mutableListOf<String>()
        var skippedCount = invalidEntries.size
        var invalidRecords = 0

        for (bucketTotal in bucketTotals) {
            val bucketStart = Instant.ofEpochMilli(bucketTotal.startMillis)
            val bucketEnd = Instant.ofEpochMilli(bucketTotal.startMillis + HYDRATION_BUCKET_MILLIS)
            val recordMetadata = clientRecordMetadata(
                base = metadata,
                kind = recordType,
                idKey = hydrationBucketRecordKey(bucketTotal.startMillis),
                version = recordVersion
            )

            if (!bucketTotal.totalMl.isFinite()) {
                LOG.skipOutOfRange(deviceName, "Hydration", bucketTotal.totalMl, "finite")
                skippedCount++
                continue
            }

            if (bucketTotal.totalMl <= 0) {
                val clientRecordId = recordMetadata.clientRecordId
                if (clientRecordId == null) {
                    skippedCount++
                } else {
                    clientRecordIdsToDelete.add(clientRecordId)
                }
                continue
            }

            if (bucketTotal.totalMl > MAX_VOLUME_ML) {
                LOG.skipOutOfRange(deviceName, "Hydration", bucketTotal.totalMl, "0..$MAX_VOLUME_ML mL")
                skippedCount++
                continue
            }

            recordsToInsert.add(
                HydrationRecord(
                    startTime = bucketStart,
                    startZoneOffset = runContext.zoneId.rules.getOffset(bucketStart),
                    endTime = bucketEnd,
                    endZoneOffset = runContext.zoneId.rules.getOffset(bucketEnd),
                    volume = Volume.milliliters(bucketTotal.totalMl),
                    metadata = recordMetadata
                )
            )
        }

        if (recordsToInsert.isNotEmpty()) {
            LOG.info("Attempting to insert ${recordsToInsert.size} ${recordType.displayName}(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
            invalidRecords = runContext.recordWriter.insertRecords(recordsToInsert, healthConnectClient)
        }

        var recordsDeleted = 0
        if (clientRecordIdsToDelete.isNotEmpty()) {
            LOG.info("Attempting to delete ${clientRecordIdsToDelete.size} ${recordType.displayName}(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
            try {
                recordsDeleted = deleteClientRecordIds(
                    healthConnectClient = healthConnectClient,
                    recordClass = HydrationRecord::class,
                    clientRecordIds = clientRecordIdsToDelete,
                    isMissing = ::isMissingHealthConnectRecordException
                ).size
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                throw SyncException(
                    kind = SyncFailureKind.PERMISSION_DENIED,
                    message = "Missing permission to delete ${recordType.displayName} records for device '$deviceName'.",
                    cause = e
                )
            } catch (e: Exception) {
                if (e.hasCause<SecurityException>()) {
                    throw SyncException(
                        kind = SyncFailureKind.PERMISSION_DENIED,
                        message = "Missing permission to delete ${recordType.displayName} records for device '$deviceName'.",
                        cause = e
                    )
                }
                throw SyncException(
                    kind = SyncFailureKind.WRITE_REJECTED,
                    message = "Error deleting ${recordType.displayName}(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.",
                    cause = e
                )
            }
        }

        LOG.info(
            "Synced {} and deleted {} ${recordType.displayName}(s) for device '{}' for slice {} to {}; skipped {} invalid.",
            recordsToInsert.size - invalidRecords,
            recordsDeleted,
            deviceName,
            sliceStartBoundary,
            sliceEndBoundary,
            invalidRecords
        )
        return SyncerStatistics(
            recordsSynced = recordsToInsert.size - invalidRecords + recordsDeleted,
            recordsSkipped = skippedCount + invalidRecords,
            recordKind = recordType,
            checkpoint = latestEntryTimestamp?.let { Instant.ofEpochMilli(it) }
        )
    }
}

/**
 * Exclusive lower bound that includes a sample exactly at the start of a 15-minute UTC bucket.
 */
internal fun hydrationReplayStartExclusive(
    queryStart: Instant,
    initialStartExclusive: Instant
): Instant {
    val bucketStartMillis = hydrationBucketStartMillis(queryStart.toEpochMilli())
    return maxOf(
        Instant.ofEpochMilli(bucketStartMillis).minusMillis(1),
        initialStartExclusive
    )
}

private fun hydrationBucketStartMillis(timestampMillis: Long): Long =
    Math.floorDiv(timestampMillis, HYDRATION_BUCKET_MILLIS) * HYDRATION_BUCKET_MILLIS

private fun hydrationBucketRecordKey(bucketStartMillis: Long): String =
    "utc-15m:${bucketStartMillis / 1000L}"
