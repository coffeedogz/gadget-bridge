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

internal object SyncFailurePolicy {
    internal fun classify(
        message: String,
        errors: Collection<Throwable>
    ): HealthConnectSyncOutcome {
        errors.filterIsInstance<CancellationException>().firstOrNull()?.let { throw it }
        val classifiedErrors = errors.map { it to it.syncFailureKind() }
        val permanentFailure = classifiedErrors.firstOrNull { (_, kind) -> kind.isPermanent }
        val cause = permanentFailure?.first ?: errors.firstOrNull()
        return if (permanentFailure != null) {
            HealthConnectSyncOutcome.PermanentFailure(message, cause)
        } else {
            HealthConnectSyncOutcome.Retry(message, cause)
        }
    }

    private fun Throwable.syncFailureKind(): SyncFailureKind = when (this) {
        is SyncException -> kind
        else -> when {
            hasCause<SecurityException>() -> SyncFailureKind.PERMISSION_DENIED
            isHealthConnectInvalidRecordFailure(this) -> SyncFailureKind.INVALID_RECORD
            else -> SyncFailureKind.TRANSIENT_IO
        }
    }

    private val SyncFailureKind.isPermanent: Boolean
        get() = when (this) {
            SyncFailureKind.PERMISSION_DENIED, SyncFailureKind.INVALID_RECORD -> true
            SyncFailureKind.DATA_UNAVAILABLE,
            SyncFailureKind.TRANSIENT_IO,
            SyncFailureKind.WRITE_REJECTED,
            SyncFailureKind.PERSISTENCE_FAILED -> false
        }
}

internal inline fun <reified T : Throwable> Throwable.hasCause(): Boolean {
    val visited = HashSet<Throwable>()
    var current: Throwable? = this
    while (current != null && visited.add(current)) {
        if (current is T) return true
        current = current.cause
    }
    return false
}
