package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.reflect.KClass

// Guards issue #5735: a sub-minute (per-second) device such as InfiniTime/PineTime emitted one
// 1-minute StepsRecord per sample, so nine samples in a minute produced nine overlapping records
// that Health Connect did not sum (it kept one), dropping most of the steps. Samples must collapse
// to a single non-overlapping per-minute record.
class ActivitySampleMinuteBucketingTest {

    private val offset: ZoneOffset = ZoneOffset.UTC
    private val device = "test-device"
    private val metadata: Metadata = Metadata.autoRecorded(
        Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test")
    )
    private val version = 1_700_000_500_000L

    // A concrete syncer so the base-class bucketByMinute can be exercised; convertMinute is unused.
    private object ProbeSyncer : AbstractActivitySampleSyncer<StepsRecord>() {
        override val logger: Logger = LoggerFactory.getLogger("test")
        override val recordClass: KClass<StepsRecord> = StepsRecord::class
        override fun convertMinute(
            endTs: Instant,
            minuteSamples: List<ActivitySample>,
            startOffset: ZoneOffset,
            endOffset: ZoneOffset,
            metadata: Metadata,
            deviceName: String,
            version: Long
        ): StepsRecord? = null
    }

    private fun sample(
        ts: Long,
        steps: Int = 0,
        distanceCm: Int = ActivitySample.NOT_MEASURED,
        calories: Int = ActivitySample.NOT_MEASURED
    ): ActivitySample = object : ActivitySample {
        override fun getProvider() = null
        override fun getRawKind() = 0
        override fun getKind() = ActivityKind.ACTIVITY
        override fun getRawIntensity() = ActivitySample.NOT_MEASURED
        override fun getIntensity() = 0f
        override fun getSteps() = steps
        override fun getDistanceCm() = distanceCm
        override fun getActiveCalories() = calories
        override fun getHeartRate() = ActivitySample.NOT_MEASURED
        override fun setHeartRate(value: Int) {}
        override fun getTimestamp() = ts.toInt()
    }

    // The issue #5735 shape: 9 per-second samples (total 26) inside one minute.
    private val minute = (1_700_000_040L / 60) * 60
    private val perSecondSamples = listOf(
        sample(minute + 13, 10),
        sample(minute + 15, 2),
        sample(minute + 16, 2),
        sample(minute + 18, 2),
        sample(minute + 19, 2),
        sample(minute + 21, 2),
        sample(minute + 22, 2),
        sample(minute + 23, 2),
        sample(minute + 24, 2)
    )

    @Test
    fun perSecondSamples_collapseToOneBucket() {
        val buckets = ProbeSyncer.bucketByMinute(perSecondSamples)
        assertEquals(1, buckets.size)
        assertEquals(9, buckets.first().second.size)
        // Samples at minute+13..minute+24 land in the [minute, minute+60) bucket that contains them.
        assertEquals(Instant.ofEpochSecond(minute + 60), buckets.first().first)
    }

    @Test
    fun bucketByMinute_boundarySampleClosesPrecedingMinute() {
        // A sample exactly on a minute boundary is attributed to the record ending at that
        // boundary, so a per-minute device (which stamps the end of the minute) maps unchanged.
        val buckets = ProbeSyncer.bucketByMinute(listOf(sample(minute, 5)))
        assertEquals(1, buckets.size)
        assertEquals(Instant.ofEpochSecond(minute), buckets.first().first)
    }

    @Test
    fun `distance slices use fixed five-minute UTC boundaries with closing-edge membership`() {
        assertEquals(0L, distanceSliceEndForEndTime(0L))
        assertEquals(300L, distanceSliceEndForEndTime(1L))
        assertEquals(300L, distanceSliceEndForEndTime(300L))
        assertEquals(600L, distanceSliceEndForEndTime(301L))

        val sliceEnd = 1_700_000_100L
        val buckets = DistanceSyncer.bucketByMinute(
            listOf(
                sample(sliceEnd - 30, distanceCm = 10),
                sample(sliceEnd, distanceCm = 20),
                sample(sliceEnd + 30, distanceCm = 30)
            )
        )
        assertEquals(
            listOf(Instant.ofEpochSecond(sliceEnd), Instant.ofEpochSecond(sliceEnd + 60)),
            buckets.map { it.first }
        )
    }

