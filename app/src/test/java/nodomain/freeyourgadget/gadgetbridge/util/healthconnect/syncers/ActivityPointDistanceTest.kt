package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date

class ActivityPointDistanceTest {
    private val minute = 1_700_000_040L
    private val workoutId = 42L
    private val deviceNamespace = "5b8f29f6-4d82-4c87-87c7-241ca645f42a"
    private val window = WorkoutWindow(Instant.ofEpochSecond(minute), Instant.ofEpochSecond(minute + 120))
    private val device = Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test")
    private val metadata = metadataWithClientRecordNamespace(Metadata.autoRecorded(device), deviceNamespace)

    private fun point(timestamp: Long, distanceMeters: Double): ActivityPoint =
        ActivityPoint(Date.from(Instant.ofEpochSecond(timestamp))).apply {
            distance = distanceMeters
        }

    @Test
    fun cumulativeDistanceChangesBecomeIndividualRecords() {
        val records = DistanceSyncer.buildActivityPointRecords(
            listOf(
                point(minute + 1, 10.0),
                point(minute + 20, 15.0),
                point(minute + 61, 25.0)
            ),
            window,
            ZoneOffset.UTC,
            metadata,
            "test device",
            1L,
            workoutId
        )

        assertEquals(3, records.size)
        assertEquals(Length.meters(10.0), records[0].distance)
        assertEquals(Length.meters(5.0), records[1].distance)
        assertEquals(Length.meters(10.0), records[2].distance)
        assertEquals(Instant.ofEpochSecond(minute), records[0].startTime)
        assertEquals(Instant.ofEpochSecond(minute + 1), records[0].endTime)
        assertEquals(Instant.ofEpochSecond(minute + 1), records[1].startTime)
        assertEquals(Instant.ofEpochSecond(minute + 20), records[1].endTime)
        assertEquals(Instant.ofEpochSecond(minute + 20), records[2].startTime)
        assertEquals(Instant.ofEpochSecond(minute + 61), records[2].endTime)
        assertEquals(
            distanceWorkoutSampleClientRecordId(
                deviceNamespace,
                workoutId,
                minute * 1_000,
                (minute + 1) * 1_000
            ),
            records[0].metadata.clientRecordId
        )
    }

    @Test
    fun missingAndInvalidDistancesDoNotAddToTheDelta() {
        val records = DistanceSyncer.buildActivityPointRecords(
            listOf(
                point(minute + 1, 10.0),
                point(minute + 10, -1.0),
                point(minute + 20, Double.NaN),
                point(minute + 30, 35.0)
            ),
            window,
            ZoneOffset.UTC,
            metadata,
            "test device",
            1L,
            workoutId
        )

        assertEquals(2, records.size)
        assertEquals(Length.meters(10.0), records[0].distance)
        assertEquals(Length.meters(25.0), records[1].distance)
        assertEquals(Instant.ofEpochSecond(minute + 30), records[1].endTime)
    }

    @Test
    fun pointsOutsideWorkoutWindowAreIgnored() {
        val records = DistanceSyncer.buildActivityPointRecords(
            listOf(
                point(minute - 1, 10.0),
                point(minute + 10, 20.0),
                point(minute + 121, 100.0)
            ),
            window,
            ZoneOffset.UTC,
            metadata,
            "test device",
            1L,
            workoutId
        )

        assertEquals(1, records.size)
        assertEquals(Length.meters(20.0), records.single().distance)
        assertEquals(Instant.ofEpochSecond(minute + 10), records.single().endTime)
    }

    @Test
    fun changesAtTheSameTimestampShareOneRecord() {
        val records = DistanceSyncer.buildActivityPointRecords(
            listOf(
                point(minute + 10, 10.0),
                point(minute + 10, 12.0),
                point(minute + 20, 20.0)
            ),
            window,
            ZoneOffset.UTC,
            metadata,
            "test device",
            1L,
            workoutId
        )

        assertEquals(2, records.size)
        assertEquals(Length.meters(12.0), records[0].distance)
        assertEquals(Length.meters(8.0), records[1].distance)
        assertEquals(Instant.ofEpochSecond(minute), records[0].startTime)
        assertEquals(Instant.ofEpochSecond(minute + 10), records[0].endTime)
        assertEquals(Instant.ofEpochSecond(minute + 10), records[1].startTime)
        assertEquals(Instant.ofEpochSecond(minute + 20), records[1].endTime)
    }

    @Test
    fun firstDistanceChangeAtWorkoutStartIsPreservedInValidIntervals() {
        val records = DistanceSyncer.buildActivityPointRecords(
            listOf(point(minute, 10.0), point(minute + 1, 15.0)),
            window,
            ZoneOffset.UTC,
            metadata,
            "test device",
            1L,
            workoutId
        )

        assertEquals(1, records.size)
        assertEquals(Length.meters(15.0), records[0].distance)
        assertEquals(window.start, records[0].startTime)
        assertEquals(Instant.ofEpochSecond(minute + 1), records[0].endTime)

        val lastPointAtStart = DistanceSyncer.buildActivityPointRecords(
            listOf(point(minute, 10.0)),
            window,
            ZoneOffset.UTC,
            metadata,
            "test device",
            1L,
            workoutId
        )

        assertEquals(1, lastPointAtStart.size)
        assertEquals(Length.meters(10.0), lastPointAtStart.single().distance)
        assertEquals(window.start, lastPointAtStart.single().startTime)
        assertEquals(window.end, lastPointAtStart.single().endTime)
    }

    @Test
    fun cumulativeDistanceResetDoesNotCreateNegativeDistance() {
        val records = DistanceSyncer.buildActivityPointRecords(
            listOf(
                point(minute + 1, 10.0),
                point(minute + 10, 5.0),
                point(minute + 20, 8.0)
            ),
            window,
            ZoneOffset.UTC,
            metadata,
            "test device",
            1L,
            workoutId
        )

        assertEquals(2, records.size)
        assertEquals(Length.meters(10.0), records[0].distance)
        assertEquals(Length.meters(3.0), records[1].distance)
        assertEquals(Instant.ofEpochSecond(minute + 10), records[1].startTime)
    }

    @Test
    fun noUsablePointDistancesProducesNoRecords() {
        val records = DistanceSyncer.buildActivityPointRecords(
            listOf(point(minute + 10, -1.0), point(minute + 20, Double.POSITIVE_INFINITY)),
            window,
            ZoneOffset.UTC,
            metadata,
            "test device",
            1L,
            workoutId
        )

        assertTrue(records.isEmpty())
    }
}
