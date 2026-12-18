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

import java.time.Instant

/** Encodes legacy second-based cursors and current millisecond-based cursors. */
internal object SyncCursorCodec {
    private const val LEGACY_SECONDS_THRESHOLD = 100_000_000_000L

    internal fun toEpochMillis(stored: Long): Long =
        if (stored < LEGACY_SECONDS_THRESHOLD) stored * 1000L else stored

    internal fun toStored(cursor: Instant): Long = cursor.toEpochMilli()
}