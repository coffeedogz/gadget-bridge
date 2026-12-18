package nodomain.freeyourgadget.gadgetbridge.model

import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitFile
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.enums.Event
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.enums.EventType
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitLap
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify

class FitActivityTrackProviderLapTest {

    @Test
    fun `given first lap has no records when loading track then first populated segment uses next lap metadata`() {
        val startTime = 1_000L
        val firstLap = lap(startTime, 0, 100.0)
        val secondLap = lap(startTime + 10, 1, 200.0)
        val record = mock(FitRecord::class.java)
        `when`(record.getComputedTimestamp()).thenReturn(startTime + 20)
        `when`(record.toActivityPoint()).thenReturn(mock(ActivityPoint::class.java))
        val summary = BaseActivitySummary().apply {
            activityKind = ActivityKind.RUNNING.code
        }

        val track = requireNotNull(
            FitActivityTrackProvider().getActivityTrack(summary, FitFile(listOf(firstLap, secondLap, record)))
        )

        assertEquals(1, track.segments.size)
        assertEquals(1, track.segments.single().size)
        val segmentInfo = track.segmentInfos.single()
        assertEquals(ActivityTrack.SegmentIntensity.REST, segmentInfo.intensity)
        assertEquals(Integer.valueOf(200), segmentInfo.distanceMeters)
        assertTrue(segmentInfo.isLap)
    }

    @Test
    fun `record without computed timestamp is skipped instead of crashing track loading`() {
        val record = mock(FitRecord::class.java)
        `when`(record.getComputedTimestamp()).thenReturn(null)
        val summary = BaseActivitySummary().apply {
            activityKind = ActivityKind.RUNNING.code
        }

        val track = requireNotNull(
            FitActivityTrackProvider().getActivityTrack(summary, FitFile(listOf(record)))
        )

        assertTrue(track.segments.all { it.isEmpty() })
        verify(record, never()).toActivityPoint()
    }

    private fun lap(startTime: Long, intensity: Int, distanceMeters: Double): FitLap =
        mock(FitLap::class.java).apply {
            `when`(getEvent()).thenReturn(Event.LAP)
            `when`(getEventType()).thenReturn(EventType.STOP)
            `when`(getStartTime()).thenReturn(startTime)
            `when`(getIntensity()).thenReturn(intensity)
            `when`(getTotalDistance()).thenReturn(distanceMeters)
        }
}
