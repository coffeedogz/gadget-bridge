package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.aggregate.AggregationResultGroupedByDuration
import androidx.health.connect.client.aggregate.AggregationResultGroupedByPeriod
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.clientRecordId
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.distanceWorkoutPartRecordKey
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.distanceWorkoutSampleRecordKey
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.distanceWorkoutSummaryClientRecordId
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.WorkoutSyncerUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.reflect.KClass

class WorkoutRecordDeletionTest {
    @Test
    fun deleteWorkoutFromHealthConnect_deletesCurrentIdsAndNeverRangeDeletes() = runBlocking {
        val client = CapturingClient()
        val snapshot = testSnapshot()

        val result = WorkoutRecordDeleter(client).delete(allWorkoutPermissions(), snapshot)

        assertEquals(WorkoutRecordDeletionResult.Deleted, result)

        assertEquals(expectedDeleteOrder(), client.idDeletes.map { it.recordType }.distinct())
        for (recordType in WorkoutSyncerUtils.WORKOUT_RECORD_TYPES) {
            val deletes = client.idDeletes.filter { it.recordType == recordType.recordClass }
            assertTrue(deletes.all { it.recordIds.isEmpty() && it.clientRecordIds.size <= 128 })
            assertEquals(
                expectedDeleteIds(recordType.kind, snapshot),
                deletes.flatMap { it.clientRecordIds }
            )
        }

        assertTrue(client.rangeDeletes.isEmpty())
    }

    @Test
    fun deleteWorkoutFromHealthConnect_derivesOnlyChunkIdsInsideCurrentBounds() = runBlocking {
        val snapshot = testSnapshot().copy(endTime = testSnapshot().startTime.plusSeconds(61))
        val client = CapturingClient()

        WorkoutRecordDeleter(client).delete(allWorkoutPermissions(), snapshot)

        val heartRateClientRecordIds = client.idDeletes
            .filter { it.recordType == HeartRateRecord::class }
            .flatMap { it.clientRecordIds }
        assertEquals(
            listOf(
                WorkoutSyncerUtils.workoutClientRecordId(
                    snapshot.deviceNamespace,
                    WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE,
                    snapshot.summaryId
                ),
                WorkoutSyncerUtils.workoutMetricChunkClientRecordId(
                    snapshot.deviceNamespace,
                    WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE,
                    snapshot.summaryId,
                    snapshot.startTime.epochSecond
                ),
                WorkoutSyncerUtils.workoutMetricChunkClientRecordId(
                    snapshot.deviceNamespace,
                    WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE,
                    snapshot.summaryId,
                    snapshot.startTime.epochSecond + WorkoutSyncerUtils.METRIC_CHUNK_INTERVAL_SECONDS
                )
            ),
            heartRateClientRecordIds
        )
        assertTrue(
            heartRateClientRecordIds.none {
                it == WorkoutSyncerUtils.workoutMetricChunkClientRecordId(
                    snapshot.deviceNamespace,
                    WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE,
                    snapshot.summaryId,
                    snapshot.startTime.epochSecond + 2 * WorkoutSyncerUtils.METRIC_CHUNK_INTERVAL_SECONDS
                )
            }
        )
        assertTrue(client.rangeDeletes.isEmpty())
    }

    @Test
    fun deleteWorkoutFromHealthConnect_deletesCapturedRawDistanceRecordIds() = runBlocking {
        val snapshot = testSnapshot()
        val recordKey = distanceWorkoutSampleRecordKey(
            snapshot.summaryId,
            snapshot.startTime.toEpochMilli(),
            snapshot.startTime.plusSeconds(10).toEpochMilli()
        )
        val client = CapturingClient()

        val result = WorkoutRecordDeleter(client).delete(
            allWorkoutPermissions(),
            snapshot.copy(distanceRecordKeys = setOf(recordKey))
        )

        assertEquals(WorkoutRecordDeletionResult.Deleted, result)
        assertEquals(
            listOf(clientRecordId(snapshot.deviceNamespace, RecordType.DISTANCE, recordKey)),
            client.idDeletes
                .filter { it.recordType == DistanceRecord::class }
                .flatMap { it.clientRecordIds }
        )
        assertTrue(client.rangeDeletes.isEmpty())
    }

