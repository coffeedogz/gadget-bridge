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

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.Instant

internal class HealthConnectSliceSyncLoop {
    private val log = LoggerFactory.getLogger(HealthConnectSliceSyncLoop::class.java)

    internal suspend fun run(
        execution: SyncDataTypeContext,
        rangeStart: Instant,
        rangeEnd: Instant,
        checkpointProgress: SyncCheckpointProgress,
        eventSink: SliceProgressEventSink,
        replayLookback: Boolean = false,
        initialStartExclusive: Instant = rangeStart
    ): DataTypeRunOutcome {
        var currentSliceStart = rangeStart
        var checkpoint = checkpointProgress.cursor
        var failure: Throwable? = null
        var applyLookback = replayLookback

        while (true) {
            currentCoroutineContext().ensureActive()
            val sliceWindow = HealthConnectSyncProgress.nextSliceWindow(
                start = currentSliceStart,
                end = rangeEnd,
                sliceDuration = Duration.ofDays(1)
            ) ?: break
            val sliceEnd = sliceWindow.end
            val queryStart = (if (applyLookback) {
                currentSliceStart.minusSeconds(execution.handler.queryLookBackSeconds)
            } else {
                currentSliceStart
            })
                .coerceAtLeast(HealthConnectSyncRange.MIN_VALID_SAMPLE_INSTANT)
                .coerceAtLeast(initialStartExclusive)
            val queryEnd = sliceEnd.plusSeconds(execution.handler.queryLookForwardSeconds)

            log.info(
                "{} Processing slice for {}({}): {} to {}",
                HC_SYNC_TAG,
                execution.device.aliasOrName,
                execution.dataType.name,
                currentSliceStart,
                sliceEnd
            )
            eventSink.emit(
                SliceProgressEvent.Started(
                    deviceAddress = execution.device.address,
                    dataType = execution.dataType,
                    window = sliceWindow
                )
            )

            try {
                val sliceContext = execution.toSliceContext(currentSliceStart, sliceEnd)
                val dispatchResult = execution.session.sync(
                    SyncSliceRequest(
                        slice = sliceContext,
                        queryStart = queryStart,
                        queryEnd = queryEnd,
                        initialStartExclusive = initialStartExclusive
                    )
                )
                val sliceResult = dispatchResult.toSliceResult(checkpoint)
                if (failure == null) failure = dispatchResult.failure

                val previousCheckpoint = checkpoint
                checkpoint = sliceResult.checkpoint.cursor
                checkpointProgress.recordCompletedSlice(sliceResult)
                if (checkpoint == previousCheckpoint && sliceResult.recordsSyncedByCategory.values.sum() == 0) {
                    log.debug(
                        "{} Holding sync state for {}({}) at {} (no records synced in slice {} to {})",
                        HC_SYNC_TAG,
                        execution.device.aliasOrName,
                        execution.dataType.name,
                        checkpoint,
                        currentSliceStart,
                        sliceEnd
                    )
                }
                if (dispatchResult.hasUnresolvedComponents) {
                    val cause = requireNotNull(dispatchResult.failure)
                    eventSink.emit(
                        SliceProgressEvent.Failed(
                            deviceAddress = execution.device.address,
                            dataType = execution.dataType,
                            window = sliceWindow,
                            cause = cause
                        )
                    )
                    break
                }
                currentSliceStart = sliceEnd
                applyLookback = false
            } catch (e: SyncException) {
                log.warn(
                    "Failed to process slice for {}({}) from {} to {}. Will not process further slices for this data type in this run. Reason: {}",
                    execution.device.aliasOrName,
                    execution.dataType.name,
                    currentSliceStart,
                    sliceEnd,
                    e.message
                )
                failure = e
                eventSink.emit(
                    SliceProgressEvent.Failed(
                        deviceAddress = execution.device.address,
                        dataType = execution.dataType,
                        window = sliceWindow,
                        cause = e
                    )
                )
                break
            }
        }

        return DataTypeRunOutcome(
            recordsByCategory = checkpointProgress.recordsByCategory,
            recordsSkipped = checkpointProgress.recordsSkipped,
            checkpoint = checkpoint,
            failure = failure
        )
    }
}
