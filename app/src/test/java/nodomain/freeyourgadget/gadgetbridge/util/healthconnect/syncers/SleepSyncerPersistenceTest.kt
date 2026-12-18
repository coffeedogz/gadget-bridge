package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.SleepSession
import nodomain.freeyourgadget.gadgetbridge.model.SleepStage
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordWriter
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class SleepSyncerPersistenceTest {
    @Test
    fun rejectedSleepRecordIsNotPersistedWhileAcceptedSiblingIs() = runBlocking {
        val firstStart = Instant.parse("2026-06-14T13:00:00Z")
        val secondStart = Instant.parse("2026-06-14T23:00:00Z")
        val first = sleepSession(firstStart, firstStart.plusSeconds(3_600))
        val second = sleepSession(secondStart, secondStart.plusSeconds(28_800))
        val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
        val runContext = SyncRunContext(
            syncVersion = 1L,
            clock = Clock.fixed(secondStart.plusSeconds(30_000), ZoneOffset.UTC),
            zoneId = ZoneOffset.UTC,
            recordWriter = RecordWriter { records, _ ->
                val record = records.single() as SleepSessionRecord
                if (record.startTime == firstStart) 1 else 0
            }
        )
        val slice = SyncerTestFactory.slice(
            client = Mockito.mock(HealthConnectClient::class.java),
            device = device,
            metadata = Metadata.autoRecorded(
                Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Test")
            ),
            zoneId = ZoneOffset.UTC,
            start = Instant.parse("2026-06-14T00:00:00Z"),
            end = Instant.parse("2026-06-15T00:00:00Z"),
            permissions = setOf(HealthPermission.getWritePermission(SleepSessionRecord::class))
        ).copy(runContext = runContext)

        val result = SleepSyncer.sync(
            slice = slice,
            sleepSessions = listOf(first, second),
            existingRows = emptyList(),
            stringProvider = SyncerTestFactory.stringProvider
        )

        assertEquals(1, result.statistics.recordsSynced)
        assertEquals(1, result.statistics.recordsSkipped)
        assertEquals(1, result.rows.size)
        assertEquals(secondStart, result.rows.single().startTime)
        assertTrue(result.rows.none { it.startTime == firstStart })
    }

    private fun sleepSession(start: Instant, end: Instant): SleepSession =
        SleepSession(
            listOf(
                SleepStage(
                    ActivityKind.LIGHT_SLEEP,
                    start.toEpochMilli(),
                    end.toEpochMilli()
                )
            )
        )
}
