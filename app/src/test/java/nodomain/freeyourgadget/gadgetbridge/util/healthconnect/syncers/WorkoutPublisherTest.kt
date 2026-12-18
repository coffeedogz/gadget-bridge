package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordWriter
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.mockito.Mockito
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class WorkoutPublisherTest {
    private val start = Instant.parse("2025-01-01T12:00:00Z")
    private val session = ExerciseSessionRecord(
        startTime = start,
        startZoneOffset = ZoneOffset.UTC,
        endTime = start.plusSeconds(600),
        endZoneOffset = ZoneOffset.UTC,
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        metadata = Metadata.unknownRecordingMethod()
    )
    private val steps = StepsRecord(
        startTime = start,
        startZoneOffset = ZoneOffset.UTC,
        endTime = start.plusSeconds(60),
        endZoneOffset = ZoneOffset.UTC,
        count = 100,
        metadata = Metadata.unknownRecordingMethod()
    )

    @Test
    fun `session rejection does not replace device distance or insert metrics`() = runBlocking {
        val events = mutableListOf<String>()
        val runContext = context { records, _ ->
            events += "insert:${records.single().javaClass.simpleName}"
            if (records.single() === session) 1 else 0
        }

        val outcome = WorkoutPublisher.publish(
            listOf<Record>(session, steps),
            Mockito.mock(androidx.health.connect.client.HealthConnectClient::class.java),
            runContext,
            beforeMetricPublish = { events += "replace" }
        )

        assertEquals(1, (outcome as WorkoutPublisher.PublishOutcome.SessionRejected).metricRecordsNotAttempted)
        assertEquals(listOf("insert:ExerciseSessionRecord"), events)
    }

    @Test
    fun `accepted session replaces device distance before metric insertion`() = runBlocking {
        val events = mutableListOf<String>()
        val runContext = context { records, _ ->
            events += "insert:${records.single().javaClass.simpleName}"
            0
        }

        val outcome = WorkoutPublisher.publish(
            listOf<Record>(session, steps),
            Mockito.mock(androidx.health.connect.client.HealthConnectClient::class.java),
            runContext,
            beforeMetricPublish = { events += "replace" }
        )

        assertEquals(1, (outcome as WorkoutPublisher.PublishOutcome.Published).insertedMetricRecords)
        assertEquals(
            listOf(
                "insert:ExerciseSessionRecord",
                "replace",
                "insert:StepsRecord"
            ),
            events
        )
    }

    @Test
    fun `replacement failure prevents metric insertion`() {
        val events = mutableListOf<String>()
        val runContext = context { records, _ ->
            events += "insert:${records.single().javaClass.simpleName}"
            0
        }

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                WorkoutPublisher.publish(
                    listOf<Record>(session, steps),
                    Mockito.mock(androidx.health.connect.client.HealthConnectClient::class.java),
                    runContext,
                    beforeMetricPublish = {
                        events += "replace"
                        error("replacement failed")
                    }
                )
            }
        }

        assertEquals(listOf("insert:ExerciseSessionRecord", "replace"), events)
    }

    private fun context(writer: RecordWriter): SyncRunContext =
        SyncRunContext.create(
            zoneId = ZoneOffset.UTC,
            recordWriter = writer,
            clock = Clock.fixed(start, ZoneOffset.UTC)
        )
}