    @Test
    fun deleteWorkoutFromHealthConnect_deletesCapturedLapSegmentDistanceRecordIds() = runBlocking {
        val snapshot = testSnapshot()
        val recordKey = distanceWorkoutPartRecordKey(
            snapshot.summaryId,
            snapshot.startTime.plusSeconds(120).toEpochMilli()
        )
        val client = CapturingClient()

        val result = WorkoutRecordDeleter(client).delete(
            allWorkoutPermissions(),
            snapshot.copy(distanceRecordKeys = setOf(recordKey))
        )

        assertEquals(WorkoutRecordDeletionResult.Deleted, result)
        assertEquals(
            listOf(clientRecordId(snapshot.deviceNamespace, RecordType.DISTANCE, recordKey)),
            client.idDeletes
                .filter { it.recordType == DistanceRecord::class }
                .flatMap { it.clientRecordIds }
        )
        assertTrue(client.rangeDeletes.isEmpty())
    }

    @Test
    fun deleteWorkoutFromHealthConnect_missingSessionIdDoesNotFallBackToRangeDelete() = runBlocking {
        val client = CapturingClient(
            idDeleteFailures = mapOf(
                ExerciseSessionRecord::class to IllegalArgumentException("No records found for clientRecordId")
            )
        )

        WorkoutRecordDeleter(client).delete(allWorkoutPermissions(), testSnapshot())

        assertEquals(expectedDeleteOrder(), client.idDeletes.map { it.recordType }.distinct())
        assertTrue(client.rangeDeletes.isEmpty())
    }

    @Test
    fun deleteWorkoutFromHealthConnect_skipsUngrantedChildTypesAndDeletesSession() = runBlocking {
        val client = CapturingClient()
        val grantedPermissions = setOf(HealthPermission.getWritePermission(ExerciseSessionRecord::class))

        val result = WorkoutRecordDeleter(client).delete(grantedPermissions, testSnapshot())

        // Some child types (e.g. cadence) share the exercise write permission with the session.
        val expectedChildDeletes = expectedChildDeleteOrder().filter { recordClass ->
            WorkoutSyncerUtils.WORKOUT_RECORD_TYPES
                .single { it.recordClass == recordClass }
                .kind.writePermissions.any { it in grantedPermissions }
        }
        assertTrue(expectedChildDeletes.size < expectedChildDeleteOrder().size)
        assertEquals(
            expectedChildDeletes + ExerciseSessionRecord::class,
            client.idDeletes.map { it.recordType }.distinct()
        )
        assertEquals(WorkoutRecordDeletionResult.Deleted, result)
        assertTrue(client.idDeletes.any { it.recordType == ExerciseSessionRecord::class })
        assertTrue(client.rangeDeletes.isEmpty())
    }

    @Test
    fun deleteWorkoutFromHealthConnect_requiresExactSessionPermissionBeforeDeletingChildren() = runBlocking {
        val client = CapturingClient()
        val sessionWritePermission = HealthPermission.getWritePermission(ExerciseSessionRecord::class)
        val grantedPermissions = allWorkoutPermissions() - sessionWritePermission

        val result = WorkoutRecordDeleter(client).delete(grantedPermissions, testSnapshot())

        assertEquals(
            WorkoutRecordDeletionResult.Failed(
                listOf(ExerciseSessionRecord::class.simpleName ?: "ExerciseSessionRecord")
            ),
            result
        )
        assertTrue(client.idDeletes.isEmpty())
        assertTrue(client.rangeDeletes.isEmpty())
    }

    @Test
    fun deleteWorkoutFromHealthConnect_missingChildRecordDoesNotKeepSession() = runBlocking {
        val client = CapturingClient(
            idDeleteFailures = mapOf(
                PowerRecord::class to IllegalArgumentException("No records found for clientRecordId")
            )
        )

        WorkoutRecordDeleter(client).delete(allWorkoutPermissions(), testSnapshot())

        assertEquals(expectedDeleteOrder(), client.idDeletes.map { it.recordType }.distinct())
        assertTrue(client.rangeDeletes.isEmpty())
    }

