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

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectPermissionManager
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectDataType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncMetadataFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class BodyFatSyncerTest {
    private val timestamp = 1_700_000_000_000L
    private val offset = ZoneOffset.ofHours(2)
    private val deviceNamespace = "5b8f29f6-4d82-4c87-87c7-241ca645f42a"
    private val metadata = metadataWithClientRecordNamespace(
        Metadata.autoRecorded(Device(manufacturer = "Test", model = "TestModel", type = Device.TYPE_SCALE)),
        deviceNamespace
    )

    private fun metricSample(
        metric: MetricSample.Metric,
        value: Double,
        sampleTimestamp: Long = timestamp
    ) = GenericMetricSample().apply {
        timestamp = sampleTimestamp
        setMetric(metric, value)
    }

    private fun convert(
        sample: MetricSample,
        version: Long = timestamp
    ) = BodyFatSyncer.convertSample(sample, offset, metadata, "test-device", version = version)

    @Test
    fun `given generic body fat when converting then it creates a measured BodyFatRecord`() {
        val version = timestamp + 123L
        val record = convert(metricSample(MetricSample.Metric.GENERIC_BODY_FAT, 22.5), version)

        assertNotNull(record)
        assertEquals(Instant.ofEpochMilli(timestamp), record!!.time)
        assertEquals(offset, record.zoneOffset)
        assertEquals(22.5, record.percentage.value, 0.0001)
        assertEquals(
            clientRecordId(deviceNamespace, RecordType.BODY_FAT, timestamp.toString()),
            record.metadata.clientRecordId
        )
        assertEquals(genericMetricRecordVersion(version), record.metadata.clientRecordVersion)
    }

    @Test
    fun `given a different metric when converting then it is ignored`() {
        assertNull(convert(metricSample(MetricSample.Metric.GENERIC_BONE_MASS, 3.2)))
        assertNull(convert(metricSample(MetricSample.Metric.GENERIC_BODY_WATER_MASS, 44.0)))
    }

    @Test
    fun `given non-positive or non-finite body fat when converting then it is ignored`() {
        listOf(0.0, -0.1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forEach { value ->
            assertNull(convert(metricSample(MetricSample.Metric.GENERIC_BODY_FAT, value)))
        }
    }

    @Test
    fun `given implausible upper body fat when converting then it is ignored`() {
        assertNull(convert(metricSample(MetricSample.Metric.GENERIC_BODY_FAT, 100.0)))
        assertNull(convert(metricSample(MetricSample.Metric.GENERIC_BODY_FAT, 100.1)))
    }

    @Test
    fun `given positive percentage below one hundred when converting then it is accepted`() {
        assertEquals(0.1, convert(metricSample(MetricSample.Metric.GENERIC_BODY_FAT, 0.1))!!.percentage.value, 0.0)
        assertEquals(99.9, convert(metricSample(MetricSample.Metric.GENERIC_BODY_FAT, 99.9))!!.percentage.value, 0.0)
    }

    @Test
    fun `given samples around slice boundaries when converting then only the write range is exported`() {
        val start = Instant.ofEpochMilli(timestamp)
        val end = start.plusSeconds(60)

        val result = BodyFatSyncer.convertSamples(
            samples = listOf(
                metricSample(MetricSample.Metric.GENERIC_BODY_FAT, 20.0, timestamp),
                metricSample(MetricSample.Metric.GENERIC_BODY_FAT, 21.0, timestamp + 1),
                metricSample(MetricSample.Metric.GENERIC_BODY_FAT, 100.0, timestamp + 2),
                metricSample(MetricSample.Metric.GENERIC_BONE_MASS, 3.2, timestamp + 3),
                metricSample(MetricSample.Metric.GENERIC_BODY_FAT, 22.0, end.toEpochMilli()),
                metricSample(MetricSample.Metric.GENERIC_BODY_FAT, 23.0, end.toEpochMilli() + 1)
            ),
            metadata = metadata,
            offset = offset,
            sliceStartBoundary = start,
            sliceEndBoundary = end,
            version = timestamp,
            deviceName = "test-device"
        )

        assertEquals(listOf(21.0, 22.0), result.records.map { it.percentage.value })
        assertEquals(2, result.skippedCount)
    }

    @Test
    fun `measured body fat reuses the estimate client id and can carry a newer version`() {
        val composition = requireNotNull(
            BodyCompositionCalculator.compute(ActivityUser.GENDER_MALE, 35, 180, 80f, 500f)
        )
        val bodyFatPermission = setOf(HealthPermission.getWritePermission(BodyFatRecord::class))
        val estimate = BodyCompositionSyncer.buildRecords(
            timestamp = Instant.ofEpochMilli(timestamp),
            offset = offset,
            metadata = metadata,
            composition = composition,
            weightKg = 80f,
            grantedPermissions = bodyFatPermission,
            version = 100L
        ).filterIsInstance<BodyFatRecord>().single()
        val laterEstimate = BodyCompositionSyncer.buildRecords(
            timestamp = Instant.ofEpochMilli(timestamp),
            offset = offset,
            metadata = metadata,
            composition = composition,
            weightKg = 80f,
            grantedPermissions = bodyFatPermission,
            version = 200L
        ).filterIsInstance<BodyFatRecord>().single()
        val measured = convert(metricSample(MetricSample.Metric.GENERIC_BODY_FAT, 22.5), version = 100L)

        assertNotNull(measured)
        assertEquals(estimate.metadata.clientRecordId, measured!!.metadata.clientRecordId)
        assertEquals(100L, estimate.metadata.clientRecordVersion)
        assertEquals(200L, laterEstimate.metadata.clientRecordVersion)
        assertEquals(genericMetricRecordVersion(100L), measured.metadata.clientRecordVersion)
        assertTrue(estimate.metadata.clientRecordVersion < measured.metadata.clientRecordVersion)
        assertTrue(laterEstimate.metadata.clientRecordVersion < measured.metadata.clientRecordVersion)
    }

    @Test
    fun `measured body fat data type is processed after composition estimates`() {
        // Both paths share the same clientRecordId; processing the measured syncer later ensures
        // its run timestamp can supersede the impedance-derived BodyFatRecord.
        assertTrue(
            HealthConnectDataType.BODY_COMPOSITION.ordinal < HealthConnectDataType.BODY_FAT.ordinal
        )
    }

    @Test
    fun `body fat records use actively recorded metadata`() {
        val device = Device(manufacturer = "Garmin", model = "Fenix 8", type = Device.TYPE_WATCH)
        val recordMetadata = SyncMetadataFactory.forDataType(
            device,
            deviceNamespace,
            HealthConnectDataType.BODY_FAT
        )

        assertEquals(Metadata.RECORDING_METHOD_ACTIVELY_RECORDED, recordMetadata.recordingMethod)
        assertEquals(device, recordMetadata.device)
    }
}
