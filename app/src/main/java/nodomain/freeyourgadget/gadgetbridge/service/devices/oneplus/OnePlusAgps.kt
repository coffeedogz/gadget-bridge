/*  Copyright (C) 2026 sbutnari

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

import nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus.OnePlusProtocol.Proto

/**
 * GPS assist (service 25). The watch's GNSS chip is an Airoha AG3335; it asks for one kind of Airoha EPO
 * (predicted orbit) file at a time, about once an hour while it has none:
 * `25.5 AGPSRequest {1 model "AG3335", 2 format "$GL", 3 combo, 6 time unit 3600}`.
 *
 * The OnePlus app answers `25.6 AGPSFileInfo {1 result, 2 total size, 5 repeated AGPSFile {1 name, 2 size}, 6 combo}`
 * and 300 ms later sends each file over file transfer with uri `agps-uri-<resource type>` and service id 25. Once
 * all files went through, the old OnePlus Health 2.7.5 (`AGPSMsgProcessor`) sends an empty `25.7` ("send complete");
 * OHealth 5.0.11 (`AGPSRepositoryKt`, `AGPSTransferTask`) no longer does. Without it the watch took the file but asked
 * again 5 minutes later. The watch may report the outcome with `25.8`.
 *
 * The files come from a folder the user picks. Which file goes with which combo is matched by name, after the Airoha
 * EPO names that Gadgetbridge's Zepp OS support also uses (`EPO_GR_3.DAT`, `EPO_BDS_3.DAT`, `EPO_GAL_7.DAT`); the
 * names the OnePlus server uses are not known. The folder may also hold a Zepp OS EPO zip with the same three files
 * (the AGPS Helper app and huami-token fetch it with a Zepp account).
 *
 * Zepp's files are MediaTek's public EPO files (compared on 2026-12-10): `EPO_BDS_3.DAT` and `EPO_GAL_7.DAT` are
 * byte-identical, and Zepp's `EPO_GR_3.DAT` is MediaTek's `EPO_GR_3_1.DAT` (days 1-3) followed by `EPO_GR_3_2.DAT`
 * (days 4-6). If the user turns it on, a missing or day-old file is first downloaded into the folder, from MediaTek's
 * public server (no account, updated daily), joined the same way, or from an address the user gives. The watch
 * accepts these files (25.8 status 1); whether they shorten its time to a GPS fix is not established yet.
 */
object OnePlusAgps {
    const val SERVICE = OnePlusProtocol.SERVICE_LOCATION
    const val CMD_REQUEST = 5
    const val CMD_INFO = 6
    const val CMD_COMPLETE = 7
    const val CMD_RESULT = 8

    const val COMBO_GPS_GLONASS = 9L
    const val COMBO_BEIDOU = 2L
    const val COMBO_GALILEO = 4L

    private const val RESULT_OK = 100000
    private const val RESULT_FAILED = 100001

    /** Delay between the file list (25.6) and the first file, as in the OnePlus app. */
    const val SEND_DELAY_MS = 300L

    class Request(val model: String?, val format: String?, val combo: Long)

    fun parseRequest(body: ByteArray): Request {
        val f = Proto.decode(body)
        return Request(Proto.string(f, 1), Proto.string(f, 2), Proto.long(f, 3) ?: 0L)
    }

    /** The OnePlus app's server resource type for a combo (`a.d()` in OHealth); also part of the transfer uri. */
    fun resourceType(combo: Long): Long = when (combo) {
        COMBO_BEIDOU -> 5
        COMBO_GALILEO -> 6
        COMBO_GPS_GLONASS -> 4
        else -> combo
    }

    fun uri(combo: Long): String = "agps-uri-${resourceType(combo)}"

    /** Readable name of a combo, for logs and messages. */
    fun label(combo: Long): String = when (combo) {
        COMBO_GPS_GLONASS -> "GPS+GLONASS"
        COMBO_BEIDOU -> "BeiDou"
        COMBO_GALILEO -> "Galileo"
        else -> "type $combo"
    }

    /**
     * Whether a file name belongs to a combo: `EPO_GR_*.DAT` (GPS+GLONASS), `EPO_BDS_*.DAT`, `EPO_GAL_*.DAT`,
     * any case. Other combos have no known file.
     */
    fun matches(combo: Long, fileName: String): Boolean {
        val name = fileName.uppercase()
        if (!name.startsWith("EPO_") || !name.endsWith(".DAT")) return false
        val kind = name.removePrefix("EPO_").substringBefore('_').substringBefore('.')
        return when (combo) {
            COMBO_GPS_GLONASS -> kind == "GR"
            COMBO_BEIDOU -> kind == "BDS"
            COMBO_GALILEO -> kind == "GAL"
            else -> false
        }
    }

