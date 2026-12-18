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
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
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
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample
import nodomain.freeyourgadget.gadgetbridge.model.Vo2MaxSample
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectPermissionManager
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectDataType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectDatabaseSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.DatabaseHealthConnectSyncStateRepository
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSyncRange
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.androidHealthConnectSyncServices
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRangeResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date
import kotlin.reflect.KClass

class Vo2MaxSyncerTest : TestBase() {
    private val standaloneTimestamp = 1_780_000_000_000L
    private val permission = HealthPermission.getWritePermission(Vo2MaxRecord::class)
    private val metadata = Metadata.autoRecorded(
        Device(type = Device.TYPE_WATCH, manufacturer = "Garmin", model = "Fenix 9 Pro Solar")
    )

    private fun device(macAddress: String): GBDevice {
        val device = GBDevice(
            macAddress,
            "Fenix 9 Pro Solar",
            "Fenix 9 Pro Solar",
            "Test Folder",
            DeviceType.GARMIN_FENIX_9_PRO_SOLAR
        )
        DBHelper.getDevice(device, daoSession)
        return device
    }

    private fun insertGenericSample(device: GBDevice, timestamp: Long, value: Double) {
        val sample = GenericMetricSample().apply {
            this.timestamp = timestamp
            setMetric(MetricSample.Metric.GENERIC_MAXIMUM_OXYGEN_UPTAKE, value)
        }
        assertTrue(GenericMetricSampleProvider(device, daoSession).persistSamples(listOf(sample), context))
    }

    private fun insertWorkoutSummary(device: GBDevice, timestamp: Long, value: Double) {
        val dbDevice = DBHelper.getDevice(device, daoSession)
        val user = DBHelper.getUser(daoSession)
        val summaryData = ActivitySummaryData().apply {
            add(ActivitySummaryEntries.MAXIMUM_OXYGEN_UPTAKE, value, ActivitySummaryEntries.UNIT_ML_KG_MIN)
        }
        val summary = BaseActivitySummary().apply {
            this.device = dbDevice
            this.user = user
            startTime = Date(timestamp)
            endTime = Date(timestamp + 60_000)
            activityKind = ActivityKind.RUNNING.code
            this.summaryData = summaryData.toJson()
        }
        daoSession.baseActivitySummaryDao.insert(summary)
    }

    private fun sync(
        device: GBDevice,
        startTimestamp: Long,
        endTimestamp: Long
    ): List<Vo2MaxRecord> = runBlocking {
        dbHandler?.close()
        dbHandler = null
        val client = CapturingClient()
        Vo2MaxSyncer.sync(
            SyncerTestFactory.slice(
                client = client,
                device = device,
                metadata = metadata,
                zoneId = ZoneId.of("UTC"),
                start = Instant.ofEpochMilli(startTimestamp),
                end = Instant.ofEpochMilli(endTimestamp),
                permissions = setOf(permission)
            ),
            HealthConnectDatabaseSampleReader()
        )
        client.inserted.filterIsInstance<Vo2MaxRecord>()
    }

    @Test
    fun standaloneGenericMetricIsSyncedWithoutWorkoutSummary() {
        val device = device("00:00:00:00:21")
        insertGenericSample(device, standaloneTimestamp, 51.5)

        val records = sync(device, standaloneTimestamp - 1_000, standaloneTimestamp + 1_000)

        val record = records.single()
        assertEquals(Instant.ofEpochMilli(standaloneTimestamp), record.time)
        assertEquals(51.5, record.vo2MillilitersPerMinuteKilogram, 0.001)
    }

    @Test
    fun `given zero VO2 max when converting then treats it as not measured`() {
        val sample = object : Vo2MaxSample {
            override fun getTimestamp(): Long = standaloneTimestamp
            override fun getType(): Vo2MaxSample.Type = Vo2MaxSample.Type.ANY
            override fun getValue(): Float = 0f
        }

        assertNull(Vo2MaxSyncer.convertSample(sample, ZoneOffset.UTC, metadata, "test-device", 1L))
    }

    @Test
    fun syncInsertsBothGenericAndWorkoutVo2MaxSamples() {
        val device = device("00:00:00:00:22")
        val workoutTimestamp = standaloneTimestamp + 60_000
        insertGenericSample(device, standaloneTimestamp, 51.5)
        insertWorkoutSummary(device, workoutTimestamp, 45.0)

        val records = sync(device, standaloneTimestamp - 1_000, workoutTimestamp + 60_000)

        assertEquals(2, records.size)
        assertEquals(
            listOf(Instant.ofEpochMilli(standaloneTimestamp), Instant.ofEpochMilli(workoutTimestamp)),
            records.map { it.time }
        )
        assertEquals(
            listOf(51.5, 45.0),
            records.map { it.vo2MillilitersPerMinuteKilogram }
        )
    }

    @Test
    fun sameTimestampGenericSampleUsesHigherRecordVersionThanWorkoutSample() {
        val device = device("00:00:00:00:26")
        insertGenericSample(device, standaloneTimestamp, 51.5)
        insertWorkoutSummary(device, standaloneTimestamp, 45.0)

        val records = sync(device, standaloneTimestamp - 1_000, standaloneTimestamp + 1_000)

        val genericRecord = records.single()
        assertEquals(51.5, genericRecord.vo2MillilitersPerMinuteKilogram, 0.001)
        assertTrue(genericRecord.metadata.clientRecordVersion >= (1L shl 62))
    }

