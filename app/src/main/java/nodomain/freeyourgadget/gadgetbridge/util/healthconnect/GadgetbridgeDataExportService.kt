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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import org.slf4j.LoggerFactory
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

internal class GadgetbridgeDataExportService(
    private val source: GadgetbridgeDataExportSource,
    private val clock: Clock,
    private val outputDirectory: () -> File
) {
    private val log = LoggerFactory.getLogger(GadgetbridgeDataExportService::class.java)

    suspend fun export(gbDevice: GBDevice, startInstant: Instant, endInstant: Instant): File =
        withContext(Dispatchers.IO) {
            val exportTime = clock.instant()
            log.info(
                "[HC_SYNC] Export starting for device '{}', range {} to {}",
                gbDevice.aliasOrName,
                startInstant,
                endInstant
            )
            val result = GadgetbridgeDataExportSerializer.document(
                device = gbDevice,
                startInstant = startInstant,
                endInstant = endInstant,
                data = source.readData(gbDevice, startInstant, endInstant),
                exportTime = exportTime
            )

            val timestamp = ZonedDateTime.ofInstant(exportTime, clock.zone).format(DATE_FORMATTER)
            val directory = outputDirectory().canonicalFile
            val maxAliasLength = (
                MAX_FILENAME_BYTES -
                    FILENAME_PREFIX.length -
                    1 -
                    timestamp.length -
                    FILENAME_SUFFIX.length
                ).coerceAtLeast(0)
            val safeAlias = gbDevice.aliasOrName
                .replace(UNSAFE_FILENAME_CHARACTERS, "_")
                .take(maxAliasLength)
            val fileName = "$FILENAME_PREFIX${safeAlias}_$timestamp$FILENAME_SUFFIX"
            val outFile = File(directory, fileName).canonicalFile
            check(outFile.parentFile == directory) { "Export file must remain inside the output directory" }
            outFile.writeText(result.toString(2))
            log.info("[HC_SYNC] Export complete: {}", outFile.absolutePath)
            outFile
        }

    private companion object {
        const val MAX_FILENAME_BYTES = 255
        const val FILENAME_PREFIX = "gb_export_"
        const val FILENAME_SUFFIX = ".json"
        val DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
        val UNSAFE_FILENAME_CHARACTERS: Regex = Regex("[^A-Za-z0-9_-]")
    }
}
