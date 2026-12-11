/*  Copyright (C) 2026 Toby Murray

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.una

import nodomain.freeyourgadget.gadgetbridge.devices.una.UnaWorkoutParser
import nodomain.freeyourgadget.gadgetbridge.devices.una.UnaWorkoutSummaryResolver
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryParser
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.FitFile
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.RecordData
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitRecord
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.messages.FitSession
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Date

/** A workout and its original FIT payload, retained for track loading and lossless sharing. */
internal class UnaWorkoutFile private constructor(
    private val bytes: ByteArray,
    private val messages: List<RecordData>,
    val startTimestamp: Long,
    private val endTimestamp: Long,
    private val summaryStartTimestamp: Long,
) {
    fun findOrCreateSummary(session: DaoSession, device: GBDevice): BaseActivitySummary =
        ActivitySummaryParser.findBaseActivitySummary(session, device, summaryStartTimestamp)
            // Older imports used the first record, which can be later than the session start.
            ?: ActivitySummaryParser.findBaseActivitySummary(session, device, startTimestamp)
            ?: ActivitySummaryParser.findOrCreateBaseActivitySummary(session, device, summaryStartTimestamp)

    fun saveToSummary(
        summary: BaseActivitySummary,
        kind: ActivityKind,
        directory: File,
        parser: UnaWorkoutParser,
    ) {
        // Keep the legacy filename when correcting the summary's start time. The directory is
        // device-specific, and neither the directory nor filename trusts a watch-supplied path.
        val file = File(directory, "una-workout-$startTimestamp.fit")
        val candidate = BaseActivitySummary().apply {
            startTime = Date(startTimestamp * 1000L)
            endTime = Date(endTimestamp * 1000L)
            activityKind = kind.code
            name = summary.name
        }
        parser.reset()
        messages.forEach { parser.handleRecord(it) }
        parser.updateSummary(candidate)

        // Publish only a complete file. In particular, a failed retry must not truncate a
        // previous download that the database already references.
        val temporary = File.createTempFile(file.name, ".tmp", directory)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            if (!temporary.renameTo(file)) {
                throw IOException("Could not replace workout FIT file: $file")
            }
        } finally {
            temporary.delete()
        }

        summary.startTime = candidate.startTime
        summary.endTime = candidate.endTime
        summary.activityKind = candidate.activityKind
        summary.name = candidate.name
        summary.rawDetailsPath = file.absolutePath
        summary.summaryData = candidate.summaryData
    }

    companion object {
        fun parse(bytes: ByteArray): UnaWorkoutFile? {
            val messages = FitFile.parseIncoming(bytes).records
            val timestamps = messages.filterIsInstance<FitRecord>().mapNotNull { it.computedTimestamp }
            val session = messages.filterIsInstance<FitSession>().firstOrNull()
            val start = timestamps.minOrNull() ?: session?.startTime ?: return null
            val end = timestamps.maxOrNull() ?: session?.timestamp ?: start
            val resolved = UnaWorkoutSummaryResolver.resolve(messages, session, ActivityKind.ACTIVITY, start * 1000, end * 1000)!!
            return UnaWorkoutFile(bytes, messages, start, end, resolved.startTimeMillis() / 1000)
        }
    }
}
