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
package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus.OnePlusProtocol.Proto

/**
 * Workout records of the OnePlus Watch (2021):
 *
 * 1. `4.1` `{1 start, 2 end}` (unix s). The watch replies on `4.1` with the file names
 *    `{1 start, 2 end, 3 repeated file name, 4 more data, 5 one format byte per file}`.
 * 2. `4.2` `{1 file name}` per record. The watch then sends the file with the file-transfer
 *    service (3, see [OnePlusFileTransfer]).
 * 3. The W301GB sends format 0 only: one JSON file with the summary and the series inline. Other format bytes are
 *    not supported.
 */
object OnePlusWorkout {
    const val CMD_RECORD_LIST = 1
    const val CMD_RECORD_REQUEST = 2
    const val CMD_DATA_CHANGED = 39

    const val FORMAT_JSON = 0

    class RecordFile(val name: String, val format: Int) {
        override fun toString() = "$name(format $format)"
    }

    class FileList(val files: List<RecordFile>, val moreData: Boolean, val end: Long?)

    /** One sample of the per-second (or per-interval) series. Absent values are null. */
    class Sample(
        val timestamp: Long,
        val pace: Int? = null,
        val heartRate: Int? = null,
        val cadence: Int? = null,
        val distance: Int? = null,
        val elevation: Int? = null, // dm
        val state: Int? = null,
    )

    /** [speed] in km/h. */
    class GpsPoint(val timestamp: Long, val latitude: Double, val longitude: Double, val speed: Int, val state: Int)

    class Record {
        var sportId: String? = null
        var sportType = 0
        var sportName: String? = null
        var startTime = 0L          // unix s
        var endTime = 0L            // unix s
        var totalTime = 0           // s
        var totalDistance = 0       // m
        var totalCalories = 0       // kcal
        var totalSteps = 0
        var totalHeight = 0         // m climbed
        var avgHeartRate = 0
        var avgPace = 0             // s/km (the record's "avgSpeed" field holds the average pace)
        var bestPace = 0            // s/km ("maxSpeed")
        var avgCadence = 0          // steps/min
        var maxHeartRate = 0
        var timeZone: String? = null
        val samples = ArrayList<Sample>()
        val gps = ArrayList<GpsPoint>()

        override fun toString() =
            "Record(type=$sportType '$sportName' $startTime..$endTime time=${totalTime}s dist=${totalDistance}m " +
                "kcal=$totalCalories steps=$totalSteps hr=$avgHeartRate samples=${samples.size} gps=${gps.size})"
    }

    fun timeRangeRequest(start: Long, end: Long): ByteArray = Proto.encode(1 to start, 2 to end)

    fun recordRequest(name: String): ByteArray = Proto.encode(1 to name)

    /** The 4.1 reply. A format list of the wrong length is taken as "all JSON". */
    fun parseFileList(body: ByteArray): FileList {
        val f = Proto.decode(body)
        val names = Proto.repeated(f, 3).map { it.toString(Charsets.UTF_8) }
        val formats = Proto.bytes(f, 5)
        val files = names.mapIndexed { i, name ->
            RecordFile(name, if (formats == null || formats.size != names.size) FORMAT_JSON else formats[i].toInt() and 0xFF)
        }
        return FileList(files, (Proto.long(f, 4) ?: 0L) == 1L, Proto.long(f, 2))
    }

    /** null for formats other than JSON, which this watch does not send. */
    fun parse(format: Int, data: ByteArray): Record? = if (format == FORMAT_JSON) parseJsonReport(data) else null

    // ---------------------------------------------------------------- format 0: JSON record

