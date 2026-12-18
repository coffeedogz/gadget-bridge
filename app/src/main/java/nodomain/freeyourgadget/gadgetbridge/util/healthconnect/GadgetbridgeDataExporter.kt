package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.FileUtils
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

internal object GadgetbridgeDataExporter {
    suspend fun export(gbDevice: GBDevice, startInstant: Instant, endInstant: Instant): File {
        val zoneId = ZoneId.systemDefault()
        return GadgetbridgeDataExportService(
            source = GadgetbridgeDataExportRepository(),
            clock = Clock.system(zoneId),
            outputDirectory = FileUtils::getExternalFilesDir
        ).export(gbDevice, startInstant, endInstant)
    }
}

