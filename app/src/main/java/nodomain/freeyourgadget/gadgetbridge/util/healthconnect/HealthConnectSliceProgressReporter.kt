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

import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.R
import org.slf4j.LoggerFactory

internal class HealthConnectSliceProgressReporter(
    private val statusReporter: HealthConnectSyncStatusReporter,
    private val deviceName: String,
    private val stringProvider: HealthConnectStringProvider,
    private val runContext: SyncRunContext
) : SliceProgressEventSink {
    private val log = LoggerFactory.getLogger(HealthConnectSliceProgressReporter::class.java)

    override suspend fun emit(event: SliceProgressEvent) {
        try {
            when (event) {
                is SliceProgressEvent.Started -> {
                    // Lookback-only checks use a one-nanosecond synthetic upper bound to force one
                    // slice. Do not expose that implementation detail in user-facing status text.
                    val displayEnd = if (event.window.end == event.window.start.plusNanos(1)) {
                        event.window.start
                    } else {
                        event.window.end
                    }
                    statusReporter.report(
                        HealthConnectSyncMessageFormatter.formatSliceMessage(
                            stringProvider = stringProvider,
                            deviceName = deviceName,
                            dataType = event.dataType.name,
                            start = event.window.start,
                            end = displayEnd,
                            zoneId = runContext.zoneId
                        ),
                        true
                    )
                }

                is SliceProgressEvent.Failed -> statusReporter.report(
                    stringProvider.getString(
                        R.string.health_connect_sync_error_for_device,
                        deviceName,
                        event.dataType.name,
                        event.cause.message ?: ""
                    ),
                    false
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Failed to report Health Connect slice progress; continuing synchronization.", e)
        }
    }
}
