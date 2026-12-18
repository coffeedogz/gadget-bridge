package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectWorkoutSyncFailure
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class DatabaseHealthConnectWorkoutRepositoryOrphanTest : TestBase() {
    @Test
    fun `orphan failure rows are removed before applying the retry batch limit`() = runBlocking {
        val device = createDummyGDevice("00:00:00:00:00:88")
        val dbDevice = DBHelper.getDevice(device, daoSession)
        val summary = BaseActivitySummary().apply {
            this.device = dbDevice
            user = DBHelper.getUser(daoSession)
            startTime = Date(10_000L)
            endTime = Date(20_000L)
            activityKind = ActivityKind.RUNNING.code
            name = "Retryable workout"
        }
        daoSession.baseActivitySummaryDao.insert(summary)
        val validSummaryId = requireNotNull(summary.id)
        val orphanIds = (100L..149L).toList()
        orphanIds.forEachIndexed { index, summaryId ->
            daoSession.healthConnectWorkoutSyncFailureDao.insert(
                HealthConnectWorkoutSyncFailure(
                    summaryId,
                    requireNotNull(dbDevice.id),
                    index.toLong(),
                    "orphan"
                )
            )
        }
        daoSession.healthConnectWorkoutSyncFailureDao.insert(
            HealthConnectWorkoutSyncFailure(
                validSummaryId,
                requireNotNull(dbDevice.id),
                WORKOUT_RETRY_BACKOFF_MS + 1_000L,
                "retry"
            )
        )
        dbHandler.close()
        dbHandler = null

        val result = DatabaseHealthConnectWorkoutRepository(getContext())
            .findFailedWorkouts(device, WORKOUT_RETRY_BACKOFF_MS + 2_000L)

        assertEquals(listOf(validSummaryId), result.map { it.id })
        GBApplication.acquireDbReadOnly().use { db ->
            val remaining = db.daoSession.healthConnectWorkoutSyncFailureDao.loadAll()
            assertEquals(1, remaining.size)
            assertEquals(validSummaryId, remaining.single().summaryId)
            assertTrue(remaining.map { it.summaryId }.none { it in orphanIds })
        }
    }
}
