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

class LeanBodyMassSyncerTest {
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
        LeanBodyMassSyncer.convertSample(sample, offset, metadata, "test-device", version = timestamp)

    @Test
    fun `given lean body mass in kilograms when converting then it creates mass record with stable identity`() {
        val record = convert(metricSample(MetricSample.Metric.GENERIC_LEAN_BODY_MASS, 62.4))

        assertNotNull(record)
        assertEquals(Instant.ofEpochMilli(timestamp), record!!.time)
        assertEquals(62.4, record.mass.inKilograms, 0.001)
        // This is also the ID used by the impedance-derived record, allowing measured mass to upsert it.
        assertEquals(
            clientRecordId(deviceNamespace, RecordType.LEAN_BODY_MASS, timestamp.toString()),
            record.metadata.clientRecordId
        )
        assertEquals(genericMetricRecordVersion(timestamp), record.metadata.clientRecordVersion)
    }

    @Test
    fun `given a different metric when converting then it is ignored`() {
        assertNull(convert(metricSample(MetricSample.Metric.GENERIC_BONE_MASS, 3.2)))
    }

    @Test
    fun `given invalid lean body masses when converting then they are ignored`() {
        listOf(0.0, -1.0, 1000.1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forEach { value ->
            assertNull(convert(metricSample(MetricSample.Metric.GENERIC_LEAN_BODY_MASS, value)))
        }
    }

    @Test
    fun `given samples at slice boundaries when converting then only samples in write range are exported`() {
        val result = LeanBodyMassSyncer.convertSamples(
            samples = listOf(
                metricSample(MetricSample.Metric.GENERIC_LEAN_BODY_MASS, 60.0, timestamp - 1_000),
                metricSample(MetricSample.Metric.GENERIC_LEAN_BODY_MASS, 62.4, timestamp)
            ),
            metadata = metadata,
            offset = offset,
            sliceStartBoundary = Instant.ofEpochMilli(timestamp - 1_000),
            sliceEndBoundary = Instant.ofEpochMilli(timestamp),
            version = timestamp,
            deviceName = "test-device"
        )

        assertEquals(1, result.records.size)
        assertEquals(62.4, result.records.single().mass.inKilograms, 0.001)
        assertEquals(0, result.skippedCount)
    }
}
