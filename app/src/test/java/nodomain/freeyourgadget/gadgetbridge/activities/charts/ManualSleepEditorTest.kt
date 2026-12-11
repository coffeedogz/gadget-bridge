package nodomain.freeyourgadget.gadgetbridge.activities.charts

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/** The picked times of day must stay right on the days the clock changes for daylight saving time. */
class ManualSleepEditorTest {
    private val zone = ZoneId.of("Europe/Rome")
    private lateinit var defaultZone: TimeZone

    @Before
    fun setUp() {
        defaultZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(defaultZone)
    }

    private fun millis(text: String): Long = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    /** The end of [date] (the next local midnight) in seconds, as the daily sleep chart passes it. */
    private fun dayEnd(date: String): Int =
        (LocalDate.parse(date).plusDays(1).atStartOfDay(zone).toEpochSecond()).toInt()

    @Test
    fun napOnTheDayDaylightSavingTimeStarts() {
        // 29 March 2026: the clock goes from 02:00 to 03:00
        val (start, end) = ManualSleepEditor.addedRange(dayEnd("2026-03-29"), 13 * 60, 14 * 60 + 30)
        assertEquals(millis("2026-03-29T13:00"), start)
        assertEquals(millis("2026-03-29T14:30"), end)
    }

    @Test
    fun nightCrossingTheStartOfDaylightSavingTime() {
        val (start, end) = ManualSleepEditor.addedRange(dayEnd("2026-03-29"), 23 * 60, 7 * 60)
        assertEquals(millis("2026-03-28T23:00"), start)
        assertEquals(millis("2026-03-29T07:00"), end)
        // One hour of that night does not exist
        assertEquals(7 * 60 * 60 * 1000L, end - start)
    }

    @Test
    fun nightCrossingTheEndOfDaylightSavingTime() {
        // 25 October 2026: the clock goes from 03:00 back to 02:00
        val (start, end) = ManualSleepEditor.addedRange(dayEnd("2026-10-25"), 23 * 60, 7 * 60)
        assertEquals(millis("2026-10-24T23:00"), start)
        assertEquals(millis("2026-10-25T07:00"), end)
        assertEquals(9 * 60 * 60 * 1000L, end - start)
    }

    @Test
    fun editedTimesStayOnTheirDay() {
        assertEquals(millis("2026-10-25T06:30"), ManualSleepEditor.nearest(millis("2026-10-25T07:10"), 6 * 60 + 30))
        assertEquals(millis("2026-03-29T08:00"), ManualSleepEditor.nearest(millis("2026-03-29T07:40"), 8 * 60))
        // Close to midnight, the closest date is the day before
        assertEquals(millis("2026-03-28T23:45"), ManualSleepEditor.nearest(millis("2026-03-29T00:30"), 23 * 60 + 45))
    }
}
