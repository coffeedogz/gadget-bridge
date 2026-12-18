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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.units.Length
import nodomain.freeyourgadget.gadgetbridge.model.ActivityPoint
import org.slf4j.LoggerFactory
import java.time.Instant

internal object WorkoutRouteBuilder {
    private val LOG = LoggerFactory.getLogger(WorkoutRouteBuilder::class.java)

    internal fun buildSanitisedRoute(
        activityPoints: List<ActivityPoint>,
        workoutStartInstant: Instant,
        workoutEndInstant: Instant,
        deviceName: String
    ): ExerciseRoute? {
        return try {
            val locations = ArrayList<ExerciseRoute.Location>()
            val seenInstants = HashSet<Instant>()
            var droppedOutOfWindow = 0
            var droppedInvalidCoords = 0
            var droppedDuplicateTime = 0

            for (point in activityPoints) {
                val time = point.time ?: continue
                val location = point.location ?: continue
                val pointInstant = time.toInstant()
                if (pointInstant.isBefore(workoutStartInstant) || !pointInstant.isBefore(workoutEndInstant)) {
                    droppedOutOfWindow++
                    continue
                }
                val lat = location.latitude
                val lng = location.longitude
                if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) {
                    droppedInvalidCoords++
                    continue
                }
                if (!seenInstants.add(pointInstant)) {
                    droppedDuplicateTime++
                    continue
                }
                val altitude = if (location.hasAltitude() && location.altitude.isFinite()) {
                    Length.meters(location.altitude)
                } else null
                val hdop = if (location.hasHdop() && location.hdop.isFinite() && location.hdop >= 0) {
                    Length.meters(location.hdop)
                } else null
                val vdop = if (location.hasVdop() && location.vdop.isFinite() && location.vdop >= 0) {
                    Length.meters(location.vdop)
                } else null
                locations.add(
                    ExerciseRoute.Location(
                        time = pointInstant,
                        latitude = lat,
                        longitude = lng,
                        altitude = altitude,
                        horizontalAccuracy = hdop,
                        verticalAccuracy = vdop
                    )
                )
            }

            locations.sortBy { it.time }

            if (droppedOutOfWindow > 0 || droppedInvalidCoords > 0 || droppedDuplicateTime > 0) {
                LOG.info(
                    "[HC_SYNC] GPS route sanitization for device '{}': dropped {} out-of-window, {} invalid coords, {} duplicate timestamps; kept {}.",
                    deviceName,
                    droppedOutOfWindow,
                    droppedInvalidCoords,
                    droppedDuplicateTime,
                    locations.size
                )
            }

            if (locations.size < 2) {
                if (locations.isNotEmpty()) {
                    LOG.info(
                        "[HC_SYNC] GPS route for device '{}' has only {} usable point(s); skipping route.",
                        deviceName,
                        locations.size
                    )
                }
                return null
            }

            LOG.info("Adding GPS route with ${locations.size} location points for workout on device '$deviceName'.")
            ExerciseRoute(locations)
        } catch (e: IllegalArgumentException) {
            LOG.error("[HC_SYNC] Failed to build GPS route for device '{}': {}. Skipping route.", deviceName, e.message)
            null
        }
    }
}
