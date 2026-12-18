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

import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class BodyWaterMassSyncerTest {
    private val timestamp = 1_700_000_000_000L
    private val offset = ZoneOffset.UTC
    private val deviceNamespace = "5b8f29f6-4d82-4c87-87c7-241ca645f42a"
    private val metadata = metadataWithClientRecordNamespace(
        Metadata.autoRecorded(Device(manufacturer = "Test", model = "TestModel", type = Device.TYPE_SCALE)),
        deviceNamespace
    )

    private fun metricSample(metric: MetricSample.Metric, value: Double, sampleTimestamp: Long = timestamp) =
        GenericMetricSample().apply {
            timestamp = sampleTimestamp
            setMetric(metric, value)
        }

    private fun convert(sample: GenericMetricSample) =
        BodyWaterMassSyncer.convertSample(sample, offset, metadata, "test-device", version = timestamp)

    @Test
    fun `given body water mass in kilograms when converting then it creates mass record`() {
        val record = convert(metricSample(MetricSample.Metric.GENERIC_BODY_WATER_MASS, 44.0))

        assertNotNull(record)
        assertEquals(Instant.ofEpochMilli(timestamp), record!!.time)
        assertEquals(44.0, record.mass.inKilograms, 0.001)
        assertEquals(
            clientRecordId(deviceNamespace, RecordType.BODY_WATER_MASS, timestamp.toString()),
            record.metadata.clientRecordId
        )
        assertEquals(genericMetricRecordVersion(timestamp), record.metadata.clientRecordVersion)
    }

    @Test
    fun `given a different metric when converting then it is ignored`() {
        assertNull(convert(metricSample(MetricSample.Metric.GENERIC_USER_HEIGHT, 1.75)))
    }

    @Test
    fun `given invalid body water masses when converting then they are ignored`() {
        listOf(0.0, -1.0, 1000.1, Double.NaN, Double.POSITIVE_INFINITY).forEach { value ->
            assertNull(convert(metricSample(MetricSample.Metric.GENERIC_BODY_WATER_MASS, value)))
        }
    }

    @Test
    fun `given body water metric when converting samples then it is exported without a weight sample`() {
        val result = BodyWaterMassSyncer.convertSamples(
            samples = listOf(metricSample(MetricSample.Metric.GENERIC_BODY_WATER_MASS, 44.0)),
            metadata = metadata,
            offset = offset,
            sliceStartBoundary = Instant.ofEpochMilli(timestamp - 1),
            sliceEndBoundary = Instant.ofEpochMilli(timestamp),
            version = timestamp,
            deviceName = "test-device"
        )

        assertEquals(1, result.records.size)
        assertEquals(44.0, result.records.single().mass.inKilograms, 0.001)
        assertEquals(0, result.skippedCount)
    }
}