    @Test
    fun `given one missing candidate when deleting workout records then other candidate ids are deleted`() = runBlocking {
        val snapshot = testSnapshot()
        val heartRateIds = expectedDeleteIds(WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE, snapshot)
        val missingId = heartRateIds[1]
        val client = CapturingClient(
            clientRecordIdDeleteFailures = mapOf(
                missingId to IllegalArgumentException("No records found for clientRecordId")
            )
        )

        val result = WorkoutRecordDeleter(client).delete(allWorkoutPermissions(), snapshot)

        assertEquals(WorkoutRecordDeletionResult.Deleted, result)
        assertTrue(client.successfullyDeletedClientRecordIds.containsAll(heartRateIds.filterNot { it == missingId }))
        assertTrue(missingId !in client.successfullyDeletedClientRecordIds)
    }

    @Test
    fun deleteWorkoutFromHealthConnect_childFailureKeepsSessionAndAttemptsChildrenFirst() = runBlocking {
        val client = CapturingClient(
            idDeleteFailures = mapOf(
                HeartRateRecord::class to IllegalStateException("Health Connect delete failed")
            )
        )

        val result = WorkoutRecordDeleter(client).delete(allWorkoutPermissions(), testSnapshot())

        assertTrue(result is WorkoutRecordDeletionResult.Failed)
        assertTrue((result as WorkoutRecordDeletionResult.Failed).recordTypes.contains("HeartRateRecord"))
        assertEquals(expectedChildDeleteOrder(), client.idDeletes.map { it.recordType }.distinct())
        assertTrue(client.idDeletes.none { it.recordType == ExerciseSessionRecord::class })
        assertTrue(client.rangeDeletes.isEmpty())
    }

    @Test
    fun `given a delete cancellation when deleting a workout then cancellation propagates unchanged`() = runBlocking {
        val cancellation = CancellationException("Worker stopped")
        val client = CapturingClient(idDeleteFailures = mapOf(HeartRateRecord::class to cancellation))

        val thrown = try {
            WorkoutRecordDeleter(client).delete(allWorkoutPermissions(), testSnapshot())
            null
        } catch (e: CancellationException) {
            e
        }

        assertSame(cancellation, thrown)
        assertEquals(1, client.idDeletes.size)
    }

    @Test
    fun `given all client record ids are absent when deleting then outcome is not found`() = runBlocking {
        val client = CapturingClient(
            idDeleteFailures = WorkoutSyncerUtils.WORKOUT_RECORD_TYPES.associate { recordType ->
                recordType.recordClass to IllegalArgumentException("No records found for clientRecordId")
            }
        )

        val result = WorkoutRecordDeleter(client).delete(allWorkoutPermissions(), testSnapshot())

        assertEquals(WorkoutRecordDeletionResult.NotFound, result)
        assertTrue(client.rangeDeletes.isEmpty())
    }

    @Test
    fun `given many candidate ids when deleting then ids are sent in bounded batches`() = runBlocking {
        val candidateIds = (0 until 205).map { "candidate-$it" }
        val client = CapturingClient()

        val deletedIds = deleteClientRecordIds(
            healthConnectClient = client,
            recordClass = DistanceRecord::class,
            clientRecordIds = candidateIds,
            isMissing = ::isMissingHealthConnectRecordException
        )

        assertEquals(candidateIds.toSet(), deletedIds)
        assertEquals(listOf(128, 77), client.idDeletes.map { it.clientRecordIds.size })
        assertEquals(candidateIds, client.idDeletes.flatMap { it.clientRecordIds })
    }

    @Test
    fun `given an ID disappears during a batch delete then bisection deletes the other IDs`() = runBlocking {
        val candidateIds = (0 until 26).map { "candidate-$it" }
        val missingId = candidateIds[12]
        val client = CapturingClient(
            clientRecordIdDeleteFailures = mapOf(
                missingId to IllegalArgumentException("No records found for clientRecordId")
            )
        )

        val deletedIds = deleteClientRecordIds(
            healthConnectClient = client,
            recordClass = DistanceRecord::class,
            clientRecordIds = candidateIds,
            isMissing = ::isMissingHealthConnectRecordException
        )

        assertEquals(candidateIds.filterNot { it == missingId }.toSet(), deletedIds)
        assertEquals(deletedIds, client.successfullyDeletedClientRecordIds)
        assertTrue(client.idDeletes.size < candidateIds.size)
    }

