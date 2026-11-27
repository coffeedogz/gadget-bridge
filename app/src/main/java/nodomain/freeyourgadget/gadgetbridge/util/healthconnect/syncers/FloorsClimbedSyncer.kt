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
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncException
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId

internal object FloorsClimbedSyncer : HealthConnectSyncer {
    private val LOG: Logger = LoggerFactory.getLogger(FloorsClimbedSyncer::class.java)

    private const val RECORD_TYPE = "FloorsClimbedRecord"
    private const val METERS_PER_FLOOR = 3.0
    private const val MAX_FLOORS = 1_000_000.0

    internal data class ConversionResult(
        val records: List<FloorsClimbedRecord>,
        val skippedCount: Int
    )

    override suspend fun sync(
        healthConnectClient: HealthConnectClient,
        gbDevice: GBDevice,
        metadata: Metadata,
        offset: ZoneId,
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        grantedPermissions: Set<String>
    ): SyncerStatistics {
        val deviceName = gbDevice.aliasOrName

        if (HealthPermission.getWritePermission(FloorsClimbedRecord::class) !in grantedPermissions) {
            LOG.info("Skipping $RECORD_TYPE sync for device '$deviceName'; $RECORD_TYPE permission not granted.")
            return SyncerStatistics(recordType = RECORD_TYPE)
        }

        val (samples, previousSample) = try {
            GBApplication.acquireDbReadOnly().use { db ->
                val provider = gbDevice.deviceCoordinator.getMetricsSampleProvider(gbDevice, db.daoSession)
                if (provider == null) {
                    LOG.info("$RECORD_TYPE sample provider not available for device '$deviceName'.")
                    return SyncerStatistics(recordType = RECORD_TYPE)
                }
                val metric = MetricSample.Metric.DAILY_TOTAL_ASCENT
                provider.getAllSamples(metric, sliceStartBoundary.toEpochMilli(), sliceEndBoundary.toEpochMilli()) to
                    provider.getLatestSampleBefore(metric, sliceStartBoundary.toEpochMilli())
            }
        } catch (e: Exception) {
            throw SyncException(
                "Error fetching $RECORD_TYPE samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.",
                e
            )
        }

        val now = Instant.ofEpochMilli(System.currentTimeMillis())
        val conversion = convertSamples(
            samples,
            metadata,
            offset,
            sliceStartBoundary,
            sliceEndBoundary,
            now.toEpochMilli(),
            deviceName,
            previousSample,
            now
        )

        if (conversion.records.isEmpty()) {
            LOG.info("No valid $RECORD_TYPE samples found for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
            return SyncerStatistics(
                recordsSkipped = conversion.skippedCount,
                recordType = RECORD_TYPE
            )
        }

        LOG.info("Attempting to insert ${conversion.records.size} $RECORD_TYPE record(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        HealthConnectUtils.insertRecords(conversion.records, healthConnectClient)

        val latestRecordTimestamp = conversion.records.maxOfOrNull { it.endTime }
        LOG.info("Synced ${conversion.records.size} $RECORD_TYPE record(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        return SyncerStatistics(
            recordsSynced = conversion.records.size,
            recordsSkipped = conversion.skippedCount,
            recordType = RECORD_TYPE,
            latestRecordTimestamp = latestRecordTimestamp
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
        now: Instant = Instant.now()
    ): ConversionResult {
        val records = mutableListOf<FloorsClimbedRecord>()
        var skippedCount = 0
        var previousTimestamp = previousSample?.timestamp
        var previousAscentMeters = previousSample?.metricScore

        val samplesByTimestamp = samples.sortedBy { it.timestamp }
            .groupBy { it.timestamp }
            .values
            .map { it.last() }

        for (sample in samplesByTimestamp) {
            val sampleTimestamp = Instant.ofEpochMilli(sample.timestamp)
            val previousEntryTimestamp = previousTimestamp
            val deltaMeters = previousAscentMeters?.let { sample.metricScore - it }?.let { delta ->
                if (delta < 0.0) sample.metricScore else delta
            } ?: sample.metricScore
            previousTimestamp = sample.timestamp
            previousAscentMeters = sample.metricScore

            if (!isWithinSliceWriteRange(sampleTimestamp, sliceStartBoundary, sliceEndBoundary)) {
                continue
            }

            val floors = deltaMeters / METERS_PER_FLOOR
            if (!floors.isFinite() || floors <= 0.0 || floors > MAX_FLOORS) {
                LOG.skipOutOfRange(deviceName, "FloorsClimbed", floors, "(0..$MAX_FLOORS] floors")
                skippedCount++
                continue
            }

            val dayStart = sampleTimestamp.atZone(offset).toLocalDate().atStartOfDay(offset).toInstant()
            val startTime = previousEntryTimestamp
                ?.let(Instant::ofEpochMilli)
                ?.takeIf { it.isBefore(sampleTimestamp) }
                ?: dayStart.takeIf { it.isBefore(sampleTimestamp) }
                ?: sampleTimestamp.minusSeconds(1)
            if (!startTime.isBefore(sampleTimestamp) || now.isBefore(sampleTimestamp)) {
                skippedCount++
                continue
            }
            val recordMetadata = clientRecordMetadata(metadata, "floors", sample.timestamp, version)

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
