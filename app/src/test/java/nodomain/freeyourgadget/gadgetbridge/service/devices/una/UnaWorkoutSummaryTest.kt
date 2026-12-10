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

import nodomain.freeyourgadget.gadgetbridge.devices.una.UnaDeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.una.UnaWorkoutParser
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
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * Shaped like the Running app's files on fw 1.7.0: records (20) carry enhanced_speed (73) but no
 * distance (5), and the totals are in the session (18) and one lap (19) per km.
 */
class UnaWorkoutSummaryTest : TestBase() {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val start = 1793000000L
    private val device by lazy { createDummyGDevice("00:00:00:00:55") }

    private fun parser() = UnaDeviceCoordinator().getActivitySummaryParser(device, getContext()) as UnaWorkoutParser

    @Test
    fun partialSessionsKeepRecordValuesDuringImportAndDetails() {
        for (includeHeartRate in listOf(false, true)) {
            for (includeDistance in listOf(false, true)) {
                val builder = session()
                if (includeHeartRate) builder.setAvgHeartRate(150)
                if (includeDistance) builder.setTotalDistance(100.0)
                val summary = save(records() + builder.build(), ActivityKind.RUNNING)
                val expectedHeartRate = if (includeHeartRate) 150.0 else 125.0
                val expectedDistance = if (includeDistance) 100.0 else 40.0
                assertMetrics(ActivitySummaryData.fromJson(summary.summaryData), expectedHeartRate, expectedDistance)

                repeat(2) {
                    val workout = parser().parseWorkout(summary, true, true)
                    assertMetrics(workout.data, expectedHeartRate, expectedDistance)
                    assertEquals(workout.data.toJson(), summary.summaryData)
                }
            }
        }
    }

    @Test
    fun detailsReconstructFallbacksMissingFromAnOlderSummary() {
        val summary = save(records() + session().build(), ActivityKind.RUNNING)
        summary.summaryData = "{}"

        assertMetrics(parser().parseWorkout(summary, true, true).data, 125.0, 40.0)
    }

    @Test
    fun zeroSessionDistanceWinsAndZeroHeartRateUsesRecords() {
        val summary = save(records() + session().setTotalDistance(0.0).setAvgHeartRate(0).build(), ActivityKind.RUNNING)

        assertMetrics(ActivitySummaryData.fromJson(summary.summaryData), 125.0, 0.0)
        assertMetrics(parser().parseWorkout(summary, true, true).data, 125.0, 0.0)
    }

    @Test
    fun invalidRecordHeartRatesAreIgnoredAndZeroRecordDistanceIsKept() {
        val messages = listOf(
            AbstractFitRecord.Builder().setTimestamp(start).setHeartRate(0).setDistance(0.0).build(),
            AbstractFitRecord.Builder().setTimestamp(start + 1).setHeartRate(255).build(),
            AbstractFitRecord.Builder().setTimestamp(start + 2).setHeartRate(120).build(),
            session().build(),
        )
        val summary = save(messages, ActivityKind.RUNNING)

        assertMetrics(ActivitySummaryData.fromJson(summary.summaryData), 120.0, 0.0)
        assertMetrics(parser().parseWorkout(summary, true, true).data, 120.0, 0.0)
    }

    @Test
    fun reusedDetailsParserDoesNotCarryRecordsOrSessionsBetweenFiles() {
        val first = save(records() + session().setAvgHeartRate(150).setTotalDistance(100.0).build(), ActivityKind.RUNNING)
        val second = save(listOf(AbstractFitRecord.Builder().setTimestamp(start + 20).build()), ActivityKind.HIKING)
        val parser = parser()
        assertMetrics(parser.parseWorkout(first, true, true).data, 150.0, 100.0)

        val workout = parser.parseWorkout(second, true, true)
        assertFalse(workout.data.has(ActivitySummaryEntries.HR_AVG))
        assertFalse(workout.data.has(ActivitySummaryEntries.DISTANCE_METERS))
        assertEquals(ActivityKind.HIKING.code, workout.summary.activityKind)
    }

