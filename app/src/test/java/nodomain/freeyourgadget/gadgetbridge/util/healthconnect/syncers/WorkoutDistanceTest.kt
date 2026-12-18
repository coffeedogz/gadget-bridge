package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUserSettings
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectWorkoutRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date

class WorkoutDistanceTest {
    private val deviceNamespace = "5b8f29f6-4d82-4c87-87c7-241ca645f42a"
    private val workoutId = 42L
    private val baseTs = 1_700_000_040L
    private val workoutStart = Instant.ofEpochSecond(baseTs)
    private val workoutEnd = Instant.ofEpochSecond(baseTs + 30 * 60)
    private val window = WorkoutWindow(workoutStart, workoutEnd)
    private val metadata = metadataWithClientRecordNamespace(
        Metadata.activelyRecorded(Device(Device.TYPE_WATCH, "Test", "Test")),
        deviceNamespace
    )

    private fun sample(endTs: Long, distanceCm: Int): ActivitySample =
        object : ActivitySample {
            override fun getTimestamp(): Int = endTs.toInt()
            override fun getProvider(): nodomain.freeyourgadget.gadgetbridge.devices.SampleProvider<*>? = null
            override fun getRawKind(): Int = ActivityKind.UNKNOWN.code
            override fun getKind(): ActivityKind = ActivityKind.UNKNOWN
            override fun getRawIntensity(): Int = 0
            override fun getIntensity(): Float = 0f
            override fun getSteps(): Int = 0
            override fun getDistanceCm(): Int = distanceCm
            override fun getActiveCalories(): Int = 0
            override fun getHeartRate(): Int = 0
            override fun setHeartRate(value: Int) {}
        }

    private fun workout(
        summaryData: ActivitySummaryData?,
        kind: ActivityKind = ActivityKind.RUNNING
    ): BaseActivitySummary = BaseActivitySummary().apply {
        startTime = Date.from(workoutStart)
        endTime = Date.from(workoutEnd)
        activityKind = kind.code
        this.summaryData = summaryData?.toJson()
    }

    private fun workoutWithId(
        summaryData: ActivitySummaryData?,
        kind: ActivityKind = ActivityKind.RUNNING
    ): BaseActivitySummary = workout(summaryData, kind).apply {
        id = workoutId
    }

    private fun summaryWithDistance(
        meters: Number,
        calibratedMeters: Number? = null
    ): ActivitySummaryData = ActivitySummaryData().apply {
        add(ActivitySummaryEntries.DISTANCE_METERS, meters, ActivitySummaryEntries.UNIT_METERS)
        calibratedMeters?.let {
            add(
                ActivitySummaryEntries.DISTANCE_METERS_CALIBRATED,
                it,
                ActivitySummaryEntries.UNIT_METERS
            )
        }
    }

    private fun point(timestamp: Instant, distanceMeters: Double): ActivityPoint =
        ActivityPoint(Date.from(timestamp)).apply {
            distance = distanceMeters
        }

    private fun trackWithLapDistances(): ActivityTrack = ActivityTrack().apply {
        setCurrentSegmentInfo(
            ActivityTrack.SegmentInfo(
                ActivityTrack.SegmentIntensity.ACTIVE,
                1_000,
                null,
                true
            )
        )
        addTrackPoint(point(workoutStart.plusSeconds(120), 0.0))
        addTrackPoint(point(workoutStart.plusSeconds(300), 0.0))
        startNewSegment(
            ActivityTrack.SegmentInfo(
                ActivityTrack.SegmentIntensity.ACTIVE,
                750,
                null,
                true
            )
        )
        addTrackPoint(point(workoutStart.plusSeconds(420), 0.0))
        addTrackPoint(point(workoutStart.plusSeconds(540), 0.0))
    }

    private fun device(supportsActivityDistance: Boolean): GBDevice {
        val coordinator = Mockito.mock(DeviceCoordinator::class.java)
        val device = object : GBDevice("00:11:22:33:44:55", "Test", "Test", null, DeviceType.TEST) {
            override fun getDeviceCoordinator(): DeviceCoordinator = coordinator
        }
        Mockito.`when`(coordinator.supportsActivityDistance(device))
            .thenReturn(supportsActivityDistance)
        return device
    }

