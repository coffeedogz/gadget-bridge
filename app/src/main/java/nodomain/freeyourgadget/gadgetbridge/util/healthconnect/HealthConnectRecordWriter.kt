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

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nodomain.freeyourgadget.gadgetbridge.R
import org.slf4j.LoggerFactory
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.time.Duration.Companion.milliseconds

/** Applies the shared batch limit and retry policy to all Health Connect record writes. */
internal class HealthConnectRecordWriter(
    private val stringProvider: HealthConnectStringProvider,
    private val retryDelay: suspend (Long) -> Unit = { delay(it.milliseconds) }
) : RecordWriter {
    private val LOG = LoggerFactory.getLogger(HealthConnectRecordWriter::class.java)
    private val rateLimiter = AdaptiveRateLimiter()

    override suspend fun insertRecords(records: List<Record>, healthConnectClient: HealthConnectClient): Int =
        insertRouteAwareInChunks(deduplicateClientRecords(records), CHUNK_SIZE) { chunk ->
            insertRecordChunk(chunk, healthConnectClient)
        }

    private suspend fun insertRecordChunk(records: List<Record>, healthConnectClient: HealthConnectClient): Int {
        if (records.isEmpty()) return 0

        var currentRecords = records
        var lastException: Exception?
        var ordinaryRetries = 0
        val recoveryStates = mutableMapOf<Int, RouteRecoveryState>()
        val cancellationJob = currentCoroutineContext()[Job]
        val checkCancellation: () -> Unit = {
            if (cancellationJob != null) cancellationJob.ensureActive()
        }

        while (true) {
            checkCancellation()
            try {
                rateLimiter.acquire(retryDelay)
                healthConnectClient.insertRecords(currentRecords)
                rateLimiter.success()
                LOG.debug("Successfully inserted {} records into Health Connect.", currentRecords.size)
                return 0
            } catch (e: SecurityException) {
                LOG.error("Permission error while inserting records. Aborting sync.", e)
                throw SyncException(
                    kind = SyncFailureKind.PERMISSION_DENIED, message = stringProvider.getString(
                        R.string.health_connect_permission_denied, e.localizedMessage ?: ""
                    ), cause = e
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastException = e
                val recovered = recoverOversizedRoute(
                    currentRecords,
                    e,
                    recoveryStates,
                    checkCancellation
                )
                if (recovered != null) {
                    currentRecords = recovered
                    continue
                }

                if (isHealthConnectInvalidRecordFailure(e)) {
                    if (currentRecords.size == 1) {
                        LOG.warn("Skipping invalid Health Connect record: {}", currentRecords.single(), e)
                        return 1
                    }
                    val middle = currentRecords.size / 2
                    LOG.warn(
                        "Health Connect rejected a chunk of {} records as invalid; isolating the invalid record(s).",
                        currentRecords.size,
                        e
                    )
                    return insertRecordChunk(currentRecords.subList(0, middle), healthConnectClient) +
                        insertRecordChunk(currentRecords.subList(middle, currentRecords.size), healthConnectClient)
                }

                rateLimiter.rateLimited()
                if (ordinaryRetries < MAX_RETRIES) {
                    LOG.warn(
                        "Caught exception while inserting records. Retrying (Attempt ${ordinaryRetries + 1}/$MAX_RETRIES)",
                        e
                    )
                    ordinaryRetries++
                } else {
                    break
                }
            }
        }

        throw SyncException(
            kind = SyncFailureKind.WRITE_REJECTED, message = stringProvider.getString(
                R.string.health_connect_sync_failed_retries, lastException.localizedMessage ?: ""
            ), cause = lastException
        )
    }

    companion object {
        internal const val CHUNK_SIZE = 200
        private val ROUTE_LOG = LoggerFactory.getLogger(HealthConnectRecordWriter::class.java)
        private const val MAX_RETRIES = 5
        private const val MAX_SIMPLIFIED_CANDIDATES = 2
        private const val ROUTE_SIZE_HEADROOM = 0.85
        private val RECORD_SIZE_REGEX = Regex("single record size limit:\\s*(\\d+),\\s*was:\\s*(\\d+)")

        private data class RouteRecoveryState(
            var simplifiedCandidates: Int = 0, var routeLessFallbackUsed: Boolean = false
        )

        /** Keeps one version per record class and client ID; equal-version ties keep first input. */
        internal fun deduplicateClientRecords(records: List<Record>): List<Record> {
            val result = ArrayList<Record>(records.size)
            val indexesByIdentity = mutableMapOf<Pair<Class<out Record>, String>, Int>()

            records.forEach { record ->
                val clientRecordId = record.metadata.clientRecordId
                if (clientRecordId == null) {
                    result.add(record)
                    return@forEach
                }

                val identity = record.javaClass to clientRecordId
                val existingIndex = indexesByIdentity[identity]
                if (existingIndex == null) {
                    indexesByIdentity[identity] = result.size
                    result.add(record)
                } else {
                    val existing = result[existingIndex]
                    val existingVersion = existing.metadata.clientRecordVersion
                    val candidateVersion = record.metadata.clientRecordVersion
                    if (candidateVersion > existingVersion) {
                        result[existingIndex] = record
                    }
                }
            }

            return result
        }

        internal suspend fun insertRouteAwareInChunks(
            records: List<Record>,
            chunkSize: Int,
            insertChunk: suspend (List<Record>) -> Int
        ): Int {
            require(chunkSize > 0) { "Chunk size must be positive" }
            val chunk = ArrayList<Record>(chunkSize)
            var skipped = 0

            suspend fun flushChunk() {
                if (chunk.isNotEmpty()) {
                    skipped += insertChunk(chunk.toList())
                    chunk.clear()
                }
            }

            for (record in records) {
                val hasRoute = record is ExerciseSessionRecord && record.exerciseRouteResult is ExerciseRouteResult.Data
                if (hasRoute) {
                    flushChunk()
                    skipped += insertChunk(listOf(record))
                } else {
                    chunk.add(record)
                    if (chunk.size == chunkSize) flushChunk()
                }
            }
            flushChunk()
            return skipped
        }

        /** Rebuilds route-bearing sessions after a recognized size error. */
        private fun recoverOversizedRoute(
            records: List<Record>,
            e: Exception,
            recoveryStates: MutableMap<Int, RouteRecoveryState>,
            checkCancellation: () -> Unit = {}
        ): List<Record>? {
            val match = generateSequence(e as Throwable) { it.cause }
                .mapNotNull { RECORD_SIZE_REGEX.find(it.message.orEmpty()) }
                .firstOrNull() ?: return null
            val limit = match.groupValues[1].toLongOrNull() ?: return null
            val actualSize = match.groupValues[2].toLongOrNull() ?: return null
            if (limit !in 1..<actualSize) return null

            var transformedAny = false
            val result = records.mapIndexed { index, record ->
                checkCancellation()
                if (record !is ExerciseSessionRecord) return@mapIndexed record
                val route =
                    (record.exerciseRouteResult as? ExerciseRouteResult.Data)?.exerciseRoute ?: return@mapIndexed record
                val points = route.route
                val state = recoveryStates.getOrPut(index) { RouteRecoveryState() }
                if (state.routeLessFallbackUsed) return@mapIndexed record

                val budget = if (state.simplifiedCandidates < MAX_SIMPLIFIED_CANDIDATES) {
                    estimateRoutePointBudget(points.size, limit, actualSize)
                } else null
                val simplified = budget?.let {
                    ExerciseRouteSimplifier.simplify(points, it, checkCancellation)
                }
                if (simplified != null && simplified.size < points.size) {
                    state.simplifiedCandidates++
                    transformedAny = true
                    ROUTE_LOG.warn(
                        "$HC_SYNC_TAG ExerciseSessionRecord route too large ({} bytes > {} limit); simplified route from {} to {} points and retrying.",
                        actualSize,
                        limit,
                        points.size,
                        simplified.size
                    )
                    rebuildSession(record, ExerciseRoute(simplified))
                } else {
                    state.routeLessFallbackUsed = true
                    transformedAny = true
                    ROUTE_LOG.warn(
                        "$HC_SYNC_TAG ExerciseSessionRecord route remains too large ({} bytes > {} limit); retrying without its {} route points.",
                        actualSize,
                        limit,
                        points.size
                    )
                    rebuildSession(record, null)
                }
            }
            return if (transformedAny) result else null
        }

        /** Error-derived budget with conservative headroom; record overhead makes it heuristic. */
        internal fun estimateRoutePointBudget(numberOfPoints: Int, limit: Long, actualSize: Long): Int {
            require(numberOfPoints >= 0) { "Route point count cannot be negative" }
            require(limit > 0) { "Record size limit must be positive" }
            require(actualSize > 0) { "Actual record size must be positive" }
            if (numberOfPoints <= 2) return numberOfPoints

            val estimate =
                floor(numberOfPoints * ROUTE_SIZE_HEADROOM * limit.toDouble() / actualSize.toDouble()).toInt()
            return estimate.coerceAtLeast(2).coerceAtMost(numberOfPoints - 1)
        }

        /** Useful for focused tests; the writer uses the stateful version above. */
        internal fun shrinkOversizedRoute(records: List<Record>, e: Exception): List<Record>? =
            recoverOversizedRoute(records, e, mutableMapOf())

        private fun rebuildSession(record: ExerciseSessionRecord, route: ExerciseRoute?): ExerciseSessionRecord =
            ExerciseSessionRecord(
                startTime = record.startTime,
                startZoneOffset = record.startZoneOffset,
                endTime = record.endTime,
                endZoneOffset = record.endZoneOffset,
                exerciseType = record.exerciseType,
                title = record.title,
                notes = record.notes,
                segments = record.segments,
                laps = record.laps,
                exerciseRoute = route,
                plannedExerciseSessionId = record.plannedExerciseSessionId,
                metadata = record.metadata
            )
    }
}

/** Paces all writes and adapts the interval when Health Connect reports quota exhaustion. */
internal class AdaptiveRateLimiter(
    private val nowMs: () -> Long = { System.nanoTime() / NANOS_PER_MILLISECOND }
) {
    private var targetRatePerSecond = INITIAL_RATE_PER_SECOND
    @Volatile
    var intervalMs: Long = intervalForRate(targetRatePerSecond)
        private set
    private var nextPermitAtMs: Long? = null
    private var successesSinceAdjustment = 0
    private val mutex = Mutex()

    suspend fun acquire(wait: suspend (Long) -> Unit) {
        val waitMs = mutex.withLock {
            val now = nowMs()
            val nextPermit = nextPermitAtMs
            val waitMs = if (nextPermit == null) 0L else (nextPermit - now).coerceAtLeast(0)
            nextPermitAtMs = maxOf(now, nextPermit ?: now) + intervalMs
            waitMs
        }
        if (waitMs > 0) wait(waitMs)
    }

    suspend fun rateLimited() {
        mutex.withLock {
            targetRatePerSecond = (targetRatePerSecond * MULTIPLICATIVE_DECREASE_FACTOR)
                .coerceAtLeast(MIN_RATE_PER_SECOND)
            intervalMs = intervalForRate(targetRatePerSecond)
            successesSinceAdjustment = 0
            val now = nowMs()
            nextPermitAtMs = maxOf(nextPermitAtMs ?: now, now + intervalMs)
        }
    }

    suspend fun success() {
        mutex.withLock {
            successesSinceAdjustment++
            if (successesSinceAdjustment >= SUCCESS_WINDOW) {
                targetRatePerSecond = (targetRatePerSecond + ADDITIVE_INCREASE_PER_WINDOW)
                    .coerceAtMost(MAX_RATE_PER_SECOND)
                intervalMs = intervalForRate(targetRatePerSecond)
                successesSinceAdjustment = 0
            }
        }
    }

    private companion object {
        const val MIN_INTERVAL_MS = 50L
        const val MAX_INTERVAL_MS = 30_000L
        const val INITIAL_RATE_PER_SECOND = 10.0
        const val MIN_RATE_PER_SECOND = 1.0 / 30.0
        const val MAX_RATE_PER_SECOND = 20.0
        const val SUCCESS_WINDOW = 2
        const val ADDITIVE_INCREASE_PER_WINDOW = 0.1
        const val MULTIPLICATIVE_DECREASE_FACTOR = 0.5
        const val MILLISECONDS_PER_SECOND = 1000.0
        const val NANOS_PER_MILLISECOND = 1_000_000L
    }

    private fun intervalForRate(ratePerSecond: Double): Long =
        ceil(MILLISECONDS_PER_SECOND / ratePerSecond).toLong().coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
}

internal fun isHealthConnectInvalidRecordFailure(exception: Throwable): Boolean {
    val visited = HashSet<Throwable>()
    var current: Throwable? = exception
    while (current != null && visited.add(current)) {
        if ((current is IllegalArgumentException && current.cause == null) ||
            current.isPlatformInvalidArgumentException()
        ) {
            return true
        }
        current = current.cause
    }
    return false
}

private fun Throwable.isPlatformInvalidArgumentException(): Boolean {
    if (javaClass.name != PLATFORM_HEALTH_CONNECT_EXCEPTION) return false
    return try {
        (javaClass.getMethod("getErrorCode").invoke(this) as? Int) == PLATFORM_INVALID_ARGUMENT_ERROR_CODE
    } catch (_: Exception) {
        false
    }
}

private const val PLATFORM_HEALTH_CONNECT_EXCEPTION = "android.health.connect.HealthConnectException"
private const val PLATFORM_INVALID_ARGUMENT_ERROR_CODE = 3
