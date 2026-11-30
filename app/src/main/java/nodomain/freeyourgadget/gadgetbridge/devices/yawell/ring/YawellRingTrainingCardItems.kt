/*  Copyright (C) 2026 Gadgetbridge contributors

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
package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCardAction
import nodomain.freeyourgadget.gadgetbridge.devices.cards.ActionCardItem
import nodomain.freeyourgadget.gadgetbridge.devices.cards.DeviceCardItem
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.util.GB
import java.util.Locale

/**
 * Device card buttons to start, pause/resume and stop a phone-side training session.
 */
object YawellRingTrainingCardItems {
    @JvmStatic
    fun items(): List<DeviceCardItem> = listOf(
        ActionCardItem(StartStopAction),
        ActionCardItem(PauseResumeAction),
    )

    /** Activity kinds offered directly when starting a training, the rest is under "More". */
    private val COMMON_KINDS = listOf(
        ActivityKind.STRENGTH_TRAINING,
        ActivityKind.FREE_TRAINING,
        ActivityKind.HIIT,
        ActivityKind.CARDIO,
        ActivityKind.INDOOR_CYCLING,
        ActivityKind.TREADMILL,
        ActivityKind.ELLIPTICAL_TRAINER,
        ActivityKind.ROWING_MACHINE,
        ActivityKind.RUNNING,
        ActivityKind.WALKING,
        ActivityKind.CYCLING,
        ActivityKind.YOGA,
    )

    @JvmStatic
    @JvmOverloads
    fun sendCommand(device: GBDevice, context: Context, command: String, activityKind: ActivityKind? = null) {
        val intent = Intent(YawellRingConstants.ACTION_TRAINING_COMMAND)
            .putExtra(YawellRingConstants.EXTRA_TRAINING_ADDRESS, device.address)
            .putExtra(YawellRingConstants.EXTRA_TRAINING_COMMAND, command)
        if (activityKind != null) {
            intent.putExtra(YawellRingConstants.EXTRA_TRAINING_ACTIVITY_KIND, activityKind.code)
        }
        LocalBroadcastManager.getInstance(context).sendBroadcast(intent)
    }

    private fun start(device: GBDevice, context: Context, kind: ActivityKind) =
        sendCommand(device, context, YawellRingConstants.TRAINING_COMMAND_START, kind)

    /** Asks for the activity kind, offering the last used one first, then starts the training. */
    private fun chooseKindAndStart(device: GBDevice, context: Context) {
        val last = training(device).lastActivityKind
            .takeIf { it != 0 }
            ?.let { ActivityKind.fromCode(it) }
            ?.takeIf { it != ActivityKind.UNKNOWN }
        val kinds = (listOfNotNull(last) + COMMON_KINDS).distinct()
        val labels = kinds.map { it.getLabel(context) } + context.getString(R.string.yawell_training_more_types)
        try {
            MaterialAlertDialogBuilder(context)
                .setTitle(R.string.yawell_training_choose_type)
                .setItems(labels.toTypedArray()) { _, which ->
                    if (which < kinds.size) start(device, context, kinds[which]) else chooseFromAllKinds(device, context)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } catch (e: Exception) {
            // Not an activity context: start with the last used kind
            start(device, context, last ?: ActivityKind.STRENGTH_TRAINING)
        }
    }

    private fun chooseFromAllKinds(device: GBDevice, context: Context) {
        val kinds = ActivityKind.entries
            .filterNot { ActivityKind.isSleep(it) || it == ActivityKind.UNKNOWN || it == ActivityKind.NOT_MEASURED || it == ActivityKind.NOT_WORN }
            .sortedBy { it.getLabel(context) }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.yawell_training_choose_type)
            .setItems(kinds.map { it.getLabel(context) }.toTypedArray()) { _, which ->
                start(device, context, kinds[which])
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun training(device: GBDevice) = YawellRingTraining.get(device.address)

    @JvmStatic
    fun formatDuration(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.ROOT, "%d:%02d", m, s)
    }

    private object StartStopAction : DeviceCardAction {
        override fun getId() = "yawell_training_start_stop"

        override fun getIcon(device: GBDevice): Int =
            if (training(device).isRunning) R.drawable.ic_stop else R.drawable.ic_activity_dumbbell

        override fun getDescription(device: GBDevice, context: Context): String =
            context.getString(
                if (training(device).isRunning) R.string.yawell_training_stop else R.string.yawell_training_start
            )

        override fun getLabel(device: GBDevice, context: Context): String? {
            val t = training(device)
            if (!t.isRunning) return context.getString(R.string.yawell_training)
            return formatDuration(t.snapshot(System.currentTimeMillis()).activeSeconds)
        }

        // Always visible, so it does not disappear while the band is (re)connecting
        override fun isVisible(device: GBDevice): Boolean = true

        override fun onClick(device: GBDevice, context: Context) {
            if (!training(device).isRunning) {
                if (!device.isInitialized) {
                    GB.toast(context, context.getString(R.string.yawell_training_not_connected), Toast.LENGTH_LONG, GB.WARN)
                    return
                }
                chooseKindAndStart(device, context)
                return
            }
            try {
                MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.yawell_training_stop)
                    .setMessage(R.string.yawell_training_stop_question)
                    .setIcon(R.drawable.ic_stop)
                    .setPositiveButton(android.R.string.ok) { _, _ -> stop(device, context) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            } catch (e: Exception) {
                // Not an activity context: stop without asking
                stop(device, context)
            }
        }

        private fun stop(device: GBDevice, context: Context) {
            if (device.isInitialized) {
                sendCommand(device, context, YawellRingConstants.TRAINING_COMMAND_STOP)
            } else {
                // No device support is listening while disconnected: finish and save here
                val summary = training(device).stop(System.currentTimeMillis())
                YawellRingTrainingRecorder.save(device, context, summary)
                device.sendDeviceUpdateIntent(context)
            }
        }
    }

    private object PauseResumeAction : DeviceCardAction {
        override fun getId() = "yawell_training_pause_resume"

        override fun getIcon(device: GBDevice): Int =
            if (training(device).state == YawellRingTraining.State.PAUSED) R.drawable.ic_play else R.drawable.ic_pause

        override fun getDescription(device: GBDevice, context: Context): String =
            context.getString(
                if (training(device).state == YawellRingTraining.State.PAUSED) R.string.yawell_training_resume
                else R.string.yawell_training_pause
            )

        override fun getLabel(device: GBDevice, context: Context): String {
            val s = training(device).snapshot(System.currentTimeMillis())
            return context.getString(R.string.yawell_training_kcal, Math.round(s.kcalActive()))
        }

        override fun isVisible(device: GBDevice): Boolean =
            device.isInitialized && training(device).isRunning

        override fun onClick(device: GBDevice, context: Context) {
            sendCommand(device, context, YawellRingConstants.TRAINING_COMMAND_PAUSE_RESUME)
        }
    }
}
