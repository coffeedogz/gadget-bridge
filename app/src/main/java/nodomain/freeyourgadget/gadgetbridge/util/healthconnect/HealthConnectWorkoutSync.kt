/*  Copyright (C) 2026 Dany Mestas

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

import android.content.Context
import android.content.Intent
import androidx.localbroadcastmanager.content.LocalBroadcastManager

/** Broadcasts changes to workout sync status for UI observers. */
object HealthConnectWorkoutSync {
    /** Local broadcast sent when workout sync failures may have changed: a sync ended or was reset. */
    const val ACTION_STATE_CHANGED =
        "nodomain.freeyourgadget.gadgetbridge.healthconnect.action.workout_sync_state_changed"


    @JvmStatic
    fun notifyStateChanged(context: Context) {
        LocalBroadcastManager.getInstance(context).sendBroadcast(Intent(ACTION_STATE_CHANGED))
    }
}