    @Test
    fun `deletion use case reports unavailable client without hiding the outcome`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val useCase = WorkoutDeletionUseCase(
            clientFactory = HealthConnectClientFactory { null },
            userSettings = settings,
            permissionStore = settings
        )

        val result = useCase.delete(listOf(testSnapshot()))

        assertEquals(WorkoutDeletionResult.Skipped(WorkoutDeletionResult.SkipReason.CLIENT_UNAVAILABLE), result)
    }

    @Test
    fun `deletion use case refreshes permissions before reading its cached grant set`() = runBlocking {
        val settings = TestHealthConnectSettings().apply { grantedPermissions = emptySet() }
        val client = CapturingClient()
        var refreshes = 0
        val useCase = WorkoutDeletionUseCase(
            clientFactory = HealthConnectClientFactory { client },
            userSettings = settings,
            permissionStore = settings,
            permissionRefresher = {
                refreshes++
                settings.grantedPermissions = allWorkoutPermissions()
            }
        )

        val result = useCase.delete(listOf(testSnapshot()))

        assertEquals(1, refreshes)
        assertEquals(WorkoutDeletionResult.Deleted(1), result)
        assertTrue(client.idDeletes.any { it.recordType == ExerciseSessionRecord::class })
    }

    @Test
    fun `deletion use case resolves the device namespace on io after refreshing permissions`() = runBlocking {
        val settings = TestHealthConnectSettings().apply { grantedPermissions = allWorkoutPermissions() }
        val client = CapturingClient()
        val calls = mutableListOf<String>()
        val lookup = object : HealthConnectDeviceLookup {
            override suspend fun findByAddress(address: String): GBDevice? = null
            override suspend fun allDevices(): List<GBDevice> = emptyList()
            override suspend fun deviceAddressByDatabaseId(databaseId: Long): String? {
                calls += "address:$databaseId"
                return "00:11:22:33:44:55"
            }
        }
        val useCase = WorkoutDeletionUseCase(
            clientFactory = HealthConnectClientFactory { client },
            userSettings = settings,
            permissionStore = settings,
            deviceLookup = lookup,
            permissionRefresher = { calls += "refresh" },
            namespaceProvider = {
                calls += "namespace:$it"
                "resolved-namespace"
            }
        )

        val result = useCase.delete(
            listOf(
                testSnapshot().copy(
                    deviceNamespace = "",
                    deviceDatabaseId = 17L
                )
            )
        )

        assertEquals(WorkoutDeletionResult.Deleted(1), result)
        assertEquals(
            listOf("refresh", "address:17", "namespace:00:11:22:33:44:55"),
            calls
        )
        assertTrue(
            client.idDeletes
                .filter { it.recordType == ExerciseSessionRecord::class }
                .flatMap { it.clientRecordIds }
                .contains(
                    WorkoutSyncerUtils.workoutClientRecordId(
                        "resolved-namespace",
                        WorkoutSyncerUtils.RECORD_TYPE_SESSION,
                        testSnapshot().summaryId
                    )
                )
        )
    }

    @Test
    fun `deletion use case returns partial batch failures`() = runBlocking {
        val settings = TestHealthConnectSettings().apply { grantedPermissions = allWorkoutPermissions() }
        val client = CapturingClient(
            idDeleteFailures = mapOf(HeartRateRecord::class to IllegalStateException("Health Connect delete failed"))
        )
        val useCase = WorkoutDeletionUseCase(
            clientFactory = HealthConnectClientFactory { client },
            userSettings = settings,
            permissionStore = settings
        )

        val result = useCase.delete(listOf(testSnapshot(), testSnapshot().copy(summaryId = 43L)))

        assertTrue(result is WorkoutDeletionResult.Failed)
        assertEquals(2, (result as WorkoutDeletionResult.Failed).failures.size)
        assertEquals(0, result.deletedCount)
    }

    private fun testSnapshot() = WorkoutSummarySnapshot(
        summaryId = 42L,
        deviceNamespace = "5b8f29f6-4d82-4c87-87c7-241ca645f42a",
        startTime = Instant.ofEpochSecond(1_700_000_040L),
        endTime = Instant.ofEpochSecond(1_700_000_165L)
    )

    private fun expectedDeleteIds(recordKind: RecordType, snapshot: WorkoutSummarySnapshot): List<String> = buildList {
        add(
            if (recordKind == WorkoutSyncerUtils.RECORD_TYPE_DISTANCE) {
                distanceWorkoutSummaryClientRecordId(
                    snapshot.deviceNamespace,
                    snapshot.summaryId
                )
            } else {
                WorkoutSyncerUtils.workoutClientRecordId(
                    snapshot.deviceNamespace,
                    recordKind,
                    snapshot.summaryId
                )
            }
        )
        if (recordKind in WorkoutSyncerUtils.WORKOUT_METRIC_CHUNK_RECORD_TYPES) {
            WorkoutSyncerUtils.workoutMetricChunkWindowStarts(snapshot.startTime, snapshot.endTime)
                .forEach { windowStartEpochSeconds ->
                    add(
                        WorkoutSyncerUtils.workoutMetricChunkClientRecordId(
                            snapshot.deviceNamespace,
                            recordKind,
                            snapshot.summaryId,
                            windowStartEpochSeconds
                        )
                    )
                }
        }
    }

    private fun allWorkoutPermissions(): Set<String> {
        return WorkoutSyncerUtils.WORKOUT_RECORD_TYPES
            .flatMap { it.kind.writePermissions }
            .toSet()
    }

    private fun expectedChildDeleteOrder(): List<KClass<out Record>> {
        return WorkoutSyncerUtils.WORKOUT_RECORD_TYPES
            .filter { it.kind != WorkoutSyncerUtils.RECORD_TYPE_SESSION }
            .map { it.recordClass }
    }

    private fun expectedDeleteOrder(): List<KClass<out Record>> {
        return expectedChildDeleteOrder() + ExerciseSessionRecord::class
    }

    private data class IdDelete(
        val recordType: KClass<out Record>,
        val recordIds: List<String>,
        val clientRecordIds: List<String>
    )

    private data class RangeDelete(
        val recordType: KClass<out Record>,
        val timeRangeFilter: TimeRangeFilter
    )

    private class CapturingClient(
        private val idDeleteFailures: Map<KClass<out Record>, Exception> = emptyMap(),
        private val clientRecordIdDeleteFailures: Map<String, Exception> = emptyMap()
    ) : HealthConnectClient {
        val idDeletes = mutableListOf<IdDelete>()
        val rangeDeletes = mutableListOf<RangeDelete>()
        val successfullyDeletedClientRecordIds = mutableSetOf<String>()

        override suspend fun insertRecords(records: List<Record>): InsertRecordsResponse = throw NotImplementedError()
        override val permissionController: PermissionController get() = throw NotImplementedError()
        override suspend fun updateRecords(records: List<Record>) = throw NotImplementedError()
        override suspend fun deleteRecords(
            recordType: KClass<out Record>,
            recordIdsList: List<String>,
            clientRecordIdsList: List<String>
        ) {
            idDeletes.add(IdDelete(recordType, recordIdsList, clientRecordIdsList))
            idDeleteFailures[recordType]?.let { throw it }
            clientRecordIdsList.firstOrNull { it in clientRecordIdDeleteFailures }
                ?.let { throw clientRecordIdDeleteFailures.getValue(it) }
            successfullyDeletedClientRecordIds.addAll(clientRecordIdsList)
        }

        override suspend fun deleteRecords(recordType: KClass<out Record>, timeRangeFilter: TimeRangeFilter) {
            rangeDeletes.add(RangeDelete(recordType, timeRangeFilter))
        }

        override suspend fun <T : Record> readRecord(recordType: KClass<T>, recordId: String): ReadRecordResponse<T> = throw NotImplementedError()
        override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> = throw NotImplementedError()
        override suspend fun aggregate(request: AggregateRequest): AggregationResult = throw NotImplementedError()
        override suspend fun aggregateGroupByDuration(request: AggregateGroupByDurationRequest): List<AggregationResultGroupedByDuration> = throw NotImplementedError()
        override suspend fun aggregateGroupByPeriod(request: AggregateGroupByPeriodRequest): List<AggregationResultGroupedByPeriod> = throw NotImplementedError()
        override suspend fun getChangesToken(request: ChangesTokenRequest): String = throw NotImplementedError()
        override suspend fun getChanges(changesToken: String): ChangesResponse = throw NotImplementedError()
    }
}
