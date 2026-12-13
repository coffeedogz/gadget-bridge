/*  Copyright (C) 2026 Stefan Bellon

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.garmin

import android.os.Handler
import androidx.annotation.VisibleForTesting
import nodomain.freeyourgadget.gadgetbridge.model.Alarm
import nodomain.freeyourgadget.gadgetbridge.proto.garmin.GdiRealtimeSettings
import nodomain.freeyourgadget.gadgetbridge.proto.garmin.GdiRealtimeSettings.LinkOptions.LinkType
import nodomain.freeyourgadget.gadgetbridge.proto.garmin.GdiRealtimeSettings.RealtimeSettingsService
import nodomain.freeyourgadget.gadgetbridge.proto.garmin.GdiRealtimeSettings.RowType
import nodomain.freeyourgadget.gadgetbridge.proto.garmin.GdiRealtimeSettings.SettingsChangeRequest
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.util.Locale

/**
 * Rings the Sleep as Android alarm with an alarm of the watch itself, so that the watch can wake
 * the user with vibration only. Find My Watch, the only other way to make a Garmin watch buzz,
 * always plays a tone as well.
 *
 * Watches with the realtime settings capability do not take alarms as a FIT settings file, so the
 * alarm is edited through the same realtime settings screens the watch serves to the phone.
 * Gadgetbridge creates the alarm when Sleep as Android schedules one, moves it when the time
 * changes, and deletes it when Sleep as Android stops or removes its alarm. Deleting an alarm that
 * rings also stops its vibration.
 *
 * The alarm list is composition [ALARM_LIST_COMPOSITION]. Each alarm is a row that links to the
 * alarm's own screen, with a status toggle, a time of day picker, the selections for repeat, sound
 * and label, in that order, and a delete action. The last row links to the screen of a new alarm;
 * opening that screen already creates the alarm, switched on at 12:00 with tone and vibration. The
 * ids of the alarm screens change with every edit of any alarm, so the alarm is recognised by what
 * Gadgetbridge set: it rings once, has the label [Alarm.ALARM_LABEL.WAKE_UP] and the time set
 * last, which the host keeps.
 *
 * Every Sleep as Android event describes the whole state the alarm should be in, so while one is
 * being applied only the latest of those that arrive meanwhile is kept.
 */
