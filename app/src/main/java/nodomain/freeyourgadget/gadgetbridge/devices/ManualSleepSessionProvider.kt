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
package nodomain.freeyourgadget.gadgetbridge.devices

import android.content.Intent
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.SleepSession
import nodomain.freeyourgadget.gadgetbridge.model.SleepStage
import org.json.JSONArray
import org.json.JSONObject
import org.slf4j.LoggerFactory
import kotlin.math.abs

/**
 * Applies the user's manual sleep corrections on top of the sleep sessions of any device.
 *
 * Corrections are stored apart from the device data, in the device-specific preferences, so a new
 * sync, which re-sends the last days of sleep, does not overwrite them:
 * - EDIT: replace the bounds of the device session starting at [Correction.original]
 * - DELETE: hide the device session starting at [Correction.original]
 * - ADD: a sleep session the device did not record (e.g. a nap), shown as light sleep
 */
class ManualSleepSessionProvider(
    private val device: GBDevice,
    private val base: SleepSessionProvider,
) : SleepSessionProvider {

    override fun getSleepSessions(tsFrom: Int, tsTo: Int): List<SleepSession> {
        val corrections = load(device)
        if (corrections.isEmpty()) {
            return base.getSleepSessions(tsFrom, tsTo)
        }
        // An edit can move a session across the requested range, so look further around it
        val sessions = base.getSleepSessions(tsFrom - ONE_DAY_SECONDS, tsTo + ONE_DAY_SECONDS)
        return apply(sessions, corrections, tsFrom, tsTo)
    }

    enum class Type { EDIT, DELETE, ADD }

    data class Correction(val type: Type, val original: Long, val start: Long, val end: Long)

    companion object {
        private val LOG = LoggerFactory.getLogger(ManualSleepSessionProvider::class.java)

        const val PREF_MANUAL_SLEEP_CORRECTIONS = "manual_sleep_corrections"
        private const val ONE_DAY_SECONDS = 24 * 60 * 60

        /** Devices may re-send a session with a slightly different start after a later sync. */
        private const val MATCH_TOLERANCE_MS = 10 * 60 * 1000L

        /** The sleep sessions of a device, with the user's corrections applied. */
        @JvmStatic
        fun forDevice(device: GBDevice, session: DaoSession): SleepSessionProvider {
            return wrap(device, device.deviceCoordinator.getSleepSessionProvider(device, session))
        }

        /** Applies the corrections on top of [provider], unless it already does. */
        @JvmStatic
        fun wrap(device: GBDevice, provider: SleepSessionProvider): SleepSessionProvider {
            return provider as? ManualSleepSessionProvider ?: ManualSleepSessionProvider(device, provider)
        }

        @JvmStatic
        fun load(device: GBDevice): List<Correction> {
            val json = GBApplication.getDeviceSpecificSharedPrefs(device.address)
                .getString(PREF_MANUAL_SLEEP_CORRECTIONS, null) ?: return emptyList()
            return try {
                val array = JSONArray(json)
                (0 until array.length()).map {
                    val o = array.getJSONObject(it)
                    Correction(
                        Type.valueOf(o.getString("type")),
                        o.optLong("original", 0L),
                        o.optLong("start", 0L),
                        o.optLong("end", 0L),
                    )
                }
            } catch (e: Exception) {
                LOG.error("Failed to parse manual sleep corrections", e)
                emptyList()
            }
        }

        private fun save(device: GBDevice, corrections: List<Correction>) {
            val array = JSONArray()
            for (c in corrections) {
                array.put(
                    JSONObject()
                        .put("type", c.type.name)
                        .put("original", c.original)
                        .put("start", c.start)
                        .put("end", c.end)
                )
            }
            GBApplication.getDeviceSpecificSharedPrefs(device.address).edit()
                .putString(PREF_MANUAL_SLEEP_CORRECTIONS, array.toString())
                .apply()
            // The HRV summaries are computed over the sleep: clear them directly, since the cache invalidation on new
            // data only covers the days around the latest HRV sample
            ComputedHrvSummarySampleProvider.clearCache(device.address)
            // The dashboard, the home screen widgets and the Health Connect sync only reload on new data
            val intent = Intent(GBApplication.ACTION_NEW_DATA).putExtra(GBDevice.EXTRA_DEVICE, device)
            LocalBroadcastManager.getInstance(GBApplication.getContext()).sendBroadcast(intent)
        }

        /** Changes the bounds of the device session that originally started at [original]. */
        @JvmStatic
        fun setEdit(device: GBDevice, original: Long, start: Long, end: Long) {
            val list = load(device).filterNot { it.type != Type.ADD && matches(it.original, original) }
            save(device, list + Correction(Type.EDIT, original, start, end))
        }

        /** Hides the device session that originally started at [original]. */
        @JvmStatic
        fun setDelete(device: GBDevice, original: Long) {
            val list = load(device).filterNot { it.type != Type.ADD && matches(it.original, original) }
            save(device, list + Correction(Type.DELETE, original, 0L, 0L))
        }

        /** Restores the device session that originally started at [original]. */
        @JvmStatic
        fun restore(device: GBDevice, original: Long) {
            save(device, load(device).filterNot { it.type != Type.ADD && matches(it.original, original) })
        }

        @JvmStatic
        fun add(device: GBDevice, start: Long, end: Long) {
            save(device, load(device) + Correction(Type.ADD, 0L, start, end))
        }

        /** Replaces (or, with null bounds, removes) the added session starting at [start]. */
        @JvmStatic
        fun updateAdded(device: GBDevice, start: Long, newStart: Long?, newEnd: Long?) {
            val list = load(device).filterNot { it.type == Type.ADD && abs(it.start - start) < 60_000L }
            save(
                device,
                if (newStart != null && newEnd != null) list + Correction(Type.ADD, 0L, newStart, newEnd) else list
            )
        }

        private fun matches(a: Long, b: Long) = abs(a - b) <= MATCH_TOLERANCE_MS

        /** Applies the corrections and returns the sessions starting within [tsFrom, tsTo). */
        @JvmStatic
        fun apply(
            sessions: List<SleepSession>,
            corrections: List<Correction>,
            tsFrom: Int,
            tsTo: Int,
        ): List<SleepSession> {
            val result = ArrayList<SleepSession>()
            for (session in sessions) {
                val c = corrections.firstOrNull { it.type != Type.ADD && matches(it.original, session.startTime) }
                when (c?.type) {
                    Type.DELETE -> continue
                    Type.EDIT -> rebuild(session, c.start, c.end)?.let { result.add(it) }
                    else -> result.add(session)
                }
            }
            for (c in corrections.filter { it.type == Type.ADD && it.end > it.start }) {
                result.add(SleepSession(listOf(SleepStage(ActivityKind.LIGHT_SLEEP, c.start, c.end))))
            }
            val fromMs = tsFrom * 1000L
            val toMs = tsTo * 1000L
            return result.filter { it.startTime in fromMs until toMs }.sortedBy { it.startTime }
        }

        /**
         * Moves the session to [start] - [end]: the device stages are clipped, and any extension
         * is added as light sleep.
         */
        private fun rebuild(session: SleepSession, start: Long, end: Long): SleepSession? {
            if (end <= start) return null
            val stages = ArrayList<SleepStage>()
            if (start < session.startTime) {
                stages.add(SleepStage(ActivityKind.LIGHT_SLEEP, start, minOf(session.startTime, end)))
            }
            for (stage in session.stages) {
                if (stage.endTime <= start || stage.startTime >= end) continue
                stages.add(SleepStage(stage.kind, maxOf(stage.startTime, start), minOf(stage.endTime, end)))
            }
            if (end > session.endTime) {
                stages.add(SleepStage(ActivityKind.LIGHT_SLEEP, maxOf(session.endTime, start), end))
            }
            return SleepSessionProvider.sanitizeStages(stages, start, end)
        }
    }
}
