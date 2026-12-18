/*  Copyright (C) 2025 Gideon Zenz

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

internal enum class SyncFailureKind {
    PERMISSION_DENIED,
    DATA_UNAVAILABLE,
    TRANSIENT_IO,
    INVALID_RECORD,
    WRITE_REJECTED,
    PERSISTENCE_FAILED
}

internal class SyncException(
    val kind: SyncFailureKind,
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

