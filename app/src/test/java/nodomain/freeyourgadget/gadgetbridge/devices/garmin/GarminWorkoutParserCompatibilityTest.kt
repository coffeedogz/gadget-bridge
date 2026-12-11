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
package nodomain.freeyourgadget.gadgetbridge.devices.garmin

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.model.workout.Workout
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitImporter
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Goldens captured from the unmodified parser at a9eeb91131, before this PR's shared changes. */
class GarminWorkoutParserCompatibilityTest : TestBase() {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun coordinatorDetailsMatchBaselineIncludingChartsAndTables() {
        for ((index, fixture) in WorkoutCompatibilityFixtures.all().withIndex()) {
            val device = device(fixture, index)
            val summary = fixture.summary().apply { rawDetailsPath = file(fixture).absolutePath }
            val workout = device.deviceCoordinator.getActivitySummaryParser(device, context)
                .parseWorkout(summary, true, true)
            assertEquals(fixture.name, expected(fixture, "details"), WorkoutCompatibilityFixtures.snapshot(workout))
        }
    }

    @Test
    fun importAndReprocessingMatchBaselineAndPreserveUserNames() {
        for ((index, fixture) in WorkoutCompatibilityFixtures.all().withIndex()) {
            val device = device(fixture, index)
            val deviceId = DBHelper.getDevice(device, daoSession).id
            val file = file(fixture)
            val importer = FitImporter(context, device)
            importer.importFile(file, false)
            val saved = daoSession.baseActivitySummaryDao.loadAll().single { it.deviceId == deviceId }
            assertEquals(fixture.name, expected(fixture, "import"), snapshot(saved))
            assertArrayEquals(fixture.bytes, File(requireNotNull(saved.rawDetailsPath)).readBytes())

            val id = saved.id
            saved.name = "My ${fixture.name}"
            daoSession.baseActivitySummaryDao.update(saved)
            importer.importFile(file, true)
            val reprocessed = daoSession.baseActivitySummaryDao.loadAll().single { it.deviceId == deviceId }
            assertEquals(id, reprocessed.id)
            assertEquals(index + 1L, daoSession.baseActivitySummaryDao.count())
            val expectedImport = expected(fixture, "import").apply { addProperty("name", saved.name) }
            assertEquals(fixture.name, expectedImport, snapshot(reprocessed))

            val details = device.deviceCoordinator.getActivitySummaryParser(device, context)
                .parseWorkout(reprocessed, true, true)
            val expectedDetails = expected(fixture, "details").apply { addProperty("name", saved.name) }
            assertEquals(fixture.name, expectedDetails, WorkoutCompatibilityFixtures.snapshot(details))
        }
    }

    @Test
    fun parserReuseAcrossDifferentWorkoutsMatchesBaseline() {
        val fixtures = WorkoutCompatibilityFixtures.all()
        val parser = GarminWorkoutParser(context, device(fixtures.first(), 0))
        repeat(2) {
            for (fixture in fixtures.reversed()) {
                val summary = fixture.summary().apply { rawDetailsPath = file(fixture).absolutePath }
                val workout = parser.parseWorkout(summary, true, true)
                assertEquals(fixture.name, expected(fixture, "details"), WorkoutCompatibilityFixtures.snapshot(workout))
            }
        }
    }

    private fun device(fixture: WorkoutCompatibilityFixtures.Fixture, index: Int) = GBDevice(
        "00:00:00:00:91:%02X".format(index), fixture.name, "Fixture", "Fixture", fixture.deviceType,
    )

    private fun file(fixture: WorkoutCompatibilityFixtures.Fixture) =
        File(temporaryFolder.root, "${fixture.name}.fit").apply { writeBytes(fixture.bytes) }

    private fun snapshot(summary: BaseActivitySummary) =
        WorkoutCompatibilityFixtures.snapshot(Workout(summary, ActivitySummaryData.fromJson(summary.summaryData)))

    private fun expected(fixture: WorkoutCompatibilityFixtures.Fixture, phase: String): JsonObject =
        requireNotNull(javaClass.getResourceAsStream("/fit-workout-compatibility/${fixture.name}-$phase.json"))
            .bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
}