class GarminSleepAsAndroidWatchAlarm(
    private val host: Host,
    private val handler: Handler,
    private val clock: Clock,
) {
    interface Host {
        fun sendRealtimeSettings(taskName: String, request: RealtimeSettingsService)

        /**
         * The time of day, in seconds since midnight, of the alarm Gadgetbridge set on the watch,
         * or [NO_ALARM]. It has to survive restarts, as the alarm stays on the watch.
         */
        var alarmTime: Int

        /**
         * The watch alarm could not be set for a START_ALARM, so the caller has to wake the user
         * some other way.
         */
        fun onStartAlarmFailed(delayMs: Int)
    }

    private enum class Step {
        IDLE,
        ALARM_LIST,
        ALARM_SCREEN,
        NEW_ALARM_SCREEN,
        CHANGE,
    }

    /** One state the alarm should be brought into. */
    private class Job(
        val description: String,
        /** Seconds since midnight, or -1 to delete the alarm. */
        val timeOfDay: Int,
        val sound: Int,
        /** For a START_ALARM, its delay; -1 otherwise. */
        val startDelayMs: Int,
        /** For a STOP_ALARM: the alarm is deleted even while it rings, which stops it. */
        val isStop: Boolean = false,
    ) {
        val isDelete get() = timeOfDay < 0
        val isStart get() = startDelayMs >= 0
    }

    /** The rows of an alarm screen and their values. */
    private class AlarmScreen(
        val toggleRow: Int,
        val timeRow: Int,
        val repeatRow: Int,
        val soundRow: Int,
        val labelRow: Int,
        /** Null if the screen has no delete action. */
        val deleteRow: Int?,
        val on: Boolean,
        val time: Int,
        val repeat: Int,
        val sound: Int,
        val label: Int,
    )

    private val timeout = Runnable { onTimeout() }

    private var step = Step.IDLE
    private var current: Job? = null
    private var pending: Job? = null
    private val candidates = ArrayDeque<Int>()

    /** The screen that creates a new alarm, 0 if the list has no room for another alarm. */
    private var newAlarmScreen = 0
    private var screen = 0
    private var screenComposition: GdiRealtimeSettings.Composition? = null
    private var screenSettings: GdiRealtimeSettings.Settings? = null
    private val changes = ArrayDeque<SettingsChangeRequest>()
    private var changeInFlight: SettingsChangeRequest? = null

    /**
     * Sleep as Android scheduled its next alarm. A timestamp in the past means the alarm was
     * skipped or removed.
     *
     * @param sound one of the `SOUND_` indexes
     */
    @Synchronized
    fun onUpdateAlarm(timestampMs: Long, sound: Int) {
        val now = clock.millis()
        when {
            timestampMs <= now ->
                submit(Job("delete, alarm at ${Instant.ofEpochMilli(timestampMs)} is not ahead", -1, sound, -1))

            timestampMs - now > MAX_AHEAD_MS ->
                submit(Job("delete, alarm at ${Instant.ofEpochMilli(timestampMs)} is more than a day ahead", -1, sound, -1))

            else -> {
                val timeOfDay = timeOfDay(wholeMinute(timestampMs, now))
                submit(Job("set to ${formatTime(timeOfDay)}", timeOfDay, sound, -1))
            }
        }
    }

    /**
     * Watch alarms ring on whole minutes, while Sleep as Android times a snooze from the moment it
     * was pressed. Ring at the start of the minute, ahead of the phone, unless that has passed.
     */
    private fun wholeMinute(timestampMs: Long, now: Long): Long {
        val start = timestampMs - Math.floorMod(timestampMs, 60_000L)
        return if (start > now) start else start + 60_000L
    }

    /**
     * Sleep as Android starts ringing, possibly before the time it announced (smart wake-up), and
     * wants the wearable to join in after [delayMs]. Watch alarms ring on whole minutes, so the
     * watch rings at the first full minute after that.
     *
     * @return the time the watch alarm is going to ring at, in milliseconds since the epoch
     */
    @Synchronized
    fun onStartAlarm(delayMs: Int, sound: Int): Long {
        val delay = delayMs.coerceAtLeast(0)
        val ringAt = ((clock.millis() + delay) / 60_000L + 1) * 60_000L
        val timeOfDay = timeOfDay(ringAt)
        submit(Job("ring at ${formatTime(timeOfDay)}", timeOfDay, sound, delay))
        return ringAt
    }

    /** Sleep as Android stopped its alarm: delete the watch alarm, which also stops its ringing. */
    @Synchronized
    fun onStopAlarm() {
        submit(Job("delete, alarm stopped", -1, SOUND_VIBRATION, -1, isStop = true))
    }

    /**
     * Gadgetbridge no longer needs the watch alarm: delete it, unless it rings or has just rung.
     * That one is left to the STOP_ALARM that ends it.
     */
    @Synchronized
    fun onNoAlarm() {
        submit(Job("delete, no alarm wanted", -1, SOUND_VIBRATION, -1))
    }

    /**
     * Offer a realtime settings message from the watch.
     *
     * @return whether it was an answer to a request of this class
     */
    @Synchronized
    fun onRealtimeSettings(message: RealtimeSettingsService): Boolean = when (step) {
        Step.ALARM_LIST -> {
            if (message.hasCompositionResponse()
                && message.compositionResponse.compositions.compositionId == ALARM_LIST_COMPOSITION
            ) {
                onAlarmList(message.compositionResponse)
                true
            } else {
                false
            }
        }

        Step.ALARM_SCREEN, Step.NEW_ALARM_SCREEN -> onScreenMessage(message)
        Step.CHANGE -> onChangeMessage(message)
        Step.IDLE -> false
    }

    /** The link is gone: nothing that is under way can be finished. */
    @Synchronized
    fun dispose() {
        handler.removeCallbacks(timeout)
        pending = null
        current = null
        step = Step.IDLE
        candidates.clear()
        changes.clear()
        changeInFlight = null
    }

    @VisibleForTesting
    @Synchronized
    internal fun isIdle(): Boolean = step == Step.IDLE && pending == null

    private fun submit(job: Job) {
        if (step != Step.IDLE) {
            pending?.let { LOG.debug("Dropping watch alarm job '{}', superseded by '{}'", it.description, job.description) }
            pending = job
            return
        }
        start(job)
    }

    private fun start(job: Job) {
        LOG.info("Sleep as Android watch alarm: {}", job.description)
        current = job
        if (job.isDelete && host.alarmTime == NO_ALARM) {
            LOG.debug("No watch alarm to delete")
            finish()
            return
        }
        step = Step.ALARM_LIST
        send(
            "get alarm list",
            RealtimeSettingsService.newBuilder()
                .setCompositionRequest(compositionRequest(ALARM_LIST_COMPOSITION))
                .build()
        )
        armTimeout()
    }

    private fun onAlarmList(response: GdiRealtimeSettings.CompositionResponse) {
        if (response.status == GdiRealtimeSettings.CompositionResponse.ResponseStatus.FAIL) {
            fail("the watch did not send its alarm list")
            return
        }
        candidates.clear()
        newAlarmScreen = 0
        for (row in response.compositions.rowsList) {
            val link = row.linkOptions
            if (link.linkType != LinkType.INTERNAL_REINSTANTIATE || link.destCompositionId == 0) {
                // An unused slot
                continue
            }
            if (row.type == RowType.DOUBLE_LABEL) {
                // An alarm, with its time as second line
                candidates.addLast(link.destCompositionId)
            } else {
                // The row that adds an alarm
                newAlarmScreen = link.destCompositionId
            }
        }
        if (host.alarmTime == NO_ALARM) {
            // The alarm of Gadgetbridge is not on the watch, so there is no point in looking for it.
            candidates.clear()
        }
        nextCandidate()
    }

    /** Read the next alarm screen, looking for the alarm Gadgetbridge set. */
    private fun nextCandidate() {
        val job = current ?: return
        val next = candidates.removeFirstOrNull()
        if (next == null) {
            onAlarmMissing(job)
            return
        }
        openScreen(Step.ALARM_SCREEN, next)
    }

    private fun openScreen(screenStep: Step, id: Int) {
        screen = id
        screenComposition = null
        screenSettings = null
        step = screenStep
        send(
            "get alarm screen $screen",
            RealtimeSettingsService.newBuilder()
                .setCompositionRequest(compositionRequest(screen))
                .build()
        )
        send(
            "get alarm state $screen",
            RealtimeSettingsService.newBuilder()
                .setSettingsRequest(GdiRealtimeSettings.SettingsRequest.newBuilder().setCompositionId(screen))
                .build()
        )
        armTimeout()
    }

    private fun onScreenMessage(message: RealtimeSettingsService): Boolean {
        var consumed = false
        if (message.hasCompositionResponse() && message.compositionResponse.compositions.compositionId == screen) {
            screenComposition = message.compositionResponse.compositions
            consumed = true
        }
        if (message.hasSettingsResponse() && message.settingsResponse.settings.compositionId == screen) {
            if (message.settingsResponse.status != GdiRealtimeSettings.SettingsResponse.ResponseStatus.SUCCESS) {
                fail("the watch did not send the state of alarm screen $screen")
                return true
            }
            screenSettings = message.settingsResponse.settings
            consumed = true
        }
        val composition = screenComposition
        val settings = screenSettings
        if (composition != null && settings != null) {
            onScreen(composition, settings)
        }
        return consumed
    }

    private fun onScreen(composition: GdiRealtimeSettings.Composition, settings: GdiRealtimeSettings.Settings) {
        val job = current ?: return
        val alarm = parseAlarmScreen(composition, settings)
        if (step == Step.NEW_ALARM_SCREEN) {
            if (alarm == null) {
                fail("the screen of the new alarm does not look like an alarm")
            } else {
                onAlarmCreated(job, alarm)
            }
            return
        }
        when {
            alarm == null -> {
                LOG.warn("Screen {} does not look like an alarm, skipping it", screen)
                nextCandidate()
            }

            alarm.repeat == REPEAT_ONCE && alarm.label == LABEL && sameMinute(alarm.time, host.alarmTime) ->
                onAlarmFound(job, alarm)

            else -> nextCandidate()
        }
    }

    private fun onAlarmFound(job: Job, alarm: AlarmScreen) {
        LOG.debug("The watch alarm is screen {}, {} at {}", screen, if (alarm.on) "on" else "off", formatTime(alarm.time))
        changes.clear()
        when {
            job.isDelete && (job.isStop || !hasJustRung(alarm.time)) -> {
                if (alarm.deleteRow == null) {
                    fail("the alarm screen has no delete action")
                    return
                }
                changes.addLast(
                    SettingsChangeRequest.newBuilder()
                        .setCompositionId(screen)
                        .setRowId(alarm.deleteRow)
                        .build()
                )
            }

            hasJustRung(alarm.time) ->
                // Sleep as Android announces its next alarm as soon as one starts. Changing the
                // alarm that rings would detach the ringing from it, and deleting it would then no
                // longer stop the vibration. Deleting it stops the vibration, so only STOP_ALARM
                // does that, also when the next alarm is not set on the watch at all. The next
                // alarm comes again with the next session.
                LOG.info("The watch alarm at {} rings, or has just rung, leaving it until it is stopped", formatTime(alarm.time))

            job.isStart && alarm.on && ringsSooner(alarm.time, job.timeOfDay) ->
                LOG.info("The watch alarm at {} rings sooner, leaving it alone", formatTime(alarm.time))

            else -> addChanges(alarm, job)
        }
        sendNextChange()
    }

    /** Bring the alarm to the time and sound of [job], switched on. */
    private fun addChanges(alarm: AlarmScreen, job: Job) {
        if (alarm.sound != job.sound) {
            changes.addLast(selectionChange(alarm.soundRow, job.sound))
        }
        if (alarm.time != job.timeOfDay) {
            // This switches the alarm on as well; switching it on again would fail.
            changes.addLast(timeChange(alarm.timeRow, job.timeOfDay))
        } else if (!alarm.on) {
            changes.addLast(toggleChange(alarm.toggleRow, true))
        }
    }

    private fun onAlarmMissing(job: Job) {
        if (host.alarmTime != NO_ALARM) {
            LOG.info("The watch alarm at {} is gone", formatTime(host.alarmTime))
            host.alarmTime = NO_ALARM
        }
        if (job.isDelete) {
            finish()
            return
        }
        if (newAlarmScreen == 0) {
            fail("the watch has no room for another alarm")
            return
        }
        LOG.debug("Creating the watch alarm")
        openScreen(Step.NEW_ALARM_SCREEN, newAlarmScreen)
    }

    /**
     * The watch created the alarm when its screen was opened, switched on and with a tone. Silence
     * it first, so that a connection lost halfway leaves no alarm behind that rings out loud.
     */
    private fun onAlarmCreated(job: Job, alarm: AlarmScreen) {
        changes.clear()
        if (alarm.on) {
            changes.addLast(toggleChange(alarm.toggleRow, false))
        }
        if (alarm.label != LABEL) {
            changes.addLast(selectionChange(alarm.labelRow, LABEL))
        }
        if (alarm.repeat != REPEAT_ONCE) {
            changes.addLast(selectionChange(alarm.repeatRow, REPEAT_ONCE))
        }
        if (alarm.sound != job.sound) {
            changes.addLast(selectionChange(alarm.soundRow, job.sound))
        }
        if (alarm.time != job.timeOfDay) {
            // This switches the alarm on again; switching it on as well would fail.
            changes.addLast(timeChange(alarm.timeRow, job.timeOfDay))
        } else {
            host.alarmTime = job.timeOfDay
            changes.addLast(toggleChange(alarm.toggleRow, true))
        }
        sendNextChange()
    }

    /** Whether an alarm at [alarmTime] rings now, or rang so recently that it may still ring. */
    private fun hasJustRung(alarmTime: Int): Boolean =
        Math.floorMod(alarmTime - timeOfDay(clock.millis()), SECONDS_PER_DAY) >= SECONDS_PER_DAY - RECENTLY_RUNG_SECONDS

    /** Whether an alarm at [alarmTime] rings no later than one at [target]. */
    private fun ringsSooner(alarmTime: Int, target: Int): Boolean {
        val now = timeOfDay(clock.millis())
        return Math.floorMod(alarmTime - now, SECONDS_PER_DAY) <= Math.floorMod(target - now, SECONDS_PER_DAY)
    }

    private fun sendNextChange() {
        val change = changes.removeFirstOrNull()
        changeInFlight = change
        if (change == null) {
            finish()
            return
        }
        step = Step.CHANGE
        send(
            "change alarm $screen row ${change.rowId}",
            RealtimeSettingsService.newBuilder()
                .setSettingsChangeRequest(change)
                .build()
        )
        armTimeout()
    }

    private fun onChangeMessage(message: RealtimeSettingsService): Boolean {
        if (!message.hasSettingsChangeResponse()) {
            return false
        }
        val response = message.settingsChangeResponse
        if (response.hasUpdatedSettings() && response.updatedSettings.compositionId != screen) {
            return false
        }
        if (response.status != GdiRealtimeSettings.ResponseStatus.SUCCESS) {
            fail("the watch refused the change of alarm screen $screen: ${response.status}")
            return true
        }
        onChangeDone()
        sendNextChange()
        return true
    }

    /** Keep track of the alarm on the watch as soon as the watch confirms a change of it. */
    private fun onChangeDone() {
        val change = changeInFlight ?: return
        val job = current ?: return
        if (change.hasTodPickerChange()) {
            host.alarmTime = change.todPickerChange.newSeconds
        } else if (job.isDelete && !change.hasToggleChange() && !change.hasSelectionChange()) {
            host.alarmTime = NO_ALARM
        }
    }

    private fun onTimeout() {
        synchronized(this) {
            if (step != Step.IDLE) {
                fail("no answer from the watch in step $step")
            }
        }
    }

    private fun fail(reason: String) {
        val job = current
        LOG.warn("Could not apply Sleep as Android watch alarm '{}': {}", job?.description, reason)
        finish()
        if (job != null && job.isStart) {
            host.onStartAlarmFailed(job.startDelayMs)
        }
    }

    private fun finish() {
        handler.removeCallbacks(timeout)
        candidates.clear()
        changes.clear()
        changeInFlight = null
        current = null
        step = Step.IDLE
        val next = pending
        pending = null
        if (next != null) {
            start(next)
        }
    }

    private fun armTimeout() {
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, RESPONSE_TIMEOUT_MS)
    }

    private fun send(taskName: String, request: RealtimeSettingsService) {
        host.sendRealtimeSettings("Sleep as Android: $taskName", request)
    }

    private fun timeOfDay(epochMillis: Long): Int =
        Instant.ofEpochMilli(epochMillis).atZone(clock.zone).toLocalTime().toSecondOfDay()

    private fun toggleChange(row: Int, on: Boolean): SettingsChangeRequest =
        SettingsChangeRequest.newBuilder()
            .setCompositionId(screen)
            .setRowId(row)
            .setToggleChange(GdiRealtimeSettings.ToggleChange.newBuilder().setNewToggleValue(on))
            .build()

    private fun selectionChange(row: Int, index: Int): SettingsChangeRequest =
        SettingsChangeRequest.newBuilder()
            .setCompositionId(screen)
            .setRowId(row)
            .setSelectionChange(GdiRealtimeSettings.SelectionChange.newBuilder().setNewSelectedIndex(index))
            .build()

    private fun timeChange(row: Int, timeOfDay: Int): SettingsChangeRequest =
        SettingsChangeRequest.newBuilder()
            .setCompositionId(screen)
            .setRowId(row)
            .setTodPickerChange(GdiRealtimeSettings.TODPickerChange.newBuilder().setNewSeconds(timeOfDay))
            .build()

    companion object {
        private val LOG = LoggerFactory.getLogger(GarminSleepAsAndroidWatchAlarm::class.java)

        /** The alarm list, linked from the clocks menu. */
        internal const val ALARM_LIST_COMPOSITION = 68

        /** Indexes in the sound selection of an alarm. */
        const val SOUND_TONE = 0
        const val SOUND_VIBRATION = 1
        const val SOUND_TONE_AND_VIBRATION = 2

        /** Index of "once" in the repeat selection of an alarm. */
        internal const val REPEAT_ONCE = 0

        /** The label of the alarm, as index in the label selection. */
        private val LABEL = Alarm.ALARM_LABEL.WAKE_UP.ordinal

        /** Positions of the selections in an alarm screen, in the order the watch lists them. */
        private const val SELECTION_REPEAT = 0
        private const val SELECTION_SOUND = 1
        private const val SELECTION_LABEL = 2

        internal const val RESPONSE_TIMEOUT_MS = 10_000L

        /**
         * An alarm whose time lies this little in the past may still ring, so it is not changed:
         * set again, it would ring a second time, and changed while it rings, deleting it would no
         * longer stop the vibration.
         */
        internal const val RECENTLY_RUNG_SECONDS = 180

        /**
         * A watch alarm that rings once has no date, so it rings at the next occurrence of its
         * time. An alarm further ahead than this would ring a day early.
         */
        internal const val MAX_AHEAD_MS = 24L * 60 * 60 * 1000

        /** No alarm on the watch belongs to Gadgetbridge. */
        const val NO_ALARM = -1

        private const val SECONDS_PER_DAY = 24 * 60 * 60

        private fun parseAlarmScreen(
            composition: GdiRealtimeSettings.Composition,
            settings: GdiRealtimeSettings.Settings,
        ): AlarmScreen? {
            val values = settings.rowsList.associateBy { it.rowId }

            var toggleRow: Int? = null
            var toggles = 0
            var timeRow: Int? = null
            var timePickers = 0
            var deleteRow: Int? = null
            val selectionRows = mutableListOf<Int>()
            for (row in composition.rowsList) {
                when {
                    row.type == RowType.TOGGLE -> {
                        toggleRow = row.rowId
                        toggles++
                    }

                    row.type == RowType.ACTION -> deleteRow = row.rowId

                    row.linkOptions.linkType == LinkType.TOD_PICKER -> {
                        timeRow = row.rowId
                        timePickers++
                    }

                    row.linkOptions.linkType == LinkType.SELECTION -> selectionRows.add(row.rowId)
                }
            }
            if (toggles != 1 || timePickers != 1 || selectionRows.size <= SELECTION_LABEL) {
                return null
            }
            val toggle = toggleRow ?: return null
            val time = timeRow ?: return null
            val toggleValue = values[toggle] ?: return null
            val timeValue = values[time] ?: return null
            return AlarmScreen(
                toggleRow = toggle,
                timeRow = time,
                repeatRow = selectionRows[SELECTION_REPEAT],
                soundRow = selectionRows[SELECTION_SOUND],
                labelRow = selectionRows[SELECTION_LABEL],
                deleteRow = deleteRow,
                on = toggleValue.toggleSettings.toggleValue,
                time = timeValue.doubleLabelSettings.todPickerSettings.seconds,
                repeat = selectedIndex(values[selectionRows[SELECTION_REPEAT]]),
                sound = selectedIndex(values[selectionRows[SELECTION_SOUND]]),
                label = selectedIndex(values[selectionRows[SELECTION_LABEL]]),
            )
        }

        /**
         * Whether two times of day fall in the same minute. The watch may drop seconds that
         * Gadgetbridge sent, as an alarm has no seconds on the watch.
         */
        private fun sameMinute(a: Int, b: Int): Boolean =
            a != NO_ALARM && b != NO_ALARM && a / 60 == b / 60

        private fun selectedIndex(value: GdiRealtimeSettings.RowValue?): Int =
            value?.doubleLabelSettings
                ?.takeIf { it.hasSelectionSettings() }
                ?.selectionSettings
                ?.selectedIndex
                ?: -1

        private fun formatTime(timeOfDay: Int): String = LocalTime.ofSecondOfDay(timeOfDay.toLong()).toString()

        private fun compositionRequest(id: Int): GdiRealtimeSettings.CompositionRequest {
            val locale = "${Locale.getDefault().language}_${Locale.getDefault().country.uppercase(Locale.ROOT)}"
            return GdiRealtimeSettings.CompositionRequest.newBuilder()
                .setCompositionId(id)
                .setDepth(0)
                .setAppLocale(if (locale.length == 5) locale else "en_US")
                .build()
        }
    }
}
