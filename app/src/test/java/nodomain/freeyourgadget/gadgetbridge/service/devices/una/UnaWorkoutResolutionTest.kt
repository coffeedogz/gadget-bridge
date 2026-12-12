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
import nodomain.freeyourgadget.gadgetbridge.devices.una.UnaWorkoutParser
import nodomain.freeyourgadget.gadgetbridge.devices.una.UnaWorkoutSummaryResolver
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryParser
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitFile
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitWorkoutSummaryInputs
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.RecordData
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.AbstractFitRecord
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.AbstractFitSession
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitPhysiologicalMetrics
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitSession
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitSet
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitTimeInZone
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import java.util.Date

class UnaWorkoutResolutionTest : TestBase() {
    @get:Rule val temporaryFolder = TemporaryFolder()
    private val start = 1793000000L
    private val device by lazy { createDummyGDevice("00:00:00:00:99") }

    @Test
    fun summaryImportDoesNotRequireEveryRecordToHaveATimestamp() {
        val messages = listOf(
            AbstractFitRecord.Builder().setHeartRate(120).setDistance(10.0).build(),
            AbstractFitRecord.Builder().setTimestamp(start).setHeartRate(130).setDistance(40.0).build(),
        )
        val workout = UnaWorkoutFile.parse(FitFile(messages).outgoingMessage)
        assertNotNull(workout)
        val summary = BaseActivitySummary()
        workout!!.saveToSummary(summary, ActivityKind.RUNNING, temporaryFolder.root, parser())
        assertEquals(125.0, ActivitySummaryData.fromJson(summary.summaryData).getNumber(ActivitySummaryEntries.HR_AVG, -1).toDouble(), 0.01)
        val details = parser().parseWorkout(summary, true, true)
        assertEquals(125.0, details.data.getNumber(ActivitySummaryEntries.HR_AVG, -1).toDouble(), 0.01)
    }

    @Test
    fun firstSessionFallbackDoesNotIncludeOtherSessions() {
        val messages = listOf(
            AbstractFitRecord.Builder().setTimestamp(start).setHeartRate(100).setDistance(0.0).build(),
            AbstractFitRecord.Builder().setTimestamp(start + 10).setHeartRate(100).setDistance(10.0).build(),
            session(start, 10).build(),
            AbstractFitRecord.Builder().setTimestamp(start + 20).setHeartRate(180).setDistance(20.0).build(),
            AbstractFitRecord.Builder().setTimestamp(start + 30).setHeartRate(180).setDistance(30.0).build(),
            session(start + 20, 10).setAvgHeartRate(180).build(),
        )
        val summary = save(messages)
        assertEquals(100.0, ActivitySummaryData.fromJson(summary.summaryData).getNumber(ActivitySummaryEntries.HR_AVG, -1).toDouble(), 0.01)
        assertEquals(10.0, ActivitySummaryData.fromJson(summary.summaryData).getNumber(ActivitySummaryEntries.DISTANCE_METERS, -1).toDouble(), 0.01)
        assertEquals(100.0, parser().parseWorkout(summary, true, true).data.getNumber(ActivitySummaryEntries.HR_AVG, -1).toDouble(), 0.01)
    }

    @Test
    fun physiologicalHeartRateAcceptsValidBoundsAndFallsBackForInvalidValues() {
        val messages = FitFile.parseIncoming(FitFile(listOf(
            AbstractFitRecord.Builder().setTimestamp(start).setHeartRate(120).build(),
            session(start, 10).build(),
        )).outgoingMessage).records
        val primarySession = messages.filterIsInstance<FitSession>().single()
        // Exercise resolver validation independently of the FIT decoder's invalid-value handling.
        val metrics = mock(FitPhysiologicalMetrics::class.java)
        for ((rate, expected) in listOf(
            null to 120.0, 0 to 120.0, 1 to 1.0, 254 to 254.0, 255 to 120.0, 256 to 120.0,
        )) {
            doReturn(rate).`when`(metrics).averageHeartRate
            val resolved = UnaWorkoutSummaryResolver.resolve(
                messages + metrics, primarySession, ActivityKind.RUNNING, start * 1000, (start + 10) * 1000,
            )!!
            assertEquals("Physiological HR: $rate", expected, resolved.averageHeartRate()!!, 0.01)
        }
    }

