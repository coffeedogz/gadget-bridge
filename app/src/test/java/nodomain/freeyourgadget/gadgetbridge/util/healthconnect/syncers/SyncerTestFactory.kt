package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordWriter
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import org.mockito.Mockito
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

internal object SyncerTestFactory {
    private val testInstant = Instant.parse("2024-01-01T00:00:00Z")
    val stringProvider = nodomain.freeyourgadget.gadgetbridge.util.healthconnect.testHealthConnectStringProvider

    fun healthConnectClient(skinTemperatureAvailable: Boolean): HealthConnectClient {
        val features = Mockito.mock(HealthConnectFeatures::class.java)
        Mockito.`when`(features.getFeatureStatus(HealthConnectFeatures.FEATURE_SKIN_TEMPERATURE))
            .thenReturn(
                if (skinTemperatureAvailable) {
                    HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
                } else {
                    HealthConnectFeatures.FEATURE_STATUS_UNAVAILABLE
                }
            )
        return Mockito.mock(HealthConnectClient::class.java).also { client ->
            Mockito.`when`(client.features).thenReturn(features)
        }
    }

    fun slice(
        client: HealthConnectClient,
        device: GBDevice,
        metadata: Metadata,
        zoneId: ZoneId,
        start: Instant,
        end: Instant,
        permissions: Set<String>
    ): SyncSliceContext {
        val clock = Clock.fixed(testInstant, zoneId)
        val recordWriter = RecordWriter { records, healthConnectClient ->
            healthConnectClient.insertRecords(records)
            0
        }
        val runContext = SyncRunContext(
            syncVersion = clock.millis(),
            clock = clock,
            zoneId = zoneId,
            recordWriter = recordWriter
        )
        return SyncSliceContext(
            healthConnectClient = client,
            gbDevice = device,
            metadata = metadata,
            sliceStartBoundary = start,
            sliceEndBoundary = end,
            grantedPermissions = permissions,
            runContext = runContext
        )
    }
}
