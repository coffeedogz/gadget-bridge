package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.aggregate.AggregationResultGroupedByDuration
import androidx.health.connect.client.aggregate.AggregationResultGroupedByPeriod
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HydrationRecord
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
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HydrationEntry
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncException
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncFailureKind
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.hasCause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.reflect.KClass

class HydrationSyncerDeletionTest {
    @Test
    fun `given an absent zero-total bucket and a positive bucket when syncing then insert precedes deletion`() = runBlocking {
        val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
        val metadata = Metadata.manualEntry(Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Watch"))
        val sliceStart = Instant.parse("2024-01-01T00:00:00Z")
        val sliceEnd = Instant.parse("2024-01-03T00:00:00Z")
        val zeroBucketTimestamp = Instant.parse("2024-01-02T12:00:00Z").toEpochMilli()
        val positiveBucketTimestamp = Instant.parse("2024-01-02T12:20:00Z").toEpochMilli()
        val sampleReader = Mockito.mock(HealthConnectSampleReader::class.java)
        Mockito.`when`(sampleReader.hydrationEntries(device, sliceStart.toEpochMilli(), sliceEnd.toEpochMilli()))
            .thenReturn(
                listOf(
                    HydrationEntry(zeroBucketTimestamp, 100.0, 20240102),
                    HydrationEntry(zeroBucketTimestamp + 60_000L, -100.0, 20240102),
                    HydrationEntry(positiveBucketTimestamp, 250.0, 20240102)
                )
            )
        val client = InsertDeleteOrderingClient()

        val stats = HydrationSyncer.sync(
            SyncerTestFactory.slice(
                client = client,
                device = device,
                metadata = metadata,
                zoneId = ZoneId.of("UTC"),
                start = sliceStart,
                end = sliceEnd,
                permissions = setOf(HealthPermission.getWritePermission(HydrationRecord::class))
            ),
            sampleReader
        )

        assertEquals(listOf("insert", "delete"), client.operations)
        assertEquals(1, stats.recordsSynced)
    }

    @Test
    fun `given non-finite hydration entries in a bucket when syncing then skips them individually`() = runBlocking {
        val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
        val metadata = Metadata.manualEntry(Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Watch"))
        val sliceStart = Instant.parse("2024-01-02T12:00:00Z")
        val sliceEnd = Instant.parse("2024-01-02T13:00:00Z")
        val timestamp = Instant.parse("2024-01-02T12:01:00Z").toEpochMilli()
        val sampleReader = Mockito.mock(HealthConnectSampleReader::class.java)
        Mockito.`when`(sampleReader.hydrationEntries(device, sliceStart.toEpochMilli(), sliceEnd.toEpochMilli()))
            .thenReturn(
                listOf(
                    HydrationEntry(timestamp, 50.0, 20240102),
                    HydrationEntry(timestamp + 60_000L, Double.NaN, 20240102),
                    HydrationEntry(timestamp + 120_000L, Double.POSITIVE_INFINITY, 20240102),
                    HydrationEntry(timestamp + 180_000L, 100.0, 20240102)
                )
            )
        val client = InsertDeleteOrderingClient()

        val stats = HydrationSyncer.sync(
            SyncerTestFactory.slice(
                client = client,
                device = device,
                metadata = metadata,
                zoneId = ZoneId.of("UTC"),
                start = sliceStart,
                end = sliceEnd,
                permissions = setOf(HealthPermission.getWritePermission(HydrationRecord::class))
            ),
            sampleReader
        )

        val record = client.insertedRecords.filterIsInstance<HydrationRecord>().single()
        assertEquals(150.0, record.volume.inMilliliters, 0.0)
        assertEquals(1, stats.recordsSynced)
        assertEquals(2, stats.recordsSkipped)
    }

    @Test
    fun `given no hydration permission when syncing then reports a skipped reason`() = runBlocking {
        val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
        val sliceStart = Instant.parse("2024-01-02T12:00:00Z")
        val stats = HydrationSyncer.sync(
            SyncerTestFactory.slice(
                client = InsertDeleteOrderingClient(),
                device = device,
                metadata = Metadata.manualEntry(Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Watch")),
                zoneId = ZoneId.of("UTC"),
                start = sliceStart,
                end = sliceStart.plusSeconds(3600),
                permissions = emptySet()
            ),
            Mockito.mock(HealthConnectSampleReader::class.java)
        )

        assertEquals("Missing write permission for Hydration", stats.skippedReason)
    }

    @Test
    fun `hydration record offsets follow the configured local timezone`() = runBlocking {
        val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
        val metadata = Metadata.manualEntry(Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Watch"))
        val sliceStart = Instant.parse("2024-01-02T00:00:00Z")
        val sliceEnd = Instant.parse("2024-01-03T00:00:00Z")
        val timestamp = Instant.parse("2024-01-02T04:30:00Z").toEpochMilli()
        val sampleReader = Mockito.mock(HealthConnectSampleReader::class.java)
        Mockito.`when`(
            sampleReader.hydrationEntries(device, sliceStart.toEpochMilli(), sliceEnd.toEpochMilli())
        ).thenReturn(listOf(HydrationEntry(timestamp, 500.0, 20240101)))
        val client = InsertDeleteOrderingClient()

        HydrationSyncer.sync(
            SyncerTestFactory.slice(
                client = client,
                device = device,
                metadata = metadata,
                zoneId = ZoneId.of("America/New_York"),
                start = sliceStart,
                end = sliceEnd,
                permissions = setOf(HealthPermission.getWritePermission(HydrationRecord::class))
            ),
            sampleReader
        )

        val record = client.insertedRecords.filterIsInstance<HydrationRecord>().single()
        assertEquals(ZoneOffset.ofHours(-5), record.startZoneOffset)
        assertEquals(ZoneOffset.ofHours(-5), record.endZoneOffset)
    }

    @Test
    fun `negative adjustment deletes its own bucket without changing an earlier bucket`() = runBlocking {
        val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
        val metadata = Metadata.manualEntry(Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Watch"))
        val sliceStart = Instant.parse("2024-01-01T00:00:00Z")
        val sliceEnd = Instant.parse("2024-01-02T00:00:00Z")
        val positiveTimestamp = Instant.parse("2024-01-01T12:00:00Z").toEpochMilli()
        val entries = listOf(
            HydrationEntry(positiveTimestamp, 500.0, 20240101),
            HydrationEntry(positiveTimestamp + 20 * 60_000L, -250.0, 20240101)
        )
        val sampleReader = Mockito.mock(HealthConnectSampleReader::class.java)
        Mockito.`when`(
            sampleReader.hydrationEntries(device, sliceStart.toEpochMilli(), sliceEnd.toEpochMilli())
        ).thenReturn(entries)
        val client = InsertDeleteOrderingClient()

        val stats = HydrationSyncer.sync(
            SyncerTestFactory.slice(
                client = client,
                device = device,
                metadata = metadata,
                zoneId = ZoneId.of("UTC"),
                start = sliceStart,
                end = sliceEnd,
                permissions = setOf(HealthPermission.getWritePermission(HydrationRecord::class))
            ),
            sampleReader
        )

        val record = client.insertedRecords.filterIsInstance<HydrationRecord>().single()
        assertEquals(Instant.ofEpochMilli(positiveTimestamp), record.startTime)
        assertEquals(500.0, record.volume.inMilliliters, 0.0)
        val negativeBucketKey =
            "utc-15m:${Instant.parse("2024-01-01T12:15:00Z").epochSecond}"
        assertEquals(
            clientRecordMetadata(
                metadata,
                RecordType.HYDRATION,
                negativeBucketKey,
                0L
            ).clientRecordId,
            client.deletedClientRecordIds.single()
        )
        assertEquals(1, stats.recordsSynced)
    }

    @Test
    fun `deletion security exception is classified as permission denied`() = runBlocking {
        val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
        val metadata = Metadata.manualEntry(Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Watch"))
        val timestamp = Instant.parse("2024-01-01T12:00:00Z").toEpochMilli()
        val sampleReader = Mockito.mock(HealthConnectSampleReader::class.java)
        val sliceStart = Instant.parse("2024-01-01T00:00:00Z")
        val sliceEnd = Instant.parse("2024-01-02T00:00:00Z")
        Mockito.`when`(
            sampleReader.hydrationEntries(device, sliceStart.toEpochMilli(), sliceEnd.toEpochMilli())
        ).thenReturn(
            listOf(
                HydrationEntry(timestamp, 100.0, 20240101),
                HydrationEntry(timestamp + 60_000L, -100.0, 20240101)
            )
        )

        val thrown = try {
            HydrationSyncer.sync(
                SyncerTestFactory.slice(
                    client = InsertDeleteOrderingClient(SecurityException("denied")),
                    device = device,
                    metadata = metadata,
                    zoneId = ZoneId.of("UTC"),
                    start = sliceStart,
                    end = sliceEnd,
                    permissions = setOf(HealthPermission.getWritePermission(HydrationRecord::class))
                ),
                sampleReader
            )
            throw AssertionError("Expected permission failure")
        } catch (actual: SyncException) {
            actual
        }

        assertEquals(SyncFailureKind.PERMISSION_DENIED, thrown.kind)
        assertTrue(thrown.hasCause<SecurityException>())
    }

    @Test
    fun `stale distance deletion security exception is not swallowed as retryable`() = runBlocking {
        val thrown = try {
            WorkoutPublisher.deleteStaleDistanceRecords(
                healthConnectClient = InsertDeleteOrderingClient(SecurityException("denied")),
                recordIds = listOf("stale-distance"),
                workoutStart = Instant.parse("2024-01-01T10:00:00Z"),
                workoutEnd = Instant.parse("2024-01-01T11:00:00Z"),
                deviceName = "Test"
            )
            throw AssertionError("Expected permission failure")
        } catch (actual: SyncException) {
            actual
        }

        assertEquals(SyncFailureKind.PERMISSION_DENIED, thrown.kind)
        assertTrue(thrown.hasCause<SecurityException>())
    }

    @Test
    fun `given one stale distance ID is absent when deleting then other IDs are deleted`() = runBlocking {
        val client = InsertDeleteOrderingClient()
        val candidateIds = listOf("present", "missing", "later")

        val deletionSucceeded = WorkoutPublisher.deleteStaleDistanceRecords(
            healthConnectClient = client,
            recordIds = candidateIds,
            workoutStart = Instant.parse("2024-01-01T10:00:00Z"),
            workoutEnd = Instant.parse("2024-01-01T11:00:00Z"),
            deviceName = "Test"
        )

        assertTrue(deletionSucceeded)
        assertEquals(setOf("present", "later"), client.successfullyDeletedClientRecordIds)
    }

    private class InsertDeleteOrderingClient(
        private val deleteFailure: Exception? = null
    ) : HealthConnectClient {
        val operations = mutableListOf<String>()
        val insertedRecords = mutableListOf<Record>()
        val deletedClientRecordIds = mutableSetOf<String>()
        val successfullyDeletedClientRecordIds = mutableSetOf<String>()

        override suspend fun insertRecords(records: List<Record>): InsertRecordsResponse {
            operations.add("insert")
            insertedRecords.addAll(records)
            return InsertRecordsResponse(records.map { "record-id" })
        }

        override val permissionController: PermissionController get() = throw NotImplementedError()
        override suspend fun updateRecords(records: List<Record>) = throw NotImplementedError()
        override suspend fun deleteRecords(
            recordType: KClass<out Record>,
            recordIdsList: List<String>,
            clientRecordIdsList: List<String>
        ) {
            operations.add("delete")
            deletedClientRecordIds.addAll(clientRecordIdsList)
            deleteFailure?.let { throw it }
            if (recordType == HydrationRecord::class || "missing" in clientRecordIdsList) {
                throw IllegalArgumentException("No records found for clientRecordId")
            }
            successfullyDeletedClientRecordIds.addAll(clientRecordIdsList)
        }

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
