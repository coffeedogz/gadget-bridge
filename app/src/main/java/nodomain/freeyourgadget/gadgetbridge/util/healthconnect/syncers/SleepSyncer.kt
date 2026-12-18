/*  Copyright (C) 2025-2026 Gideon Zenz, Thomas Kuehne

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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.SleepSession
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.deleteClientRecordIds
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectStringProvider
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncRunContext
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.isMissingHealthConnectRecordException
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId

private val LOG = LoggerFactory.getLogger(SleepSyncer::class.java)

internal fun sleepSessionClientRecordId(deviceNamespace: String, start: Instant): String =
    clientRecordId(deviceNamespace, RecordType.SLEEP, start.epochSecond.toString())

// Persisted per-night identity. The SleepSessionProvider can re-segment a night's start earlier across syncs, so
// we freeze a clientRecordId on first sight and reuse it for any later time-overlapping detection;
// the HC record then grows in place instead of orphaning the night under a new id.
internal data class SleepSessionRow(
    val clientRecordId: String,
    val startTime: Instant,
    val endTime: Instant
)

internal data class DetectedSleepSession(
    val start: Instant,
    val end: Instant
)

internal data class PlannedSleepRecord(
    val detectedIndex: Int,
    val clientRecordId: String,
    val start: Instant,
    val end: Instant
)

internal data class SleepSyncPlan(
    val planned: List<PlannedSleepRecord>,
    val rows: List<SleepSessionRow>,
    val deletedClientRecordIds: List<String> = emptyList()
)

internal data class SleepSyncResult(
    val statistics: SyncerStatistics,
    val rows: List<SleepSessionRow>
)

internal object SleepSyncer {

    /**
     * Pure decision core (no HC/DB/Android deps, unit-testable): overlap-match each detection to a
     * stored row, freeze/reuse its clientRecordId, grow its span. Only new or grown sessions go into
     * `planned`; an unchanged re-detection keeps its row but is skipped so the look-back re-scan
     * doesn't rewrite the same night to HC each sync.
     */
    internal fun planSleepSessions(
        existingRows: List<SleepSessionRow>,
        detected: List<DetectedSleepSession>,
        mintId: (Instant) -> String
    ): SleepSyncPlan {
        // Providers can expose the same candidate more than once. Stop equal-start detections
        // from minting the same time-based clientRecordId twice; the longest span wins.
        val normalized = linkedMapOf<String, Pair<Int, DetectedSleepSession>>()
        detected.forEachIndexed { originalIndex, session ->
            val clientRecordId = mintId(session.start)
            val existing = normalized[clientRecordId]
            if (existing == null || session.end.isAfter(existing.second.end)) {
                normalized[clientRecordId] = originalIndex to session
            }
        }
        val detections = normalized.values
            .sortedWith(compareBy<Pair<Int, DetectedSleepSession>> { it.second.start }.thenBy { it.second.end })

        val matchedRows = detections.map { (_, detection) ->
            existingRows.indices.filter { rowIndex ->
                overlaps(detection, existingRows[rowIndex])
            }
        }
        val rowUsage = IntArray(existingRows.size) { rowIndex ->
            detections.count { (_, detection) -> overlaps(detection, existingRows[rowIndex]) }
        }

        // Reuse at most one existing identity per detected session. Rows matched by a merge but
        // not selected as the identity become stale deletions.
        val claimedRowByDetection = IntArray(detections.size) { -1 }
        val claimedRows = mutableSetOf<Int>()
        for (detectionIndex in detections.indices) {
            val claimed = matchedRows[detectionIndex]
                .filter { it !in claimedRows }
                .minWithOrNull(
                    compareBy<Int> { rowUsage[it] }
                        .thenBy { existingRows[it].startTime }
                        .thenBy { it }
                )
                ?: continue
            claimedRowByDetection[detectionIndex] = claimed
            claimedRows.add(claimed)
        }

        val planned = ArrayList<PlannedSleepRecord>(detections.size)
        val resultRows = ArrayList<SleepSessionRow>(existingRows.size + detections.size)
        val deletedClientRecordIds = linkedSetOf<String>()

        detections.forEachIndexed { detectionIndex, (originalIndex, detection) ->
            val claimedRowIndex = claimedRowByDetection[detectionIndex]
            if (claimedRowIndex >= 0) {
                val existing = existingRows[claimedRowIndex]
                val clientRecordId = if (isCanonicalClientRecordId(existing.clientRecordId)) {
                    existing.clientRecordId
                } else {
                    mintId(existing.startTime)
                }

                val matchedIds = matchedRows[detectionIndex]
                val subsumedRows = matchedIds.filter { it != claimedRowIndex && it !in claimedRows }
                subsumedRows.forEach { deletedClientRecordIds.add(existingRows[it].clientRecordId) }
                if (clientRecordId != existing.clientRecordId) {
                    deletedClientRecordIds.add(existing.clientRecordId)
                }

                // When an old row is split across multiple detections, narrow it to the piece it
                // now owns. Otherwise preserve growth by taking the union of the prior row(s).
                val start: Instant
                val end: Instant
                if (rowUsage[claimedRowIndex] > 1) {
                    start = detection.start
                    end = detection.end
                } else {
                    val preservedRows = matchedIds
                        .filter { it == claimedRowIndex || it !in claimedRows }
                        .map { existingRows[it] }
                    start = (preservedRows + existing).minOf { it.startTime }
                        .let { rowStart -> if (detection.start.isBefore(rowStart)) detection.start else rowStart }
                    end = (preservedRows + existing).maxOf { it.endTime }
                        .let { rowEnd -> if (detection.end.isAfter(rowEnd)) detection.end else rowEnd }
                }

                val updated = SleepSessionRow(clientRecordId, start, end)
                resultRows.add(updated)
                if (start != existing.startTime ||
                    end != existing.endTime ||
                    clientRecordId != existing.clientRecordId
                ) {
                    planned.add(PlannedSleepRecord(originalIndex, clientRecordId, start, end))
                }
            } else {
                val clientRecordId = mintId(detection.start)
                val added = SleepSessionRow(clientRecordId, detection.start, detection.end)
                resultRows.add(added)
                planned.add(PlannedSleepRecord(originalIndex, clientRecordId, added.startTime, added.endTime))
            }
        }

        val matchedRowIndexes = matchedRows.flatten().toSet()
        existingRows.forEachIndexed { rowIndex, row ->
            if (rowIndex !in matchedRowIndexes) resultRows.add(row)
        }

        return SleepSyncPlan(
            planned = planned,
            rows = resultRows.sortedWith(compareBy<SleepSessionRow> { it.startTime }.thenBy { it.endTime }),
            deletedClientRecordIds = deletedClientRecordIds.toList()
        )
    }

    private fun overlaps(detected: DetectedSleepSession, row: SleepSessionRow): Boolean =
        detected.start.isBefore(row.endTime) && detected.end.isAfter(row.startTime)

    /** Drops rows whose end predates the prune horizon (cursor - look-back): unreachable by any
     *  future scan, so the frozen id is dead weight. */
    internal fun pruneSleepRows(rows: List<SleepSessionRow>, pruneBefore: Instant): List<SleepSessionRow> {
        return rows.filter { it.endTime.isAfter(pruneBefore) }
    }

    internal suspend fun sync(
        slice: SyncSliceContext,
        sleepSessions: List<SleepSession>,
        existingRows: List<SleepSessionRow>,
        stringProvider: HealthConnectStringProvider
    ): SleepSyncResult = sync(
        healthConnectClient = slice.healthConnectClient,
        gbDevice = slice.gbDevice,
        metadata = slice.metadata,
        offset = slice.runContext.zoneId,
        grantedPermissions = slice.grantedPermissions,
        sleepSessions = sleepSessions,
        existingRows = existingRows,
        runContext = slice.runContext,
        stringProvider = stringProvider
    )

    suspend fun sync(
        healthConnectClient: HealthConnectClient,
        gbDevice: GBDevice,
        metadata: Metadata,
        offset: ZoneId,
        grantedPermissions: Set<String>,
        sleepSessions: List<SleepSession>,
        existingRows: List<SleepSessionRow>,
        runContext: SyncRunContext,
        stringProvider: HealthConnectStringProvider
    ): SleepSyncResult {

        val deviceName = gbDevice.aliasOrName

        if (HealthPermission.getWritePermission(SleepSessionRecord::class) !in grantedPermissions) {
            LOG.info("Skipping Sleep sync for device '$deviceName'; SleepSessionRecord permission not granted.")
            return SleepSyncResult(
                SyncerStatistics(
                    recordKind = RecordType.SLEEP,
                    skippedReason = "Missing write permission for SleepSessionRecord"
                ),
                existingRows
            )
        }

        val device = metadata.device
        if (device == null) {
            LOG.warn("Skipping Sleep sync for device '$deviceName'; no Health Connect device metadata.")
            return SleepSyncResult(SyncerStatistics(recordKind = RecordType.SLEEP), existingRows)
        }

        if (sleepSessions.isEmpty()) {
            LOG.info("No sleep sessions found for device '$deviceName'.")
            return SleepSyncResult(SyncerStatistics(recordKind = RecordType.SLEEP), existingRows)
        }

        // No slice-ownership filter: the frozen clientRecordId dedups, so look-back re-discovery
        // upserts the same record instead of duplicating.
        val candidates = sleepSessions.mapNotNull { buildCandidate(it, deviceName) }
        val skippedCount = sleepSessions.size - candidates.size
        if (skippedCount > 0) {
            LOG.info("Skipped $skippedCount sleep session(s) for device '$deviceName' (no valid stages, or invalid timings).")
        }

        if (candidates.isEmpty()) {
            LOG.info("No valid sleep sessions to sync for device '$deviceName'.")
            return SleepSyncResult(
                SyncerStatistics(recordKind = RecordType.SLEEP, recordsSkipped = skippedCount),
                existingRows
            )
        }

        val mintId: (Instant) -> String = { start ->
            sleepSessionClientRecordId(clientRecordNamespace(metadata), start)
        }

        val plan = planSleepSessions(
            existingRows = existingRows,
            detected = candidates.map { it.detected },
            mintId = mintId
        )

        // Version = wall clock so a later run outranks its own earlier write (HC keeps the highest),
        // letting a grown session overwrite the partial it replaces.
        val version = runContext.nextRecordVersion()

        val records = plan.planned.map { p ->
            val candidate = candidates[p.detectedIndex]
            LOG.info("Prepared SleepSessionRecord for device '$deviceName' (Session: ${p.start} to ${p.end}, id=${p.clientRecordId}). Stages: ${candidate.stages.size}")
            SleepSessionRecord(
                startTime = p.start,
                startZoneOffset = offset.rules.getOffset(p.start),
                endTime = p.end,
                endZoneOffset = offset.rules.getOffset(p.end),
                title = stringProvider.getString(
                    nodomain.freeyourgadget.gadgetbridge.R.string.health_connect_sleep_session_title,
                    deviceName
                ),
                notes = stringProvider.getString(
                    nodomain.freeyourgadget.gadgetbridge.R.string.health_connect_sleep_session_notes,
                    deviceName
                ),
                stages = candidate.stages,
                metadata = Metadata.autoRecorded(
                    clientRecordId = p.clientRecordId,
                    clientRecordVersion = version,
                    device = device
                )
            )
        }

        // Insert individually so an invalid record is not mistaken for an accepted sibling. This
        // keeps rejected records out of the persisted identity rows and eligible for a later retry.
        val acceptedClientRecordIds = mutableSetOf<String>()
        var invalidRecords = 0
        for (record in records) {
            val invalidForRecord = runContext.recordWriter.insertRecords(listOf(record), healthConnectClient)
            val clientRecordId = record.metadata.clientRecordId
            if (invalidForRecord == 0 && clientRecordId != null) {
                acceptedClientRecordIds.add(clientRecordId)
            } else {
                invalidRecords += invalidForRecord.coerceAtLeast(1)
            }
        }
        LOG.info("Successfully inserted ${acceptedClientRecordIds.size} SleepSessionRecord(s) for device '$deviceName'; skipped $invalidRecords invalid.")

        var recordsDeleted = 0
        if (invalidRecords == 0 && plan.deletedClientRecordIds.isNotEmpty()) {
            recordsDeleted = deleteClientRecordIds(
                healthConnectClient = healthConnectClient,
                recordClass = SleepSessionRecord::class,
                clientRecordIds = plan.deletedClientRecordIds,
                isMissing = ::isMissingHealthConnectRecordException
            ).size
        }

        // Plain forward cursor: latest end synced this slice, null to hold when nothing synced.
        // Safe to advance past an open night: it re-enters the 24h look-back next run and
        // overlap-matches its frozen id.
        val cursor = plan.planned.maxOfOrNull { it.end }

        val stats = SyncerStatistics(
            recordsSynced = acceptedClientRecordIds.size + recordsDeleted,
            recordsSkipped = skippedCount + invalidRecords,
            recordKind = RecordType.SLEEP,
            checkpoint = cursor
        )

        val persistedRows = LinkedHashMap<String, SleepSessionRow>()
        existingRows.forEach { persistedRows[it.clientRecordId] = it }
        if (invalidRecords == 0) {
            plan.deletedClientRecordIds.forEach(persistedRows::remove)
        }
        plan.planned.forEach { planned ->
            if (planned.clientRecordId in acceptedClientRecordIds) {
                persistedRows[planned.clientRecordId] = SleepSessionRow(
                    planned.clientRecordId,
                    planned.start,
                    planned.end
                )
            }
        }
        return SleepSyncResult(
            stats,
            persistedRows.values.sortedWith(compareBy<SleepSessionRow> { it.startTime }.thenBy { it.endTime })
        )
    }

    private data class SleepCandidate(
        val detected: DetectedSleepSession,
        val stages: List<SleepSessionRecord.Stage>
    )

    private data class MappedSleepStage(
        val startTime: Instant,
        val endTime: Instant,
        val stageType: Int
    )

    /**
     * Maps a sleep session's stage list to Health Connect stages.
     */
    private fun buildCandidate(sleepSession: SleepSession, deviceName: String): SleepCandidate? {
        val sessionBoundaryStart = Instant.ofEpochMilli(sleepSession.startTime)
        val sessionBoundaryEndInclusive = Instant.ofEpochMilli(sleepSession.endTime)

        val mappedStages = sleepSession.stages.mapNotNull { stage ->
            val stageType = mapActivityKindToSleepStage(stage.kind)
            if (stageType == SleepSessionRecord.STAGE_TYPE_UNKNOWN) {
                return@mapNotNull null
            }
            val stageStartTime = Instant.ofEpochMilli(stage.startTime)
            val stageEndTime = Instant.ofEpochMilli(stage.endTime)
            if (!stageEndTime.isAfter(stageStartTime)) {
                LOG.trace(
                    "Skipping zero or negative duration stage for device '{}' at {} (type {}), end {}.",
                    deviceName, stageStartTime, stageType, stageEndTime
                )
                return@mapNotNull null
            }
            MappedSleepStage(stageStartTime, stageEndTime, stageType)
        }.sortedWith(
            compareBy<MappedSleepStage> { it.startTime }
                .thenBy { it.endTime }
        )

        if (mappedStages.isEmpty()) {
            LOG.warn(
                "No valid sleep stages for session ({} to {}) for device '$deviceName'. Skipping this session.",
                sessionBoundaryStart,
                sessionBoundaryEndInclusive
            )
            return null
        }

        val stages = mappedStages.mapIndexedNotNull { index, stage ->
            val nextStageStart = mappedStages.getOrNull(index + 1)?.startTime
            val effectiveEnd = if (nextStageStart != null && nextStageStart.isBefore(stage.endTime)) {
                nextStageStart
            } else {
                stage.endTime
            }
            if (!effectiveEnd.isAfter(stage.startTime)) {
                return@mapIndexedNotNull null
            }
            SleepSessionRecord.Stage(stage.startTime, effectiveEnd, stage.stageType)
        }

        val recordFinalStartTime = stages.minOf { it.startTime }
        val recordFinalEndTime = stages.maxOf { it.endTime }

        if (!recordFinalEndTime.isAfter(recordFinalStartTime)) {
            LOG.warn("Skipping sleep session for device '$deviceName' due to invalid overall stage timings after processing (End: $recordFinalEndTime, Start: $recordFinalStartTime). Stages: ${stages.size}")
            return null
        }

        return SleepCandidate(DetectedSleepSession(recordFinalStartTime, recordFinalEndTime), stages)
    }

    private fun mapActivityKindToSleepStage(activityKind: ActivityKind): Int {
        return when (activityKind) {
            ActivityKind.DEEP_SLEEP -> SleepSessionRecord.STAGE_TYPE_DEEP
            ActivityKind.LIGHT_SLEEP -> SleepSessionRecord.STAGE_TYPE_LIGHT
            ActivityKind.REM_SLEEP -> SleepSessionRecord.STAGE_TYPE_REM
            ActivityKind.AWAKE_SLEEP -> SleepSessionRecord.STAGE_TYPE_AWAKE
            ActivityKind.SLEEP_ANY -> SleepSessionRecord.STAGE_TYPE_SLEEPING
            else -> SleepSessionRecord.STAGE_TYPE_UNKNOWN
        }
    }
}
