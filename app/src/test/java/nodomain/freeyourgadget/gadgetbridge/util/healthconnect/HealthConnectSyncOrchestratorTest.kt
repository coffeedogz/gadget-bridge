package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.HealthConnectClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.mockito.Mockito
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class HealthConnectSyncOrchestratorTest {
    @Test
    fun `cancellation before device processing propagates through structured concurrency`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val repository = TestHealthConnectSyncStateRepository()
        val orchestrator = HealthConnectSyncOrchestrator(
            services,
            androidHealthConnectDataTypeExecutionFactory(repository, services)
        )

        val result = async {
            currentCoroutineContext().cancel()
            orchestrator.sync(
                selectedDevices = linkedSetOf("device-1", "device-2"),
                healthConnectClient = Mockito.mock(HealthConnectClient::class.java),
                statusReporter = statusReporter(settings),
                grantedPermissions = emptySet(),
                runContext = runContext(services)
            )
        }

        try {
            result.await()
            fail("Expected cancellation to propagate")
        } catch (_: CancellationException) {
            assertTrue(result.isCancelled)
        }
    }

    @Test
    fun `missing device is reported as a skip for every category`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val services = testHealthConnectSyncServices(settings = settings)
        val repository = TestHealthConnectSyncStateRepository()
        val orchestrator = HealthConnectSyncOrchestrator(
            services,
            androidHealthConnectDataTypeExecutionFactory(repository, services)
        )

        val result = orchestrator.sync(
            selectedDevices = setOf("missing-device"),
            healthConnectClient = Mockito.mock(HealthConnectClient::class.java),
            statusReporter = statusReporter(settings),
            grantedPermissions = emptySet(),
            runContext = runContext(services)
        )

        assertEquals(HealthConnectDataType.entries.size, result.results.size)
        assertTrue(result.results.all {
            it.status == DataTypeRunStatus.Skipped(DataTypeSkipReason.DEVICE_NOT_FOUND)
        })
        assertEquals(SyncRunStatus.NO_DATA, result.status)
    }

    @Test
    fun `health connect model includes database device id`() = runBlocking {
        val settings = TestHealthConnectSettings()
        val coordinator = Mockito.mock(DeviceCoordinator::class.java)
        val device = object : GBDevice(
            "00:11:22:33:44:55",
            "Acme Band",
            "Acme Band",
            null,
            DeviceType.TEST
        ) {
            override fun getDeviceCoordinator(): DeviceCoordinator = coordinator
        }
        Mockito.`when`(coordinator.manufacturer).thenReturn("Acme")
        Mockito.`when`(coordinator.deviceNameResource).thenReturn(42)
        Mockito.`when`(coordinator.getDeviceKind(device)).thenReturn(DeviceCoordinator.DeviceKind.WATCH)
        val lookup = object : HealthConnectDeviceLookup {
            override suspend fun findByAddress(address: String): GBDevice = device
            override suspend fun allDevices(): List<GBDevice> = listOf(device)
            override suspend fun databaseId(device: GBDevice): Long = 2L
        }
        val services = testHealthConnectSyncServices(settings = settings, deviceLookup = lookup).copy(
            stringProvider = object : HealthConnectStringProvider {
                override fun getString(resourceId: Int, vararg arguments: Any): String = "Acme Band"
            }
        )
        val repository = TestHealthConnectSyncStateRepository()
        val orchestrator = HealthConnectSyncOrchestrator(
            services,
            androidHealthConnectDataTypeExecutionFactory(repository, services)
        )

        val healthConnectDevice = orchestrator.healthConnectDevice(device)

        assertEquals("Acme", healthConnectDevice.manufacturer)
        assertEquals("Band [2]", healthConnectDevice.model)
    }

    private fun statusReporter(settings: HealthConnectSyncStatusStore): HealthConnectSyncStatusReporter {
        val zoneId = ZoneId.of("UTC")
        return HealthConnectSyncStatusReporter(
            statusStore = settings,
            clock = Clock.fixed(Instant.EPOCH, zoneId),
            zoneId = zoneId
        )
    }

    private fun runContext(services: HealthConnectSyncServices): SyncRunContext {
        val zoneId = ZoneId.of("UTC")
        return SyncRunContext.create(zoneId, services.recordWriter, Clock.fixed(Instant.EPOCH, zoneId))
    }
}
