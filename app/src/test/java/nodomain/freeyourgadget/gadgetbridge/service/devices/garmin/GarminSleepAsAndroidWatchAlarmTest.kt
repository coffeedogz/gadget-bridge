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
import android.os.Looper
import nodomain.freeyourgadget.gadgetbridge.model.Alarm
import nodomain.freeyourgadget.gadgetbridge.proto.garmin.GdiRealtimeSettings
import nodomain.freeyourgadget.gadgetbridge.proto.garmin.GdiRealtimeSettings.CompositionRow
import nodomain.freeyourgadget.gadgetbridge.proto.garmin.GdiRealtimeSettings.LinkOptions.LinkType
import nodomain.freeyourgadget.gadgetbridge.proto.garmin.GdiRealtimeSettings.RealtimeSettingsService
import nodomain.freeyourgadget.gadgetbridge.proto.garmin.GdiRealtimeSettings.RowType
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.GarminSleepAsAndroidWatchAlarm.Companion.NO_ALARM
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.GarminSleepAsAndroidWatchAlarm.Companion.SOUND_TONE_AND_VIBRATION
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.GarminSleepAsAndroidWatchAlarm.Companion.SOUND_VIBRATION
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class GarminSleepAsAndroidWatchAlarmTest : TestBase() {
    private lateinit var watch: FakeWatch
    private lateinit var alarm: GarminSleepAsAndroidWatchAlarm

    @Before
    fun createAlarm() {
        watch = FakeWatch()
        alarm = GarminSleepAsAndroidWatchAlarm(
            watch,
            Handler(Looper.getMainLooper()),
            Clock.fixed(Instant.ofEpochMilli(NOW), ZoneOffset.UTC),
        )
        watch.alarm = alarm
    }

    @Test
    fun updateCreatesTheAlarm() {
        alarm.onUpdateAlarm(at(6, 30), SOUND_VIBRATION)
        watch.answerAll()

        assertEquals(1, watch.alarms.size)
        val created = watch.alarms[0]
        assertTrue(created.on)
        assertEquals(time(6, 30), created.time)
        assertEquals(ONCE, created.repeat)
        assertEquals(SOUND_VIBRATION, created.sound)
        assertEquals(WAKE_UP, created.label)
        assertEquals(time(6, 30), watch.alarmTime)
        assertTrue(alarm.isIdle())
    }

    @Test
    fun theCreatedAlarmIsSilencedFirst() {
        alarm.onUpdateAlarm(at(6, 30), SOUND_VIBRATION)
        watch.answerAll()

        // A new alarm is on, with a tone: switching it off comes before anything else. Setting the
        // time switches it on again.
        assertEquals(
            listOf("toggle false", "selection 4 $WAKE_UP", "selection 3 $SOUND_VIBRATION", "time ${time(6, 30)}"),
            watch.changeLog,
        )
        assertTrue(watch.alarms.single().on)
        assertEquals(0, watch.refusedChanges)
    }

    @Test
    fun anAlarmCreatedForNoonIsSwitchedOnAgain() {
        // A new alarm is set to 12:00 already, so there is no time change to switch it on.
        alarm.onUpdateAlarm(at(12, 0), SOUND_VIBRATION)
        watch.answerAll()

        assertEquals("toggle true", watch.changeLog.last())
        assertTrue(watch.alarms.single().on)
        assertEquals(time(12, 0), watch.alarmTime)
        assertEquals(0, watch.refusedChanges)
    }

    @Test
    fun anAlarmMovedWhileOffIsSwitchedOnByTheTimeChange() {
        val own = watch.add(false, time(6, 30), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(6, 30)

        alarm.onUpdateAlarm(at(6, 45), SOUND_VIBRATION)
        watch.answerAll()

        assertEquals(listOf("time ${time(6, 45)}"), watch.changeLog)
        assertTrue(own.on)
        assertEquals(0, watch.refusedChanges)
    }

    @Test
    fun theRingingAlarmIsOnlyDeleted() {
        // Rang at 05:00, 20 s ago, and still rings
        watch.add(true, time(5, 0), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(5, 0)

        // As Sleep as Android does: the next alarm when this one starts, then the alarm itself,
        // then a snooze: the alarm is stopped, and the snooze announced as the next alarm.
        alarm.onUpdateAlarm(at(5, 0) + Duration.ofDays(1).toMillis() - 60_000L, SOUND_VIBRATION)
        watch.answerAll()
        alarm.onStartAlarm(0, SOUND_VIBRATION)
        watch.answerAll()
        alarm.onStopAlarm()
        alarm.onUpdateAlarm(at(5, 5) + 20_000L, SOUND_VIBRATION)
        watch.answerAll()

        assertEquals("delete", watch.changeLog.first())
        assertEquals(time(5, 5), watch.alarms.single().time)
        assertTrue(watch.startFailures.isEmpty())
    }

    @Test
    fun updateMovesTheAlarm() {
        val own = watch.add(true, time(6, 30), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(6, 30)

        alarm.onUpdateAlarm(at(6, 45), SOUND_VIBRATION)
        watch.answerAll()

        assertEquals(listOf(own), watch.alarms)
        assertTrue(own.on)
        assertEquals(time(6, 45), own.time)
        assertEquals(time(6, 45), watch.alarmTime)
    }

    @Test
    fun updateSwitchesTheAlarmOnAgain() {
        val own = watch.add(false, time(6, 30), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(6, 30)

        alarm.onUpdateAlarm(at(6, 30), SOUND_VIBRATION)
        watch.answerAll()

        assertTrue(own.on)
        assertEquals(listOf("toggle true"), watch.changeLog)
    }

    @Test
    fun updateToTheSameStateChangesNothing() {
        watch.add(true, time(6, 30), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(6, 30)

        alarm.onUpdateAlarm(at(6, 30), SOUND_VIBRATION)
        watch.answerAll()

        assertTrue(watch.changeLog.isEmpty())
    }

    @Test
    fun updateTakesTheSoundOver() {
        val own = watch.add(true, time(6, 30), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(6, 30)

        alarm.onUpdateAlarm(at(6, 30), SOUND_TONE_AND_VIBRATION)
        watch.answerAll()

        assertEquals(SOUND_TONE_AND_VIBRATION, own.sound)
    }

    @Test
    fun alarmsOfTheUserAreLeftAlone() {
        val other = watch.add(true, time(6, 30), DAILY, SOUND_VIBRATION, WAKE_UP)
        val another = watch.add(true, time(7, 0), ONCE, SOUND_VIBRATION, WAKE_UP)
        val third = watch.add(true, time(6, 30), ONCE, SOUND_VIBRATION, NO_LABEL)
        watch.alarmTime = time(6, 30)

        alarm.onUpdateAlarm(at(6, 45), SOUND_VIBRATION)
        watch.answerAll()
        alarm.onStopAlarm()
        watch.answerAll()

        assertEquals(listOf(other, another, third), watch.alarms)
        assertEquals(time(6, 30), other.time)
        assertEquals(time(7, 0), another.time)
        assertEquals(time(6, 30), third.time)
        assertEquals(NO_ALARM, watch.alarmTime)
    }

    @Test
    fun anAlarmDeletedOnTheWatchIsCreatedAgain() {
        watch.alarmTime = time(6, 30)

        alarm.onUpdateAlarm(at(6, 45), SOUND_VIBRATION)
        watch.answerAll()

        assertEquals(1, watch.alarms.size)
        assertEquals(time(6, 45), watch.alarms[0].time)
        assertEquals(time(6, 45), watch.alarmTime)
    }

    @Test
    fun aSnoozeIsSetToTheStartOfItsMinute() {
        // Snoozing at 05:00:12 for 30 minutes
        alarm.onUpdateAlarm(at(5, 30) + 12_000L, SOUND_VIBRATION)
        watch.answerAll()

        assertEquals(time(5, 30), watch.alarms.single().time)
        assertEquals(time(5, 30), watch.alarmTime)
        assertEquals("time ${time(5, 30)}", watch.changeLog.single { it.startsWith("time") })
    }

    @Test
    fun aSnoozeEndingWithinThisMinuteIsSetToTheNextOne() {
        // 05:00:00 has passed already at 05:00:20.
        alarm.onUpdateAlarm(at(5, 0) + 50_000L, SOUND_VIBRATION)
        watch.answerAll()

        assertEquals(time(5, 1), watch.alarms.single().time)
    }

    @Test
    fun snoozingAgainMovesTheAlarmInsteadOfLeavingItBehind() {
        alarm.onUpdateAlarm(at(5, 30) + 12_000L, SOUND_VIBRATION)
        watch.answerAll()
        alarm.onStopAlarm()
        alarm.onUpdateAlarm(at(5, 40) + 7_000L, SOUND_VIBRATION)
        watch.answerAll()
        alarm.onStopAlarm()
        watch.answerAll()

        assertTrue(watch.alarms.isEmpty())
        assertEquals(NO_ALARM, watch.alarmTime)
    }

    @Test
    fun anAlarmWhoseSecondsTheWatchDroppedIsFound() {
        // As kept by a version that sent seconds the watch did not store
        watch.add(true, time(6, 30), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(6, 30) + 12

        alarm.onStopAlarm()
        watch.answerAll()

        assertTrue(watch.alarms.isEmpty())
    }

    @Test
    fun stopDeletesTheAlarm() {
        watch.add(true, time(6, 30), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(6, 30)

        alarm.onStopAlarm()
        watch.answerAll()

        assertTrue(watch.alarms.isEmpty())
        assertEquals(NO_ALARM, watch.alarmTime)
    }

    @Test
    fun stopWithoutAlarmAsksTheWatchNothing() {
        alarm.onStopAlarm()
        watch.answerAll()

        assertEquals(0, watch.requests)
        assertTrue(alarm.isIdle())
    }

    @Test
    fun stopForgetsAnAlarmDeletedOnTheWatch() {
        watch.alarmTime = time(6, 30)

        alarm.onStopAlarm()
        watch.answerAll()

        assertEquals(NO_ALARM, watch.alarmTime)
        assertTrue(watch.alarms.isEmpty())
    }

    @Test
    fun updateInThePastDeletesTheAlarm() {
        watch.add(true, time(6, 30), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(6, 30)

        alarm.onUpdateAlarm(NOW - 60_000L, SOUND_VIBRATION)
        watch.answerAll()

        assertTrue(watch.alarms.isEmpty())
    }

    @Test
    fun updateMoreThanADayAheadDeletesTheAlarm() {
        watch.add(true, time(6, 30), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(6, 30)

        // A watch alarm that rings once would ring at 06:30 tomorrow, a day early.
        alarm.onUpdateAlarm(at(6, 30) + Duration.ofDays(1).toMillis(), SOUND_VIBRATION)
        watch.answerAll()

        assertTrue(watch.alarms.isEmpty())
    }

    @Test
    fun theRingingAlarmIsKeptWhenTheNextAlarmIsMoreThanADayAhead() {
        // Rang at 05:00, 20 s ago, switched itself off as it rings once, and still rings
        watch.add(false, time(5, 0), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(5, 0)

        // As Sleep as Android does on a Friday: the next alarm on Monday when this one starts,
        // then the alarm itself, then the stop.
        alarm.onUpdateAlarm(at(5, 0) + Duration.ofDays(3).toMillis(), SOUND_VIBRATION)
        watch.answerAll()
        alarm.onStartAlarm(0, SOUND_VIBRATION)
        watch.answerAll()

        assertTrue(watch.changeLog.isEmpty())
        assertEquals(time(5, 0), watch.alarms.single().time)

        alarm.onStopAlarm()
        watch.answerAll()

        assertEquals(listOf("delete"), watch.changeLog)
        assertTrue(watch.alarms.isEmpty())
        assertTrue(watch.startFailures.isEmpty())
    }

    @Test
    fun noAlarmDeletesTheAlarm() {
        watch.add(true, time(6, 30), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(6, 30)

        alarm.onNoAlarm()
        watch.answerAll()

        assertTrue(watch.alarms.isEmpty())
        assertEquals(NO_ALARM, watch.alarmTime)
    }

    @Test
    fun noAlarmLeavesTheRingingAlarm() {
        watch.add(false, time(5, 0), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(5, 0)

        alarm.onNoAlarm()
        watch.answerAll()

        assertTrue(watch.changeLog.isEmpty())
        assertEquals(time(5, 0), watch.alarmTime)
        assertTrue(alarm.isIdle())
    }

    @Test
    fun startRingsAtTheFirstFullMinuteAfterTheDelay() {
        val own = watch.add(true, time(6, 30), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(6, 30)

        // 05:00:20 + 60 s = 05:01:20, so the watch rings at 05:02.
        val ringAt = alarm.onStartAlarm(60_000, SOUND_VIBRATION)
        watch.answerAll()

        assertEquals(at(5, 2), ringAt)
        assertTrue(own.on)
        assertEquals(time(5, 2), own.time)
    }

    @Test
    fun startCreatesTheAlarmIfNeeded() {
        alarm.onStartAlarm(0, SOUND_VIBRATION)
        watch.answerAll()

        assertEquals(1, watch.alarms.size)
        assertEquals(time(5, 1), watch.alarms[0].time)
        assertTrue(watch.startFailures.isEmpty())
    }

    @Test
    fun startLeavesAnAlarmAloneThatRingsSooner() {
        watch.add(true, time(5, 1), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(5, 1)

        alarm.onStartAlarm(60_000, SOUND_VIBRATION)
        watch.answerAll()

        assertTrue(watch.changeLog.isEmpty())
    }

    @Test
    fun startLeavesAnAlarmAloneThatHasJustRung() {
        // Rung at 05:00 and switched itself off: setting it again would ring it twice.
        watch.add(false, time(5, 0), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(5, 0)

        alarm.onStartAlarm(0, SOUND_VIBRATION)
        watch.answerAll()

        assertTrue(watch.changeLog.isEmpty())
        assertTrue(watch.startFailures.isEmpty())
    }

    @Test
    fun startFallsBackWhenTheWatchDoesNotAnswer() {
        watch.silent = true

        alarm.onStartAlarm(60_000, SOUND_VIBRATION)
        watch.answerAll()
        assertTrue(watch.startFailures.isEmpty())

        idlePastTimeout()

        assertEquals(listOf(60_000), watch.startFailures)
        assertTrue(alarm.isIdle())
    }

    @Test
    fun startFallsBackWhenTheWatchRefusesTheChange() {
        watch.add(true, time(6, 30), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(6, 30)
        watch.refuseChanges = true

        alarm.onStartAlarm(60_000, SOUND_VIBRATION)
        watch.answerAll()

        assertEquals(listOf(60_000), watch.startFailures)
    }

    @Test
    fun startFallsBackWhenTheWatchHasNoRoomForAnotherAlarm() {
        repeat(FakeWatch.SLOTS) { watch.add(true, time(8, it), DAILY, SOUND_VIBRATION, NO_LABEL) }

        alarm.onStartAlarm(0, SOUND_VIBRATION)
        watch.answerAll()

        assertEquals(listOf(0), watch.startFailures)
        assertEquals(FakeWatch.SLOTS, watch.alarms.size)
    }

    @Test
    fun eventsArrivingMeanwhileKeepOnlyTheLatest() {
        alarm.onUpdateAlarm(at(6, 0), SOUND_VIBRATION)
        alarm.onUpdateAlarm(at(6, 15), SOUND_VIBRATION)
        alarm.onStopAlarm()
        watch.answerAll()

        // The first one was under way already, the second one was superseded by the stop.
        assertTrue(watch.alarms.isEmpty())
        assertEquals(NO_ALARM, watch.alarmTime)
        assertTrue(alarm.isIdle())
    }

    @Test
    fun disposeDropsWhatIsUnderWay() {
        val own = watch.add(true, time(6, 30), ONCE, SOUND_VIBRATION, WAKE_UP)
        watch.alarmTime = time(6, 30)

        alarm.onStartAlarm(60_000, SOUND_VIBRATION)
        alarm.onStopAlarm()
        alarm.dispose()
        watch.answerAll()
        idlePastTimeout()

        assertEquals(listOf(own), watch.alarms)
        assertEquals(time(6, 30), own.time)
        assertTrue(watch.startFailures.isEmpty())
        assertTrue(alarm.isIdle())
    }

    private fun idlePastTimeout() {
        Shadows.shadowOf(Looper.getMainLooper())
            .idleFor(Duration.ofMillis(GarminSleepAsAndroidWatchAlarm.RESPONSE_TIMEOUT_MS + 1))
    }

    private class FakeAlarm(
        val number: Int,
        var on: Boolean,
        var time: Int,
        var repeat: Int,
        var sound: Int,
        var label: Int,
    )

    /**
     * Answers like a Venu 3: the alarm list is sorted by time, alarm screens are numbered by alarm
     * and list version, opening the screen of a new alarm creates it, switched on at 12:00 with
     * tone and vibration, and changing the time of an alarm switches it on.
     */
    private class FakeWatch : GarminSleepAsAndroidWatchAlarm.Host {
        lateinit var alarm: GarminSleepAsAndroidWatchAlarm
        val alarms = mutableListOf<FakeAlarm>()
        val startFailures = mutableListOf<Int>()
        val changeLog = mutableListOf<String>()
        private val answers = ArrayDeque<RealtimeSettingsService>()

        /** The alarms created by opening the screen of a new alarm, by screen id. */
        private val created = mutableMapOf<Int, FakeAlarm>()
        override var alarmTime = NO_ALARM
        private var version = 1
        var requests = 0
        var refusedChanges = 0
        var silent = false
        var refuseChanges = false

        fun add(on: Boolean, time: Int, repeat: Int, sound: Int, label: Int): FakeAlarm {
            val number = generateSequence(0) { it + 1 }.first { n -> alarms.none { it.number == n } }
            return FakeAlarm(number, on, time, repeat, sound, label).also { alarms.add(it) }
        }

        fun answerAll() {
            while (true) {
                alarm.onRealtimeSettings(answers.removeFirstOrNull() ?: return)
            }
        }

        override fun onStartAlarmFailed(delayMs: Int) {
            startFailures.add(delayMs)
        }

        override fun sendRealtimeSettings(taskName: String, request: RealtimeSettingsService) {
            requests++
            if (silent) {
                return
            }
            if (request.hasCompositionRequest()) {
                val id = request.compositionRequest.compositionId
                val composition = if (id == GarminSleepAsAndroidWatchAlarm.ALARM_LIST_COMPOSITION) {
                    alarmList()
                } else {
                    if (id ushr 24 == NEW_ALARM && id !in created) {
                        created[id] = add(true, time(12, 0), ONCE, SOUND_TONE_AND_VIBRATION, NO_LABEL)
                        version++
                    }
                    alarmScreen(id)
                }
                answers.addLast(RealtimeSettingsService.newBuilder().setCompositionResponse(composition).build())
            }
            if (request.hasSettingsRequest()) {
                answers.addLast(
                    RealtimeSettingsService.newBuilder().setSettingsResponse(
                        GdiRealtimeSettings.SettingsResponse.newBuilder()
                            .setStatus(GdiRealtimeSettings.SettingsResponse.ResponseStatus.SUCCESS)
                            .setSettings(alarmState(request.settingsRequest.compositionId))
                    ).build()
                )
            }
            if (request.hasSettingsChangeRequest()) {
                val change = request.settingsChangeRequest
                // Like the Venu 3, refuse to switch an alarm to the state it is in.
                val refused = refuseChanges ||
                    (change.hasToggleChange() && byScreen(change.compositionId).on == change.toggleChange.newToggleValue)
                if (refused) {
                    refusedChanges++
                }
                val exit = !refused && applyChange(change)
                answers.addLast(
                    RealtimeSettingsService.newBuilder().setSettingsChangeResponse(
                        GdiRealtimeSettings.SettingsChangeResponse.newBuilder()
                            .setStatus(if (refused) GdiRealtimeSettings.ResponseStatus.FAIL else GdiRealtimeSettings.ResponseStatus.SUCCESS)
                            .setUpdatedSettings(GdiRealtimeSettings.Settings.newBuilder().setCompositionId(change.compositionId))
                            .setIsExitInstance(exit)
                    ).build()
                )
            }
        }

        /** @return whether the change left the screen, as deleting the alarm does */
        private fun applyChange(change: GdiRealtimeSettings.SettingsChangeRequest): Boolean {
            val fake = byScreen(change.compositionId)
            var exit = false
            when {
                change.hasTodPickerChange() -> {
                    changeLog.add("time ${change.todPickerChange.newSeconds}")
                    // An alarm has no seconds on the watch.
                    fake.time = change.todPickerChange.newSeconds / 60 * 60
                    fake.on = true
                }

                change.hasToggleChange() -> {
                    changeLog.add("toggle ${change.toggleChange.newToggleValue}")
                    fake.on = change.toggleChange.newToggleValue
                }

                change.hasSelectionChange() -> {
                    val index = change.selectionChange.newSelectedIndex
                    changeLog.add("selection ${change.rowId} $index")
                    when (change.rowId) {
                        2 -> fake.repeat = index
                        3 -> fake.sound = index
                        4 -> fake.label = index
                        else -> throw AssertionError("No selection in row ${change.rowId}")
                    }
                }

                change.rowId == 5 -> {
                    changeLog.add("delete")
                    alarms.remove(fake)
                    exit = true
                }

                else -> throw AssertionError("Unexpected change $change")
            }
            version++
            return exit
        }

        private fun byScreen(id: Int): FakeAlarm {
            if (id ushr 24 == NEW_ALARM) {
                return created[id] ?: throw AssertionError("Screen $id was not opened")
            }
            return alarms.firstOrNull { it.number == id ushr 24 } ?: throw AssertionError("No alarm for screen $id")
        }

        private fun screenOf(number: Int): Int = number shl 24 or (version shl 16) or 0x40

        private fun alarmList(): GdiRealtimeSettings.CompositionResponse {
            val list = GdiRealtimeSettings.Composition.newBuilder()
                .setCompositionId(GarminSleepAsAndroidWatchAlarm.ALARM_LIST_COMPOSITION)
            val sorted = alarms.sortedBy { it.time }
            for (row in 0 until SLOTS) {
                val entry = sorted.getOrNull(row)
                list.addRows(
                    if (entry != null) {
                        CompositionRow.newBuilder()
                            .setRowId(row)
                            .setType(RowType.DOUBLE_LABEL)
                            .setLinkOptions(link(LinkType.INTERNAL_REINSTANTIATE, screenOf(entry.number)))
                    } else {
                        CompositionRow.newBuilder()
                            .setRowId(row)
                            .setType(RowType.SINGLE_LABEL)
                            .setLinkOptions(link(LinkType.INTERNAL, 0))
                    }
                )
            }
            list.addRows(
                CompositionRow.newBuilder()
                    .setRowId(SLOTS)
                    .setType(RowType.SINGLE_LABEL)
                    .setLinkOptions(
                        if (alarms.size < SLOTS) {
                            link(LinkType.INTERNAL_REINSTANTIATE, screenOf(NEW_ALARM))
                        } else {
                            link(LinkType.INTERNAL, 0)
                        }
                    )
            )
            return GdiRealtimeSettings.CompositionResponse.newBuilder()
                .setStatus(GdiRealtimeSettings.CompositionResponse.ResponseStatus.SUCCESS)
                .setCompositions(list)
                .build()
        }

        private fun alarmState(id: Int): GdiRealtimeSettings.Settings {
            val fake = byScreen(id)
            return GdiRealtimeSettings.Settings.newBuilder()
                .setCompositionId(id)
                .addRows(
                    GdiRealtimeSettings.RowValue.newBuilder()
                        .setRowId(0)
                        .setToggleSettings(GdiRealtimeSettings.ToggleSettings.newBuilder().setToggleValue(fake.on))
                )
                .addRows(
                    GdiRealtimeSettings.RowValue.newBuilder()
                        .setRowId(1)
                        .setDoubleLabelSettings(
                            GdiRealtimeSettings.DoubleLabelSettings.newBuilder()
                                .setTodPickerSettings(GdiRealtimeSettings.TODPickerSettings.newBuilder().setSeconds(fake.time))
                        )
                )
                .addRows(selection(2, fake.repeat))
                .addRows(selection(3, fake.sound))
                .addRows(selection(4, fake.label))
                .addRows(GdiRealtimeSettings.RowValue.newBuilder().setRowId(5))
                .build()
        }

        companion object {
            const val SLOTS = 20
            const val NEW_ALARM = 0x14

            private fun link(type: LinkType, destination: Int) =
                GdiRealtimeSettings.LinkOptions.newBuilder()
                    .setLinkType(type)
                    .setDestCompositionId(destination)

            private fun alarmScreen(id: Int): GdiRealtimeSettings.CompositionResponse {
                val screen = GdiRealtimeSettings.Composition.newBuilder()
                    .setCompositionId(id)
                    .addRows(CompositionRow.newBuilder().setRowId(0).setType(RowType.TOGGLE))
                    .addRows(linkRow(1, LinkType.TOD_PICKER))
                    .addRows(linkRow(2, LinkType.SELECTION))
                    .addRows(linkRow(3, LinkType.SELECTION))
                    .addRows(linkRow(4, LinkType.SELECTION))
                    .addRows(CompositionRow.newBuilder().setRowId(5).setType(RowType.ACTION))
                return GdiRealtimeSettings.CompositionResponse.newBuilder()
                    .setStatus(GdiRealtimeSettings.CompositionResponse.ResponseStatus.SUCCESS)
                    .setCompositions(screen)
                    .build()
            }

            private fun linkRow(row: Int, type: LinkType) =
                CompositionRow.newBuilder()
                    .setRowId(row)
                    .setType(RowType.DOUBLE_LABEL)
                    .setLinkOptions(GdiRealtimeSettings.LinkOptions.newBuilder().setLinkType(type))

            private fun selection(row: Int, index: Int) =
                GdiRealtimeSettings.RowValue.newBuilder()
                    .setRowId(row)
                    .setDoubleLabelSettings(
                        GdiRealtimeSettings.DoubleLabelSettings.newBuilder()
                            .setSelectionSettings(GdiRealtimeSettings.SelectionSettings.newBuilder().setSelectedIndex(index))
                    )
        }
    }

    private companion object {
        val WAKE_UP = Alarm.ALARM_LABEL.WAKE_UP.ordinal
        val NO_LABEL = Alarm.ALARM_LABEL.NONE.ordinal
        const val ONCE = GarminSleepAsAndroidWatchAlarm.REPEAT_ONCE
        const val DAILY = 1

        /** 2026-12-08 05:00:20 UTC; the tests run in UTC. */
        val NOW: Long = Instant.parse("2026-12-08T05:00:20Z").toEpochMilli()

        fun time(hour: Int, minute: Int): Int = hour * 3600 + minute * 60

        /** The given time on the day of [NOW]. */
        fun at(hour: Int, minute: Int): Long =
            Instant.parse("2026-12-08T00:00:00Z").toEpochMilli() + time(hour, minute) * 1000L
    }
}
