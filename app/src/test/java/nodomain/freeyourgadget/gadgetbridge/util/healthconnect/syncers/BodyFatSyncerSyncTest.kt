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
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.aggregate.AggregationResultGroupedByDuration
import androidx.health.connect.client.aggregate.AggregationResultGroupedByPeriod
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ChangesResponse
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.response.ReadRecordResponse
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.GenericMetricSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.garmin.watches.fenix.GarminFenix8Coordinator
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectDatabaseSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SyncSliceContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import kotlin.reflect.KClass

class BodyFatSyncerSyncTest : TestBase() {
    private val deviceNamespace = "5b8f29f6-4d82-4c87-87c7-241ca645f42a"
    private val metadata = metadataWithClientRecordNamespace(
        Metadata.activelyRecorded(Device(type = Device.TYPE_WATCH, manufacturer = "Garmin", model = "Fenix 8")),
        deviceNamespace
    )

    @Test
    fun `given Garmin Fenix 8 generic body fat then sync uploads one BodyFatRecord`() = runBlocking {
        val device = GBDevice(
            "00:00:00:00:71",
            "fenix 8",
            "Fenix 8",
            "Test Folder",
            DeviceType.GARMIN_FENIX_8
        )
        assertTrue(device.deviceCoordinator is GarminFenix8Coordinator)
        DBHelper.getDevice(device, daoSession)

        val bodyFatTimestamp = 1_700_000_000_000L
        val samples = listOf(
            GenericMetricSample().apply {
                timestamp = bodyFatTimestamp
                setMetric(MetricSample.Metric.GENERIC_BODY_FAT, 21.5)
            },
            GenericMetricSample().apply {
                timestamp = bodyFatTimestamp + 60_000L
                setMetric(MetricSample.Metric.GENERIC_USER_HEIGHT, 1.75)
            }
        )
        assertTrue(GenericMetricSampleProvider(device, daoSession).persistSamples(samples, context))
        dbHandler?.close()
        dbHandler = null

        val client = CapturingClient()
        val stats = BodyFatSyncer.sync(
            SyncerTestFactory.slice(
                client = client,
                device = device,
                metadata = metadata,
                zoneId = ZoneId.of("UTC"),
                start = Instant.ofEpochMilli(bodyFatTimestamp - 1),
                end = Instant.ofEpochMilli(bodyFatTimestamp + 60_000L),
                permissions = setOf(HealthPermission.getWritePermission(BodyFatRecord::class))
            ),
            HealthConnectDatabaseSampleReader()
        )

        assertEquals(1, stats.recordsSynced)
        assertEquals(0, stats.recordsSkipped)
        assertEquals(RecordType.BODY_FAT, stats.recordKind)
        assertEquals(Instant.ofEpochMilli(bodyFatTimestamp), stats.checkpoint)
        assertEquals(1, client.inserted.size)

        val record = client.inserted.single() as BodyFatRecord
        assertEquals(Instant.ofEpochMilli(bodyFatTimestamp), record.time)
        assertEquals(21.5, record.percentage.value, 0.0001)
        assertEquals(
            clientRecordId(deviceNamespace, RecordType.BODY_FAT, bodyFatTimestamp.toString()),
            record.metadata.clientRecordId
        )
        assertEquals(Metadata.RECORDING_METHOD_ACTIVELY_RECORDED, record.metadata.recordingMethod)
    }

    @Test
    fun `given no body fat write permission then sync does not query or insert`() = runBlocking {
        val device = GBDevice(
            "00:00:00:00:72",
            "fenix 8",
            "Fenix 8",
            "Test Folder",
            DeviceType.GARMIN_FENIX_8
        )
        val client = CapturingClient()

        val stats = BodyFatSyncer.sync(
            SyncerTestFactory.slice(
                client = client,
                device = device,
                metadata = metadata,
                zoneId = ZoneId.of("UTC"),
                start = Instant.ofEpochMilli(1_700_000_000_000L),
                end = Instant.ofEpochMilli(1_700_000_060_000L),
                permissions = emptySet()
            ),
            HealthConnectDatabaseSampleReader()
        )

        assertEquals(0, stats.recordsSynced)
        assertEquals(0, stats.recordsSkipped)
        assertEquals(RecordType.BODY_FAT, stats.recordKind)
        assertEquals("Missing write permission for ${RecordType.BODY_FAT.displayName}", stats.skippedReason)
        assertNull(stats.checkpoint)
        assertTrue(client.inserted.isEmpty())
    }

    private class CapturingClient : HealthConnectClient {
        val inserted = mutableListOf<Record>()

        override suspend fun insertRecords(records: List<Record>): InsertRecordsResponse {
            inserted.addAll(records)
            return InsertRecordsResponse(records.map { "id" })
        }

        override val permissionController: PermissionController get() = throw NotImplementedError()
        override suspend fun updateRecords(records: List<Record>) = throw NotImplementedError()
        override suspend fun deleteRecords(
            recordType: KClass<out Record>,
            recordIdsList: List<String>,
            clientRecordIdsList: List<String>
        ) = throw NotImplementedError()
        override suspend fun deleteRecords(recordType: KClass<out Record>, timeRangeFilter: TimeRangeFilter) =
            throw NotImplementedError()
        override suspend fun <T : Record> readRecord(recordType: KClass<T>, recordId: String): ReadRecordResponse<T> =
            throw NotImplementedError()
        override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> =
            throw NotImplementedError()
        override suspend fun aggregate(request: AggregateRequest): AggregationResult = throw NotImplementedError()
        override suspend fun aggregateGroupByDuration(
            request: AggregateGroupByDurationRequest
        ): List<AggregationResultGroupedByDuration> = throw NotImplementedError()
        override suspend fun aggregateGroupByPeriod(
            request: AggregateGroupByPeriodRequest
        ): List<AggregationResultGroupedByPeriod> = throw NotImplementedError()
        override suspend fun getChangesToken(request: ChangesTokenRequest): String = throw NotImplementedError()
        override suspend fun getChanges(changesToken: String): ChangesResponse = throw NotImplementedError()
    }
}