    @Test
    fun sessionWithoutSportDoesNotDiscardPathSport() {
        val summary = save(listOf(
            AbstractFitRecord.Builder().setTimestamp(start).setHeartRate(120).build(),
            AbstractFitSession.Builder().setTimestamp(start + 10).setTotalElapsedTime(10.0).build(),
        ), ActivityKind.HIKING)
        assertEquals(ActivityKind.HIKING.code, summary.activityKind)
        assertEquals(ActivityKind.HIKING.code, parser().parseWorkout(summary, true, true).summary.activityKind)
    }

    @Test
    fun sessionStartAndElapsedTimeAgreeWithSummaryBounds() {
        val summary = save(listOf(
            AbstractFitRecord.Builder().setTimestamp(start + 5).setHeartRate(120).build(),
            AbstractFitRecord.Builder().setTimestamp(start + 9).setHeartRate(120).build(),
            session(start, 10).build(),
        ))
        assertEquals((start + 10) * 1000, summary.endTime.time)
        assertEquals(start * 1000, summary.startTime.time)
        val details = parser().parseWorkout(summary, true, true)
        assertEquals(start * 1000, details.summary.startTime.time)
        assertEquals((start + 10) * 1000, details.summary.endTime.time)
    }

    @Test
    fun missingSportUsesPathKindBeforeChoosingPaceUnits() {
        val summary = save(listOf(
            AbstractFitRecord.Builder().setTimestamp(start).build(),
            AbstractFitSession.Builder().setTimestamp(start + 10).setAvgSpeed(2.5f).build(),
        ))
        val data = ActivitySummaryData.fromJson(summary.summaryData)
        assertEquals(400.0, data.getNumber(ActivitySummaryEntries.PACE_AVG_SECONDS_KM, -1).toDouble(), 0.01)
        assertFalse(data.has(ActivitySummaryEntries.SPEED_AVG))
    }

    @Test
    fun ambiguousSessionsDoNotProduceRecordFallbacks() {
        val summary = save(listOf(
            AbstractFitRecord.Builder().setTimestamp(start).setHeartRate(100).setDistance(10.0).build(),
            session(start, 20).build(),
            AbstractFitRecord.Builder().setTimestamp(start + 10).setHeartRate(180).setDistance(30.0).build(),
            session(start + 10, 20).build(),
        ))
        val data = ActivitySummaryData.fromJson(summary.summaryData)
        assertFalse(data.has(ActivitySummaryEntries.HR_AVG))
        assertFalse(data.has(ActivitySummaryEntries.DISTANCE_METERS))
    }

    @Test
    fun laterPrimarySessionDoesNotTreatCumulativeDistanceAsItsTotal() {
        val summary = save(listOf(
            AbstractFitRecord.Builder().setTimestamp(start).setHeartRate(100).build(),
            AbstractFitRecord.Builder().setTimestamp(start + 20).setHeartRate(180).setDistance(100.0).build(),
            session(start + 20, 10).build(),
            session(start, 10).build(),
        ))
        val data = ActivitySummaryData.fromJson(summary.summaryData)
        assertEquals(180.0, data.getNumber(ActivitySummaryEntries.HR_AVG, -1).toDouble(), 0.01)
        assertFalse(data.has(ActivitySummaryEntries.DISTANCE_METERS))
    }

    @Test
    fun touchingSessionBoundariesDoNotMixHeartRates() {
        val summary = save(listOf(
            AbstractFitRecord.Builder().setTimestamp(start).setHeartRate(100).build(),
            AbstractFitRecord.Builder().setTimestamp(start + 10).setHeartRate(180).build(),
            session(start, 10).build(),
            session(start + 10, 10).build(),
        ))
        val data = ActivitySummaryData.fromJson(summary.summaryData)
        assertEquals(100.0, data.getNumber(ActivitySummaryEntries.HR_AVG, -1).toDouble(), 0.01)
    }