    private fun plan(
        summaryData: ActivitySummaryData?,
        activityPoints: List<ActivityPoint> = emptyList(),
        activityTrack: ActivityTrack? = null,
        supportsActivityDistance: Boolean = false,
        samples: List<ActivitySample> = emptyList()
    ): WorkoutDistanceService.Plan = runBlocking {
        val device = device(supportsActivityDistance)
        val reader = object : HealthConnectSampleReader by Mockito.mock(
            HealthConnectSampleReader::class.java
        ) {
            override suspend fun activitySamples(
                device: GBDevice,
                startEpochSecond: Int,
                endEpochSecond: Int
            ): List<ActivitySample> = if (supportsActivityDistance) samples else emptyList()
        }
        WorkoutDistanceService.planWorkoutDistanceRecords(
            device = device,
            workout = workout(summaryData),
            window = window,
            activityPoints = activityPoints,
            activityTrack = activityTrack,
            zoneId = ZoneOffset.UTC,
            startOffset = ZoneOffset.UTC,
            endOffset = ZoneOffset.UTC,
            metadata = metadata,
            workoutId = workoutId,
            recordVersion = 1L,
            grantedPermissions = setOf(HealthPermission.getWritePermission(DistanceRecord::class)),
            sampleReader = reader
        )
    }

    @Test
    fun summaryDistancePrefersPositiveCalibratedDistanceAndFallsBackWhenInvalid() {
        assertEquals(4500.0, WorkoutDistanceService.summaryDistanceMeters(summaryWithDistance(4479, 4500)), 0.001)
        assertEquals(4479.0, WorkoutDistanceService.summaryDistanceMeters(summaryWithDistance(4479, 0)), 0.001)
        assertEquals(
            4479.0,
            WorkoutDistanceService.summaryDistanceMeters(
                summaryWithDistance(4479, Double.POSITIVE_INFINITY)
            ),
            0.001
        )
        assertEquals(
            4479.0,
            WorkoutDistanceService.summaryDistanceMeters(summaryWithDistance(4479, 1_000_001)),
            0.001
        )
    }

    @Test
    fun summaryOnlyWorkoutProducesOneDeterministicSessionRecord() {
        val plan = plan(summaryWithDistance(4040))
        val record = plan.records.filterIsInstance<DistanceRecord>().single()

        assertEquals(4040.0, record.distance.inMeters, 0.001)
        assertEquals(workoutStart, record.startTime)
        assertEquals(workoutEnd, record.endTime)
        assertEquals(
            distanceWorkoutSummaryClientRecordId(deviceNamespace, workoutId),
            record.metadata.clientRecordId
        )
        assertTrue(plan.deviceClientRecordIdsToReplace.isEmpty())
    }

    @Test
    fun workoutTrackPointsAreRecordedRawWithTimestampIdentity() {
        val points = listOf(
            point(workoutStart.plusSeconds(10), 25.0),
            point(workoutStart.plusSeconds(20), 50.0)
        )
        val plan = plan(
            summaryWithDistance(4040),
            activityPoints = points,
            supportsActivityDistance = true,
            samples = listOf(
                sample(baseTs - 30, 100),
                sample(baseTs + 30, 100),
                sample(baseTs + 90, 100)
            )
        )
        val records = plan.records.filterIsInstance<DistanceRecord>()

        assertEquals(listOf(25.0, 25.0), records.map { it.distance.inMeters })
        assertEquals(
            distanceWorkoutSampleClientRecordId(
                deviceNamespace,
                workoutId,
                workoutStart.toEpochMilli(),
                workoutStart.plusSeconds(10).toEpochMilli()
            ),
            records[0].metadata.clientRecordId
        )
        assertEquals(
            distanceWorkoutSampleClientRecordId(
                deviceNamespace,
                workoutId,
                workoutStart.plusSeconds(10).toEpochMilli(),
                workoutStart.plusSeconds(20).toEpochMilli()
            ),
            records[1].metadata.clientRecordId
        )
        assertEquals(
            setOf(distanceClientRecordId(deviceNamespace, baseTs)),
            plan.deviceClientRecordIdsToReplace
        )
    }

