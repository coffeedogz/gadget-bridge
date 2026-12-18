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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

internal object GadgetbridgeDataExportSerializer {
    fun document(
        device: GBDevice,
        startInstant: Instant,
        endInstant: Instant,
        data: GadgetbridgeExportData,
        exportTime: Instant
    ): JSONObject = jsonObject(
        "export_time" to exportTime.toString(),
        "source" to "gadgetbridge",
        "device" to jsonObject(
            "name" to device.aliasOrName,
            "address" to device.address,
            "model" to (device.model ?: "")
        ),
        "time_range" to jsonObject(
            "start" to startInstant.toString(),
            "end" to endInstant.toString()
        ),
        "data" to data(data)
    )

    fun data(data: GadgetbridgeExportData): JSONObject = jsonObject(
        "steps" to JSONArray().apply {
            data.steps.forEach { put(timestampedJson(it.timestamp, "steps" to it.steps)) }
        },
        "heart_rate" to JSONArray().apply {
            data.heartRate.forEach { put(timestampedJson(it.timestamp, "bpm" to it.value)) }
        },
        "sleep" to JSONArray().apply {
            data.sleep.forEach { put(timestampedJson(it.timestamp, "stage" to mapSleepStage(it.kind))) }
        },
        "spo2" to JSONArray().apply {
            data.spo2.forEach { put(timestampedJson(it.timestamp, "percentage" to it.value)) }
        },
        "hrv" to JSONArray().apply {
            data.hrv.forEach { put(timestampedJson(it.timestamp, "rmssd_ms" to it.value)) }
        },
        "respiratory_rate" to JSONArray().apply {
            data.respiratoryRate.forEach { put(timestampedJson(it.timestamp, "rate" to it.value)) }
        },
        "resting_heart_rate" to JSONArray().apply {
            data.restingHeartRate.forEach { put(timestampedJson(it.timestamp, "bpm" to it.value)) }
        },
        "temperature" to JSONArray().apply {
            data.temperature.forEach {
                put(timestampedJson(it.timestamp, "celsius" to it.celsius, "type" to it.type))
            }
        },
        "exercise_sessions" to JSONArray().apply {
            data.workouts.forEach {
                put(
                    jsonObject(
                        "start" to it.start.toString(),
                        "end" to it.end.toString(),
                        "activity_kind" to it.activityKind,
                        "name" to it.name
                    )
                )
            }
        }
    )

    fun timestampedJson(timestamp: Instant, vararg fields: Pair<String, Any?>): JSONObject =
        jsonObject("time" to timestamp.toString(), *fields)

    private fun mapSleepStage(kind: ActivityKind): String = when (kind) {
        ActivityKind.LIGHT_SLEEP -> "light"
        ActivityKind.DEEP_SLEEP -> "deep"
        ActivityKind.REM_SLEEP -> "rem"
        ActivityKind.AWAKE_SLEEP -> "awake"
        else -> "unknown"
    }

    private fun jsonObject(vararg fields: Pair<String, Any?>): JSONObject = JSONObject().apply {
        fields.forEach { (key, value) ->
            when (value) {
                is Double -> if (value.isFinite()) put(key, value)
                is Float -> if (value.isFinite()) put(key, value)
                else -> put(key, value)
            }
        }
    }
}
