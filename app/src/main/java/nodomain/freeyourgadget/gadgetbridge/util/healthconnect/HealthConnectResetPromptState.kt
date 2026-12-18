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

import android.content.SharedPreferences

/**
 * Separates the user's response to the reset prompt from the serialized reset operation.
 *
 * [RESET_NEEDED] remains true after "Keep" until permissions change or "Reset" completes. The
 * acknowledgement prevents polling from showing the same prompt again, while a later false->true
 * transition starts a new prompt.
 */
internal object HealthConnectResetPromptState {
    private const val RESET_NEEDED = "health_connect_prompt_for_full_dao_reset"
    private const val PROMPT_ACKNOWLEDGED = "health_connect_reset_prompt_acknowledged"
    private const val PENDING_CLEAR_ALL = "health_connect_reset_pending_clear_all"
    private const val PENDING_CLEAR_ALL_REQUEST_ID = "health_connect_reset_pending_clear_all_request_id"
    private const val RESET_REQUEST_SEQUENCE = "health_connect_reset_request_sequence"

    private val lock = Any()

    internal fun isResetNeeded(preferences: SharedPreferences): Boolean =
        synchronized(lock) { preferences.getBoolean(RESET_NEEDED, false) }

    internal fun setResetNeeded(preferences: SharedPreferences, needed: Boolean) {
        synchronized(lock) {
            val wasNeeded = preferences.getBoolean(RESET_NEEDED, false)
            val editor = preferences.edit().putBoolean(RESET_NEEDED, needed)
            when {
                !needed -> editor
                    .putBoolean(PROMPT_ACKNOWLEDGED, false)
                    .putBoolean(PENDING_CLEAR_ALL, false)
                    .putLong(PENDING_CLEAR_ALL_REQUEST_ID, 0L)

                !wasNeeded -> editor
                    .putBoolean(PROMPT_ACKNOWLEDGED, false)
                    .putBoolean(PENDING_CLEAR_ALL, false)
                    .putLong(PENDING_CLEAR_ALL_REQUEST_ID, 0L)
                // A stale queued permission check must not reopen an already answered prompt.
                else -> Unit
            }
            editor.commitOrThrow("update reset-needed state")
        }
    }

    internal fun isPromptPending(preferences: SharedPreferences): Boolean =
        synchronized(lock) {
            preferences.getBoolean(RESET_NEEDED, false) &&
                !preferences.getBoolean(PROMPT_ACKNOWLEDGED, false)
        }

    /**
     * Claims the current prompt exactly once. A stale dialog therefore cannot enqueue a second,
     * conflicting action.
     */
    internal fun acknowledgePrompt(preferences: SharedPreferences, resetRequested: Boolean): Boolean =
        synchronized(lock) {
            if (!preferences.getBoolean(RESET_NEEDED, false) ||
                preferences.getBoolean(PROMPT_ACKNOWLEDGED, false)
            ) {
                return@synchronized false
            }
            val editor = preferences.edit().putBoolean(PROMPT_ACKNOWLEDGED, true)
            if (resetRequested) {
                val nextRequestId = preferences.getLong(RESET_REQUEST_SEQUENCE, 0L) + 1L
                editor
                    .putLong(RESET_REQUEST_SEQUENCE, nextRequestId)
                    .putBoolean(PENDING_CLEAR_ALL, true)
                    .putLong(PENDING_CLEAR_ALL_REQUEST_ID, nextRequestId)
            }
            editor.commitOrThrow("acknowledge reset prompt")
            true
        }

    internal fun hasPendingReset(preferences: SharedPreferences): Boolean =
        synchronized(lock) { preferences.getBoolean(PENDING_CLEAR_ALL, false) }

    internal fun pendingResetRequestId(preferences: SharedPreferences): Long? =
        synchronized(lock) {
            if (!preferences.getBoolean(PENDING_CLEAR_ALL, false)) {
                null
            } else {
                preferences.getLong(PENDING_CLEAR_ALL_REQUEST_ID, 0L)
            }
        }

    /**
     * Completes only the reset request identified by [requestId]. A newer acknowledgement therefore
     * cannot be erased by a reset that was already in flight.
     */
    internal fun completePendingReset(preferences: SharedPreferences, requestId: Long): Boolean {
        return synchronized(lock) {
            if (!preferences.getBoolean(PENDING_CLEAR_ALL, false) ||
                preferences.getLong(PENDING_CLEAR_ALL_REQUEST_ID, 0L) != requestId
            ) {
                return@synchronized false
            }
            preferences.edit()
                .putBoolean(RESET_NEEDED, false)
                .putBoolean(PROMPT_ACKNOWLEDGED, false)
                .putBoolean(PENDING_CLEAR_ALL, false)
                .putLong(PENDING_CLEAR_ALL_REQUEST_ID, 0L)
                .commitOrThrow("complete pending reset")
            true
        }
    }

    private fun SharedPreferences.Editor.commitOrThrow(operation: String) {
        check(commit()) { "Unable to persist Health Connect reset state: $operation" }
    }
}