    @Test
    fun workoutDistanceRecordKeysMirrorPublicationPrecedence() {
        val summary = workoutWithId(summaryWithDistance(4040))
        val points = listOf(
            point(workoutStart.plusSeconds(10), 25.0),
            point(workoutStart.plusSeconds(20), 50.0)
        )
        val track = trackWithLapDistances()

        assertEquals(
            setOf(
                distanceWorkoutSampleRecordKey(
                    workoutId,
                    workoutStart.toEpochMilli(),
                    workoutStart.plusSeconds(10).toEpochMilli()
                ),
                distanceWorkoutSampleRecordKey(
                    workoutId,
                    workoutStart.plusSeconds(10).toEpochMilli(),
                    workoutStart.plusSeconds(20).toEpochMilli()
                )
            ),
            WorkoutDistanceService.workoutDistanceRecordKeys(
                summary,
                points,
                track,
                "Test"
            )
        )
        assertEquals(
            setOf(
                distanceWorkoutPartRecordKey(
                    workoutId,
                    workoutStart.plusSeconds(120).toEpochMilli()
                ),
                distanceWorkoutPartRecordKey(
                    workoutId,
                    workoutStart.plusSeconds(420).toEpochMilli()
                )
            ),
            WorkoutDistanceService.workoutDistanceRecordKeys(
                summary,
                emptyList(),
                track,
                "Test"
            )
        )
        assertEquals(
            setOf(distanceWorkoutSummaryRecordKey(workoutId)),
            WorkoutDistanceService.workoutDistanceRecordKeys(
                summary,
                emptyList(),
                null,
                "Test"
            )
        )
        assertEquals(
            emptySet<String>(),
            WorkoutDistanceService.workoutDistanceRecordKeys(
                workoutWithId(null),
                emptyList(),
                null,
                "Test"
            )
        )
    }

    @Test
    fun lapAndSegmentDistanceIsRawAndTakenBeforeSummaryFallback() {
        val track = trackWithLapDistances()

        val plan = plan(summaryWithDistance(4040), activityTrack = track)
        val records = plan.records.filterIsInstance<DistanceRecord>()

        assertEquals(listOf(1_000.0, 750.0), records.map { it.distance.inMeters })
        assertEquals(workoutStart.plusSeconds(120), records[0].startTime)
        assertEquals(workoutStart.plusSeconds(300), records[0].endTime)
        assertEquals(
            distanceWorkoutPartClientRecordId(
                deviceNamespace,
                workoutId,
                workoutStart.plusSeconds(120).toEpochMilli()
            ),
            records[0].metadata.clientRecordId
        )
    }

    @Test
    fun rawPointSampleIdsDoNotDependOnWorkoutIndexesAndRemainStableWhenWorkoutGrows() {
        val firstPoint = point(workoutStart.plusSeconds(10), 10.0)
        val secondPoint = point(workoutStart.plusSeconds(20), 20.0)
        val thirdPoint = point(workoutStart.plusSeconds(30), 30.0)

        val original = plan(
            ActivitySummaryData(),
            activityPoints = listOf(firstPoint, secondPoint)
        ).records.mapNotNull { it.metadata.clientRecordId }
        val grown = plan(
            ActivitySummaryData(),
            activityPoints = listOf(firstPoint, secondPoint, thirdPoint)
        ).records.mapNotNull { it.metadata.clientRecordId }

        assertEquals(original, grown.take(original.size))
        assertEquals(3, grown.distinct().size)
    }

