/*  Copyright (C) 2026 sbutnari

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import nodomain.freeyourgadget.gadgetbridge.model.NavigationInfoSpec
import nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus.OnePlusProtocol.Proto

/**
 * Turn-by-turn navigation: a navigation card on 2.112, which the watch shows on its navigation screen.
 *
 * Card {2 title: distance to the turn ("150 m"), 3 content: instruction, 4 icon: raw 42x42 RGB565 when no built-in
 * arrow fits, 5 status: 0 show / 2 close, 7 package, 8 {1 icon changed, 2 arrow id}, 10 app name}. Closing sends only
 * {5: 2, 7: package}.
 *
 * The watch has 38 built-in arrows, selected by id (1-38); Gadgetbridge's turn type is mapped to them.
 */
object OnePlusNavigation {
    const val CMD_FLASHBACK = 112
    const val PACKAGE = "com.google.android.apps.maps"
    private const val STATUS_SHOW = 0L
    private const val STATUS_CLOSE = 2L

    fun show(distance: String?, instruction: String?, nextAction: Int, appName: String): ByteArray {
        val fields = ArrayList<Pair<Int, Any>>()
        distance?.takeIf { it.isNotBlank() }?.let { fields += 2 to it.trim() }
        instruction?.takeIf { it.isNotBlank() }?.let { fields += 3 to it.trim() }
        // status 0 is the proto3 default and left out, as the app's protobuf library does
        fields += 7 to PACKAGE
        val arrow = arrowId(nextAction)
        fields += 8 to if (arrow != null) Proto.encode(1 to 1L, 2 to arrow.toLong()) else ByteArray(0)
        fields += 10 to appName
        return Proto.encode(*fields.toTypedArray())
    }

    fun close(): ByteArray = Proto.encode(5 to STATUS_CLOSE, 7 to PACKAGE)

    /** The watch's built-in arrow (1-38) for a Gadgetbridge turn type, null when there is none. */
    fun arrowId(action: Int): Int? = when (action) {
        NavigationInfoSpec.ACTION_CONTINUE -> 10
        NavigationInfoSpec.ACTION_TURN_LEFT -> 8
        NavigationInfoSpec.ACTION_TURN_LEFT_SLIGHTLY -> 5
        NavigationInfoSpec.ACTION_TURN_LEFT_SHARPLY -> 16
        NavigationInfoSpec.ACTION_TURN_RIGHT -> 9
        NavigationInfoSpec.ACTION_TURN_RIGHT_SLIGHTLY -> 7
        NavigationInfoSpec.ACTION_TURN_RIGHT_SHARPLY -> 11
        NavigationInfoSpec.ACTION_KEEP_LEFT -> 25
        NavigationInfoSpec.ACTION_KEEP_RIGHT -> 26
        NavigationInfoSpec.ACTION_UTURN_LEFT -> 13
        NavigationInfoSpec.ACTION_UTURN_RIGHT -> 14
        NavigationInfoSpec.ACTION_ROUNDABOUT_RIGHT -> 33
        NavigationInfoSpec.ACTION_ROUNDABOUT_LEFT -> 34
        NavigationInfoSpec.ACTION_ROUNDABOUT_STRAIGHT -> 29
        NavigationInfoSpec.ACTION_ROUNDABOUT_UTURN -> 38
        NavigationInfoSpec.ACTION_FINISH -> 1
        NavigationInfoSpec.ACTION_MERGE -> 4
        else -> null
    }
}
