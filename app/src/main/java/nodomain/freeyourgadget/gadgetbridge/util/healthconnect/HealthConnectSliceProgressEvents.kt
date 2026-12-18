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


internal sealed interface SliceProgressEvent {
    val deviceAddress: String
    val dataType: HealthConnectDataType
    val window: SyncSliceWindow

    data class Started(
        override val deviceAddress: String,
        override val dataType: HealthConnectDataType,
        override val window: SyncSliceWindow
    ) : SliceProgressEvent

    data class Failed(
        override val deviceAddress: String,
        override val dataType: HealthConnectDataType,
        override val window: SyncSliceWindow,
        val cause: Throwable
    ) : SliceProgressEvent
}

internal fun interface SliceProgressEventSink {
    suspend fun emit(event: SliceProgressEvent)
}