package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class SyncRunContextTest {
    @Test
    fun `sync version is derived once from the injected clock`() {
        val zoneId = ZoneId.of("UTC")
        val expectedVersion = Instant.parse("2025-03-01T12:30:00Z").toEpochMilli()

        val context = SyncRunContext.create(
            zoneId = zoneId,
            clock = Clock.fixed(Instant.ofEpochMilli(expectedVersion), zoneId),
            recordWriter = RecordWriter { _, _ -> 0 }
        )

        assertEquals(expectedVersion, context.syncVersion)
        assertEquals(zoneId, context.zoneId)
        assertEquals(expectedVersion, context.clock.millis())
    }

    @Test
    fun `next record version starts at the run seed and increases for every slice`() {
        val zoneId = ZoneId.of("UTC")
        val seed = Instant.parse("2025-03-01T12:30:00Z").toEpochMilli()
        val context = SyncRunContext.create(
            zoneId = zoneId,
            clock = Clock.fixed(Instant.ofEpochMilli(seed), zoneId),
            recordWriter = RecordWriter { _, _ -> 0 }
        )

        assertEquals(seed, context.nextRecordVersion())
        assertEquals(seed + 1L, context.nextRecordVersion())
        assertEquals(seed + 2L, context.nextRecordVersion())
    }
}
