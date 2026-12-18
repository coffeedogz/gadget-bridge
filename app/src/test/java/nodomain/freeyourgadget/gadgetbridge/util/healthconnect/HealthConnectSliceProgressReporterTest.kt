package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class HealthConnectSliceProgressReporterTest {
    @Test
    fun `progress events preserve status flags and run timezone formatting`() = runBlocking {
        val zoneId = ZoneId.of("America/Los_Angeles")
        val now = Instant.parse("2025-03-01T12:30:45Z")
        val clock = Clock.fixed(now, zoneId)
        val settings = TestHealthConnectSettings()
        val deviceName = "Test Device"
        val runContext = SyncRunContext.create(
            zoneId = zoneId,
            recordWriter = RecordWriter { _, _ -> 0 },
            clock = clock
        )
        val reporter = HealthConnectSliceProgressReporter(
            statusReporter = HealthConnectSyncStatusReporter(
                statusStore = settings,
                clock = clock,
                zoneId = zoneId
            ),
            deviceName = deviceName,
            stringProvider = testHealthConnectStringProvider,
            runContext = runContext
        )
        val window = SyncSliceWindow(
            Instant.parse("2025-03-01T12:00:00Z"),
            Instant.parse("2025-03-01T12:15:00Z")
        )

        reporter.emit(SliceProgressEvent.Started("device-address", HealthConnectDataType.WEIGHT, window))
        reporter.emit(
            SliceProgressEvent.Failed(
                deviceAddress = "device-address",
                dataType = HealthConnectDataType.WEIGHT,
                window = window,
                cause = SyncException(SyncFailureKind.DATA_UNAVAILABLE, "sample read failed")
            )
        )

        assertEquals(listOf(true, false), settings.statusMessages.map { it.second })
        val expectedStarted = HealthConnectSyncMessageFormatter.formatSliceMessage(
            testHealthConnectStringProvider,
            deviceName,
            HealthConnectDataType.WEIGHT.name,
            window.start,
            window.end,
            zoneId
        )
        assertTrue(settings.statusMessages.first().first.contains(expectedStarted))
        val expectedFailure = testHealthConnectStringProvider.getString(
            R.string.health_connect_sync_error_for_device,
            deviceName,
            HealthConnectDataType.WEIGHT.name,
            "sample read failed"
        )
        assertTrue(settings.statusMessages.last().first.contains(expectedFailure))
        assertTrue(settings.statusMessages.first().first.startsWith("04:30:45: "))
    }

    @Test
    fun `synthetic one-nanosecond lookback bound is hidden from progress text`() = runBlocking {
        val zoneId = ZoneId.of("UTC")
        val now = Instant.parse("2025-03-01T12:30:45Z")
        val clock = Clock.fixed(now, zoneId)
        val settings = TestHealthConnectSettings()
        val reporter = HealthConnectSliceProgressReporter(
            statusReporter = HealthConnectSyncStatusReporter(
                statusStore = settings,
                clock = clock,
                zoneId = zoneId
            ),
            deviceName = "Test Device",
            stringProvider = testHealthConnectStringProvider,
            runContext = SyncRunContext.create(
                zoneId = zoneId,
                recordWriter = RecordWriter { _, _ -> 0 },
                clock = clock
            )
        )
        val start = Instant.parse("2025-03-01T12:00:00Z")
        val window = SyncSliceWindow(start, start.plusNanos(1))

        reporter.emit(SliceProgressEvent.Started("device-address", HealthConnectDataType.WEIGHT, window))

        val expected = HealthConnectSyncMessageFormatter.formatSliceMessage(
            testHealthConnectStringProvider,
            "Test Device",
            HealthConnectDataType.WEIGHT.name,
            start,
            start,
            zoneId
        )
        assertTrue(settings.statusMessages.single().first.contains(expected))
    }

    @Test
    fun `status store failures do not abort slice synchronization`() = runBlocking {
        val zoneId = ZoneId.of("UTC")
        val clock = Clock.fixed(Instant.EPOCH, zoneId)
        val failure = IllegalStateException("status storage failed")
        val statusStore = object : HealthConnectSyncStatusStore {
            override suspend fun storeSyncStatus(summary: String, inProgress: Boolean): Boolean = throw failure
        }
        val reporter = HealthConnectSliceProgressReporter(
            statusReporter = HealthConnectSyncStatusReporter(statusStore = statusStore, clock = clock, zoneId = zoneId),
            deviceName = "Test Device",
            stringProvider = testHealthConnectStringProvider,
            runContext = SyncRunContext.create(zoneId, RecordWriter { _, _ -> 0 }, clock)
        )

        reporter.emit(
            SliceProgressEvent.Started(
                "device-address",
                HealthConnectDataType.WEIGHT,
                SyncSliceWindow(Instant.EPOCH, Instant.EPOCH.plusSeconds(60))
            )
        )
    }

    @Test
    fun `cancellation from status reporting is rethrown`() = runBlocking {
        val zoneId = ZoneId.of("UTC")
        val clock = Clock.fixed(Instant.EPOCH, zoneId)
        val cancellation = CancellationException("cancel progress")
        val statusStore = object : HealthConnectSyncStatusStore {
            override suspend fun storeSyncStatus(summary: String, inProgress: Boolean): Boolean = throw cancellation
        }
        val reporter = HealthConnectSliceProgressReporter(
            statusReporter = HealthConnectSyncStatusReporter(statusStore = statusStore, clock = clock, zoneId = zoneId),
            deviceName = "Test Device",
            stringProvider = testHealthConnectStringProvider,
            runContext = SyncRunContext.create(zoneId, RecordWriter { _, _ -> 0 }, clock)
        )

        try {
            reporter.emit(
                SliceProgressEvent.Started(
                    "device-address",
                    HealthConnectDataType.WEIGHT,
                    SyncSliceWindow(Instant.EPOCH, Instant.EPOCH.plusSeconds(60))
                )
            )
            fail("Expected cancellation to propagate")
        } catch (e: CancellationException) {
            assertSame(cancellation, e)
        }
    }
}
