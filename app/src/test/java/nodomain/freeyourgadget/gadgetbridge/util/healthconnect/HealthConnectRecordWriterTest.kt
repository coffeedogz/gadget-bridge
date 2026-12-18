package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.response.InsertRecordsResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito
import java.time.Instant
import java.time.ZoneOffset

class HealthConnectRecordWriterTest {
    private val device = Device(Device.TYPE_WATCH, "Acme", "Band")

    private fun stepsRecord(count: Long, version: Long? = null, id: String? = null): StepsRecord {
        val metadata = if (id == null) {
            Metadata.autoRecorded(device)
        } else {
            Metadata.autoRecorded(device, id, version ?: 0L)
        }
        val start = Instant.parse("2026-01-01T00:00:00Z")
        val end = start.plusSeconds(60)
        return StepsRecord(start, ZoneOffset.UTC, end, ZoneOffset.UTC, count, metadata)
    }
    @Test
    fun `duplicate client IDs keep highest version and first record on version tie`() {
        val older = stepsRecord(count = 10L, version = 1L, id = "same-record")
        val highest = stepsRecord(count = 20L, version = 2L, id = "same-record")
        val equalVersion = stepsRecord(count = 30L, version = 2L, id = "same-record")
        val withoutId = stepsRecord(count = 40L)

        val deduplicated = HealthConnectRecordWriter.deduplicateClientRecords(
            listOf(older, highest, equalVersion, withoutId)
        )

        assertEquals(2, deduplicated.size)
        assertSame(highest, deduplicated[0])
        assertSame(withoutId, deduplicated[1])
        assertNotSame(equalVersion, deduplicated[0])
    }

    @Test
    fun `invalid records are isolated and skipped without dropping the rest of the chunk`() = runBlocking {
        val invalid = stepsRecord(count = 13L, version = 1L, id = "invalid")
        val first = stepsRecord(count = 10L, version = 1L, id = "first")
        val last = stepsRecord(count = 20L, version = 1L, id = "last")
        val inserted = mutableListOf<Record>()
        val client = Mockito.mock(HealthConnectClient::class.java)
        Mockito.`when`(client.insertRecords(Mockito.anyList())).thenAnswer { invocation ->
            @Suppress("UNCHECKED_CAST")
            val batch = invocation.getArgument<List<Record>>(0)
            if (invalid in batch) {
                throw IllegalArgumentException("invalid record")
            }
            inserted += batch
            InsertRecordsResponse(batch.map { "record-id" })
        }
        val writer = HealthConnectRecordWriter(testHealthConnectStringProvider)

        val skipped = writer.insertRecords(listOf(first, invalid, last), client)

        assertEquals(1, skipped)
        assertEquals(
            listOf("first", "last"),
            inserted.map { it.metadata.clientRecordId }
        )
    }

    @Test
    fun `adaptive limiter uses bounded additive increase and multiplicative decrease`() = runBlocking {
        var nowMs = 0L
        val waits = mutableListOf<Long>()
        val limiter = AdaptiveRateLimiter(nowMs = { nowMs })
        suspend fun wait(ms: Long) {
            waits.add(ms)
            nowMs += ms
        }

        assertEquals(100L, limiter.intervalMs)
        limiter.acquire(::wait)
        limiter.acquire(::wait)

        assertEquals(listOf(100L), waits)

        repeat(20) { limiter.success() }
        assertEquals(91L, limiter.intervalMs)

        limiter.rateLimited()
        assertEquals(182L, limiter.intervalMs)
        repeat(10) { limiter.rateLimited() }
        assertEquals(30_000L, limiter.intervalMs)

        repeat(400) { limiter.success() }
        assertEquals(50L, limiter.intervalMs)
    }

    @Test
    fun `adaptive limiter treats a negative monotonic clock origin as elapsed time`() = runBlocking {
        var nowMs = -10_000L
        val waits = mutableListOf<Long>()
        val limiter = AdaptiveRateLimiter(nowMs = { nowMs })
        suspend fun wait(ms: Long) {
            waits.add(ms)
            nowMs += ms
        }

        limiter.acquire(::wait)
        limiter.acquire(::wait)

        assertEquals(listOf(100L), waits)
    }
}