    @Test
    fun failedReplacementKeepsExistingSummaryAndRawFile() {
        val summary = save(records() + session().setAvgHeartRate(150).setTotalDistance(100.0).build(), ActivityKind.RUNNING)
        summary.name = "My workout"
        val originalData = summary.summaryData
        val originalPath = requireNotNull(summary.rawDetailsPath)
        val originalBytes = File(originalPath).readBytes()
        val notADirectory = temporaryFolder.newFile()
        val updated = UnaWorkoutFile.parse(FitFile(records() + session().setSubSport(1).build()).outgoingMessage)!!

        assertThrows(IOException::class.java) {
            updated.saveToSummary(summary, ActivityKind.RUNNING, notADirectory, parser())
        }

        assertEquals(originalData, summary.summaryData)
        assertEquals(originalPath, summary.rawDetailsPath)
        assertArrayEquals(originalBytes, File(originalPath).readBytes())
        assertEquals("My workout", summary.name)
        assertEquals(ActivityKind.RUNNING.code, summary.activityKind)
    }

    @Test
    fun correctedFileRebuildsSummaryWithoutStaleMetricsOrLaps() {
        val summary = save(
            records() + listOf(
                lap(start, 5.0, 50.0, 10.0f),
                lap(start + 5, 5.0, 50.0, 10.0f),
                session().setMaxHeartRate(180).build(),
            ),
            ActivityKind.RUNNING,
        )
        assertTrue(ActivitySummaryData.fromJson(summary.summaryData).has("interval_1"))
        summary.name = "My workout"
        val messages = records() + session().setSubSport(1).build()
        val bytes = FitFile(messages).outgoingMessage

        UnaWorkoutFile.parse(bytes)!!.saveToSummary(summary, ActivityKind.RUNNING, temporaryFolder.root, parser())

        assertEquals("My workout", summary.name)
        assertEquals(ActivityKind.TREADMILL.code, summary.activityKind)
        assertArrayEquals(bytes, File(requireNotNull(summary.rawDetailsPath)).readBytes())
        val data = parser().parseWorkout(summary, true, true).data
        assertMetrics(data, 125.0, 40.0)
        assertFalse(data.has(ActivitySummaryEntries.HR_MAX))
        assertFalse(data.has("interval_1"))
        assertFalse(data.has("interval_2"))
        assertFalse(data.has("intervals_header"))
    }

    @Test
    fun unavailableOrCorruptRawFileKeepsStoredSummary() {
        val summary = save(records() + session().setAvgHeartRate(150).setTotalDistance(100.0).build(), ActivityKind.RUNNING)
        val original = summary.summaryData
        val expectedData = ActivitySummaryData.fromJson(original).toJson()
        val file = File(requireNotNull(summary.rawDetailsPath))
        val corrupt = file.readBytes().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        file.writeBytes(corrupt)
        assertEquals(expectedData, parser().parseWorkout(summary, true, true).data.toJson())
        file.writeBytes(FitFile(emptyList()).outgoingMessage)
        assertEquals(expectedData, parser().parseWorkout(summary, true, true).data.toJson())
        summary.rawDetailsPath = File(temporaryFolder.root, "missing.fit").absolutePath
        assertEquals(expectedData, parser().parseWorkout(summary, true, true).data.toJson())
        assertEquals(original, summary.summaryData)
    }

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
        val workout = parser().parseWorkout(summary, true, true)
        assertEquals(ActivityKind.HIKING.code, workout.summary.activityKind)
        assertMetrics(workout.data, 125.0, 40.0)
    }

    private fun save(messages: List<RecordData>, kind: ActivityKind): BaseActivitySummary {
        val workout = UnaWorkoutFile.parse(FitFile(messages).outgoingMessage)!!
        return BaseActivitySummary().also {
            workout.saveToSummary(it, kind, temporaryFolder.root, parser())
        }
    }

    private fun records(): List<RecordData> = listOf(
        AbstractFitRecord.Builder().setTimestamp(start).setHeartRate(120).setDistance(10.0).build(),
        AbstractFitRecord.Builder().setTimestamp(start + 10).setHeartRate(130).setDistance(40.0).build(),
    )

    private fun session() = AbstractFitSession.Builder()
        .setTimestamp(start + 10)
        .setStartTime(start)
        .setSport(1)
        .setSubSport(0)
        .setTotalElapsedTime(10.0)

    private fun assertMetrics(data: ActivitySummaryData, heartRate: Double, distance: Double) {
        assertEquals(heartRate, data.getNumber(ActivitySummaryEntries.HR_AVG, -1).toDouble(), 0.01)
        assertEquals(distance, data.getNumber(ActivitySummaryEntries.DISTANCE_METERS, -1).toDouble(), 0.01)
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
