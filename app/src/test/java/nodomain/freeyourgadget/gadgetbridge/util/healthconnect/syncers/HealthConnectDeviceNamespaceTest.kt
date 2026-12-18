package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.core.content.edit
import java.util.UUID
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Test

class HealthConnectDeviceNamespaceTest : TestBase() {
    @Test
    fun `given a persisted namespace when resolved repeatedly then caches the valid UUID`() {
        val address = "namespace-test-${UUID.randomUUID()}"
        val preferences = GBApplication.getDeviceSpecificSharedPrefs(address)
        val preferenceKey = "health_connect_client_record_device_uuid"
        val persisted = UUID.randomUUID().toString()
        val changed = UUID.randomUUID().toString()

        try {
            preferences.edit { putString(preferenceKey, persisted) }
            assertEquals(persisted, clientRecordNamespaceForDeviceAddress(address))

            preferences.edit { putString(preferenceKey, changed) }

            assertEquals(persisted, clientRecordNamespaceForDeviceAddress(address))
        } finally {
            preferences.edit { remove(preferenceKey) }
        }
    }
}