    @Test
    fun combinedProviderUsesMetricSpecificFirstSampleAfterLookup() {
        val device = device("00:00:00:00:27")
        insertGenericSample(device, standaloneTimestamp, 51.5)
        insertWorkoutSummary(device, standaloneTimestamp + 60_000, 45.0)

        val provider = vo2MaxSampleProvider(device, daoSession)

        assertEquals(
            standaloneTimestamp,
            provider.getFirstSampleAfter(standaloneTimestamp - 1)?.timestamp
        )
        assertEquals(
            standaloneTimestamp + 60_000,
            provider.getFirstSampleAfter(standaloneTimestamp)?.timestamp
        )
    }

    @Test
    fun workoutSummaryRemainsFallbackWithoutGenericMetric() {
        val device = device("00:00:00:00:23")
        val workoutTimestamp = standaloneTimestamp
        insertWorkoutSummary(device, workoutTimestamp, 45.0)

        val records = sync(device, workoutTimestamp - 1_000, workoutTimestamp + 60_000)

        val record = records.single()
        assertEquals(Instant.ofEpochMilli(workoutTimestamp), record.time)
        assertEquals(45.0, record.vo2MillilitersPerMinuteKilogram, 0.001)
    }

    @Test
    fun genericSampleAtSliceStartIsExcludedWhileWorkoutSampleInsideSliceSyncs() {
        val device = device("00:00:00:00:25")
        val workoutTimestamp = standaloneTimestamp + 60_000
        insertGenericSample(device, standaloneTimestamp, 51.5)
        insertWorkoutSummary(device, workoutTimestamp, 45.0)

        val records = sync(device, standaloneTimestamp, workoutTimestamp + 60_000)

        val record = records.single()
        assertEquals(Instant.ofEpochMilli(workoutTimestamp), record.time)
        assertEquals(45.0, record.vo2MillilitersPerMinuteKilogram, 0.001)
    }

    @Test
    fun standaloneGenericMetricContributesToSyncTimestampRange() {
        val device = device("00:00:00:00:24")
        insertGenericSample(device, standaloneTimestamp, 51.5)
        dbHandler?.close()
        dbHandler = null

        val services = androidHealthConnectSyncServices(context)
        val range = runBlocking {
            HealthConnectSyncRange.getSyncTimestampRange(
                device,
                device.deviceCoordinator,
                HealthConnectDataType.VO2MAX,
                services.sampleReader,
                DatabaseHealthConnectSyncStateRepository(),
                services.userSettings,
                Instant.now()
            )
        }

        assertTrue(range is SyncRangeResolution.Available)
        val resolvedRange = (range as SyncRangeResolution.Available).range
        assertEquals(Instant.ofEpochMilli(standaloneTimestamp - 1_000), resolvedRange.startExclusive)
        assertEquals(Instant.ofEpochMilli(standaloneTimestamp), resolvedRange.endInclusive)
    }

    private class CapturingClient : HealthConnectClient {
        val inserted = mutableListOf<Record>()

        override suspend fun insertRecords(records: List<Record>): InsertRecordsResponse {
            inserted.addAll(records)
            return InsertRecordsResponse(records.map { "id" })
        }

        override val permissionController: PermissionController
            get() = throw NotImplementedError()

        override suspend fun updateRecords(records: List<Record>) = throw NotImplementedError()

        override suspend fun deleteRecords(
            recordType: KClass<out Record>,
            recordIdsList: List<String>,
            clientRecordIdsList: List<String>
        ) = throw NotImplementedError()

        override suspend fun deleteRecords(
            recordType: KClass<out Record>,
            timeRangeFilter: TimeRangeFilter
        ) = throw NotImplementedError()

        override suspend fun <T : Record> readRecord(
            recordType: KClass<T>,
            recordId: String
        ): ReadRecordResponse<T> = throw NotImplementedError()

        override suspend fun <T : Record> readRecords(
            request: ReadRecordsRequest<T>
        ): ReadRecordsResponse<T> = throw NotImplementedError()

        override suspend fun aggregate(
            request: androidx.health.connect.client.request.AggregateRequest
        ): androidx.health.connect.client.aggregate.AggregationResult = throw NotImplementedError()

        override suspend fun aggregateGroupByDuration(
            request: androidx.health.connect.client.request.AggregateGroupByDurationRequest
        ): List<androidx.health.connect.client.aggregate.AggregationResultGroupedByDuration> =
            throw NotImplementedError()

        override suspend fun aggregateGroupByPeriod(
            request: androidx.health.connect.client.request.AggregateGroupByPeriodRequest
        ): List<androidx.health.connect.client.aggregate.AggregationResultGroupedByPeriod> =
            throw NotImplementedError()

        override suspend fun getChangesToken(request: ChangesTokenRequest): String =
            throw NotImplementedError()

        override suspend fun getChanges(changesToken: String): ChangesResponse =
            throw NotImplementedError()
    }
}
