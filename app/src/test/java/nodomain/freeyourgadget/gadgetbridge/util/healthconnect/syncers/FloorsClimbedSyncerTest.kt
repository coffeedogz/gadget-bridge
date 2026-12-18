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
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectDataType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectPermissionPolicy
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.Instant
import java.time.ZoneId

class FloorsClimbedSyncerTest {
    private val zoneId = ZoneId.of("UTC")
    private val deviceNamespace = "5b8f29f6-4d82-4c87-87c7-241ca645f42a"
    private val metadata = metadataWithClientRecordNamespace(
        Metadata.autoRecorded(Device(type = Device.TYPE_WATCH, manufacturer = "Acme", model = "Peak")),
        deviceNamespace
    )

    private fun sample(
        timestamp: String,
        ascentMeters: Double,
        metric: MetricSample.Metric = MetricSample.Metric.CUMULATIVE_TOTAL_ASCENT
    ): GenericMetricSample =
        GenericMetricSample().apply {
            this.timestamp = Instant.parse(timestamp).toEpochMilli()
            setMetric(metric, ascentMeters)
        }

    private fun convert(
        vararg samples: GenericMetricSample,
        previousSample: GenericMetricSample? = null,
        zone: ZoneId = zoneId,
        sliceStart: Instant = Instant.parse("2024-01-01T00:00:00Z"),
        sliceEnd: Instant = Instant.parse("2024-01-10T00:00:00Z"),
        version: Long = 1_700_000_000_000L,
        now: Instant = Instant.parse("2024-12-31T23:59:59Z")
    ): FloorsClimbedSyncer.ConversionResult = FloorsClimbedSyncer.convertSamples(
        samples = samples.toList(),
        metadata = metadata,
        offset = zone,
        sliceStartBoundary = sliceStart,
        sliceEndBoundary = sliceEnd,
        version = version,
        deviceName = "test-device",
        previousSample = previousSample,
        now = now
    )

    @Test
    fun convertsMetersToFloors() {
        val result = convert(
            sample("2024-01-01T09:00:00Z", 15.0),
            sample("2024-01-02T09:00:00Z", 45.0)
        )

        assertEquals(2, result.records.size)
        assertEquals(5.0, result.records[0].floors, 0.0)
        assertEquals(10.0, result.records[1].floors, 0.0)
    }

    @Test
    fun skipsZeroAndAcceptsMaximumFloors() {
        val result = convert(
            sample("2024-01-01T09:00:00Z", 0.0),
            sample("2024-01-02T09:00:00Z", 3_000_000.0)
        )

        assertEquals(1, result.records.size)
        assertEquals(1_000_000.0, result.records.single().floors, 0.0)
        assertEquals(1, result.skippedCount)
    }

    @Test
    fun skipsZeroFloorDeltaButPreservesPositiveFraction() {
        val result = convert(
            sample("2024-01-01T10:00:00Z", 3.0),
            sample("2024-01-01T11:00:00Z", 3.3),
            previousSample = sample("2024-01-01T09:00:00Z", 3.0)
        )

        assertEquals(1, result.records.size)
        assertEquals(0.1, result.records.single().floors, 1e-12)
        assertEquals(1, result.skippedCount)
        assertEquals(Instant.parse("2024-01-01T11:00:00Z"), result.records.single().endTime)
    }

    @Test
    fun createsOneDeltaRecordForEveryEntry() {
        val result = convert(
            sample("2024-01-01T09:00:00Z", 10.0),
            sample("2024-01-01T14:00:00Z", 25.0),
            sample("2024-01-01T20:00:00Z", 45.0)
        )

        assertEquals(3, result.records.size)
        assertEquals(10.0 / 3.0, result.records[0].floors, 0.0)
        assertEquals(5.0, result.records[1].floors, 0.0)
        assertEquals(20.0 / 3.0, result.records[2].floors, 0.0)
        assertEquals(3, result.records.map { it.metadata.clientRecordId }.toSet().size)
        assertEquals(Instant.parse("2024-01-01T09:00:00Z"), result.records[0].endTime)
        assertEquals(Instant.parse("2024-01-01T09:00:00Z"), result.records[1].startTime)
        assertEquals(Instant.parse("2024-01-01T14:00:00Z"), result.records[2].startTime)
        assertEquals(Instant.parse("2024-01-01T20:00:00Z"), result.records[2].endTime)
    }

