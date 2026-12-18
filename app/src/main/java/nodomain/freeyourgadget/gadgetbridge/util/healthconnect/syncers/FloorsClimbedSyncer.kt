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
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.*
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId

internal object FloorsClimbedSyncer : HealthConnectSyncer {
    private val LOG: Logger = LoggerFactory.getLogger(FloorsClimbedSyncer::class.java)

    private val recordType = RecordType.FLOORS_CLIMBED
    private const val METERS_PER_FLOOR = 3.0
    private const val MAX_FLOORS = 1_000_000.0

    internal data class ConversionResult(
        val records: List<FloorsClimbedRecord>,
        val skippedCount: Int
    )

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
    ): SyncerStatistics {
        val deviceName = gbDevice.aliasOrName

        if (recordType.writePermissions.none { it in grantedPermissions }) {
            LOG.info("Skipping ${recordType.displayName} sync for device '$deviceName'; ${recordType.displayName} permission not granted.")
            return SyncerStatistics(
                recordKind = recordType,
                skippedReason = "Missing write permission for ${recordType.displayName}"
            )
        }

        val (samples, previousSample) = try {
            val sampleWindow = sampleReader.genericMetricSamplesWithPrevious(
                gbDevice,
                MetricSample.Metric.CUMULATIVE_TOTAL_ASCENT,
                sliceStartBoundary.toEpochMilli(),
                sliceEndBoundary.toEpochMilli()
            )
            sampleWindow.samples to sampleWindow.previous
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw SyncException(
                kind = SyncFailureKind.DATA_UNAVAILABLE,
                message = "Error fetching ${recordType.displayName} samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.",
                cause = e
            )
        }

        val now = runContext.clock.instant()
        val conversion = convertSamples(
            samples,
            metadata,
            offset,
            sliceStartBoundary,
            sliceEndBoundary,
            runContext.nextRecordVersion(),
            deviceName,
            previousSample,
            now
        )

        if (conversion.records.isEmpty()) {
            LOG.info("No valid ${recordType.displayName} samples found for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
            return SyncerStatistics(
                recordsSkipped = conversion.skippedCount,
                recordKind = recordType
            )
        }

        LOG.info("Attempting to insert ${conversion.records.size} ${recordType.displayName} record(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        val invalidRecords = runContext.recordWriter.insertRecords(conversion.records, healthConnectClient)

        val latestCheckpoint = conversion.records.maxOfOrNull { it.endTime }
        LOG.info("Synced ${conversion.records.size - invalidRecords} ${recordType.displayName} record(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary; skipped $invalidRecords invalid.")
        return SyncerStatistics(
            recordsSynced = conversion.records.size - invalidRecords,
            recordsSkipped = conversion.skippedCount + invalidRecords,
            recordKind = recordType,
            checkpoint = latestCheckpoint
        )
    }

    internal fun convertSamples(
        samples: List<GenericMetricSample>,
        metadata: Metadata,
        offset: ZoneId,
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        version: Long,
        deviceName: String,
        previousSample: MetricSample? = null,
        now: Instant
    ): ConversionResult {
        val records = mutableListOf<FloorsClimbedRecord>()
        var skippedCount = 0
        val validPreviousSample = previousSample?.takeIf {
            it.metric == MetricSample.Metric.CUMULATIVE_TOTAL_ASCENT &&
                it.metricScore.isFinite() &&
                it.metricScore >= 0.0
        }
        var previousTimestamp = validPreviousSample?.timestamp
        var previousAscentMeters = validPreviousSample?.metricScore

        val samplesByTimestamp = samples.sortedBy { it.timestamp }
            .groupBy { it.timestamp }
            .values
            .map { it.last() }

        for (sample in samplesByTimestamp) {
            val sampleTimestamp = Instant.ofEpochMilli(sample.timestamp)
            if (!isWithinSliceWriteRange(sampleTimestamp, sliceStartBoundary, sliceEndBoundary)) {
                continue
            }
            if (sample.metric != MetricSample.Metric.CUMULATIVE_TOTAL_ASCENT) {
                skippedCount++
                continue
            }

            val ascentMeters = sample.metricScore
            if (!ascentMeters.isFinite() || ascentMeters < 0.0) {
                LOG.skipOutOfRange(
                    deviceName,
                    "${recordType.displayName} ascent",
                    ascentMeters,
                    "finite and >= 0 m"
                )
                skippedCount++
                continue
            }
            if (now.isBefore(sampleTimestamp)) {
                skippedCount++
                continue
            }

            val previousEntryTimestamp = previousTimestamp
            val rawDelta = previousAscentMeters?.let { ascentMeters - it }
            val counterReset = rawDelta != null && rawDelta < 0.0
            val deltaMeters = if (counterReset) ascentMeters else rawDelta ?: ascentMeters
            previousTimestamp = sample.timestamp
            previousAscentMeters = ascentMeters

            val floors = deltaMeters / METERS_PER_FLOOR
            if (!floors.isFinite() || floors <= 0.0 || floors > MAX_FLOORS) {
                if (floors != 0.0) {
                    LOG.skipOutOfRange(deviceName, recordType.displayName, floors, "(0..$MAX_FLOORS] floors")
                }
                skippedCount++
                continue
            }

            val dayStart = sampleTimestamp.atZone(offset).toLocalDate().atStartOfDay(offset).toInstant()
            val previousStart = previousEntryTimestamp
                ?.let(Instant::ofEpochMilli)
                ?.takeIf { it.isBefore(sampleTimestamp) }
            val startTime = if (counterReset) {
                previousStart
                    ?.takeIf { !it.isBefore(dayStart) }
                    ?: dayStart.takeIf { it.isBefore(sampleTimestamp) }
                    ?: sampleTimestamp.minusSeconds(1)
            } else {
                previousStart
                    ?: dayStart.takeIf { it.isBefore(sampleTimestamp) }
                    ?: sampleTimestamp.minusSeconds(1)
            }
            val recordMetadata =
                genericMetricClientRecordMetadata(metadata, RecordType.FLOORS_CLIMBED, sample.timestamp, version)

            records.add(
                FloorsClimbedRecord(
                    startTime = startTime,
                    startZoneOffset = offset.rules.getOffset(startTime),
                    endTime = sampleTimestamp,
                    endZoneOffset = offset.rules.getOffset(sampleTimestamp),
                    floors = floors,
                    metadata = recordMetadata
                )
            )
        }

        return ConversionResult(records, skippedCount)
    }
}
