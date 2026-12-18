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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.entities.GenericWeightSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.TimeSample
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SyncSliceContext
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.WeightSyncer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.reflect.KClass

class StandardTimeSeriesLookBackTest {

    @Test
    fun `given late sample before cursor when standard handler syncs then look-back sample is written`() = runBlocking {
        val cursor = Instant.parse("2026-01-02T12:00:00Z")
        val queryStart = cursor.minusSeconds(24 * 60 * 60L)
        val sliceEnd = cursor.plusSeconds(60 * 60L)
        val lateSampleTime = cursor.minusSeconds(30 * 60L)
        val newerSampleTime = cursor.plusSeconds(10 * 60L)
        val lateSample = weightSample(lateSampleTime)
        val newerSample = weightSample(newerSampleTime)
        var observedStartMillis: Long? = null
        val sampleReader = object : HealthConnectSampleReader by Mockito.mock(HealthConnectSampleReader::class.java) {
            @Suppress("UNCHECKED_CAST")
            override suspend fun <T : TimeSample> timeSamples(
                device: GBDevice,
                kind: RecordType,
                sampleType: KClass<T>,
                startEpochMilli: Long,
                endEpochMilli: Long
            ): List<T> {
                observedStartMillis = startEpochMilli
                return listOf(lateSample, newerSample) as List<T>
            }
        }
        val writtenRecords = mutableListOf<androidx.health.connect.client.records.Record>()
        val zoneId = ZoneOffset.UTC
        val runContext = SyncRunContext.create(
            zoneId = zoneId,
            recordWriter = RecordWriter { records, _ -> writtenRecords.addAll(records); 0 },
            clock = Clock.fixed(cursor, zoneId)
        )
        val device = GBDevice("00:11:22:33:44:55", "Scale", "Scale", "Test", DeviceType.TEST)
        val slice = SyncSliceContext(
            healthConnectClient = Mockito.mock(HealthConnectClient::class.java),
            gbDevice = device,
            metadata = Metadata.autoRecorded(
                Device(manufacturer = "Test", model = "Scale", type = Device.TYPE_SCALE)
            ),
            sliceStartBoundary = cursor,
            sliceEndBoundary = sliceEnd,
            grantedPermissions = RecordType.WEIGHT.writePermissions,
            runContext = runContext
        )
        val session = HealthConnectDataTypeHandler.Standard(
            dataType = HealthConnectDataType.WEIGHT,
            syncer = WeightSyncer
        ).startSession(device, StandardHandlerDependencies(sampleReader))

        val result = session.sync(SyncSliceRequest(slice, queryStart, sliceEnd))

        assertEquals(queryStart.toEpochMilli(), observedStartMillis)
        assertEquals(
            listOf(lateSampleTime, newerSampleTime),
            writtenRecords.filterIsInstance<WeightRecord>().map { it.time }
        )
        assertEquals(newerSampleTime, result.checkpoint)
    }

    private fun weightSample(timestamp: Instant): WeightSample = GenericWeightSample().apply {
        weightKg = 75.5f
        this.timestamp = timestamp.toEpochMilli()
    }
}