    /** The name a combo's file gets in the folder. */
    fun localName(combo: Long): String? = when (combo) {
        COMBO_GPS_GLONASS -> "EPO_GR_3.DAT"
        COMBO_BEIDOU -> "EPO_BDS_3.DAT"
        COMBO_GALILEO -> "EPO_GAL_7.DAT"
        else -> null
    }

    /**
     * The files that make up a combo's file on the download server. MediaTek splits GPS+GLONASS in two 3-day files,
     * joined with [joinParts]; a custom server serves the folder names.
     */
    fun remoteNames(combo: Long, mediatek: Boolean): List<String> =
        if (mediatek && combo == COMBO_GPS_GLONASS) listOf("EPO_GR_3_1.DAT", "EPO_GR_3_2.DAT")
        else listOfNotNull(localName(combo))

    /**
     * Joins MediaTek's GPS+GLONASS parts into one 6-day file, as in Zepp's zip. A second part that does not start
     * where the first ends (3 days, in whole records) is left out, so the first 3 days are still sent.
     */
    fun joinParts(combo: Long, parts: List<ByteArray>): ByteArray {
        val first = parts.firstOrNull() ?: return ByteArray(0)
        if (combo != COMBO_GPS_GLONASS || parts.size < 2) return first
        val second = parts[1]
        val follows = first.size % EPO_RECORD == 0 && second.size % EPO_RECORD == 0 && second.size >= 3 &&
            gpsStart(second) == gpsStart(first) + 3 * 86400
        return if (follows) first + second else first
    }

    const val MEDIATEK_BASE = "https://wepodownload.mediatek.com/"

    /** The file of [combo] in a zip (a Zepp OS EPO zip): the first entry whose file name [matches]. */
    fun fromZip(combo: Long, zip: java.io.InputStream): Pair<String, ByteArray>? {
        java.util.zip.ZipInputStream(zip).use { z ->
            while (true) {
                val entry = z.nextEntry ?: return null
                val name = entry.name.substringAfterLast('/')
                if (!entry.isDirectory && matches(combo, name)) return name to z.readBytes()
            }
        }
    }

    private const val GPS_EPOCH = 315964800L // 1980-01-06 UTC
    private const val EPO_RECORD = 72

    /**
     * Whether downloaded data looks like an EPO file, so an error page is never saved or sent. A GPS+GLONASS file is
     * made of 72-byte records whose first 3 bytes are the hours since the GPS epoch; its first record must lie
     * between four days before and one day after [nowSeconds]. The BeiDou and Galileo layout is not known, so those
     * only need a minimum size and must not start like a text page.
     */
    fun isPlausible(combo: Long, data: ByteArray, nowSeconds: Long): Boolean {
        if (data.size < 1024) return false
        val first = data[0].toInt().toChar()
        if (first == '<' || first == '{') return false
        if (combo != COMBO_GPS_GLONASS) return true
        if (data.size % EPO_RECORD != 0) return false
        val start = gpsStart(data)
        return start in nowSeconds - 4 * 86400..nowSeconds + 86400
    }

    /** Start of a GPS+GLONASS EPO file, in Unix seconds (leap seconds ignored). */
    fun gpsStart(data: ByteArray): Long {
        val hours = (data[0].toLong() and 0xff) or ((data[1].toLong() and 0xff) shl 8) or ((data[2].toLong() and 0xff) shl 16)
        return GPS_EPOCH + hours * 3600
    }

    /** 25.6 with the files that follow: result ok, total size, one entry per file, combo. */
    fun fileInfo(combo: Long, files: List<Pair<String, Int>>): ByteArray {
        val fields = ArrayList<Pair<Int, Any>>()
        fields.add(1 to RESULT_OK)
        fields.add(2 to files.sumOf { it.second })
        for ((name, size) in files) fields.add(5 to Proto.encode(1 to name, 2 to size))
        fields.add(6 to combo)
        return Proto.encode(*fields.toTypedArray())
    }

    /** 25.6 without files: the watch falls back to a normal GPS fix. */
    fun unavailable(combo: Long): ByteArray = Proto.encode(1 to RESULT_FAILED, 6 to combo)
}
