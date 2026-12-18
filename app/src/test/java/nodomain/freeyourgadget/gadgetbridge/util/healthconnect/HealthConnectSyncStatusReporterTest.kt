package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.core.content.edit
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class HealthConnectSyncStatusReporterTest : TestBase() {
    @Test
    fun `final status is persisted by the reporter`() = runBlocking {
        val preferences = GBApplication.getPrefs().preferences
        val previousStatus = preferences.getString(GBPrefs.HEALTH_CONNECT_SYNC_STATUS, null)
        val message = "Health Connect status reporter test"

        try {
            val settings = TestHealthConnectSettings()
            val zoneId = ZoneId.of("UTC")
            val summary = HealthConnectSyncStatusReporter(
                statusStore = settings,
                clock = Clock.fixed(Instant.parse("2025-03-01T12:30:00Z"), zoneId),
                zoneId = zoneId
            ).report(message, inProgress = false)

            assertTrue(summary.endsWith(message))
            assertEquals(summary to false, settings.statusMessages.single())
        } finally {
            preferences.edit {
                if (previousStatus == null) {
                    remove(GBPrefs.HEALTH_CONNECT_SYNC_STATUS)
                } else {
                    putString(GBPrefs.HEALTH_CONNECT_SYNC_STATUS, previousStatus)
                }
            }
        }
    }

    @Test
    fun `given a progress callback when reporting then waits for callback completion`() = runBlocking {
        var callbackCompleted = false
        val zoneId = ZoneId.of("UTC")
        val reporter = HealthConnectSyncStatusReporter(
            summaryCallback = { _, _ -> callbackCompleted = true },
            statusStore = TestHealthConnectSettings(),
            clock = Clock.fixed(Instant.EPOCH, zoneId),
            zoneId = zoneId
        )

        reporter.report("Syncing", inProgress = true)

        assertTrue(callbackCompleted)
    }
}