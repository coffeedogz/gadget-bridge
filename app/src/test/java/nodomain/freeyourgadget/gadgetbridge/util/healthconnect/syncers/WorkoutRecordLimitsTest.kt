/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details. */
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import nodomain.freeyourgadget.gadgetbridge.activities.workouts.entries.ActivitySummaryEntry
import nodomain.freeyourgadget.gadgetbridge.activities.workouts.entries.ActivitySummarySimpleEntry
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date

class WorkoutRecordLimitsTest {
    private val start = Instant.ofEpochSecond(1_700_000_000L)
    private val end = start.plusSeconds(600)
    private val midpoint = start.plusSeconds(300)
    private val metadata = Metadata.unknownRecordingMethod(
        Device(type = Device.TYPE_WATCH, manufacturer = "Garmin", model = "Fenix 9 Pro Solar")
    )

    private val summaryPermissions = setOf(
        HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getWritePermission(SpeedRecord::class),
        HealthPermission.getWritePermission(PowerRecord::class),
        HealthPermission.getWritePermission(StepsCadenceRecord::class),
        HealthPermission.getWritePermission(CyclingPedalingCadenceRecord::class)
    )

    private val trackPermissions = setOf(
        HealthPermission.getWritePermission(SpeedRecord::class),
        HealthPermission.getWritePermission(PowerRecord::class),
        HealthPermission.getWritePermission(StepsCadenceRecord::class),
        HealthPermission.getWritePermission(CyclingPedalingCadenceRecord::class)
    )

    private fun summaryRecords(vararg values: Pair<String, Number>): List<Record> =
        summaryRecords(summaryData(*values))

    private fun summaryRecords(data: ActivitySummaryData): List<Record> =
        WorkoutSummaryRecordBuilder.buildAggregate(
            data,
            WorkoutSummaryRecordContext(
                startTime = start,
                endTime = end,
                startOffset = ZoneOffset.UTC,
                endOffset = ZoneOffset.UTC,
                zoneId = ZoneOffset.UTC,
                metadata = metadata,
                workoutId = 42L,
                recordVersion = 1L,
                grantedPermissions = summaryPermissions,
                deviceName = "Fenix 9 Pro Solar",
                activityKind = ActivityKind.CYCLING,
                includeActiveCalories = true
            )
        )

    private fun summaryData(vararg values: Pair<String, Number>): ActivitySummaryData {
        val entries = linkedMapOf<String, ActivitySummaryEntry>()
        values.forEach { (key, value) ->
            val unit = if (key == ActivitySummaryEntries.SPEED_AVG) {
                ActivitySummaryEntries.UNIT_METERS_PER_SECOND
            } else {
                "test"
            }
            entries[key] = ActivitySummarySimpleEntry(value, unit)
        }
        return ActivitySummaryData(entries)
    }

    private fun summaryMetrics(
        activeCalories: Number = 0,
        restingCalories: Number = 0,
        totalCalories: Number = 0,
        speed: Number = 0,
        power: Number = 0,
        cadence: Number = 0
    ): Array<out Pair<String, Number>> = arrayOf(
        ActivitySummaryEntries.CALORIES_BURNT to activeCalories,
        ActivitySummaryEntries.CALORIES_RESTING to restingCalories,
        ActivitySummaryEntries.CALORIES_TOTAL to totalCalories,
        ActivitySummaryEntries.SPEED_AVG to speed,
        ActivitySummaryEntries.AVG_POWER to power,
        ActivitySummaryEntries.CADENCE_AVG to cadence
    )

    private fun trackRecords(point: ActivityPoint, activityKind: ActivityKind = ActivityKind.CYCLING): List<Record> =
        WorkoutTrackRecordBuilder.buildDetailedMetricRecords(
            points = listOf(point),
            activityKind = activityKind,
            context = WorkoutTrackBuildContext(
                startTime = start,
                endTime = end,
                metadata = metadata,
                workoutId = 42L,
                recordVersion = 1L,
                grantedPermissions = trackPermissions,
                deviceName = "Fenix 9 Pro Solar",
                zoneId = ZoneOffset.UTC
            )
        )

    private fun trackPoint(speed: Float = 0f, power: Float = 0f, cadence: Int = 0): ActivityPoint =
        ActivityPoint(Date.from(midpoint)).apply {
            this.speed = speed
            this.power = power
            this.cadence = cadence
        }

    @Test
    fun summaryRecordsAcceptHealthConnectUpperBoundaries() {
        val records = summaryRecords(
            *summaryMetrics(
                activeCalories = 1_000_000,
                totalCalories = 1_000_000,
                speed = 1_000_000,
                power = 100_000,
                cadence = 10_000
            )
        )

        assertEquals(1, records.filterIsInstance<ActiveCaloriesBurnedRecord>().size)
        assertEquals(1, records.filterIsInstance<TotalCaloriesBurnedRecord>().size)
        assertEquals(1, records.filterIsInstance<SpeedRecord>().size)
        assertEquals(1, records.filterIsInstance<PowerRecord>().size)
        assertEquals(1, records.filterIsInstance<CyclingPedalingCadenceRecord>().size)
    }

