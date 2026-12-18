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

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HC_SYNC_TAG
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

private val LOG = LoggerFactory.getLogger(HeartRateSyncer::class.java)

private const val MAX_SAMPLES_PER_HEART_RATE_RECORD = 1000

internal object HeartRateSyncer : ActivitySampleSyncer {
    override suspend fun sync(slice: SyncSliceContext, deviceSamples: List<ActivitySample>): SyncerStatistics =
        syncWithRunContext(
            slice.healthConnectClient,
            slice.gbDevice,
            slice.metadata,
            slice.runContext.zoneId,
            slice.sliceStartBoundary,
            slice.sliceEndBoundary,
            slice.grantedPermissions,
            deviceSamples,
            slice.runContext
        )

    private suspend fun syncWithRunContext(
        healthConnectClient: HealthConnectClient,
        gbDevice: GBDevice,
        metadata: Metadata,
        offset: ZoneId,
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        grantedPermissions: Set<String>,
        deviceSamples: List<ActivitySample>,
        runContext: SyncRunContext
    ): SyncerStatistics {

        val deviceName = gbDevice.aliasOrName // Use Gadgetbridge device name for logging

        // 1. Permission Check
        if (HealthPermission.getWritePermission(HeartRateRecord::class) !in grantedPermissions) {
            LOG.info("Skipping Heart Rate sync for device '$deviceName'; HeartRateRecord permission not granted.")
            return SyncerStatistics(
                recordKind = RecordType.HEART_RATE,
                skippedReason = "Missing write permission for HeartRateRecord"
            )
        }

        // 2. Relevant Input Data Check. HC enforces 1..300 bpm; 255 is GB's documented
        // "illegal value" sentinel (ActivitySample.getHeartRate) and lands inside that range.
        val samplesWithinSlice = deviceSamples
            .filter { sample ->
                isWithinSliceWriteRange(
                    Instant.ofEpochSecond(sample.timestamp.toLong()),
                    sliceStartBoundary,
                    sliceEndBoundary
                )
            }
            .sortedBy { it.timestamp }
        var droppedOutOfRange = 0
        val validHRSamples = samplesWithinSlice
            .filter {
                val inRange = it.heartRate in 1..300 && it.heartRate != 255
                // 0 and NOT_MEASURED are common sentinels, not out-of-range measurements.
                if (!inRange && it.heartRate != 0 && it.heartRate != ActivitySample.NOT_MEASURED) {
                    droppedOutOfRange++
                }
                inRange
            }
        if (droppedOutOfRange > 0) {
            LOG.info(
                "$HC_SYNC_TAG Dropped {} out-of-range HeartRate sample(s) for device '{}' in slice {} to {} (HC requires 1..300 bpm, 255 excluded as bad-measurement sentinel).",
                droppedOutOfRange, deviceName, sliceStartBoundary, sliceEndBoundary
            )
        }

        if (validHRSamples.isEmpty()) {
            LOG.info("No valid heart rate samples found for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
            return SyncerStatistics(recordsSkipped = droppedOutOfRange, recordKind = RecordType.HEART_RATE)
        }

        LOG.info("Processing ${validHRSamples.size} valid heart rate samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")

        val heartRateRecordList = mutableListOf<Record>()
        val currentHcSamples = mutableListOf<HeartRateRecord.Sample>()
        val recordVersion = runContext.nextRecordVersion()
        var previousSampleTimestamp: Instant? = null
        var currentUtcDayStart: Instant? = null
        var currentChunkIndex = 0

        fun flushCurrentRecord() {
            if (currentHcSamples.isEmpty()) return
            val utcDayStart = requireNotNull(currentUtcDayStart)
            val record = buildHeartRateRecord(
                samples = currentHcSamples,
                utcDayStart = utcDayStart,
                chunkIndex = currentChunkIndex,
                zoneId = offset,
                metadata = metadata,
                recordVersion = recordVersion
            )
            if (record != null) {
                LOG.debug(
                    "Creating HeartRateRecord for device '{}' from {} to {} with {} samples (UTC day {}, chunk {}).",
                    deviceName,
                    record.startTime,
                    record.endTime,
                    record.samples.size,
                    utcDayStart,
                    currentChunkIndex
                )
                heartRateRecordList.add(record)
            }
            currentHcSamples.clear()
            currentChunkIndex++
        }

        for (gbSample in validHRSamples) {
            val currentSampleTimestamp = Instant.ofEpochSecond(gbSample.timestamp.toLong())

            if (!isWithinSliceWriteRange(currentSampleTimestamp, sliceStartBoundary, sliceEndBoundary)) {
                continue
            }

            val sampleUtcDayStart = currentSampleTimestamp.truncatedTo(ChronoUnit.DAYS)
            if (currentUtcDayStart == null) {
                currentUtcDayStart = sampleUtcDayStart
            } else if (sampleUtcDayStart != currentUtcDayStart) {
                flushCurrentRecord()
                currentUtcDayStart = sampleUtcDayStart
                currentChunkIndex = 0
            }

            if (currentHcSamples.size >= MAX_SAMPLES_PER_HEART_RATE_RECORD) {
                flushCurrentRecord()
            }
            currentHcSamples.add(HeartRateRecord.Sample(currentSampleTimestamp, gbSample.heartRate.toLong()))
            previousSampleTimestamp = currentSampleTimestamp
        }

        if (currentHcSamples.isNotEmpty()) {
            flushCurrentRecord()
        }

        if (heartRateRecordList.isEmpty()) {
            LOG.info("No valid HeartRateRecord(s) created for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary after processing ${validHRSamples.size} samples.")
            return SyncerStatistics(recordKind = RecordType.HEART_RATE)
        }

        LOG.info("Attempting to insert ${heartRateRecordList.size} HeartRateRecord(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        val invalidRecords = runContext.recordWriter.insertRecords(heartRateRecordList, healthConnectClient)

        LOG.info("Successfully inserted ${heartRateRecordList.size - invalidRecords} HeartRateRecord(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary; skipped $invalidRecords invalid.")
        return SyncerStatistics(
            recordsSynced = heartRateRecordList.size - invalidRecords,
            recordsSkipped = droppedOutOfRange + invalidRecords,
            recordKind = RecordType.HEART_RATE,
            checkpoint = previousSampleTimestamp
        )
    }
}

/**
 * Exclusive lower bound that includes a sample exactly at UTC midnight while never moving earlier
 * than the immutable initial synchronization boundary.
 */
internal fun heartRateReplayStartExclusive(
    queryStart: Instant,
    initialStartExclusive: Instant
): Instant = maxOf(
    queryStart.truncatedTo(ChronoUnit.DAYS).minusSeconds(1),
    initialStartExclusive
)

private fun buildHeartRateRecord(
    samples: List<HeartRateRecord.Sample>,
    utcDayStart: Instant,
    chunkIndex: Int,
    zoneId: ZoneId,
    metadata: Metadata,
    recordVersion: Long
): HeartRateRecord? {
    val recordStartTime = samples.first().time
    var recordEndTime = samples.last().time
    if (recordEndTime == recordStartTime) {
        recordEndTime = recordEndTime.plusSeconds(1)
    }
    if (!recordEndTime.isAfter(recordStartTime)) return null

    return HeartRateRecord(
        startTime = recordStartTime,
        startZoneOffset = zoneId.rules.getOffset(recordStartTime),
        endTime = recordEndTime,
        endZoneOffset = zoneId.rules.getOffset(recordEndTime),
        samples = ArrayList(samples),
        metadata = clientRecordMetadata(
            base = metadata,
            kind = RecordType.HEART_RATE,
            idKey = heartRateClientRecordKey(utcDayStart, chunkIndex),
            version = recordVersion
        )
    )
}

private fun heartRateClientRecordKey(utcDayStart: Instant, chunkIndex: Int): String =
    "utc-day:${utcDayStart.epochSecond}:$chunkIndex"
