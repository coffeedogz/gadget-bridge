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
import androidx.health.connect.client.records.Record
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.slf4j.LoggerFactory
import java.util.Locale
import kotlin.reflect.KClass

private val LOG = LoggerFactory.getLogger("HealthConnectRecordDeletion")

private const val CLIENT_RECORD_DELETE_BATCH_SIZE = 128

internal suspend fun deleteClientRecordIds(
    healthConnectClient: HealthConnectClient,
    recordClass: KClass<out Record>,
    clientRecordIds: Collection<String>,
    isMissing: (Exception) -> Boolean
): Set<String> {
    val distinctIds = clientRecordIds.distinct()
    if (distinctIds.isEmpty()) return emptySet()

    val deletedIds = mutableSetOf<String>()
    for (batch in distinctIds.chunked(CLIENT_RECORD_DELETE_BATCH_SIZE)) {
        deletedIds.addAll(
            deleteClientRecordIdBatch(
                healthConnectClient = healthConnectClient,
                recordClass = recordClass,
                clientRecordIds = batch,
                isMissing = isMissing
            )
        )
    }
    return deletedIds
}

private suspend fun deleteClientRecordIdBatch(
    healthConnectClient: HealthConnectClient,
    recordClass: KClass<out Record>,
    clientRecordIds: List<String>,
    isMissing: (Exception) -> Boolean
): Set<String> {
    currentCoroutineContext().ensureActive()
    return try {
        healthConnectClient.deleteRecords(recordClass, emptyList(), clientRecordIds)
        clientRecordIds.toSet()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (!isMissing(e)) throw e
        if (clientRecordIds.size == 1) {
            LOG.debug(
                "Health Connect {} clientRecordId {} is already absent.",
                recordClass.simpleName,
                clientRecordIds.single()
            )
            return emptySet()
        }

        val midpoint = clientRecordIds.size / 2
        LOG.debug(
            "Health Connect {} batch of {} contained a missing clientRecordId; bisecting.",
            recordClass.simpleName,
            clientRecordIds.size
        )
        deleteClientRecordIdBatch(
            healthConnectClient = healthConnectClient,
            recordClass = recordClass,
            clientRecordIds = clientRecordIds.subList(0, midpoint),
            isMissing = isMissing
        ) + deleteClientRecordIdBatch(
            healthConnectClient = healthConnectClient,
            recordClass = recordClass,
            clientRecordIds = clientRecordIds.subList(midpoint, clientRecordIds.size),
            isMissing = isMissing
        )
    }
}

internal fun isMissingHealthConnectRecordException(e: Exception): Boolean {
    val message = generateSequence(e as Throwable?) { it.cause }
        .mapNotNull { it.message }
        .joinToString(" ")
        .lowercase(Locale.ROOT)

    return listOf(
        "not found",
        "not exist",
        "doesn't exist",
        "non-existing",
        "non existing",
        "no record",
        "invalid uid",
        "invalid identifier",
        "invalid id"
    ).any { it in message }
}