    @Test
    fun summaryRecordsRejectValuesAboveHealthConnectUpperBoundaries() {
        val records = summaryRecords(
            *summaryMetrics(
                activeCalories = 1_000_001,
                totalCalories = 1_000_001,
                speed = 1_000_001,
                power = 100_001,
                cadence = 10_001
            )
        )

        assertTrue(records.none { it is ActiveCaloriesBurnedRecord })
        assertTrue(records.none { it is TotalCaloriesBurnedRecord })
        assertTrue(records.none { it is SpeedRecord })
        assertTrue(records.none { it is PowerRecord })
        assertTrue(records.none { it is CyclingPedalingCadenceRecord })
    }

    @Test
    fun summaryRecordsRejectNonFiniteValuesAndAnOversizedCalculatedTotal() {
        val nonFiniteRecords = summaryRecords(
            *summaryMetrics(
                activeCalories = Double.POSITIVE_INFINITY,
                totalCalories = Double.NaN,
                speed = Double.POSITIVE_INFINITY,
                power = Double.NaN,
                cadence = Double.POSITIVE_INFINITY
            )
        )
        assertTrue(nonFiniteRecords.isEmpty())

        val calculatedTotalRecords = summaryRecords(
            *summaryMetrics(activeCalories = 600_000, restingCalories = 600_000)
        )
        assertEquals(1, calculatedTotalRecords.filterIsInstance<ActiveCaloriesBurnedRecord>().size)
        assertTrue(calculatedTotalRecords.none { it is TotalCaloriesBurnedRecord })
    }

    @Test
    fun `given invalid reported calories when building records then falls back to active plus resting`() {
        for (reportedTotal in listOf(Double.POSITIVE_INFINITY, 1_000_001.0)) {
            val records = summaryRecords(
                *summaryMetrics(activeCalories = 320, restingCalories = 80, totalCalories = reportedTotal)
            )

            assertEquals(
                Energy.kilocalories(400.0),
                records.filterIsInstance<TotalCaloriesBurnedRecord>().single().energy
            )
        }
    }

    @Test
    fun invalidPaceFallsBackToValidAverageSpeed() {
        val records = summaryRecords(
            summaryData(
                ActivitySummaryEntries.PACE_AVG_SECONDS_KM to 0.0,
                ActivitySummaryEntries.SPEED_AVG to 10.0
            )
        )

        assertEquals(
            10.0,
            records.filterIsInstance<SpeedRecord>().single().samples.single().speed.inMetersPerSecond,
            1e-9
        )
    }

    @Test
    fun missingUnitOnPaceDoesNotCrashAndFallsBackToAverageSpeed() {
        val paceConstructor = ActivitySummarySimpleEntry::class.java.getDeclaredConstructor(
            String::class.java,
            Any::class.java,
            String::class.java
        )
        paceConstructor.isAccessible = true
        val paceWithoutUnit = paceConstructor.newInstance(null, 300.0, null) as ActivitySummarySimpleEntry
        val records = summaryRecords(
            ActivitySummaryData(
                linkedMapOf(
                    ActivitySummaryEntries.PACE_AVG_SECONDS_KM to paceWithoutUnit,
                    ActivitySummaryEntries.SPEED_AVG to
                        ActivitySummarySimpleEntry(10.0, ActivitySummaryEntries.UNIT_KMPH)
                )
            )
        )

        assertEquals(
            10.0 / 3.6,
            records.filterIsInstance<SpeedRecord>().single().samples.single().speed.inMetersPerSecond,
            1e-9
        )
    }

    @Test
    fun detailedTrackRecordsAcceptAndRejectHealthConnectUpperBoundaries() {
        val records = trackRecords(trackPoint(speed = 1_000_000f, power = 100_000f, cadence = 10_000))
        assertEquals(1, records.filterIsInstance<SpeedRecord>().single().samples.size)
        assertEquals(1, records.filterIsInstance<PowerRecord>().single().samples.size)
        assertEquals(
            10_000.0,
            records.filterIsInstance<CyclingPedalingCadenceRecord>().single().samples.single().revolutionsPerMinute,
            0.0
        )

        val outOfRangeRecords = trackRecords(trackPoint(speed = 1_000_001f, power = 100_001f, cadence = 10_001))
        assertTrue(outOfRangeRecords.isEmpty())
    }

    @Test
    fun detailedTrackRecordsRejectNonFiniteSpeedAndPower() {
        val records = trackRecords(trackPoint(speed = Float.POSITIVE_INFINITY, power = Float.NaN))

        assertTrue(records.none { it is SpeedRecord || it is PowerRecord })
    }

    @Test
    fun detailedStepsCadenceAcceptsMaximumAndRejectsAboveIt() {
        val maximum = trackRecords(trackPoint(cadence = 10_000), ActivityKind.RUNNING)
            .filterIsInstance<StepsCadenceRecord>()
            .single()
        assertEquals(10_000.0, maximum.samples.single().rate, 0.0)

        val outOfRange = trackRecords(trackPoint(cadence = 10_001), ActivityKind.RUNNING)
        assertTrue(outOfRange.none { it is StepsCadenceRecord })
    }
}
