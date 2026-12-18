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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneOffset

class HeightSyncerTest {
    private val timestamp = 1_700_000_000_000L
    private val offset = ZoneOffset.UTC
    private val metadata = Metadata.autoRecorded(
        Device(manufacturer = "Test", model = "TestModel", type = Device.TYPE_WATCH)
    )

    private fun sample(metric: MetricSample.Metric, score: Double) = GenericMetricSample().apply {
        this.timestamp = this@HeightSyncerTest.timestamp
        setMetric(metric, score)
    }

    private fun convert(sample: GenericMetricSample) =
        HeightSyncer.convertSample(sample, offset, metadata, "test-device", version = timestamp)

    @Test
    fun `given a valid user height when converting then it creates a height record`() {
        val record = convert(sample(MetricSample.Metric.GENERIC_USER_HEIGHT, 1.75))

        assertNotNull(record)
        assertEquals(timestamp, record!!.time.toEpochMilli())
        assertEquals(1.75, record.height.inMeters, 0.001)
        assertNotNull(record.metadata.clientRecordId)
        assertEquals(genericMetricRecordVersion(timestamp), record.metadata.clientRecordVersion)
    }

    @Test
    fun `given a different metric when converting then it is ignored`() {
        assertNull(convert(sample(MetricSample.Metric.GENERIC_RESTING_METABOLIC_RATE, 1.75)))
    }

    @Test
    fun `given an invalid height when converting then it is ignored`() {
        listOf(0.0, -1.0, 3.01, Double.NaN, Double.POSITIVE_INFINITY).forEach { height ->
            assertNull(convert(sample(MetricSample.Metric.GENERIC_USER_HEIGHT, height)))
        }
    }

    @Test
    fun `given the maximum supported height when converting then it is accepted`() {
        assertNotNull(convert(sample(MetricSample.Metric.GENERIC_USER_HEIGHT, 3.0)))
    }
}
