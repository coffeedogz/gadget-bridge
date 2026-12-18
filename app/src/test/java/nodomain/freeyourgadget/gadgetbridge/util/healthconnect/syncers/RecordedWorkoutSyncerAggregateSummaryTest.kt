package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import android.content.Context
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class RecordedWorkoutSyncerAggregateSummaryTest {
    private val start = Instant.ofEpochSecond(1_700_000_000L)
    private val end = start.plusSeconds(1_800)
    private val midpoint = start.plusSeconds(900)
    private val deviceNamespace = "5b8f29f6-4d82-4c87-87c7-241ca645f42a"
    private val metadata = metadataWithClientRecordNamespace(
        Metadata.unknownRecordingMethod(Device(type = Device.TYPE_WATCH, manufacturer = "Garmin", model = "Fenix 9 Pro Solar")),
        deviceNamespace
    )
    private val context: Context = Mockito.mock(Context::class.java)
    private val heartRatePermission =
        HealthPermission.getWritePermission(HeartRateRecord::class)
    private val powerPermission =
        HealthPermission.getWritePermission(PowerRecord::class)
    private val speedPermission =
        HealthPermission.getWritePermission(SpeedRecord::class)
    private val cyclingCadencePermission =
        HealthPermission.getWritePermission(CyclingPedalingCadenceRecord::class)

    private fun device(): GBDevice {
        val coordinator = Mockito.mock(DeviceCoordinator::class.java)
        val device = object : GBDevice(
            "00:11:22:33:44:55",
            "Fenix 9 Pro Solar",
            "Fenix 9 Pro Solar",
            null,
            DeviceType.TEST
        ) {
            override fun getDeviceCoordinator(): DeviceCoordinator = coordinator
        }
        Mockito.`when`(coordinator.supportsActiveCalories(device)).thenReturn(true)
        return device
    }

    private fun summary(
        heartRate: Number? = null,
        power: Number? = null,
        averageSpeedKmph: Number? = null,
        averagePaceSecondsPerKm: Number? = null,
        cadence: Number? = null
    ): String = ActivitySummaryData().apply {
        heartRate?.let {
            add(ActivitySummaryEntries.HR_AVG, it, ActivitySummaryEntries.UNIT_BPM, true)
        }
        power?.let {
            add(ActivitySummaryEntries.AVG_POWER, it, ActivitySummaryEntries.UNIT_WATT, true)
        }
        averageSpeedKmph?.let {
            add(ActivitySummaryEntries.SPEED_AVG, it, ActivitySummaryEntries.UNIT_KMPH, true)
        }
        averagePaceSecondsPerKm?.let {
            add(ActivitySummaryEntries.PACE_AVG_SECONDS_KM, it, ActivitySummaryEntries.UNIT_SECONDS_PER_KM, true)
        }
        cadence?.let {
            add(ActivitySummaryEntries.CADENCE_AVG, it, ActivitySummaryEntries.UNIT_REVS_PER_MINUTE, true)
        }
    }.toJson()

    private fun workout(summaryData: String): BaseActivitySummary = BaseActivitySummary().apply {
        name = "Tempo ride"
        activityKind = ActivityKind.CYCLING.code
        this.summaryData = summaryData
    }

    private fun aggregateRecords(
        summaryData: String,
        grantedPermissions: Set<String>,
        zoneId: ZoneId = ZoneOffset.UTC,
        workoutStart: Instant = start,
        workoutEnd: Instant = end
    ): List<Record> = WorkoutRecordBuilder.buildAggregate(
        WorkoutBuildContext(
            workout = workout(summaryData),
            activityTrack = null,
            activityPoints = emptyList(),
            sets = emptyList(),
            startTime = workoutStart,
            endTime = workoutEnd,
            startOffset = zoneId.rules.getOffset(workoutStart),
            endOffset = zoneId.rules.getOffset(workoutEnd),
            metadata = metadata,
            workoutId = 99L,
            recordVersion = 1234L,
            grantedPermissions = grantedPermissions,
            device = device(),
            activityKind = ActivityKind.CYCLING,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
            stringProvider = SyncerTestFactory.stringProvider,
            zoneId = zoneId
        )
    )

    @Test
    fun aggregateWorkoutWritesSummaryHeartRateAtMidpoint() {
        val records = aggregateRecords(
            summaryData = summary(heartRate = 142),
            grantedPermissions = setOf(heartRatePermission)
        )

        val record = records.filterIsInstance<HeartRateRecord>().single()
        assertEquals(midpoint, record.startTime)
        assertEquals(midpoint, record.endTime)
        assertEquals(ZoneOffset.UTC, record.startZoneOffset)
        assertEquals(ZoneOffset.UTC, record.endZoneOffset)
        val sample = record.samples.single()
        assertEquals(midpoint, sample.time)
        assertEquals(142L, sample.beatsPerMinute)
        assertEquals(
            WorkoutSyncerUtils.workoutClientRecordId(
                deviceNamespace,
                WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE,
                99L
            ),
            record.metadata.clientRecordId
        )
        assertEquals(1234L, record.metadata.clientRecordVersion)
    }

    @Test
    fun aggregateWorkoutConvertsSummarySpeedFromKmphToMetersPerSecond() {
        val records = aggregateRecords(
            summaryData = summary(averageSpeedKmph = 10),
            grantedPermissions = setOf(speedPermission)
        )

        val record = records.filterIsInstance<SpeedRecord>().single()
        assertEquals(midpoint, record.startTime)
        assertEquals(midpoint, record.endTime)
        assertEquals(10.0 / 3.6, record.samples.single().speed.inMetersPerSecond, 0.001)
    }

    @Test
    fun aggregateWorkoutConvertsSummaryPaceToSpeed() {
        val records = aggregateRecords(
            summaryData = summary(averagePaceSecondsPerKm = 300),
            grantedPermissions = setOf(speedPermission)
        )

        val record = records.filterIsInstance<SpeedRecord>().single()
        assertEquals(1000.0 / 300.0, record.samples.single().speed.inMetersPerSecond, 0.001)
    }

    @Test
    fun aggregateWorkoutWritesSummaryPowerAtMidpoint() {
        val records = aggregateRecords(
            summaryData = summary(power = 245.5),
            grantedPermissions = setOf(powerPermission)
        )

        val record = records.filterIsInstance<PowerRecord>().single()
        assertEquals(midpoint, record.startTime)
        assertEquals(midpoint, record.endTime)
        assertEquals(ZoneOffset.UTC, record.startZoneOffset)
        assertEquals(ZoneOffset.UTC, record.endZoneOffset)
        val sample = record.samples.single()
        assertEquals(midpoint, sample.time)
        assertEquals(245.5, sample.power.inWatts, 0.001)
        assertEquals(
            WorkoutSyncerUtils.workoutClientRecordId(
                deviceNamespace,
                WorkoutSyncerUtils.RECORD_TYPE_POWER,
                99L
            ),
            record.metadata.clientRecordId
        )
        assertEquals(1234L, record.metadata.clientRecordVersion)
    }

    @Test
    fun aggregateWorkoutSummaryRecordsUseMidpointOffsetAcrossDstTransition() {
        val zoneId = ZoneId.of("America/New_York")
        val workoutStart = Instant.parse("2025-03-09T06:50:00Z")
        val workoutEnd = Instant.parse("2025-03-09T07:10:00Z")
        val midpoint = Instant.parse("2025-03-09T07:00:00Z")
        val expectedOffset = ZoneOffset.ofHours(-4)
        val records = aggregateRecords(
            summaryData = summary(heartRate = 142, power = 245.5, averageSpeedKmph = 10, cadence = 90),
            grantedPermissions = setOf(
                heartRatePermission,
                powerPermission,
                speedPermission,
                cyclingCadencePermission
            ),
            zoneId = zoneId,
            workoutStart = workoutStart,
            workoutEnd = workoutEnd
        )

        val speed = records.filterIsInstance<SpeedRecord>().single()
        assertEquals(midpoint, speed.startTime)
        assertEquals(expectedOffset, speed.startZoneOffset)
        assertEquals(expectedOffset, speed.endZoneOffset)

        val heartRate = records.filterIsInstance<HeartRateRecord>().single()
        assertEquals(midpoint, heartRate.startTime)
        assertEquals(expectedOffset, heartRate.startZoneOffset)
        assertEquals(expectedOffset, heartRate.endZoneOffset)

        val power = records.filterIsInstance<PowerRecord>().single()
        assertEquals(midpoint, power.startTime)
        assertEquals(expectedOffset, power.startZoneOffset)
        assertEquals(expectedOffset, power.endZoneOffset)

        val cadence = records.filterIsInstance<CyclingPedalingCadenceRecord>().single()
        assertEquals(midpoint, cadence.startTime)
        assertEquals(expectedOffset, cadence.startZoneOffset)
        assertEquals(expectedOffset, cadence.endZoneOffset)
    }

    @Test
    fun heartRatePermissionAloneDoesNotAuthorizePowerRecord() {
        val records = aggregateRecords(
            summaryData = summary(heartRate = 142, power = 245.5),
            grantedPermissions = setOf(heartRatePermission)
        )

        assertEquals(1, records.filterIsInstance<HeartRateRecord>().size)
        assertTrue(records.filterIsInstance<PowerRecord>().isEmpty())
    }

    @Test
    fun powerPermissionAloneDoesNotAuthorizeHeartRateRecord() {
        val records = aggregateRecords(
            summaryData = summary(heartRate = 142, power = 245.5),
            grantedPermissions = setOf(powerPermission)
        )

        assertTrue(records.filterIsInstance<HeartRateRecord>().isEmpty())
        assertEquals(1, records.filterIsInstance<PowerRecord>().size)
    }

    @Test
    fun aggregateWorkoutSkipsMissingSummaryHeartRateAndPower() {
        val records = aggregateRecords(
            summaryData = summary(),
            grantedPermissions = setOf(heartRatePermission, powerPermission)
        )

        assertTrue(records.filterIsInstance<HeartRateRecord>().isEmpty())
        assertTrue(records.filterIsInstance<PowerRecord>().isEmpty())
    }

    @Test
    fun aggregateWorkoutSkipsSentinelAndOutOfRangeSummaryValues() {
        val records = aggregateRecords(
            summaryData = summary(heartRate = 255, power = 100_001),
            grantedPermissions = setOf(heartRatePermission, powerPermission)
        )

        assertTrue(records.filterIsInstance<HeartRateRecord>().isEmpty())
        assertTrue(records.filterIsInstance<PowerRecord>().isEmpty())
    }

    @Test
    fun aggregateWorkoutAcceptsHeartRateThroughHealthConnectUpperLimit() {
        listOf(299 to 299L, 300 to 300L).forEach { (heartRate, expected) ->
            val records = aggregateRecords(
                summaryData = summary(heartRate = heartRate),
                grantedPermissions = setOf(heartRatePermission)
            )

            assertEquals(expected, records.filterIsInstance<HeartRateRecord>().single().samples.single().beatsPerMinute)
        }

        val aboveLimit = aggregateRecords(
            summaryData = summary(heartRate = 301),
            grantedPermissions = setOf(heartRatePermission)
        )
        assertTrue(aboveLimit.filterIsInstance<HeartRateRecord>().isEmpty())
    }

    @Test
    fun aggregateWorkoutAcceptsHealthConnectBoundaryValues() {
        val lowerHeartRate = aggregateRecords(
            summaryData = summary(heartRate = 1, power = 0),
            grantedPermissions = setOf(heartRatePermission, powerPermission)
        )
        assertEquals(1L, lowerHeartRate.filterIsInstance<HeartRateRecord>().single().samples.single().beatsPerMinute)
        assertTrue(lowerHeartRate.filterIsInstance<PowerRecord>().isEmpty())

        val upperValues = aggregateRecords(
            summaryData = summary(heartRate = 300, power = 100_000),
            grantedPermissions = setOf(heartRatePermission, powerPermission)
        )
        assertEquals(300L, upperValues.filterIsInstance<HeartRateRecord>().single().samples.single().beatsPerMinute)
        assertEquals(
            100_000.0,
            upperValues.filterIsInstance<PowerRecord>().single().samples.single().power.inWatts,
            0.001
        )
    }
}