    @Test
    fun `given negative timestamps when finding minute end then uses ceiling division`() {
        assertEquals(-60L, minuteBucketEnd(-61L))
        assertEquals(-60L, minuteBucketEnd(-60L))
        assertEquals(-120L, minuteBucketEnd(-121L))
    }

    // The issue #5735 guard: driving the real record-building path (not just bucketByMinute or
    // convertMinute in isolation) must yield exactly one record per minute, summed, whose interval
    // contains the samples. Reverting to one-record-per-sample produces nine records and fails here.
    @Test
    fun buildRecords_perSecondSamplesProduceOneRecordPerMinute_withSummedCount() {
        val built = StepsSyncer.buildRecords(
            perSecondSamples,
            ZoneOffset.UTC,
            metadata,
            device,
            version,
            Instant.ofEpochSecond(minute - 3600),
            Instant.ofEpochSecond(minute + 3600)
        )
        val records = built.records
        assertEquals(1, records.size)
        assertEquals(26L, records.first().count)
        assertEquals(Instant.ofEpochSecond(minute), records.first().startTime)
        assertEquals(Instant.ofEpochSecond(minute + 60), records.first().endTime)
        assertEquals(0, built.skippedCount)
        // The cursor is the latest raw sample timestamp, not the ceil'd bucket end (minute+60),
        // so it never advances past the samples it covers.
        assertEquals(Instant.ofEpochSecond(minute + 24), built.latestSampleTs)
    }

    @Test
    fun buildRecords_cursorNeverExceedsSliceEnd() {
        // A sample inside a non-minute-aligned slice end must not push the cursor past the slice:
        // the ceil'd bucket end (minute+60) exceeds sliceEnd, but the raw sample timestamp does not.
        val sliceEnd = Instant.ofEpochSecond(minute + 30)
        val built = StepsSyncer.buildRecords(
            listOf(sample(minute + 25, 5)),
            ZoneOffset.UTC,
            metadata,
            device,
            version,
            Instant.ofEpochSecond(minute - 3600),
            sliceEnd
        )
        assertNotNull(built.latestSampleTs)
        assertFalse(built.latestSampleTs!!.isAfter(sliceEnd))
    }

    @Test
    fun buildRecords_dropsSamplesAfterSliceEndFromStraddlingBucket() {
        val sliceEnd = Instant.ofEpochSecond(minute + 30)
        val built = StepsSyncer.buildRecords(
            listOf(sample(minute + 25, 5), sample(minute + 40, 7)),
            ZoneOffset.UTC,
            metadata,
            device,
            version,
            Instant.ofEpochSecond(minute - 3600),
            sliceEnd
        )

        assertEquals(5L, built.records.single().count)
        assertEquals(Instant.ofEpochSecond(minute + 25), built.latestSampleTs)
    }

    @Test
    fun buildRecords_distancePerSecondSamplesProduceOneRecordPerMinute() {
        val built = DistanceSyncer.buildRecords(
            listOf(sample(minute + 13, distanceCm = 100), sample(minute + 20, distanceCm = 50)),
            ZoneOffset.UTC,
            metadata,
            device,
            version,
            Instant.ofEpochSecond(minute - 3600),
            Instant.ofEpochSecond(minute + 3600)
        )
        val records = built.records
        assertEquals(1, records.size)
        assertEquals(Length.meters(1.5), (records.first() as DistanceRecord).distance)
    }

    @Test
    fun `steps and active calories use utc minute start for record identity`() {
        val namespace = "steps-calories-namespace"
        val namespacedMetadata = metadataWithClientRecordNamespace(metadata, namespace)
        val samples = listOf(
            sample(minute + 13, steps = 10, calories = 20)
        )
        val sliceStart = Instant.ofEpochSecond(minute - 3600)
        val sliceEnd = Instant.ofEpochSecond(minute + 3600)

        val steps = StepsSyncer.buildRecords(
            samples,
            offset,
            namespacedMetadata,
            device,
            version,
            sliceStart,
            sliceEnd
        ).records.single()
        val calories = ActiveCaloriesSyncer.buildRecords(
            samples,
            offset,
            namespacedMetadata,
            device,
            version,
            sliceStart,
            sliceEnd
        ).records.single()

        assertEquals(
            clientRecordId(namespace, RecordType.STEPS, minute.toString()),
            steps.metadata.clientRecordId
        )
        assertEquals(
            clientRecordId(namespace, RecordType.ACTIVE_CALORIES, minute.toString()),
            calories.metadata.clientRecordId
        )
    }