    @Test
    fun counterBeforeTheSessionDoesNotBecomeItsDistance() {
        val summary = save(listOf(
            AbstractFitRecord.Builder().setTimestamp(start).setDistance(100.0).build(),
            AbstractFitRecord.Builder().setTimestamp(start + 10).setDistance(120.0).build(),
            session(start + 5, 10).build(),
        ))
        assertFalse(ActivitySummaryData.fromJson(summary.summaryData).has(ActivitySummaryEntries.DISTANCE_METERS))
    }

    @Test
    fun sessionlessDetailsUseSourceBoundsInsteadOfAnIncorrectStoredRange() {
        val summary = save(listOf(
            AbstractFitRecord.Builder().setTimestamp(start).setHeartRate(120).setDistance(10.0).build(),
            AbstractFitRecord.Builder().setTimestamp(start + 10).setHeartRate(130).setDistance(40.0).build(),
        ))
        summary.startTime = Date((start + 5) * 1000)
        summary.endTime = Date((start + 6) * 1000)

        val workout = parser().parseWorkout(summary, true, true)
        assertEquals(Date(start * 1000), workout.summary.startTime)
        assertEquals(Date((start + 10) * 1000), workout.summary.endTime)
        assertEquals(125.0, workout.data.getNumber(ActivitySummaryEntries.HR_AVG, -1).toDouble(), 0.01)
        assertEquals(40.0, workout.data.getNumber(ActivitySummaryEntries.DISTANCE_METERS, -1).toDouble(), 0.01)
    }

    @Test
    fun sessionTotalsCanBeImportedWithoutChartSamples() {
        val summary = save(listOf(session(start, 10).setAvgHeartRate(140).setTotalDistance(100.0).build()))

        val workout = parser().parseWorkout(summary, true, true)
        assertEquals(Date(start * 1000), workout.summary.startTime)
        assertEquals(Date((start + 10) * 1000), workout.summary.endTime)
        assertEquals(140.0, workout.data.getNumber(ActivitySummaryEntries.HR_AVG, -1).toDouble(), 0.01)
        assertEquals(100.0, workout.data.getNumber(ActivitySummaryEntries.DISTANCE_METERS, -1).toDouble(), 0.01)
        assertEquals(0, workout.charts.size)
    }

    @Test
    fun correctingTheStartReusesLegacyAndCanonicalDatabaseEntries() {
        val messages = listOf(
            AbstractFitRecord.Builder().setTimestamp(start + 5).setHeartRate(120).build(),
            session(start, 10).build(),
        )
        val workout = UnaWorkoutFile.parse(FitFile(messages).outgoingMessage)!!
        val old = ActivitySummaryParser.findOrCreateBaseActivitySummary(daoSession, device, start + 5)
        old.name = "My workout"
        daoSession.baseActivitySummaryDao.insert(old)

        val migrated = workout.findOrCreateSummary(daoSession, device)
        assertEquals(old.id, migrated.id)
        workout.saveToSummary(migrated, ActivityKind.RUNNING, temporaryFolder.root, parser())
        daoSession.baseActivitySummaryDao.update(migrated)

        val reimported = workout.findOrCreateSummary(daoSession, device)
        assertEquals(old.id, reimported.id)
        assertEquals(Date(start * 1000), reimported.startTime)
        assertEquals("My workout", reimported.name)
        assertEquals(1L, daoSession.baseActivitySummaryDao.count())
    }

    @Test
    fun garminParserRetainsItsExistingPolicy() {
        val summary = save(listOf(
            AbstractFitRecord.Builder().setTimestamp(start).setHeartRate(120).setDistance(40.0).build(),
            session(start, 10).build(),
        ))
        val data = GarminWorkoutParser(context, device).parseWorkout(summary, true, true).data
        assertFalse(data.has(ActivitySummaryEntries.HR_AVG))
        assertFalse(data.has(ActivitySummaryEntries.DISTANCE_METERS))
    }