    fun parseJsonReport(data: ByteArray): Record? {
        val json = JsonParser.parseString(data.toString(Charsets.UTF_8))
        if (!json.isJsonObject) return null
        val o = json.asJsonObject
        val r = Record()
        r.sportId = o.str("sportId")
        r.sportType = o.int("sportType")
        r.sportName = o.str("sportName")
        r.startTime = o.long("startTime")
        r.endTime = o.long("endTime")
        r.totalTime = o.int("totalTime")
        r.totalDistance = o.int("totalDistance")
        r.totalCalories = o.int("totalCalories")
        r.totalSteps = o.int("totalSteps")
        r.totalHeight = o.int("totalHeight")
        r.avgHeartRate = o.int("avgHeartRate")
        r.avgPace = o.int("avgSpeed")
        r.bestPace = o.int("maxSpeed")
        r.avgCadence = o.int("avgFrequency")
        r.timeZone = o.str("timeZone")
        o.str("extra")?.let { extra ->
            try {
                val e = JsonParser.parseString(extra)
                if (e.isJsonObject) r.maxHeartRate = e.asJsonObject.int("maxHeartRate")
            } catch (_: Exception) {
            }
        }
        // The W301GB sends one JSON file ("sportJson_<id>.txt") with the series inline, every 3 s:
        // detailData {timeStamp, pace s/km, heartRate, frequency (cadence), elevation dm, state (1 = paused),
        // distance m in the interval, stamina}; gpsData {timeStamp, latitude, longitude, speed km/h, state}.
        o.get("detailData")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { item ->
            if (!item.isJsonObject) return@forEach
            val d = item.asJsonObject
            r.samples.add(
                Sample(
                    timestamp = d.long("timeStamp"),
                    pace = d.int("pace").takeIf { it > 0 },
                    heartRate = d.int("heartRate").takeIf { it > 0 },
                    cadence = d.int("frequency").takeIf { it > 0 },
                    distance = d.int("distance"),
                    elevation = d.get("elevation")?.takeIf { it.isJsonPrimitive }?.asInt,
                    state = d.int("state"),
                )
            )
        }
        o.get("gpsData")?.takeIf { it.isJsonArray }?.asJsonArray?.forEach { item ->
            if (!item.isJsonObject) return@forEach
            val g = item.asJsonObject
            val lat = g.get("latitude")?.takeIf { it.isJsonPrimitive }?.asDouble ?: return@forEach
            val lon = g.get("longitude")?.takeIf { it.isJsonPrimitive }?.asDouble ?: return@forEach
            r.gps.add(GpsPoint(g.long("timeStamp"), lat, lon, g.int("speed"), g.int("state")))
        }
        return r
    }

    private fun JsonObject.str(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.long(key: String): Long = get(key)?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L
    private fun JsonObject.int(key: String): Int = get(key)?.takeIf { it.isJsonPrimitive }?.asInt ?: 0

    // ---------------------------------------------------------------- sport types

    /** The watch's sport types to Gadgetbridge kinds. */
    fun activityKind(sportType: Int): ActivityKind = when (sportType) {
        1, 54, 57 -> ActivityKind.OUTDOOR_WALKING
        2, 11, 13, 15, 17, 22, 53, 58 -> ActivityKind.OUTDOOR_RUNNING
        3 -> ActivityKind.OUTDOOR_CYCLING
        5 -> ActivityKind.STAIRS
        7 -> ActivityKind.POOL_SWIM
        8 -> ActivityKind.GOLF
        9, 20, 23, 35 -> ActivityKind.FREE_TRAINING
        10, 14, 16, 18 -> ActivityKind.INDOOR_RUNNING
        12, 56 -> ActivityKind.YOGA
        19 -> ActivityKind.INDOOR_WALKING
        21 -> ActivityKind.TREADMILL
        31 -> ActivityKind.BADMINTON
        32 -> ActivityKind.ELLIPTICAL_TRAINER
        33 -> ActivityKind.ROWING_MACHINE
        34 -> ActivityKind.INDOOR_CYCLING
        36 -> ActivityKind.MOUNTAINEERING
        37 -> ActivityKind.CROSS_COUNTRY_RUNNING
        201, 211 -> ActivityKind.STRENGTH_TRAINING
        215 -> ActivityKind.BOXING
        311 -> ActivityKind.PILATES
        in 401..410 -> ActivityKind.DANCE
        604 -> ActivityKind.BASKETBALL
        608 -> ActivityKind.TABLE_TENNIS
        610 -> ActivityKind.TENNIS
        611 -> ActivityKind.SOCCER
        else -> ActivityKind.EXERCISE
    }
}