    @Test
    fun buildRecords_activeCaloriesPerSecondSamplesProduceOneRecordPerMinute() {
        val built = ActiveCaloriesSyncer.buildRecords(
            listOf(sample(minute + 13, calories = 10), sample(minute + 20, calories = 20)),
            ZoneOffset.UTC,
            metadata,
            device,
            version,
            Instant.ofEpochSecond(minute - 3600),
            Instant.ofEpochSecond(minute + 3600)
        )
        val records = built.records
        assertEquals(1, records.size)
        assertEquals(Energy.calories(30.0), (records.first() as ActiveCaloriesBurnedRecord).energy)
    }

    @Test
    fun `given extreme activity samples when summing minute metrics then does not overflow Int`() {
        val samples = listOf(
            sample(minute + 10, steps = Int.MAX_VALUE, distanceCm = Int.MAX_VALUE, calories = Int.MAX_VALUE),
            sample(minute + 20, steps = Int.MAX_VALUE, distanceCm = Int.MAX_VALUE, calories = Int.MAX_VALUE),
            sample(minute + 30, steps = 3, distanceCm = 3, calories = 3)
        )
        val start = Instant.ofEpochSecond(minute - 60)
        val end = Instant.ofEpochSecond(minute + 60)

        assertEquals(
            1,
            StepsSyncer.buildRecords(samples, ZoneOffset.UTC, metadata, device, version, start, end).skippedCount
        )
        assertEquals(
            1,
            DistanceSyncer.buildRecords(samples, ZoneOffset.UTC, metadata, device, version, start, end).skippedCount
        )
        assertEquals(
            1,
            ActiveCaloriesSyncer.buildRecords(samples, ZoneOffset.UTC, metadata, device, version, start, end).skippedCount
        )
    }

    @Test
    fun buildRecords_springForwardMinuteUsesOffsetForEachEndpoint() {
        assertDstTransitionOffsets(
            zoneId = ZoneId.of("America/New_York"),
            transition = Instant.parse("2025-03-09T07:00:00Z"),
            expectedStartOffset = ZoneOffset.ofHours(-5),
            expectedEndOffset = ZoneOffset.ofHours(-4)
        )
    }

    @Test
    fun buildRecords_fallBackMinuteUsesOffsetForEachEndpoint() {
        assertDstTransitionOffsets(
            zoneId = ZoneId.of("America/New_York"),
            transition = Instant.parse("2025-11-02T06:00:00Z"),
            expectedStartOffset = ZoneOffset.ofHours(-4),
            expectedEndOffset = ZoneOffset.ofHours(-5)
        )
    }

    private fun assertDstTransitionOffsets(
        zoneId: ZoneId,
        transition: Instant,
        expectedStartOffset: ZoneOffset,
        expectedEndOffset: ZoneOffset
    ) {
        val samples = listOf(
            sample(transition.epochSecond - 1, steps = 1, distanceCm = 100, calories = 1)
        )
        val sliceStart = transition.minusSeconds(3600)
        val sliceEnd = transition.plusSeconds(3600)

        val steps = StepsSyncer.buildRecords(
            samples, zoneId, metadata, device, version, sliceStart, sliceEnd
        ).records.single()
        val calories = ActiveCaloriesSyncer.buildRecords(
            samples, zoneId, metadata, device, version, sliceStart, sliceEnd
        ).records.single()
        val distance = DistanceSyncer.buildRecords(
            samples, zoneId, metadata, device, version, sliceStart, sliceEnd
        ).records.single()

        assertMinuteOffsets(
            transition, steps.startTime, steps.endTime, steps.startZoneOffset, steps.endZoneOffset,
            expectedStartOffset, expectedEndOffset
        )
        assertMinuteOffsets(
            transition, calories.startTime, calories.endTime, calories.startZoneOffset, calories.endZoneOffset,
            expectedStartOffset, expectedEndOffset
        )
        assertMinuteOffsets(
            transition, distance.startTime, distance.endTime, distance.startZoneOffset, distance.endZoneOffset,
            expectedStartOffset, expectedEndOffset
        )
    }

