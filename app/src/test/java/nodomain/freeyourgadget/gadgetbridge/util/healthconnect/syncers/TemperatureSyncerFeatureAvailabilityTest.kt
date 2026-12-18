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

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordWriter
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class TemperatureSyncerFeatureAvailabilityTest {
    private val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
    private val metadata = Metadata.activelyRecorded(
        Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Test")
    )

    @Test
    fun `given no temperature permissions when syncing then reports a skipped reason`() = runBlocking {
        val start = Instant.parse("2024-01-02T12:00:00Z")
        val stats = TemperatureSyncer.sync(
            SyncerTestFactory.slice(
                client = SyncerTestFactory.healthConnectClient(skinTemperatureAvailable = false),
                device = device,
                metadata = metadata,
                zoneId = ZoneId.of("UTC"),
                start = start,
                end = start.plusSeconds(3600),
                permissions = emptySet()
            ),
            Mockito.mock(HealthConnectSampleReader::class.java)
        )

        assertEquals("Missing write permission for body or skin temperature", stats.skippedReason)
    }

    @Test
    fun `unavailable skin temperature feature does not block body temperature records`() = runBlocking {
        val sliceStart = Instant.parse("2024-01-02T12:00:00Z")
        val sliceEnd = Instant.parse("2024-01-03T12:00:00Z")
        val bodySample = sample(Instant.parse("2024-01-02T14:00:00Z"), 37f, TemperatureSample.TYPE_BODY)
        val skinSample = sample(Instant.parse("2024-01-02T15:00:00Z"), 34f, TemperatureSample.TYPE_SKIN)
        val reader = object : HealthConnectSampleReader by Mockito.mock(HealthConnectSampleReader::class.java) {
            override suspend fun temperatureSamples(
                device: GBDevice,
                startEpochMilli: Long,
                endEpochMilli: Long
            ): List<TemperatureSample> = listOf(bodySample, skinSample)
        }
        val capturedRecords = mutableListOf<Record>()
        val clock = Clock.fixed(Instant.parse("2024-01-04T00:00:00Z"), ZoneId.of("UTC"))
        val runContext = SyncRunContext(
            syncVersion = clock.millis(),
            clock = clock,
            zoneId = ZoneId.of("UTC"),
            recordWriter = RecordWriter { records, _ ->
                capturedRecords += records
                0
            }
        )
        val slice = SyncSliceContext(
            healthConnectClient = SyncerTestFactory.healthConnectClient(skinTemperatureAvailable = false),
            gbDevice = device,
            metadata = metadata,
            sliceStartBoundary = sliceStart,
            sliceEndBoundary = sliceEnd,
            grantedPermissions = setOf(
                HealthPermission.getWritePermission(BodyTemperatureRecord::class),
                HealthPermission.getWritePermission(SkinTemperatureRecord::class)
            ),
            runContext = runContext
        )

        val stats = TemperatureSyncer.sync(slice, reader)

        assertEquals(1, capturedRecords.size)
        assertTrue(capturedRecords.single() is BodyTemperatureRecord)
        assertEquals(1, stats.recordsSynced)
        assertEquals(bodySample.timestamp, stats.checkpoint?.toEpochMilli())
        assertTrue(stats.failures.isEmpty())
    }

    private fun sample(timestamp: Instant, celsius: Float, type: Int): TemperatureSample =
        object : TemperatureSample {
            override fun getTimestamp(): Long = timestamp.toEpochMilli()
            override fun getTemperature(): Float = celsius
            override fun getTemperatureType(): Int = type
        }
}
