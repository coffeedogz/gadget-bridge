package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date

class WorkoutSyncPipelineTest {
    @Test
    fun `planner selects detailed mode only when detailed data is enabled and points exist`() {
        assertEquals(WorkoutProcessingMode.DETAILED, WorkoutSyncPlanner.processingMode(true, true))
        assertEquals(WorkoutProcessingMode.AGGREGATE, WorkoutSyncPlanner.processingMode(true, false))
        assertEquals(WorkoutProcessingMode.AGGREGATE, WorkoutSyncPlanner.processingMode(false, true))
    }

    @Test
    fun `record factory preserves session context and metadata`() {
        val start = Instant.parse("2025-01-01T10:00:00Z")
        val end = start.plusSeconds(1800)
        val metadata = Metadata.autoRecorded(Device(Device.TYPE_WATCH, "Test", "Watch"))
        val record = WorkoutRecordAssembler.buildExerciseSession(
            context = WorkoutSessionRecordContext(
                startTime = start,
                endTime = end,
                startOffset = ZoneOffset.UTC,
                endOffset = ZoneOffset.UTC,
                metadata = metadata,
                workoutId = 42,
                recordVersion = 10
            ),
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            title = "Morning run"
        )

        assertEquals(start, record.startTime)
        assertEquals(end, record.endTime)
        assertEquals("Morning run", record.title)
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, record.exerciseType)
        assertEquals(0, record.laps.size)
        assertEquals(10, record.metadata.clientRecordVersion)
    }

    @Test
    fun `detailed heart rate builder accepts values through HC upper limit but filters sentinel and outliers`() {
        val start = Instant.parse("2025-01-01T10:00:00Z")
        val end = start.plusSeconds(60)
        val context = trackContext(
            start,
            end,
            setOf(HealthPermission.getWritePermission(HeartRateRecord::class))
        )
        val points = listOf(
            ActivityPoint(Date.from(start)).apply { setHeartRate(100) },
            ActivityPoint(Date.from(start.plusSeconds(5))).apply { setHeartRate(254) },
            ActivityPoint(Date.from(start.plusSeconds(10))).apply { setHeartRate(255) },
            ActivityPoint(Date.from(start.plusSeconds(15))).apply { setHeartRate(256) },
            ActivityPoint(Date.from(start.plusSeconds(20))).apply { setHeartRate(299) },
            ActivityPoint(Date.from(start.plusSeconds(25))).apply { setHeartRate(300) },
            ActivityPoint(Date.from(start.plusSeconds(30))).apply { setHeartRate(301) },
            ActivityPoint(Date.from(end.plusSeconds(1))).apply { setHeartRate(120) }
        )

        val records = WorkoutTrackRecordBuilder.heartRateRecords(points, context)

        assertEquals(listOf(100L, 254L, 256L, 299L, 300L), records.flatMap { it.samples }.map { it.beatsPerMinute })
    }

    @Test
    fun `detailed metric chunks preserve boundary and final endpoint samples exactly once`() {
        val start = Instant.ofEpochSecond(1_700_000_040L)
        val end = start.plusSeconds(120)
        val context = trackContext(
            start,
            end,
            setOf(
                HealthPermission.getWritePermission(HeartRateRecord::class),
                HealthPermission.getWritePermission(SpeedRecord::class),
                HealthPermission.getWritePermission(PowerRecord::class),
                HealthPermission.getWritePermission(StepsCadenceRecord::class)
            )
        )
        val times = listOf(0L, 59L, 60L, 119L, 120L).map(start::plusSeconds)
        val points = times.mapIndexed { index, time ->
            ActivityPoint(Date.from(time)).apply {
                setHeartRate(100 + index)
                speed = 1f + index
                power = 10f + index
                cadence = 80 + index
            }
        }

        val records = WorkoutTrackRecordBuilder.buildDetailedMetricRecords(points, ActivityKind.RUNNING, context)

        assertMetricSampleTimes(records.filterIsInstance<HeartRateRecord>().flatMap { it.samples }.map { it.time }, times)
        assertMetricSampleTimes(records.filterIsInstance<SpeedRecord>().flatMap { it.samples }.map { it.time }, times)
        assertMetricSampleTimes(records.filterIsInstance<PowerRecord>().flatMap { it.samples }.map { it.time }, times)
        assertMetricSampleTimes(records.filterIsInstance<StepsCadenceRecord>().flatMap { it.samples }.map { it.time }, times)
        val heartRateChunks = records.filterIsInstance<HeartRateRecord>()
        assertEquals(listOf(times.take(2), times.drop(2)), heartRateChunks.map { chunk -> chunk.samples.map { it.time } })
        assertEquals(
            heartRateChunks.map { it.metadata.clientRecordId }.distinct().size,
            heartRateChunks.size
        )

        val cyclingContext = context.copy(
            grantedPermissions = setOf(HealthPermission.getWritePermission(CyclingPedalingCadenceRecord::class))
        )
        val cyclingRecords = WorkoutTrackRecordBuilder.buildDetailedMetricRecords(points, ActivityKind.CYCLING, cyclingContext)
            .filterIsInstance<CyclingPedalingCadenceRecord>()
        assertMetricSampleTimes(cyclingRecords.flatMap { it.samples }.map { it.time }, times)
    }

    @Test
    fun `empty minute windows are omitted and final boundary sample stays in final chunk`() {
        val start = Instant.ofEpochSecond(1_700_000_040L)
        val end = start.plusSeconds(180)
        val context = trackContext(
            start,
            end,
            setOf(HealthPermission.getWritePermission(HeartRateRecord::class))
        )
        val points = listOf(
            ActivityPoint(Date.from(start.plusSeconds(5))).apply { setHeartRate(90) },
            ActivityPoint(Date.from(end)).apply { setHeartRate(100) }
        )

        val records = WorkoutTrackRecordBuilder.heartRateRecords(points, context)

        assertEquals(2, records.size)
        assertEquals(listOf(start, start.plusSeconds(120)), records.map { it.startTime })
        assertEquals(listOf(start.plusSeconds(60), end), records.map { it.endTime })
        assertMetricSampleTimes(records.flatMap { it.samples }.map { it.time }, listOf(start.plusSeconds(5), end))
    }

    @Test
    fun `metric chunk offsets follow zone changes at interval boundaries`() {
        val start = Instant.parse("2025-03-09T06:59:30Z")
        val end = Instant.parse("2025-03-09T07:00:30Z")
        val context = trackContext(
            start,
            end,
            setOf(HealthPermission.getWritePermission(HeartRateRecord::class)),
            ZoneId.of("America/New_York")
        )
        val points = listOf(
            ActivityPoint(Date.from(Instant.parse("2025-03-09T06:59:45Z"))).apply { setHeartRate(90) },
            ActivityPoint(Date.from(Instant.parse("2025-03-09T07:00:15Z"))).apply { setHeartRate(100) }
        )

        val records = WorkoutTrackRecordBuilder.heartRateRecords(points, context)

        assertEquals(2, records.size)
        assertEquals(ZoneOffset.ofHours(-5), records.first().startZoneOffset)
        assertEquals(ZoneOffset.ofHours(-4), records.first().endZoneOffset)
        assertEquals(ZoneOffset.ofHours(-4), records.last().startZoneOffset)
        assertEquals(ZoneOffset.ofHours(-4), records.last().endZoneOffset)
    }

    private fun trackContext(
        start: Instant,
        end: Instant,
        permissions: Set<String>,
        zoneId: ZoneId = ZoneOffset.UTC
    ) = WorkoutTrackBuildContext(
        startTime = start,
        endTime = end,
        metadata = Metadata.autoRecorded(Device(Device.TYPE_WATCH, "Test", "Watch")),
        workoutId = 42,
        recordVersion = 10,
        grantedPermissions = permissions,
        deviceName = "Watch",
        zoneId = zoneId
    )

    private fun assertMetricSampleTimes(actual: List<Instant>, expected: List<Instant>) {
        assertEquals(expected.sorted(), actual.sorted())
        assertEquals(expected.size, actual.size)
    }
}
