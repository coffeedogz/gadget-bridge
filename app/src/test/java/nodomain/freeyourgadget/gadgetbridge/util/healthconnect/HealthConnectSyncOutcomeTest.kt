package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.ZoneId
import java.time.ZonedDateTime

class HealthConnectSyncOutcomeTest : TestBase() {

    @Test
    fun `formatSyncStatusMessage prefixes timestamp`() {
        val message = "Test sync message"
        val time = ZonedDateTime.of(2025, 2, 3, 4, 5, 6, 0, ZoneId.of("Europe/Paris"))

        assertEquals("04:05:06: $message", HealthConnectSyncMessageFormatter.formatStatusMessage(message, time))
    }

    @Test
    fun `given no devices selected when healthConnectDataSync runs then outcome is success`() = runBlocking {
        val outcome = sync(selectedDevices = emptySet())

        assertTrue(outcome is HealthConnectSyncOutcome.Success)
    }

    @Test
    fun `given no permissions when healthConnectDataSync runs then outcome is permanent failure`() = runBlocking {
        val outcome = sync(selectedDevices = setOf("00:11:22:33:44:55"), permissions = emptySet())

        assertTrue(outcome is HealthConnectSyncOutcome.PermanentFailure)
    }

    @Test
    fun `given missing device when healthConnectDataSync runs then outcome is success with handled skips`() = runBlocking {
        val outcome = sync(
            selectedDevices = setOf("00:11:22:33:44:55"),
            permissions = setOf("android.permission.health.WRITE_STEPS")
        )

        assertTrue(outcome is HealthConnectSyncOutcome.Success)
        val stats = (outcome as HealthConnectSyncOutcome.Success).statistics
        assertTrue(stats != null && stats.status == SyncRunStatus.NO_DATA)
        assertTrue(stats != null && stats.dataTypesSkipped > 0)
    }

