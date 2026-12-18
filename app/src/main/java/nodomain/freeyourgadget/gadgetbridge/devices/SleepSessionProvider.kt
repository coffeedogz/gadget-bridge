package nodomain.freeyourgadget.gadgetbridge.devices

import nodomain.freeyourgadget.gadgetbridge.entities.AbstractTimeSample
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.SleepSession
import nodomain.freeyourgadget.gadgetbridge.model.SleepStage

data class SleepSessionTimestampBounds(
    val firstStartTime: Long,
    val lastEndTime: Long
)

/**
 * Provides whole sleep sessions for a device, for a given time range.
 */
interface SleepSessionProvider {
    /**
     * Returns all sleep sessions that START within [tsFrom, tsTo) (epoch seconds, tsTo exclusive).
     * A session that start inside the range but ends after tsTo should be returned in full.
     */
    fun getSleepSessions(tsFrom: Int, tsTo: Int): List<SleepSession>

    /**
     * Returns the earliest session start and latest session end for sessions starting within
     * [tsFrom, tsTo) (epoch seconds). Returned timestamps are epoch milliseconds.
     *
     * The default implementation searches bounded windows to avoid materializing every session in
     * a large range at once. Providers with an indexed session source can override this method.
     */
    fun getSleepSessionTimestampBounds(tsFrom: Int, tsTo: Int): SleepSessionTimestampBounds? {
        if (tsFrom >= tsTo) {
            return null
        }

        var firstStartTime: Long? = null
        var windowStart = tsFrom
        while (windowStart < tsTo) {
            val windowEnd = minOf(tsTo.toLong(), windowStart.toLong() + BOUNDS_SEARCH_WINDOW_SECONDS).toInt()
            firstStartTime = getSleepSessions(windowStart, windowEnd).minOfOrNull { it.startTime }
            if (firstStartTime != null) {
                break
            }
            windowStart = windowEnd
        }
        val earliestStartTime = firstStartTime ?: return null
        val earliestStartSecond = maxOf(tsFrom.toLong(), Math.floorDiv(earliestStartTime, 1000L)).toInt()

        var lastEndTime: Long? = null
        var windowEnd = tsTo
        while (windowEnd > earliestStartSecond) {
            val windowStart = maxOf(
                earliestStartSecond.toLong(),
                windowEnd.toLong() - BOUNDS_SEARCH_WINDOW_SECONDS
            ).toInt()
            val windowLastEnd = getSleepSessions(windowStart, windowEnd).maxOfOrNull { it.endTime }
            if (windowLastEnd != null) {
                lastEndTime = maxOf(lastEndTime ?: windowLastEnd, windowLastEnd)
                // A session that starts before this window can only end later when the latest
                // session found so far ends within MAX_SESSION_SECONDS of the window start.
                if (windowStart > earliestStartSecond &&
                    lastEndTime < (windowStart.toLong() + MAX_SESSION_SECONDS) * 1000L
                ) {
                    val overlapStart = maxOf(
                        earliestStartSecond.toLong(),
                        windowStart.toLong() - MAX_SESSION_SECONDS
                    ).toInt()
                    getSleepSessions(overlapStart, windowStart)
                        .maxOfOrNull { it.endTime }
                        ?.let { earlierEnd -> lastEndTime = maxOf(lastEndTime, earlierEnd) }
                }
                break
            }
            windowEnd = windowStart
        }

        return lastEndTime?.let { SleepSessionTimestampBounds(earliestStartTime, it) }
    }

    /**
     * Returns all sleep sessions with their midpoint within [tsFrom, tsTo) (epoch seconds), in full.
     */
    fun getSleepSessionsCenteredIn(tsFrom: Int, tsTo: Int): List<SleepSession> {
        return getSleepSessions(tsFrom - MAX_SESSION_SECONDS, tsTo)
            .filter { isCenteredIn(it, tsFrom, tsTo) }
    }

