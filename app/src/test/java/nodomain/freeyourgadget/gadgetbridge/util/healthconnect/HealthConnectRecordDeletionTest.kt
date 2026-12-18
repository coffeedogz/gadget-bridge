package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.reflect.KClass

class HealthConnectRecordDeletionTest {
    @Test
    fun `given many candidate ids when deleting then uses bounded batches`() = runBlocking {
        val attemptedBatches = mutableListOf<List<String>>()
        val client = object : HealthConnectClient by mockk<HealthConnectClient>() {
            override suspend fun deleteRecords(
                recordType: KClass<out Record>,
                recordIdsList: List<String>,
                clientRecordIdsList: List<String>
            ) {
                attemptedBatches += clientRecordIdsList
            }
        }
        val candidateIds = (0 until 205).map { "candidate-$it" }

        val deletedIds = deleteClientRecordIds(
            healthConnectClient = client,
            recordClass = StepsRecord::class,
            clientRecordIds = candidateIds,
            isMissing = ::isMissingHealthConnectRecordException
        )

        assertEquals(candidateIds.toSet(), deletedIds)
        assertEquals(listOf(128, 77), attemptedBatches.map { it.size })
    }

    @Test
    fun `given a batch with a missing id when deleting then bisects to isolate it`() = runBlocking {
        val candidateIds = (0 until 26).map { "candidate-$it" }
        val missingId = candidateIds[12]
        val attemptedBatches = mutableListOf<List<String>>()
        val serverDeletedIds = mutableSetOf<String>()
        val client = object : HealthConnectClient by mockk<HealthConnectClient>() {
            override suspend fun deleteRecords(
                recordType: KClass<out Record>,
                recordIdsList: List<String>,
                clientRecordIdsList: List<String>
            ) {
                attemptedBatches += clientRecordIdsList
                if (missingId in clientRecordIdsList) {
                    throw IllegalArgumentException("No records found for clientRecordId")
                }
                serverDeletedIds += clientRecordIdsList
            }
        }

        val deletedIds = deleteClientRecordIds(
            healthConnectClient = client,
            recordClass = StepsRecord::class,
            clientRecordIds = candidateIds,
            isMissing = ::isMissingHealthConnectRecordException
        )

        assertEquals(candidateIds.filterNot { it == missingId }.toSet(), deletedIds)
        assertEquals(deletedIds, serverDeletedIds)
        assertTrue(attemptedBatches.any { it == listOf(missingId) })
        assertTrue(
            "Bisection should avoid deleting every candidate in a separate IPC.",
            attemptedBatches.size < candidateIds.size
        )
    }

    @Test
    fun `given a non-missing batch failure when deleting then it propagates without bisection`() = runBlocking {
        val failure = SecurityException("Permission denied")
        var attempts = 0
        val client = object : HealthConnectClient by mockk<HealthConnectClient>() {
            override suspend fun deleteRecords(
                recordType: KClass<out Record>,
                recordIdsList: List<String>,
                clientRecordIdsList: List<String>
            ) {
                attempts++
                throw failure
            }
        }

        val thrown = try {
            deleteClientRecordIds(
                healthConnectClient = client,
                recordClass = StepsRecord::class,
                clientRecordIds = (0 until 26).map { "candidate-$it" },
                isMissing = ::isMissingHealthConnectRecordException
            )
            null
        } catch (e: SecurityException) {
            e
        }

        assertSame(failure, thrown)
        assertEquals(1, attempts)
    }
}
