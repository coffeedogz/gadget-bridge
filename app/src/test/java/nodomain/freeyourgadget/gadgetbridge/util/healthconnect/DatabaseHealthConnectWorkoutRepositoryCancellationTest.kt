package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.elevation.ElevationTiles
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class DatabaseHealthConnectWorkoutRepositoryCancellationTest : TestBase() {
    @Test
    fun `given summary parsing is cancelled when correcting elevation then propagates cancellation`() {
        val context = getContext()
        val device = createDummyGDevice("00:00:00:00:00:89")
        val points = emptyList<ActivityPoint>()
        val workout = BaseActivitySummary().apply {
            activityKind = ActivityKind.RUNNING.code
            summaryData = "{}"
        }

        mockkStatic(ElevationTiles::class)
        mockkStatic(ActivitySummaryData::class)
        try {
            every { ElevationTiles.correct(context, device, ActivityKind.RUNNING, points) } returns true
            every { ActivitySummaryData.fromJson("{}") } throws CancellationException("cancelled")

            try {
                runBlocking {
                    DatabaseHealthConnectWorkoutRepository(context).correctElevation(workout, device, points)
                }
                fail("Expected cancellation to propagate")
            } catch (e: CancellationException) {
                assertEquals("cancelled", e.message)
            }
        } finally {
            unmockkStatic(ActivitySummaryData::class)
            unmockkStatic(ElevationTiles::class)
        }
    }
}