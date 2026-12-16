package nodomain.freeyourgadget.gadgetbridge.devices

import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.SleepSession
import nodomain.freeyourgadget.gadgetbridge.model.SleepStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SleepSessionProviderBoundsTest {
    @Test
    fun searchesBoundedWindowsAndIncludesSessionsStartingAtWindowBoundaries() {
        val windowSeconds = 30 * 24 * 60 * 60
        val firstSession = session(windowSeconds.toLong(), windowSeconds + 60L)
        val lastSession = session(windowSeconds * 2L, windowSeconds * 2L + 60L)
        val provider = RecordingSleepSessionProvider(listOf(firstSession, lastSession))

        val bounds = provider.getSleepSessionTimestampBounds(0, windowSeconds * 3)

        assertEquals(
            SleepSessionTimestampBounds(firstSession.startTime, lastSession.endTime),
            bounds
        )
        assertEquals(
            listOf(0 to windowSeconds, windowSeconds to windowSeconds * 2, windowSeconds * 2 to windowSeconds * 3),
            provider.requestedWindows
        )
    }

    @Test
    fun returnsNullWhenNoSessionsExistOrTheRangeIsInvalid() {
        val provider = RecordingSleepSessionProvider(emptyList())

        assertNull(provider.getSleepSessionTimestampBounds(0, 60))
        assertEquals(listOf(0 to 60, 0 to 60), provider.requestedWindows)

        assertNull(provider.getSleepSessionTimestampBounds(10, 10))
        assertNull(provider.getSleepSessionTimestampBounds(11, 10))
        assertEquals(listOf(0 to 60, 0 to 60), provider.requestedWindows)
    }

    private fun session(startSeconds: Long, endSeconds: Long) =
        SleepSession(listOf(SleepStage(ActivityKind.LIGHT_SLEEP, startSeconds * 1000L, endSeconds * 1000L)))

    private class RecordingSleepSessionProvider(
        private val sessions: List<SleepSession>
    ) : SleepSessionProvider {
        val requestedWindows = mutableListOf<Pair<Int, Int>>()

        override fun getSleepSessions(tsFrom: Int, tsTo: Int): List<SleepSession> {
            requestedWindows += tsFrom to tsTo
            return sessions.filter { (it.startTime / 1000L) in tsFrom..<tsTo }
        }
    }
}