    @Test
    fun deviceMinuteRecordsTouchingWorkoutOwnedIntervalsAreReplaced() {
        val record = plan(summaryWithDistance(1025)).records.single()
        val samples = listOf(
            sample(baseTs - 30, 100),
            sample(baseTs + 30, 100),
            sample(baseTs + 30 * 60, 100),
            sample(baseTs + 30 * 60 + 60, 100)
        )

        val ids = WorkoutDistanceService.deviceMinuteRecordIdsOverlapping(
            samples,
            deviceNamespace,
            listOf(record)
        )

        assertEquals(
            setOf(
                distanceClientRecordId(deviceNamespace, baseTs),
                distanceClientRecordId(deviceNamespace, baseTs + 29 * 60)
            ),
            ids
        )
    }

    @Test
    fun workoutOwnedWindowsUseOnlyIntervalsThatTheWorkoutOwns() {
        val points = listOf(
            point(workoutStart.plusSeconds(10), 25.0),
            point(workoutStart.plusSeconds(20), 50.0),
            point(workoutStart.plusSeconds(70), 75.0)
        )

        val windows = WorkoutDistanceService.workoutOwnedWindows(
            workout(summaryWithDistance(4040)),
            points,
            null,
            "Test"
        )

        assertEquals(
            listOf(
                WorkoutWindow(workoutStart, workoutStart.plusSeconds(10)),
                WorkoutWindow(workoutStart.plusSeconds(10), workoutStart.plusSeconds(20)),
                WorkoutWindow(workoutStart.plusSeconds(20), workoutStart.plusSeconds(70))
            ),
            windows
        )
    }

    @Test
    fun deviceSamplesInUntouchedMinutesOfSameSliceRemainDeviceOwned() {
        val points = listOf(
            point(workoutStart.plusSeconds(120), 0.0),
            point(workoutStart.plusSeconds(130), 25.0),
            point(workoutStart.plusSeconds(140), 50.0)
        )
        val owned = WorkoutDistanceService.workoutOwnedWindows(
            workout(null),
            points,
            null,
            "Test"
        )
        val samples = listOf(
            sample(baseTs + 60, 100), // minute ending at +60: untouched
            sample(baseTs + 120, 100), // claimed by [start+120, start+130]
            sample(baseTs + 180, 100), // claimed by [start+130, start+140]
            sample(baseTs + 240, 100) // untouched
        )

        val kept = DistanceSyncer.excludeWorkoutWindows(samples, owned)

        assertEquals(listOf(samples[0], samples[1], samples[3]), kept)
    }

    @Test
    fun missingDistancePermissionDoesNotQueryWorkoutWindows() = runBlocking {
        var queriedWorkouts = false
        val workouts = object : HealthConnectWorkoutRepository by Mockito.mock(
            HealthConnectWorkoutRepository::class.java
        ) {
            override suspend fun workoutWindows(
                device: GBDevice,
                from: Instant,
                to: Instant,
                useDetailedSync: Boolean
            ): List<WorkoutWindow> {
                queriedWorkouts = true
                return emptyList()
            }
        }
        val settings = object : HealthConnectUserSettings {
            override suspend fun selectedDeviceAddresses(): Set<String> = emptySet()
            override suspend fun isDeviceSelected(address: String): Boolean = false
            override suspend fun initialSyncStartEpochSecond(): Long? = null
            override suspend fun detailedWorkoutSyncEnabled(): Boolean = true
            override suspend fun isHealthConnectEnabled(): Boolean = true
        }
        val device = device(supportsActivityDistance = true)
        val slice = SyncerTestFactory.slice(
            client = Mockito.mock(HealthConnectClient::class.java),
            device = device,
            metadata = Metadata.unknownRecordingMethod(),
            zoneId = ZoneOffset.UTC,
            start = workoutStart,
            end = workoutEnd,
            permissions = emptySet()
        )

        val statistics = DistanceSyncer.sync(
            slice,
            listOf(sample(baseTs + 60, 100)),
            workouts,
            settings
        )

        assertFalse(queriedWorkouts)
        assertTrue(statistics.skippedReason.orEmpty().contains("Distance"))
    }
}