    @Test
    fun coalescesDuplicateTimestampsBeforeCreatingRecords() {
        val duplicateTimestamp = "2024-01-01T09:00:00Z"
        val result = convert(
            sample(duplicateTimestamp, 9.0),
            sample(duplicateTimestamp, 15.0),
            sample("2024-01-01T10:00:00Z", 21.0)
        )

        assertEquals(2, result.records.size)
        assertEquals(5.0, result.records[0].floors, 0.0)
        assertEquals(2.0, result.records[1].floors, 0.0)
        assertEquals(2, result.records.map { it.metadata.clientRecordId }.toSet().size)
        assertEquals(Instant.parse(duplicateTimestamp), result.records[0].endTime)
        assertEquals(result.records[0].endTime, result.records[1].startTime)
        assertTrue(result.records[0].startTime.isBefore(result.records[0].endTime))
    }

    @Test
    fun clampsFutureSamples() {
        val now = Instant.parse("2024-01-01T11:00:00Z")
        val result = convert(
            sample("2024-01-01T12:00:00Z", 6.0),
            previousSample = sample("2024-01-01T09:00:00Z", 3.0),
            now = now
        )

        assertEquals(0, result.records.size)
        assertEquals(1, result.skippedCount)
    }

    @Test
    fun skipsFutureSampleWhenItsIntervalWouldStartAfterNow() {
        val now = Instant.parse("2024-01-01T23:00:00Z")
        val result = convert(
            sample("2024-01-02T00:00:00Z", 3.0),
            now = now
        )

        assertTrue(result.records.isEmpty())
        assertEquals(1, result.skippedCount)
    }

    @Test
    fun usesCurrentValueWhenAscentCounterResets() {
        val result = convert(
            sample("2024-01-01T09:00:00Z", 15.0),
            sample("2024-01-01T10:00:00Z", 24.0),
            previousSample = sample("2024-01-01T08:00:00Z", 100.0)
        )

        assertEquals(2, result.records.size)
        assertEquals(5.0, result.records[0].floors, 0.0)
        assertEquals(3.0, result.records[1].floors, 0.0)
    }

    @Test
    fun clampsCounterResetStartToLocalDayWithoutLosingSameDayStart() {
        val midnightReset = convert(
            sample("2024-01-01T23:00:00Z", 100.0),
            sample("2024-01-02T00:10:00Z", 6.0)
        )
        val sameDayReset = convert(
            sample("2024-01-01T10:00:00Z", 6.0),
            previousSample = sample("2024-01-01T09:00:00Z", 100.0)
        )

        assertEquals(Instant.parse("2024-01-02T00:00:00Z"), midnightReset.records[1].startTime)
        assertEquals(2.0, midnightReset.records[1].floors, 0.0)
        assertEquals(Instant.parse("2024-01-01T09:00:00Z"), sameDayReset.records.single().startTime)
    }

    @Test
    fun usesPreviousSliceEntryAsBaselineWithoutReemittingIt() {
        val boundarySample = sample("2024-01-01T09:00:00Z", 10.0)
        val result = convert(
            sample("2024-01-01T11:00:00Z", 25.0),
            previousSample = boundarySample,
            sliceStart = Instant.parse("2024-01-01T09:00:00Z"),
            sliceEnd = Instant.parse("2024-01-01T12:00:00Z")
        )

        assertEquals(1, result.records.size)
        assertEquals(5.0, result.records.single().floors, 0.0)
        assertEquals(boundarySample.timestamp, result.records.single().startTime.toEpochMilli())
        assertEquals(Instant.parse("2024-01-01T11:00:00Z"), result.records.single().endTime)
    }

    @Test
    fun usesPreviousEntryAsIntervalStartAcrossLocalMidnight() {
        val deviceZone = ZoneId.of("America/Los_Angeles")
        val result = convert(
            sample("2024-01-02T07:30:00Z", 9.0),
            sample("2024-01-02T08:30:00Z", 12.0),
            zone = deviceZone
        )

        assertEquals(2, result.records.size)
        assertEquals(Instant.parse("2024-01-01T08:00:00Z"), result.records[0].startTime)
        assertEquals(Instant.parse("2024-01-02T07:30:00Z"), result.records[1].startTime)
    }

