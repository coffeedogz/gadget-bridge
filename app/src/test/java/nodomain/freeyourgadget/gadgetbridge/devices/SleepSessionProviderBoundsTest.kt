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
            listOf(
                0 to windowSeconds,
                windowSeconds to windowSeconds * 2,
                windowSeconds * 2 to windowSeconds * 3,
                windowSeconds * 2 - MAX_SESSION_SECONDS to windowSeconds * 2
            ),
            provider.requestedWindows
        )
    }

    @Test
    fun returnsNullWhenNoSessionsExistOrTheRangeIsInvalid() {
        val provider = RecordingSleepSessionProvider(emptyList())

        assertNull(provider.getSleepSessionTimestampBounds(0, 60))
        assertEquals(listOf(0 to 60), provider.requestedWindows)

        assertNull(provider.getSleepSessionTimestampBounds(10, 10))
        assertNull(provider.getSleepSessionTimestampBounds(11, 10))
        assertEquals(listOf(0 to 60), provider.requestedWindows)
    }

    @Test
    fun checksTheMaximumSessionOverlapBeforeAcceptingTheFirstBackwardWindow() {
        val day = 24 * 60 * 60
        val window = 30 * day
        val earliest = session(10L * day, 10L * day + 60)
        val shortNap = session(60L * day + 1_800, 60L * day + 3_600)
        val crossingSession = session(60L * day - 3_600, 60L * day + 7_200)
        val provider = RecordingSleepSessionProvider(listOf(earliest, shortNap, crossingSession))

        val bounds = provider.getSleepSessionTimestampBounds(0, 90 * day)

        assertEquals(
            SleepSessionTimestampBounds(earliest.startTime, crossingSession.endTime),
            bounds
        )
        assertEquals(
            listOf(
                0 to window,
                60 * day to 90 * day,
                60 * day - MAX_SESSION_SECONDS to 60 * day
            ),
            provider.requestedWindows
        )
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

    private companion object {
        const val MAX_SESSION_SECONDS = 24 * 60 * 60
    }
}
