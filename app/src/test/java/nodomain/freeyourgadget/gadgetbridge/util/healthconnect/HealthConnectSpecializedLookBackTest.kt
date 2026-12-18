/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectWorkoutSyncFailure
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SyncSliceContext
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SyncerTestFactory
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.metadataWithClientRecordNamespace
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.minuteBucketEnd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date

class HealthConnectSpecializedLookBackTest {
    private val cursor = Instant.parse("2026-01-02T12:00:00Z")
    private val queryStart = cursor.minusSeconds(24 * 60 * 60L)
    private val sliceEnd = cursor.plusSeconds(60 * 60L)
    private val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
    private val metadata = metadataWithClientRecordNamespace(
        Metadata.autoRecorded(Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Band")),
        "test-namespace"
    )

    @Test
    fun `given late temperature sample when temperature handler syncs then look-back sample is written`() = runBlocking {
        val lateSampleTime = cursor.minusSeconds(30 * 60L)
        var observedStart: Long? = null
        val sampleReader = object : HealthConnectSampleReader by Mockito.mock(HealthConnectSampleReader::class.java) {
            override suspend fun temperatureSamples(
                device: GBDevice,
                startEpochMilli: Long,
                endEpochMilli: Long
            ): List<TemperatureSample> {
                observedStart = startEpochMilli
                return listOf(temperatureSample(lateSampleTime, TemperatureSample.TYPE_BODY))
            }
        }
        val writtenRecords = mutableListOf<Record>()
        val slice = slice(
            permissions = setOf(HealthPermission.getWritePermission(BodyTemperatureRecord::class)),
            records = writtenRecords
        )
        val session = HealthConnectDataTypeHandler.Temperature.startSession(
            device,
            TemperatureHandlerDependencies(
                sampleReader = sampleReader
            )
        )

        session.sync(SyncSliceRequest(slice, queryStart, sliceEnd))

        assertEquals(queryStart.toEpochMilli(), observedStart)
        assertEquals(listOf(lateSampleTime), writtenRecords.filterIsInstance<BodyTemperatureRecord>().map { it.time })
    }

    @Test
    fun `given late activity samples when activity handler syncs then look-back records are written`() = runBlocking {
        val coordinator = Mockito.mock(DeviceCoordinator::class.java)
        val stepAndHeartRateDevice = object : GBDevice(
            device.address,
            "Test",
            "Test",
            "Test",
            DeviceType.TEST
        ) {
            override fun getDeviceCoordinator(): DeviceCoordinator = coordinator
        }
        Mockito.`when`(coordinator.supportsStepCounter(stepAndHeartRateDevice)).thenReturn(true)
        Mockito.`when`(coordinator.supportsHeartRateMeasurement(stepAndHeartRateDevice)).thenReturn(true)
        val lateSampleTime = cursor.minusSeconds(90 * 60L)
        var observedStart: Int? = null
        val sampleReader = object : HealthConnectSampleReader by Mockito.mock(HealthConnectSampleReader::class.java) {
            override suspend fun activitySamples(
                device: GBDevice,
                startEpochSecond: Int,
                endEpochSecond: Int
            ): List<ActivitySample> {
                observedStart = startEpochSecond
                return listOf(
                    activitySample(queryStart.epochSecond - 30, steps = 5),
                    activitySample(queryStart.epochSecond - 15, steps = 7),
                    activitySample(lateSampleTime.epochSecond, steps = 11, heartRate = 80)
                )
            }
        }
        val writtenRecords = mutableListOf<Record>()
        val slice = slice(
            device = stepAndHeartRateDevice,
            permissions = RecordType.STEPS.writePermissions + RecordType.HEART_RATE.writePermissions,
            records = writtenRecords
        )
        val session = HealthConnectDataTypeHandler.Activity.startSession(
            stepAndHeartRateDevice,
            ActivityHandlerDependencies(
                sampleReader = sampleReader,
                workoutRepository = Mockito.mock(HealthConnectWorkoutRepository::class.java),
                userSettings = TestHealthConnectSettings()
            )
        )

        session.sync(SyncSliceRequest(slice, queryStart, sliceEnd))

        assertEquals(queryStart.epochSecond.toInt() - 60, observedStart)
        val stepRecords = writtenRecords.filterIsInstance<StepsRecord>()
        assertTrue(
            stepRecords.any { record ->
                val minuteEnd = minuteBucketEnd(lateSampleTime)
                record.count == 11L && record.endTime == minuteEnd
            }
        )
        assertTrue(stepRecords.none { it.endTime == queryStart })
        assertTrue(
            writtenRecords.filterIsInstance<HeartRateRecord>()
                .flatMap { it.samples }
                .any { it.time == lateSampleTime && it.beatsPerMinute == 80L }
        )
    }

    @Test
    fun `given heart rate lookback when activity handler syncs then replay starts at the UTC day boundary`() = runBlocking {
        val coordinator = Mockito.mock(DeviceCoordinator::class.java)
        val heartRateDevice = object : GBDevice(
            device.address,
            "Test",
            "Test",
            "Test",
            DeviceType.TEST
        ) {
            override fun getDeviceCoordinator(): DeviceCoordinator = coordinator
        }
        Mockito.`when`(coordinator.supportsStepCounter(heartRateDevice)).thenReturn(true)
        Mockito.`when`(coordinator.supportsHeartRateMeasurement(heartRateDevice)).thenReturn(true)
        val observedStarts = mutableListOf<Int>()
        val samples = listOf(
            activitySample(Instant.parse("2026-01-01T00:10:00Z").epochSecond, steps = 0, heartRate = 65),
            activitySample(Instant.parse("2026-01-01T11:30:00Z").epochSecond, steps = 0, heartRate = 72)
        )
        val sampleReader = object : HealthConnectSampleReader by Mockito.mock(HealthConnectSampleReader::class.java) {
            override suspend fun activitySamples(
                device: GBDevice,
                startEpochSecond: Int,
                endEpochSecond: Int
            ): List<ActivitySample> {
                observedStarts += startEpochSecond
                return samples
            }
        }
        val writtenRecords = mutableListOf<Record>()
        val slice = slice(
            device = heartRateDevice,
            permissions = RecordType.HEART_RATE.writePermissions,
            records = writtenRecords
        )
        val session = HealthConnectDataTypeHandler.Activity.startSession(
            heartRateDevice,
            ActivityHandlerDependencies(
                sampleReader = sampleReader,
                workoutRepository = Mockito.mock(HealthConnectWorkoutRepository::class.java),
                userSettings = TestHealthConnectSettings()
            )
        )
        val initialStartExclusive = Instant.parse("2025-12-30T00:00:00Z")

        session.sync(
            SyncSliceRequest(
                slice,
                queryStart = Instant.parse("2026-01-01T12:00:00Z"),
                queryEnd = sliceEnd,
                initialStartExclusive = initialStartExclusive
            )
        )
        val firstIds = writtenRecords.filterIsInstance<HeartRateRecord>().map { it.metadata.clientRecordId }
        writtenRecords.clear()
        session.sync(
            SyncSliceRequest(
                slice,
                queryStart = Instant.parse("2026-01-01T16:00:00Z"),
                queryEnd = sliceEnd,
                initialStartExclusive = initialStartExclusive
            )
        )
        val secondIds = writtenRecords.filterIsInstance<HeartRateRecord>().map { it.metadata.clientRecordId }

        assertEquals(
            listOf(Instant.parse("2025-12-31T23:59:59Z").epochSecond.toInt()),
            observedStarts.take(1)
        )
        assertEquals(observedStarts[0], observedStarts[1])
        assertEquals(1, firstIds.size)
        assertEquals(firstIds, secondIds)
        assertEquals(
            listOf(65L, 72L),
            writtenRecords.filterIsInstance<HeartRateRecord>().single().samples.map { it.beatsPerMinute }
        )
    }

    @Test
    fun `given hydration lookback when handler syncs then replay starts at the UTC quarter hour boundary`() = runBlocking {
        val queryStart = Instant.parse("2026-01-01T12:07:00Z")
        val observedStarts = mutableListOf<Long>()
        val entries = listOf(
            HydrationEntry(Instant.parse("2026-01-01T12:05:00Z").toEpochMilli(), 100.0, 20260101),
            HydrationEntry(Instant.parse("2026-01-01T12:20:00Z").toEpochMilli(), 200.0, 20260101)
        )
        val sampleReader = object : HealthConnectSampleReader by Mockito.mock(HealthConnectSampleReader::class.java) {
            override suspend fun hydrationEntries(
                device: GBDevice,
                startEpochMilli: Long,
                endEpochMilli: Long
            ): List<HydrationEntry> {
                observedStarts += startEpochMilli
                return entries
            }
        }
        val writtenRecords = mutableListOf<Record>()
        val slice = slice(
            permissions = RecordType.HYDRATION.writePermissions,
            records = writtenRecords
        )
        val session = HealthConnectDataTypeHandler.Hydration.startSession(
            device,
            StandardHandlerDependencies(sampleReader)
        )
        val initialStartExclusive = Instant.parse("2025-12-30T00:00:00Z")

        session.sync(
            SyncSliceRequest(
                slice,
                queryStart = queryStart,
                queryEnd = sliceEnd,
                initialStartExclusive = initialStartExclusive
            )
        )
        val firstIds = writtenRecords.filterIsInstance<HydrationRecord>().map { it.metadata.clientRecordId }
        writtenRecords.clear()
        session.sync(
            SyncSliceRequest(
                slice,
                queryStart = queryStart.plusSeconds(3 * 60),
                queryEnd = sliceEnd,
                initialStartExclusive = initialStartExclusive
            )
        )
        val secondIds = writtenRecords.filterIsInstance<HydrationRecord>().map { it.metadata.clientRecordId }

        assertEquals(
            listOf(Instant.parse("2026-01-01T11:59:59.999Z").toEpochMilli()),
            observedStarts.take(1)
        )
        assertEquals(observedStarts[0], observedStarts[1])
        assertEquals(2, firstIds.size)
        assertEquals(firstIds, secondIds)
    }

    @Test
    fun `given late workout when workout handler syncs then look-back workout is exported`() = runBlocking {
        val lateWorkoutStart = cursor.minusSeconds(30 * 60L)
        val lateWorkout = BaseActivitySummary().apply {
            id = 42L
            deviceId = 1L
            startTime = Date.from(lateWorkoutStart)
            endTime = Date.from(lateWorkoutStart.plusSeconds(20 * 60L))
            activityKind = ActivityKind.RUNNING.code
            name = "Late workout"
        }
        var observedStart: Instant? = null
        val workoutRepository = object : HealthConnectWorkoutRepository by
            Mockito.mock(HealthConnectWorkoutRepository::class.java) {
            override suspend fun findWorkouts(device: GBDevice, start: Instant, end: Instant): List<BaseActivitySummary> {
                observedStart = start
                return listOf(lateWorkout).filter {
                    !it.startTime.toInstant().isBefore(start) && it.startTime.toInstant().isBefore(end)
                }
            }
        }
        val sessionPermission = HealthPermission.getWritePermission(ExerciseSessionRecord::class)
        val writtenRecords = mutableListOf<Record>()
        val slice = slice(permissions = setOf(sessionPermission), records = writtenRecords)
        val userSettings = object : HealthConnectUserSettings {
            override suspend fun selectedDeviceAddresses(): Set<String> = setOf(device.address)
            override suspend fun isDeviceSelected(address: String): Boolean = true
            override suspend fun initialSyncStartEpochSecond(): Long? = null
            override suspend fun detailedWorkoutSyncEnabled(): Boolean = false
            override suspend fun isHealthConnectEnabled(): Boolean = true
        }
        val session = HealthConnectDataTypeHandler.Workouts.startSession(
            device,
            WorkoutHandlerDependencies(
                workoutRepository = workoutRepository,
                userSettings = userSettings,
                sampleReader = Mockito.mock(HealthConnectSampleReader::class.java),
                workoutFailureRepository = object : HealthConnectWorkoutFailureRepository {
                    override suspend fun failedIds(summaryIds: Set<Long>): Set<Long> = emptySet()
                    override suspend fun failureOf(summaryId: Long): HealthConnectWorkoutSyncFailure? = null
                    override suspend fun recordFailure(
                        summaryId: Long,
                        deviceId: Long,
                        timestampMillis: Long,
                        error: String
                    ) = Unit

                    override suspend fun clearFailure(summaryId: Long) = Unit
                },
                stringProvider = testHealthConnectStringProvider
            )
        )

        session.sync(SyncSliceRequest(slice, queryStart, sliceEnd))

        assertEquals(queryStart, observedStart)
        assertEquals(listOf(lateWorkoutStart), writtenRecords.filterIsInstance<ExerciseSessionRecord>().map { it.startTime })
    }

    private fun slice(
        device: GBDevice = this.device,
        permissions: Set<String>,
        records: MutableList<Record>
    ): SyncSliceContext {
        val zoneId = ZoneOffset.UTC
        return SyncSliceContext(
            healthConnectClient = SyncerTestFactory.healthConnectClient(skinTemperatureAvailable = true),
            gbDevice = device,
            metadata = metadata,
            sliceStartBoundary = cursor,
            sliceEndBoundary = sliceEnd,
            grantedPermissions = permissions,
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = RecordWriter { newRecords, _ -> records.addAll(newRecords); 0 },
                clock = Clock.fixed(cursor, zoneId)
            )
        )
    }

    private fun temperatureSample(timestamp: Instant, type: Int): TemperatureSample = object : TemperatureSample {
        override fun getTimestamp(): Long = timestamp.toEpochMilli()
        override fun getTemperature(): Float = 37f
        override fun getTemperatureType(): Int = type
    }

    private fun activitySample(timestamp: Long, steps: Int, heartRate: Int = 0): ActivitySample =
        object : ActivitySample {
            override fun getProvider() = null
            override fun getRawKind() = ActivityKind.ACTIVITY.code
            override fun getKind() = ActivityKind.ACTIVITY
            override fun getRawIntensity() = 0
            override fun getIntensity() = 0f
            override fun getSteps() = steps
            override fun getDistanceCm() = 0
            override fun getActiveCalories() = 0
            override fun getHeartRate() = heartRate
            override fun setHeartRate(value: Int) = Unit
            override fun getTimestamp() = timestamp.toInt()
        }
}