    companion object {
        private const val MAX_SESSION_SECONDS: Int = 24 * 60 * 60
        private const val BOUNDS_SEARCH_WINDOW_SECONDS: Long = 30L * 24 * 60 * 60

        /**
         * Whether the midpoint of the session is within [tsFrom, tsTo) (epoch seconds).
         */
        @JvmStatic
        fun isCenteredIn(session: SleepSession, tsFrom: Int, tsTo: Int): Boolean {
            val midpointSeconds = (session.startTime + session.endTime) / 2000L
            return midpointSeconds >= tsFrom && midpointSeconds < tsTo
        }

        /**
         * Sanitizes a list of sleep stages, into a known sleep session start /end times. Returns null
         * if the session ends at or before its start.
         * <p>
         * Devices sometimes report overlapping/duplicate stage samples (e.g. a stage re-sent
         * with a slightly different start after a later sync). This function will:
         * - Honor the start time of each session
         * - Clip each stage to end no later than next one starts
         * - Drop stages that fully overlap
         * - Merge stages of the same kind into the previous on when they end up touching
         * - Ensure the stages snap to the session bounds, by either cutting them off or padding them with light sleep.
         *
         * @implNote the endTime in the provided stages is ignored, and snapped to the start time of the next stage.
         */
        fun sanitizeStages(
            stages: List<SleepStage>,
            startTime: Long,
            endTime: Long
        ): SleepSession? {
            if (endTime <= startTime) {
                return null
            }

            val sanitized = ArrayList<SleepStage>(stages.size)

            val firstStageTimestamp = stages.firstOrNull()?.startTime
            if (firstStageTimestamp != null && firstStageTimestamp > startTime) {
                // The stage samples start later than the reported bedtime (e.g. fall-asleep time
                // vs bedtime) - fill the gap as light sleep.
                sanitized.add(SleepStage(ActivityKind.LIGHT_SLEEP, startTime, firstStageTimestamp))
            }
            for ((index, sample) in stages.withIndex()) {
                val end = if (index < stages.lastIndex)
                    stages[index + 1].startTime
                else
                    endTime
                val start = maxOf(sample.startTime, sanitized.lastOrNull()?.endTime ?: sample.startTime)
                if (start >= end) {
                    continue
                }

                val kind = sample.kind
                val lastStage = sanitized.lastOrNull()
                if (lastStage != null && lastStage.kind == kind && lastStage.endTime == start) {
                    sanitized[sanitized.size - 1] = SleepStage(kind, lastStage.startTime, end)
                } else {
                    sanitized.add(SleepStage(kind, start, end))
                }
            }
            if (sanitized.isEmpty()) {
                // No stages sent by the watch, or none usable - add a single stage for the entire duration
                sanitized.add(SleepStage(ActivityKind.LIGHT_SLEEP, startTime, endTime))
            }

            return SleepSession(sanitized)
        }

        /**
         * Group arbitrary sleep stages into sleep sessions. Effectively, creates a new session when there's
         * a time gap in-between stages.
         */
        fun groupIntoSessions(allStages: List<SleepStage>): List<SleepSession> {
            val sleepSessions = ArrayList<SleepSession>()
            var stages = ArrayList<SleepStage>()

            for (sample in allStages.sortedBy { it.startTime }) {
                if (sample.kind == ActivityKind.UNKNOWN) {
                    continue
                }

                val end = sample.startTime + sample.duration * 1000L
                val lastEnd = stages.lastOrNull()?.endTime
                if (lastEnd != null && sample.startTime > lastEnd) {
                    // The previous session ended - wrap it up and start a new one
                    if (stages.isNotEmpty()) {
                        sleepSessions.add(SleepSession(stages))
                    }
                    stages = ArrayList()
                }

                val start = maxOf(sample.startTime, stages.lastOrNull()?.endTime ?: sample.startTime)
                if (start >= end) {
                    continue
                }

                val lastStage = stages.lastOrNull()
                if (lastStage != null && lastStage.kind == sample.kind && lastStage.endTime == start) {
                    stages[stages.size - 1] = SleepStage(sample.kind, lastStage.startTime, end)
                } else {
                    stages.add(SleepStage(sample.kind, start, end))
                }
            }

            // Add the last session
            if (stages.isNotEmpty()) {
                sleepSessions.add(SleepSession(stages))
            }

            return sleepSessions
        }
    }
}
