package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.DataTypeSliceResult
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSampleReader
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordWriter
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class TemperatureSyncerBaselineFailureTest {
    private val device = GBDevice("00:11:22:33:44:55", "Test", "Test", "Test", DeviceType.TEST)
    private val metadata = Metadata.activelyRecorded(
        Device(type = Device.TYPE_WATCH, manufacturer = "Test", model = "Test")
    )

    @Test
    fun `skin baseline read failure does not block body temperature export`() = runBlocking {
        val sliceStart = Instant.parse("2024-01-02T12:00:00Z")
        val sliceEnd = Instant.parse("2024-01-03T12:00:00Z")
        val bodySample = sample(Instant.parse("2024-01-02T14:00:00Z"), 37f, TemperatureSample.TYPE_BODY)
        val skinSample = sample(Instant.parse("2024-01-02T15:00:00Z"), 34f, TemperatureSample.TYPE_SKIN)
        val reader = BaselineFailingTemperatureReader(
            sliceStart.toEpochMilli(),
            sliceEnd.toEpochMilli(),
            listOf(bodySample, skinSample)
        )
        val capturedRecords = mutableListOf<Record>()
        val clock = Clock.fixed(Instant.parse("2024-01-04T00:00:00Z"), ZoneId.of("UTC"))
        val runContext = SyncRunContext(
            syncVersion = clock.millis(),
            clock = clock,
            zoneId = ZoneId.of("UTC"),
            recordWriter = RecordWriter { records, _ -> capturedRecords.addAll(records); 0 }
        )
        val slice = SyncSliceContext(
            healthConnectClient = SyncerTestFactory.healthConnectClient(skinTemperatureAvailable = true),
            gbDevice = device,
            metadata = metadata,
            sliceStartBoundary = sliceStart,
            sliceEndBoundary = sliceEnd,
            grantedPermissions = setOf(
                HealthPermission.getWritePermission(BodyTemperatureRecord::class),
                HealthPermission.getWritePermission(SkinTemperatureRecord::class)
            ),
            runContext = runContext
        )

        val stats = TemperatureSyncer.sync(slice, reader)

        assertEquals(1, capturedRecords.size)
        assertTrue(capturedRecords.single() is BodyTemperatureRecord)
        assertEquals(1, stats.recordsSynced)
        assertEquals(bodySample.timestamp, stats.checkpoint?.toEpochMilli())
        assertEquals(1, stats.failures.size)
        assertNull(DataTypeSliceResult.fromSyncerResults(listOf(stats), sliceEnd).checkpoint)
    }

    private fun sample(timestamp: Instant, celsius: Float, type: Int): TemperatureSample =
        object : TemperatureSample {
            override fun getTimestamp(): Long = timestamp.toEpochMilli()
            override fun getTemperature(): Float = celsius
            override fun getTemperatureType(): Int = type
        }

    private class BaselineFailingTemperatureReader(
        private val sliceStartEpochMilli: Long,
        private val sliceEndEpochMilli: Long,
        private val samples: List<TemperatureSample>
    ) : HealthConnectSampleReader by Mockito.mock(HealthConnectSampleReader::class.java) {
        override suspend fun temperatureSamples(
            device: GBDevice,
            startEpochMilli: Long,
            endEpochMilli: Long
        ): List<TemperatureSample> {
            if (startEpochMilli != sliceStartEpochMilli || endEpochMilli != sliceEndEpochMilli) {
                throw IllegalStateException("Skin baseline source unavailable")
            }
            return samples
        }
    }
}
