package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.HealthConnectClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito

class HealthConnectSyncRunnerTest {
    @Test
    fun `given an unselected targeted device when syncing then preserves global status`() = runBlocking {
        val settings = TestHealthConnectSettings().apply { selectedDevices = setOf("selected-device") }
        val runner = testHealthConnectSyncRunner(
            client = Mockito.mock(HealthConnectClient::class.java),
            services = testHealthConnectSyncServices(settings = settings)
        )

        runner.sync(summaryCallback = null, deviceAddress = "unselected-device")

        assertTrue(settings.statusMessages.isEmpty())
    }

    @Test
    fun `given cancellation during sync when cleaning up then clears in progress status`() = runBlocking {
        val settings = TestHealthConnectSettings().apply {
            selectedDevices = setOf("selected-device")
            grantedPermissions = setOf("permission")
        }
        val cancellation = CancellationException("sync stopped")
        val deviceLookup = object : HealthConnectDeviceLookup {
            override suspend fun findByAddress(address: String): GBDevice? = throw cancellation
            override suspend fun allDevices(): List<GBDevice> = emptyList()
        }
        val services = testHealthConnectSyncServices(settings = settings, deviceLookup = deviceLookup).copy(
            stringProvider = object : HealthConnectStringProvider {
                override fun getString(resourceId: Int, vararg arguments: Any): String = when (resourceId) {
                    R.string.health_connect_syncing -> "Syncing"
                    R.string.health_connect_sync_cancelled -> "Sync cancelled"
                    else -> testHealthConnectStringProvider.getString(resourceId, *arguments)
                }
            }
        )
        val runner = testHealthConnectSyncRunner(
            client = Mockito.mock(HealthConnectClient::class.java),
            services = services
        )

        try {
            runner.sync(summaryCallback = null, deviceAddress = null)
            throw AssertionError("Expected sync cancellation")
        } catch (actual: CancellationException) {
            assertEquals(cancellation.message, actual.message)
        }

        assertEquals(false, settings.statusMessages.last().second)
        assertTrue(settings.statusMessages.last().first.contains("cancel", ignoreCase = true))
    }
}