    private fun assertMinuteOffsets(
        transition: Instant,
        startTime: Instant,
        endTime: Instant,
        startZoneOffset: ZoneOffset?,
        endZoneOffset: ZoneOffset?,
        expectedStartOffset: ZoneOffset,
        expectedEndOffset: ZoneOffset
    ) {
        assertEquals(transition.minusSeconds(60), startTime)
        assertEquals(transition, endTime)
        assertEquals(expectedStartOffset, startZoneOffset)
        assertEquals(expectedEndOffset, endZoneOffset)
    }

    // check that sparse samples' totals (#7391) are correct
    @Test
    fun buildRecords_samplesMoreThanMinuteApartPreserveTotalsForAllActivityMetrics() {
        val samples = listOf(
            sample(minute + 13, steps = 10, distanceCm = 100, calories = 100),
            sample(minute + 10 * 60 + 20, steps = 20, distanceCm = 250, calories = 200),
            sample(minute + 20 * 60 + 30, steps = 30, distanceCm = 300, calories = 300)
        )
        val sliceStart = Instant.ofEpochSecond(minute - 3600)
        val sliceEnd = Instant.ofEpochSecond(minute + 3600)

        val steps = StepsSyncer.buildRecords(samples, offset, metadata, device, version, sliceStart, sliceEnd).records
        val calories = ActiveCaloriesSyncer.buildRecords(samples, offset, metadata, device, version, sliceStart, sliceEnd).records
        val distances = DistanceSyncer.buildRecords(samples, offset, metadata, device, version, sliceStart, sliceEnd).records

        assertEquals(60L, steps.sumOf { it.count })
        assertEquals(600.0, calories.sumOf { it.energy.inCalories }, 0.001)
        assertEquals(6.5, distances.sumOf { it.distance.inMeters }, 0.001)
    }

    @Test
    fun convertMinute_sumsPerSecondSamples() {
        val record = StepsSyncer.convertMinute(
            Instant.ofEpochSecond(minute), perSecondSamples, offset, offset, metadata, device, version
        )
        assertNotNull(record)
        assertEquals(26L, record!!.count)
    }

    @Test
    fun convertMinute_intervalIsASingleNonOverlappingMinute() {
        val record = StepsSyncer.convertMinute(
            Instant.ofEpochSecond(minute), perSecondSamples, offset, offset, metadata, device, version
        )
        assertEquals(Instant.ofEpochSecond(minute - 60), record!!.startTime)
        assertEquals(Instant.ofEpochSecond(minute), record.endTime)
    }

    @Test
    fun convertMinute_notMeasuredDoesNotCorruptSum() {
        val samples = listOf(sample(minute + 5, ActivitySample.NOT_MEASURED), sample(minute + 10, 5))
        val record = StepsSyncer.convertMinute(
            Instant.ofEpochSecond(minute), samples, offset, offset, metadata, device, version
        )
        assertEquals(5L, record!!.count)
    }

    @Test
    fun convertMinute_perMinuteSampleUnchanged() {
        // A per-minute device (e.g. Garmin): one sample at the minute boundary maps to itself.
        val samples = listOf(sample(minute, 42))
        val record = StepsSyncer.convertMinute(
            Instant.ofEpochSecond(minute), samples, offset, offset, metadata, device, version
        )
        assertEquals(42L, record!!.count)
        assertEquals(Instant.ofEpochSecond(minute - 60), record.startTime)
        assertEquals(Instant.ofEpochSecond(minute), record.endTime)
    }

    @Test
    fun convertMinute_allZeroReturnsNull() {
        val samples = listOf(sample(minute + 5, 0), sample(minute + 10, ActivitySample.NOT_MEASURED))
        assertNull(
            StepsSyncer.convertMinute(
                Instant.ofEpochSecond(minute), samples, offset, offset, metadata, device, version
            )
        )
    }

    @Test
    fun bucketByMinute_keepsAdjacentMinutesSeparate() {
        // One sample in each of two consecutive minutes stays in two buckets.
        val samples = listOf(sample(minute + 30, 3), sample(minute + 90, 7))
        assertEquals(2, ProbeSyncer.bucketByMinute(samples).size)
    }
}
