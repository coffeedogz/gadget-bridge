package nodomain.freeyourgadget.gadgetbridge.devices

import nodomain.freeyourgadget.gadgetbridge.devices.ManualSleepSessionProvider.Correction
import nodomain.freeyourgadget.gadgetbridge.devices.ManualSleepSessionProvider.Type
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.SleepSession
import nodomain.freeyourgadget.gadgetbridge.model.SleepStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualSleepSessionProviderTest {
    private val h = 60 * 60 * 1000L
    private val t0 = 1_000_000_000_000L // night start

    // 23:00 - 07:00: light 2 h, deep 3 h, light 3 h
    private val night = SleepSession(
        listOf(
            SleepStage(ActivityKind.LIGHT_SLEEP, t0, t0 + 2 * h),
            SleepStage(ActivityKind.DEEP_SLEEP, t0 + 2 * h, t0 + 5 * h),
            SleepStage(ActivityKind.LIGHT_SLEEP, t0 + 5 * h, t0 + 8 * h),
        )
    )
    private val from = (t0 / 1000 - 3600).toInt()
    private val to = (t0 / 1000 + 48 * 3600).toInt()

    @Test
    fun noCorrections() {
        assertEquals(listOf(night), ManualSleepSessionProvider.apply(listOf(night), emptyList(), from, to))
    }

    @Test
    fun editClipsAndExtends() {
        // went to bed 1 h later, woke up 1 h later
        val c = Correction(Type.EDIT, t0, t0 + h, t0 + 9 * h)
        val s = ManualSleepSessionProvider.apply(listOf(night), listOf(c), from, to).single()
        assertEquals(t0 + h, s.startTime)
        assertEquals(t0 + 9 * h, s.endTime)
        assertEquals(3 * 3600L, s.getDuration(ActivityKind.DEEP_SLEEP))
        assertEquals(5 * 3600L, s.getDuration(ActivityKind.LIGHT_SLEEP)) // 1 h + 3 h + 1 h extension
    }

    @Test
    fun editMatchesASlightlyDifferentStart() {
        // The device re-sends the night starting 5 minutes later
        val c = Correction(Type.EDIT, t0 - 5 * 60_000L, t0, t0 + 6 * h)
        val s = ManualSleepSessionProvider.apply(listOf(night), listOf(c), from, to).single()
        assertEquals(t0 + 6 * h, s.endTime)
    }

    @Test
    fun deleteHidesTheSession() {
        val c = Correction(Type.DELETE, t0, 0, 0)
        assertTrue(ManualSleepSessionProvider.apply(listOf(night), listOf(c), from, to).isEmpty())
    }

    @Test
    fun addedNapIsIncludedAndSorted() {
        val nap = Correction(Type.ADD, 0, t0 + 15 * h, t0 + 16 * h)
        val result = ManualSleepSessionProvider.apply(listOf(night), listOf(nap), from, to)
        assertEquals(2, result.size)
        assertEquals(night, result[0])
        assertEquals(3600L, result[1].getDuration(ActivityKind.LIGHT_SLEEP))
    }

    @Test
    fun sessionsOutsideTheRangeAreFiltered() {
        val nap = Correction(Type.ADD, 0, t0 + 72 * h, t0 + 73 * h)
        assertEquals(listOf(night), ManualSleepSessionProvider.apply(listOf(night), listOf(nap), from, to))
    }
}
