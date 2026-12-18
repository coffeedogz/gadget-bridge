/*  Copyright (C) 2026 Thomas Kuehne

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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import android.content.Context
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.Instant
import java.time.ZoneOffset

class RecordedWorkoutSyncerCaloriesTest {
    private val start = Instant.ofEpochSecond(1_700_000_000L)
    private val end = Instant.ofEpochSecond(1_700_001_800L)
    private val deviceNamespace = "5b8f29f6-4d82-4c87-87c7-241ca645f42a"
    private val metadata = metadataWithClientRecordNamespace(
        Metadata.unknownRecordingMethod(Device(type = Device.TYPE_WATCH, manufacturer = "Garmin", model = "Fenix 8")),
        deviceNamespace
    )
    private val context: Context = Mockito.mock(Context::class.java)
    private val activeCaloriesPermission =
        HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class)
    private val totalCaloriesPermission =
        HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class)

    private fun device(supportsActiveCalories: Boolean): GBDevice {
        val coordinator = Mockito.mock(DeviceCoordinator::class.java)
        val device = object : GBDevice(
            "00:11:22:33:44:55",
            "Fenix 8",
            "Fenix 8",
            null,
            DeviceType.TEST
        ) {
            override fun getDeviceCoordinator(): DeviceCoordinator = coordinator
        }
        Mockito.`when`(coordinator.supportsActiveCalories(device)).thenReturn(supportsActiveCalories)
        return device
    }

    private fun summary(
        totalCalories: Number?,
        activeCalories: Number?,
        restingCalories: Number?
    ): String = ActivitySummaryData().apply {
        add(ActivitySummaryEntries.CALORIES_TOTAL, totalCalories, ActivitySummaryEntries.UNIT_KCAL)
        add(ActivitySummaryEntries.CALORIES_BURNT, activeCalories, ActivitySummaryEntries.UNIT_KCAL)
        add(ActivitySummaryEntries.CALORIES_RESTING, restingCalories, ActivitySummaryEntries.UNIT_KCAL)
    }.toJson()

    private fun workout(summaryData: String): BaseActivitySummary = BaseActivitySummary().apply {
        name = "Morning run"
        activityKind = ActivityKind.RUNNING.code
        this.summaryData = summaryData
    }

    private fun detailedRecords(
        supportsActiveCalories: Boolean,
        summaryData: String,
        grantedPermissions: Set<String>
    ): List<Record> = WorkoutRecordBuilder.buildDetailed(
        WorkoutBuildContext(
            workout = workout(summaryData),
            activityTrack = ActivityTrack(),
            activityPoints = emptyList(),
            sets = emptyList(),
            startTime = start,
            endTime = end,
            startOffset = ZoneOffset.UTC,
            endOffset = ZoneOffset.UTC,
            metadata = metadata,
            workoutId = 42L,
            recordVersion = 777L,
            grantedPermissions = grantedPermissions,
            device = device(supportsActiveCalories),
            activityKind = ActivityKind.RUNNING,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            stringProvider = SyncerTestFactory.stringProvider
        )
    )

    private fun aggregateRecords(
        supportsActiveCalories: Boolean,
        summaryData: String,
        grantedPermissions: Set<String>
    ): List<Record> = WorkoutRecordBuilder.buildAggregate(
        WorkoutBuildContext(
            workout = workout(summaryData),
            activityTrack = null,
            activityPoints = emptyList(),
            sets = emptyList(),
            startTime = start,
            endTime = end,
            startOffset = ZoneOffset.UTC,
            endOffset = ZoneOffset.UTC,
            metadata = metadata,
            workoutId = 42L,
            recordVersion = 777L,
            grantedPermissions = grantedPermissions,
            device = device(supportsActiveCalories),
            activityKind = ActivityKind.RUNNING,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            stringProvider = SyncerTestFactory.stringProvider
        )
    )

    @Test
    fun detailedWorkoutWithGranularActiveCaloriesStillWritesReportedTotalCalories() {
        val records = detailedRecords(
            supportsActiveCalories = true,
            summaryData = summary(totalCalories = 480.0, activeCalories = 410.0, restingCalories = 70.0),
            grantedPermissions = setOf(activeCaloriesPermission, totalCaloriesPermission)
        )

        assertTrue(records.filterIsInstance<ActiveCaloriesBurnedRecord>().isEmpty())
        val total = records.filterIsInstance<TotalCaloriesBurnedRecord>().single()
        assertEquals(Energy.kilocalories(480.0), total.energy)
        assertEquals(start, total.startTime)
        assertEquals(end, total.endTime)
        assertEquals(
            WorkoutSyncerUtils.workoutClientRecordId(
                deviceNamespace,
                WorkoutSyncerUtils.RECORD_TYPE_TOTAL_CALORIES,
                42L
            ),
            total.metadata.clientRecordId
        )
        assertEquals(777L, total.metadata.clientRecordVersion)
    }

    @Test
    fun aggregateWorkoutWithGranularActiveCaloriesStillWritesReportedTotalCalories() {
        val records = aggregateRecords(
            supportsActiveCalories = true,
            summaryData = summary(totalCalories = 480.0, activeCalories = 410.0, restingCalories = 70.0),
            grantedPermissions = setOf(activeCaloriesPermission, totalCaloriesPermission)
        )

        assertTrue(records.filterIsInstance<ActiveCaloriesBurnedRecord>().isEmpty())
        val total = records.filterIsInstance<TotalCaloriesBurnedRecord>().single()
        assertEquals(Energy.kilocalories(480.0), total.energy)
        assertEquals(start, total.startTime)
        assertEquals(end, total.endTime)
        assertEquals(
            WorkoutSyncerUtils.workoutClientRecordId(
                deviceNamespace,
                WorkoutSyncerUtils.RECORD_TYPE_TOTAL_CALORIES,
                42L
            ),
            total.metadata.clientRecordId
        )
        assertEquals(777L, total.metadata.clientRecordVersion)
    }

    @Test
    fun workoutWithGranularActiveCaloriesFallsBackToActivePlusRestingForTotal() {
        val records = detailedRecords(
            supportsActiveCalories = true,
            summaryData = summary(totalCalories = null, activeCalories = 320.0, restingCalories = 80.0),
            grantedPermissions = setOf(activeCaloriesPermission, totalCaloriesPermission)
        )

        assertTrue(records.filterIsInstance<ActiveCaloriesBurnedRecord>().isEmpty())
        assertEquals(
            Energy.kilocalories(400.0),
            records.filterIsInstance<TotalCaloriesBurnedRecord>().single().energy
        )
    }

    @Test
    fun workoutWithOnlyReportedTotalCaloriesWritesTotalForGranularActiveCalorieDevice() {
        val records = aggregateRecords(
            supportsActiveCalories = true,
            summaryData = summary(totalCalories = 505.0, activeCalories = null, restingCalories = null),
            grantedPermissions = setOf(activeCaloriesPermission, totalCaloriesPermission)
        )

        assertTrue(records.filterIsInstance<ActiveCaloriesBurnedRecord>().isEmpty())
        assertEquals(
            Energy.kilocalories(505.0),
            records.filterIsInstance<TotalCaloriesBurnedRecord>().single().energy
        )
    }

    @Test
    fun workoutWithoutGranularActiveCaloriesStillWritesActiveAndTotal() {
        val records = aggregateRecords(
            supportsActiveCalories = false,
            summaryData = summary(totalCalories = 480.0, activeCalories = 410.0, restingCalories = 70.0),
            grantedPermissions = setOf(activeCaloriesPermission, totalCaloriesPermission)
        )

        assertEquals(
            Energy.kilocalories(410.0),
            records.filterIsInstance<ActiveCaloriesBurnedRecord>().single().energy
        )
        assertEquals(
            Energy.kilocalories(480.0),
            records.filterIsInstance<TotalCaloriesBurnedRecord>().single().energy
        )
    }

    @Test
    fun activeCaloriesPermissionAloneDoesNotAllowTotalCaloriesRecord() {
        val records = detailedRecords(
            supportsActiveCalories = false,
            summaryData = summary(totalCalories = 480.0, activeCalories = 410.0, restingCalories = 70.0),
            grantedPermissions = setOf(activeCaloriesPermission)
        )

        assertEquals(
            Energy.kilocalories(410.0),
            records.filterIsInstance<ActiveCaloriesBurnedRecord>().single().energy
        )
        assertTrue(records.filterIsInstance<TotalCaloriesBurnedRecord>().isEmpty())
    }

    @Test
    fun totalCaloriesPermissionAloneStillWritesTotalCaloriesForGranularDevice() {
        val records = detailedRecords(
            supportsActiveCalories = true,
            summaryData = summary(totalCalories = 480.0, activeCalories = 410.0, restingCalories = 70.0),
            grantedPermissions = setOf(totalCaloriesPermission)
        )

        assertTrue(records.filterIsInstance<ActiveCaloriesBurnedRecord>().isEmpty())
        assertEquals(
            Energy.kilocalories(480.0),
            records.filterIsInstance<TotalCaloriesBurnedRecord>().single().energy
        )
    }
}