    @Test
    fun filtersSliceStartExclusivelyAndSliceEndInclusively() {
        val result = convert(
            sample("2024-01-01T09:00:00Z", 10.0),
            sample("2024-01-01T11:00:00Z", 15.0),
            sample("2024-01-01T11:01:00Z", 30.0),
            previousSample = sample("2024-01-01T09:00:00Z", 10.0),
            sliceStart = Instant.parse("2024-01-01T09:00:00Z"),
            sliceEnd = Instant.parse("2024-01-01T11:00:00Z")
        )

        assertEquals(1, result.records.size)
        assertEquals(5.0 / 3.0, result.records.single().floors, 0.0)
        assertEquals(Instant.parse("2024-01-01T11:00:00Z"), result.records.single().endTime)
    }

    @Test
    fun createsValidIntervalWhenSampleIsAtDayStart() {
        val result = convert(
            sample("2024-01-01T00:00:00Z", 3.0),
            sliceStart = Instant.parse("2023-12-31T23:59:00Z"),
            sliceEnd = Instant.parse("2024-01-01T00:01:00Z")
        )

        assertEquals(Instant.parse("2023-12-31T23:59:59Z"), result.records.single().startTime)
        assertEquals(Instant.parse("2024-01-01T00:00:00Z"), result.records.single().endTime)
    }

    @Test
    fun rejectsNegativeNonFiniteAndOutOfRangeFloors() {
        val result = convert(
            sample("2024-01-01T09:00:00Z", -3.0),
            sample("2024-01-02T09:00:00Z", Double.NaN),
            sample("2024-01-03T09:00:00Z", Double.POSITIVE_INFINITY),
            sample("2024-01-04T09:00:00Z", 3_000_003.0)
        )

        assertTrue(result.records.isEmpty())
        assertEquals(4, result.skippedCount)
    }

    @Test
    fun invalidSamplesDoNotCorruptFollowingDeltas() {
        val result = convert(
            sample("2024-01-01T09:00:00Z", 3.0),
            sample("2024-01-01T10:00:00Z", Double.NaN),
            sample("2024-01-01T10:30:00Z", 100.0, MetricSample.Metric.GENERIC_ENERGY),
            sample("2024-01-01T11:00:00Z", 6.0)
        )

        assertEquals(2, result.records.size)
        assertEquals(listOf(1.0, 1.0), result.records.map { it.floors })
        assertEquals(2, result.skippedCount)
        assertEquals(Instant.parse("2024-01-01T09:00:00Z"), result.records[1].startTime)
    }

    @Test
    fun clientRecordIdIsStableAndVersionIsHigherThanSuppliedSyncTimestamp() {
        val sample = sample("2024-03-05T12:00:00Z", 15.0)
        val firstVersion = 1_700_000_000_000L
        val secondVersion = firstVersion + 1_000L

        val first = convert(
            sample,
            sliceStart = Instant.parse("2024-03-05T00:00:00Z"),
            sliceEnd = Instant.parse("2024-03-06T00:00:00Z"),
            version = firstVersion
        ).records.single().metadata
        val second = convert(
            sample,
            sliceStart = Instant.parse("2024-03-05T00:00:00Z"),
            sliceEnd = Instant.parse("2024-03-06T00:00:00Z"),
            version = secondVersion
        ).records.single().metadata

        assertEquals(
            clientRecordId(deviceNamespace, RecordType.FLOORS_CLIMBED, sample.timestamp.toString()),
            first.clientRecordId
        )
        assertEquals(first.clientRecordId, second.clientRecordId)
        assertEquals(genericMetricRecordVersion(firstVersion), first.clientRecordVersion)
        assertEquals(genericMetricRecordVersion(secondVersion), second.clientRecordVersion)
    }

    @Test
    fun missingWritePermissionReturnsEmptyStatistics() = runBlocking {
        val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
        val stats = FloorsClimbedSyncer.sync(
            SyncerTestFactory.slice(
                client = Mockito.mock(HealthConnectClient::class.java),
                device = device,
                metadata = metadata,
                zoneId = zoneId,
                start = Instant.parse("2024-01-01T00:00:00Z"),
                end = Instant.parse("2024-01-02T00:00:00Z"),
                permissions = emptySet()
            ),
            Mockito.mock(nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader::class.java)
        )

        assertEquals(0, stats.recordsSynced)
        assertEquals(0, stats.recordsSkipped)
        assertEquals(RecordType.FLOORS_CLIMBED, stats.recordKind)
        assertEquals("Missing write permission for FloorsClimbed", stats.skippedReason)
        assertNull(stats.checkpoint)
        assertEquals(
            setOf(HealthPermission.getWritePermission(FloorsClimbedRecord::class)),
            HealthConnectPermissionPolicy.requiredPermissions(HealthConnectDataType.FLOORS_CLIMBED)
        )
    }
}
