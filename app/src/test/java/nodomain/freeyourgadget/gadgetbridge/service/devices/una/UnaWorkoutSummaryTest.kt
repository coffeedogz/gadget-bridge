/*  Copyright (C) 2026 Toby Murray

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.una

import nodomain.freeyourgadget.gadgetbridge.devices.garmin.GarminWorkoutParser
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitFile
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.RecordData
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.AbstractFitRecord
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.AbstractFitSession
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitLap
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Shaped like the Running app's files on fw 1.7.0: records (20) carry enhanced_speed (73) but no
 * distance (5), and the totals are in the session (18) and one lap (19) per km.
 */
class UnaWorkoutSummaryTest : TestBase() {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val start = 1793000000L

    @Test
    fun sessionAndLapsProvideDistancePaceAndSplits() {
        val records = (0 until 600L).map { second ->
            AbstractFitRecord.Builder()
                .setTimestamp(start + second)
                .setHeartRate(140)
                .setEnhancedSpeed(2.5)
                .build()
        }
        val laps = listOf(
            lap(start, 400.0, 1000.0, 2.5f),
            lap(start + 400, 200.0, 500.0, 2.5f),
        )
        val session = AbstractFitSession.Builder()
            .setTimestamp(start + 600)
            .setStartTime(start)
            .setSport(1)
            .setSubSport(0)
            .setTotalElapsedTime(600.0)
            .setTotalTimerTime(600.0)
            .setTotalDistance(1500.0)
            .setAvgSpeed(2.5f)
            .setAvgHeartRate(140)
            .build()

        val summary = save(records + laps + session, ActivityKind.RUNNING)

        assertEquals(ActivityKind.RUNNING.code, summary.activityKind)
        val data = ActivitySummaryData.fromJson(summary.summaryData)
        assertEquals(1500.0, data.getNumber(ActivitySummaryEntries.DISTANCE_METERS, -1).toDouble(), 0.01)
        assertEquals(400.0, data.getNumber(ActivitySummaryEntries.PACE_AVG_SECONDS_KM, -1).toDouble(), 0.01)
        assertEquals(140.0, data.getNumber(ActivitySummaryEntries.HR_AVG, -1).toDouble(), 0.01)
        assertTrue(data.has("interval_1"))
        assertTrue(data.has("interval_2"))
    }

    @Test
    fun fileWithoutSessionKeepsRecordSummary() {
        val records = listOf(
            AbstractFitRecord.Builder().setTimestamp(start).setHeartRate(120).setDistance(10.0).build(),
            AbstractFitRecord.Builder().setTimestamp(start + 10).setHeartRate(130).setDistance(40.0).build(),
        )

        val summary = save(records, ActivityKind.HIKING)

        assertEquals(ActivityKind.HIKING.code, summary.activityKind)
        val data = ActivitySummaryData.fromJson(summary.summaryData)
        assertEquals(40.0, data.getNumber(ActivitySummaryEntries.DISTANCE_METERS, -1).toDouble(), 0.01)
        assertEquals(125.0, data.getNumber(ActivitySummaryEntries.HR_AVG, -1).toDouble(), 0.01)
    }

    private fun save(messages: List<RecordData>, kind: ActivityKind): BaseActivitySummary {
        val device = createDummyGDevice("00:00:00:00:55")
        val workout = UnaWorkoutFile.parse(FitFile(messages).outgoingMessage)!!
        return BaseActivitySummary().also {
            workout.saveToSummary(it, kind, temporaryFolder.root, GarminWorkoutParser(getContext(), device))
        }
    }

    private fun lap(startTime: Long, seconds: Double, metres: Double, speed: Float): RecordData =
        FitLap.Builder()
            .setTimestamp(startTime + seconds.toLong())
            .setStartTime(startTime)
            .setTotalElapsedTime(seconds)
            .setTotalTimerTime(seconds)
            .setTotalDistance(metres)
            .setAvgSpeed(speed)
            .setAvgHeartRate(140)
            .build()
}