    @Test
    fun `given unavailable client when sync runs then outcome is permanent failure and status is reported`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)

        val outcome = testHealthConnectSyncRunnerWithoutClient(
            services = services,
            stateRepository = TestHealthConnectSyncStateRepository()
        ).sync(summaryCallback = null, deviceAddress = null)

        assertTrue(outcome is HealthConnectSyncOutcome.PermanentFailure)
        assertTrue(settings.statusMessages.last().second.not())
    }

    @Test
    fun `sync refreshes live permissions before deciding whether to run`() = runBlocking {
        val settings = TestHealthConnectSettings().apply {
            selectedDevices = setOf("00:11:22:33:44:55")
            grantedPermissions = emptySet()
        }
        val services = testHealthConnectSyncServices(settings = settings)
        var refreshCalls = 0
        val runner = testHealthConnectSyncRunner(
            client = Mockito.mock(androidx.health.connect.client.HealthConnectClient::class.java),
            services = services,
            stateRepository = TestHealthConnectSyncStateRepository(),
            permissionChangeChecker = HealthConnectPermissionChangeChecker {
                refreshCalls++
                settings.grantedPermissions = setOf("android.permission.health.WRITE_STEPS")
            }
        )

        val outcome = runner.sync(summaryCallback = null, deviceAddress = null)

        assertEquals(1, refreshCalls)
        assertTrue(outcome is HealthConnectSyncOutcome.Success)
        assertEquals(setOf("android.permission.health.WRITE_STEPS"), settings.grantedPermissions)
    }

    private suspend fun sync(
        selectedDevices: Set<String>,
        permissions: Set<String> = setOf("android.permission.health.WRITE_STEPS")
    ): HealthConnectSyncOutcome {
        val settings = TestHealthConnectSettings().apply {
            this.selectedDevices = selectedDevices
            grantedPermissions = permissions
        }
        val services = testHealthConnectSyncServices(settings = settings)
        return testHealthConnectSyncRunner(
            client = Mockito.mock(androidx.health.connect.client.HealthConnectClient::class.java),
            services = services,
            stateRepository = TestHealthConnectSyncStateRepository()
        ).sync(summaryCallback = null, deviceAddress = null)
    }

    @Test
    fun `SyncRunResult exposes permission errors from failed category results`() {
        val permError = SyncException(
            SyncFailureKind.PERMISSION_DENIED,
            "Permission denied",
            SecurityException("No write permission")
        )
        val stats = SyncRunResult(
            results = listOf(
                DataTypeRunResult(
                    deviceAddress = "device",
                    dataType = HealthConnectDataType.ACTIVITY,
                    recordsByCategory = emptyMap(),
                    status = DataTypeRunStatus.Failed(permError)
                )
            )
        )

        val permissionError = (stats.failedResults.single().status as DataTypeRunStatus.Failed).cause

        assertTrue(permissionError is SecurityException || permissionError.cause is SecurityException)
        assertTrue(permissionError.cause is SecurityException)
        assertEquals(listOf("device:ACTIVITY"), HealthConnectSyncMessageFormatter.failedDataTypeNames(stats))
        assertEquals(SyncRunStatus.COMPLETED_WITH_ERRORS, stats.status)
    }

    @Test
    fun `SyncRunResult exposes retryable category failures`() {
        val ioError = SyncException(SyncFailureKind.TRANSIENT_IO, "Connection timeout")
        val stats = SyncRunResult(
            results = listOf(
                DataTypeRunResult(
                    deviceAddress = "device",
                    dataType = HealthConnectDataType.ACTIVITY,
                    recordsByCategory = emptyMap(),
                    status = DataTypeRunStatus.Failed(ioError)
                )
            )
        )

        val error = (stats.failedResults.single().status as DataTypeRunStatus.Failed).cause

        assertTrue(error !is SecurityException && error.cause !is SecurityException)
        assertEquals("Connection timeout", error.message)
        assertEquals(listOf("device:ACTIVITY"), HealthConnectSyncMessageFormatter.failedDataTypeNames(stats))
        assertEquals(SyncRunStatus.COMPLETED_WITH_ERRORS, stats.status)
    }

    @Test
    fun `given permission error among failures when classified then outcome is permanent failure`() {
        val retryableError = SyncException(SyncFailureKind.TRANSIENT_IO, "Connection timeout")
        val permissionError = SyncException(
            SyncFailureKind.PERMISSION_DENIED,
            "Permission denied",
            SecurityException("No write permission")
        )

        val outcome = SyncFailurePolicy.classify(
            "Sync failed",
            listOf(retryableError, permissionError)
        )

        assertTrue(outcome is HealthConnectSyncOutcome.PermanentFailure)
        assertEquals(permissionError, (outcome as HealthConnectSyncOutcome.PermanentFailure).cause)
    }

    @Test
    fun `given non-permission error when classified then outcome is retry`() {
        val error = SyncException(SyncFailureKind.TRANSIENT_IO, "Connection timeout")

        val outcome = SyncFailurePolicy.classify("Sync failed", listOf(error))

        assertTrue(outcome is HealthConnectSyncOutcome.Retry)
        assertEquals(error, (outcome as HealthConnectSyncOutcome.Retry).cause)
    }

    @Test
    fun `given no errors when classified then outcome is retry without a cause`() {
        val outcome = SyncFailurePolicy.classify("Sync failed", emptyList())

        assertTrue(outcome is HealthConnectSyncOutcome.Retry)
        assertEquals(null, (outcome as HealthConnectSyncOutcome.Retry).cause)
    }

    @Test
    fun `failure kind policy maps every kind explicitly`() {
        val expected = mapOf(
            SyncFailureKind.PERMISSION_DENIED to HealthConnectSyncOutcome.PermanentFailure::class,
            SyncFailureKind.DATA_UNAVAILABLE to HealthConnectSyncOutcome.Retry::class,
            SyncFailureKind.TRANSIENT_IO to HealthConnectSyncOutcome.Retry::class,
            SyncFailureKind.INVALID_RECORD to HealthConnectSyncOutcome.PermanentFailure::class,
            SyncFailureKind.WRITE_REJECTED to HealthConnectSyncOutcome.Retry::class,
            SyncFailureKind.PERSISTENCE_FAILED to HealthConnectSyncOutcome.Retry::class
        )

        assertEquals(SyncFailureKind.entries.toSet(), expected.keys)
        expected.forEach { (kind, outcomeClass) ->
            assertEquals(outcomeClass, SyncFailurePolicy.classify("failed", listOf(SyncException(kind, "failure")))::class)
        }
    }

    @Test
    fun `unclassified security exceptions preserve permanent fallback`() {
        val outcome = SyncFailurePolicy.classify("failed", listOf(IllegalStateException("denied", SecurityException())))

        assertTrue(outcome is HealthConnectSyncOutcome.PermanentFailure)
    }

    @Test
    fun `unclassified invalid argument exceptions are permanent failures`() {
        val errors = listOf(
            IllegalArgumentException("Invalid record"),
            IllegalStateException("Write failed", IllegalArgumentException("Invalid record"))
        )

        errors.forEach { error ->
            val outcome = SyncFailurePolicy.classify("Invalid record", listOf(error))

            assertTrue(outcome is HealthConnectSyncOutcome.PermanentFailure)
        }
    }

    @Test
    fun `unclassified exceptions inspect the full cause chain`() {
        val deepSecurityError = IllegalStateException("outer", IllegalArgumentException("middle", SecurityException()))

        val outcome = SyncFailurePolicy.classify("failed", listOf(deepSecurityError))

        assertTrue(outcome is HealthConnectSyncOutcome.PermanentFailure)
    }

    @Test
    fun `cyclic cause chains terminate during failure classification`() {
        val cyclic = object : Exception("cycle") {
            override val cause: Throwable
                get() = this
        }

        val outcome = SyncFailurePolicy.classify("failed", listOf(cyclic))

        assertTrue(outcome is HealthConnectSyncOutcome.Retry)
    }

    @Test
    fun `cancellation is rethrown instead of classified`() {
        val cancellation = kotlinx.coroutines.CancellationException("cancelled")

        try {
            SyncFailurePolicy.classify("failed", listOf(cancellation))
            throw AssertionError("Expected cancellation to be rethrown")
        } catch (e: kotlinx.coroutines.CancellationException) {
            assertEquals(cancellation, e)
        }
    }
}