    @Test
    fun sessionScopeAppliesToSetsAndHeartRateZonesBeforeFormatting() {
        val summary = save(listOf(
            AbstractFitRecord.Builder().setTimestamp(start + 5).setHeartRate(100).build(),
            FitSet.Builder().setStartTime(start + 2).setTimestamp(start + 4)
                .setDuration(2.0).setSetType(1).setRepetitions(8).build(),
            FitSet.Builder().setStartTime(start + 22).setTimestamp(start + 24)
                .setDuration(2.0).setSetType(1).setRepetitions(99).build(),
            zones(1, 99.0), zones(0, 2.0),
            session(start, 10).setMessageIndex(0x8000).setSport(10).setSubSport(20).build(),
            AbstractFitRecord.Builder().setTimestamp(start + 25).setHeartRate(180).build(),
            session(start + 20, 10).setMessageIndex(1).build(),
        ))
        val parser = parser()
        repeat(2) {
            val workout = parser.parseWorkout(summary, true, true)
            assertEquals(2.0, workout.data.getNumber(ActivitySummaryEntries.HR_ZONE_WARM_UP, -1).toDouble(), 0.01)
            assertEquals(100.0, workout.data.getNumber(ActivitySummaryEntries.HR_AVG, -1).toDouble(), 0.01)
            assertTrue(workout.data.has("set_1"))
            assertFalse(workout.data.has("set_2"))
            assertEquals(2, parser.allSessions.size)
        }
    }

    @Test
    fun unidentifiedSessionZonesAreOmittedFromMultisessionFiles() {
        val summary = save(listOf(
            AbstractFitRecord.Builder().setTimestamp(start + 5).setHeartRate(100).build(),
            zones(0, 99.0), session(start, 10).build(), session(start + 20, 10).build(),
        ))
        assertFalse(ActivitySummaryData.fromJson(summary.summaryData).has(ActivitySummaryEntries.HR_ZONE_WARM_UP))
    }

    @Test
    fun duplicateSessionIndicesCannotAttributeHeartRateZones() {
        val summary = save(listOf(
            AbstractFitRecord.Builder().setTimestamp(start + 5).setHeartRate(100).build(),
            zones(0, 99.0),
            session(start, 10).setMessageIndex(0).build(),
            session(start + 20, 10).setMessageIndex(0x8000).build(),
        ))
        assertFalse(ActivitySummaryData.fromJson(summary.summaryData).has(ActivitySummaryEntries.HR_ZONE_WARM_UP))
    }

    @Test
    fun resolverCannotSwitchTheParsersPrimarySession() {
        val messages = FitFile.parseIncoming(FitFile(listOf(
            session(start, 10).build(), session(start + 20, 10).build(),
        )).outgoingMessage).records
        val parser = GarminWorkoutParser(context, device) { records, _, kind, from, to ->
            val otherSession = records.filterIsInstance<FitSession>().last()
            FitWorkoutSummaryInputs(otherSession, kind, from, to, null, null, listOf(otherSession))
        }
        messages.forEach { parser.handleRecord(it) }
        val summary = BaseActivitySummary().apply {
            startTime = Date(start * 1000)
            endTime = Date((start + 10) * 1000)
            activityKind = ActivityKind.RUNNING.code
            summaryData = "{}"
        }

        assertThrows(IllegalArgumentException::class.java) { parser.updateSummary(summary) }
        assertEquals(Date(start * 1000), summary.startTime)
        assertEquals(ActivityKind.RUNNING.code, summary.activityKind)
        assertEquals("{}", summary.summaryData)
    }

    private fun zones(sessionIndex: Int, warmUpSeconds: Double): RecordData = FitTimeInZone.Builder()
        .setTimestamp(start + 30).setReferenceMesg(18).setReferenceIndex(sessionIndex)
        .setTimeInHrZone(arrayOf(0.0, warmUpSeconds, 1.0, 0.0, 0.0, 0.0)).build()

    private fun parser() = UnaWorkoutParser(context, device)

    private fun save(messages: List<RecordData>, kind: ActivityKind = ActivityKind.RUNNING): BaseActivitySummary {
        val workout = UnaWorkoutFile.parse(FitFile(messages).outgoingMessage)!!
        return BaseActivitySummary().also { workout.saveToSummary(it, kind, temporaryFolder.root, parser()) }
    }

    private fun session(startTime: Long, seconds: Int) = AbstractFitSession.Builder()
        .setStartTime(startTime).setTimestamp(startTime + seconds)
        .setTotalElapsedTime(seconds.toDouble()).setSport(1).setSubSport(0)
}
