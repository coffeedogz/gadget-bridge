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

import androidx.health.connect.client.records.ExerciseRoute
import java.time.Instant
import java.util.PriorityQueue
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Reduces an exercise route using meter-based Ramer–Douglas–Peucker simplification. */
internal object ExerciseRouteSimplifier {
    private const val EARTH_RADIUS_METERS = 6_371_008.8
    private const val MIN_VECTOR_LENGTH = 1e-15
    private const val ARC_ANGLE_EPSILON = 1e-10

    private data class Vector3(val x: Double, val y: Double, val z: Double) {
        operator fun minus(other: Vector3) = Vector3(x - other.x, y - other.y, z - other.z)

        operator fun times(scale: Double) = Vector3(x * scale, y * scale, z * scale)

        fun dot(other: Vector3) = x * other.x + y * other.y + z * other.z

        fun cross(other: Vector3) = Vector3(
            y * other.z - z * other.y,
            z * other.x - x * other.z,
            x * other.y - y * other.x
        )

        fun length() = sqrt(dot(this))

        fun normalizedOrNull(): Vector3? {
            val length = length()
            return if (length <= MIN_VECTOR_LENGTH || !length.isFinite()) null else this * (1.0 / length)
        }
    }

    private data class SegmentSplit(
        val startIndex: Int,
        val endIndex: Int,
        val farthestIndex: Int,
        val maximumDeviation: Double,
        val priority: Double
    )

    private val segmentPriorityOrder =
        compareByDescending<SegmentSplit> { it.priority }
            .thenByDescending { it.maximumDeviation }
            .thenBy { it.startIndex }
            .thenBy { it.endIndex }

    /**
     * Returns retained original locations, including all their non-geometric fields.
     *
     * Expands the Ramer-Douglas-Peucker split tree lazily, splitting the highest-priority
     * segment until [maximumPointCount] points are retained. Child priorities are capped by their
     * parent so descendants cannot outrank a split that must happen before RDP reaches them.
     */
    internal fun simplify(
        locations: List<ExerciseRoute.Location>,
        maximumPointCount: Int,
        checkCancellation: () -> Unit = {}
    ): List<ExerciseRoute.Location> {
        if (locations.size < 2) return locations
        require(maximumPointCount >= 2) { "Route point budget must allow both endpoints" }
        if (locations.size <= maximumPointCount) return locations
        checkCancellation()

        val lastIndex = locations.lastIndex
        if (maximumPointCount == 2) {
            return listOf(locations.first(), locations.last())
        }

        val routeGeometry = RouteGeometry(locations)
        checkCancellation()
        val retained = BooleanArray(locations.size)
        retained[0] = true
        retained[lastIndex] = true
        var retainedCount = 2
        val pendingSplits = PriorityQueue<SegmentSplit>(segmentPriorityOrder)
        findSegmentSplit(
            geometry = routeGeometry,
            startIndex = 0,
            endIndex = lastIndex,
            parentPriority = Double.POSITIVE_INFINITY,
            checkCancellation = checkCancellation
        )?.let(pendingSplits::add)

        while (retainedCount < maximumPointCount && pendingSplits.isNotEmpty()) {
            checkCancellation()
            val split = pendingSplits.remove()
            retained[split.farthestIndex] = true
            retainedCount++
            if (retainedCount >= maximumPointCount) break

            findSegmentSplit(
                geometry = routeGeometry,
                startIndex = split.startIndex,
                endIndex = split.farthestIndex,
                parentPriority = split.priority,
                checkCancellation = checkCancellation
            )?.let(pendingSplits::add)
            findSegmentSplit(
                geometry = routeGeometry,
                startIndex = split.farthestIndex,
                endIndex = split.endIndex,
                parentPriority = split.priority,
                checkCancellation = checkCancellation
            )?.let(pendingSplits::add)
        }

        return locations.filterIndexed { index, _ -> retained[index] }
    }

    /** Distance to the shortest great-circle segment, combined with altitude deviation if available. */
    internal fun pointToSegmentDistanceMeters(
        point: ExerciseRoute.Location,
        start: ExerciseRoute.Location,
        end: ExerciseRoute.Location
    ): Double = distanceToSegment(point, start, end)

    private fun findSegmentSplit(
        geometry: RouteGeometry,
        startIndex: Int,
        endIndex: Int,
        parentPriority: Double,
        checkCancellation: () -> Unit
    ): SegmentSplit? {
        if (endIndex <= startIndex + 1) return null

        checkCancellation()
        val segment = geometry.segment(startIndex, endIndex)
        var farthestIndex = -1
        var maximumDeviation = 0.0
        for (index in startIndex + 1 until endIndex) {
            if ((index - startIndex) and 0x3FF == 0) checkCancellation()
            val distance = segment.distanceTo(index)
            if (distance > maximumDeviation) {
                maximumDeviation = distance
                farthestIndex = index
            }
        }

        if (farthestIndex < 0) return null
        return SegmentSplit(
            startIndex = startIndex,
            endIndex = endIndex,
            farthestIndex = farthestIndex,
            maximumDeviation = maximumDeviation,
            priority = minOf(parentPriority, maximumDeviation)
        )
    }

    /**
     * Primitive, allocation-free route geometry reused by every split search. Vector conversion
     * and route-relative timestamps are computed once; each segment hoists its own invariant
     * great-circle projection geometry outside the point loop.
     */
    private class RouteGeometry(locations: List<ExerciseRoute.Location>) {
        private val xs = DoubleArray(locations.size)
        private val ys = DoubleArray(locations.size)
        private val zs = DoubleArray(locations.size)
        private val altitudes = DoubleArray(locations.size)
        private val epochSeconds = LongArray(locations.size)
        private val nanos = IntArray(locations.size)

        init {
            for (index in locations.indices) {
                val location = locations[index]
                val vector = toVector(location)
                xs[index] = vector.x
                ys[index] = vector.y
                zs[index] = vector.z
                altitudes[index] = location.altitude?.inMeters?.takeIf { it.isFinite() } ?: Double.NaN
                epochSeconds[index] = location.time.epochSecond
                nanos[index] = location.time.nano
            }
        }

        fun segment(startIndex: Int, endIndex: Int): SegmentGeometry =
            SegmentGeometry(startIndex, endIndex)

        inner class SegmentGeometry(
            private val startIndex: Int,
            private val endIndex: Int
        ) {
            private val startX = xs[startIndex]
            private val startY = ys[startIndex]
            private val startZ = zs[startIndex]
            private val endX = xs[endIndex]
            private val endY = ys[endIndex]
            private val endZ = zs[endIndex]
            private val startAltitude = altitudes[startIndex]
            private val endAltitude = altitudes[endIndex]
            private val startToEnd = angleBetween(startX, startY, startZ, endX, endY, endZ)
            private val normalX: Double
            private val normalY: Double
            private val normalZ: Double
            private val hasNormal: Boolean
            private val durationSeconds = secondsBetween(startIndex, endIndex)

            init {
                val crossX = startY * endZ - startZ * endY
                val crossY = startZ * endX - startX * endZ
                val crossZ = startX * endY - startY * endX
                val crossLength = sqrt(crossX * crossX + crossY * crossY + crossZ * crossZ)
                hasNormal = crossLength > MIN_VECTOR_LENGTH && crossLength.isFinite()
                if (hasNormal) {
                    val scale = 1.0 / crossLength
                    normalX = crossX * scale
                    normalY = crossY * scale
                    normalZ = crossZ * scale
                } else {
                    normalX = 0.0
                    normalY = 0.0
                    normalZ = 0.0
                }
            }

            fun distanceTo(index: Int): Double {
                val pointX = xs[index]
                val pointY = ys[index]
                val pointZ = zs[index]
                val pointAltitude = altitudes[index]

                if (!hasNormal) {
                    return if (startToEnd <= MIN_VECTOR_LENGTH) {
                        combinedDistance(
                            angleBetween(pointX, pointY, pointZ, startX, startY, startZ) *
                                EARTH_RADIUS_METERS,
                            timeFraction(index),
                            pointAltitude
                        )
                    } else {
                        endpointDistance(pointX, pointY, pointZ, pointAltitude, index)
                    }
                }

                val projectionOnNormal = pointX * normalX + pointY * normalY + pointZ * normalZ
                val projectedX = pointX - normalX * projectionOnNormal
                val projectedY = pointY - normalY * projectionOnNormal
                val projectedZ = pointZ - normalZ * projectionOnNormal
                val projectedLength = sqrt(
                    projectedX * projectedX +
                        projectedY * projectedY +
                        projectedZ * projectedZ
                )
                if (projectedLength <= MIN_VECTOR_LENGTH || !projectedLength.isFinite()) {
                    return endpointDistance(pointX, pointY, pointZ, pointAltitude, index)
                }
                val projectedScale = 1.0 / projectedLength
                val unitProjectedX = projectedX * projectedScale
                val unitProjectedY = projectedY * projectedScale
                val unitProjectedZ = projectedZ * projectedScale

                val fromStart = angleBetween(
                    startX, startY, startZ,
                    unitProjectedX, unitProjectedY, unitProjectedZ
                )
                val toEnd = angleBetween(
                    unitProjectedX, unitProjectedY, unitProjectedZ,
                    endX, endY, endZ
                )
                if (fromStart + toEnd <= startToEnd + ARC_ANGLE_EPSILON) {
                    val fraction = if (startToEnd <= MIN_VECTOR_LENGTH) {
                        0.0
                    } else {
                        (fromStart / startToEnd).coerceIn(0.0, 1.0)
                    }
                    val horizontalDistance = angleBetween(
                        pointX, pointY, pointZ,
                        unitProjectedX, unitProjectedY, unitProjectedZ
                    ) * EARTH_RADIUS_METERS
                    return combinedDistance(horizontalDistance, fraction, pointAltitude)
                }

                return endpointDistance(pointX, pointY, pointZ, pointAltitude, index)
            }

            private fun endpointDistance(
                pointX: Double,
                pointY: Double,
                pointZ: Double,
                pointAltitude: Double,
                index: Int
            ): Double {
                val distanceToStart = angleBetween(
                    pointX, pointY, pointZ,
                    startX, startY, startZ
                )
                val distanceToEnd = angleBetween(
                    pointX, pointY, pointZ,
                    endX, endY, endZ
                )
                val useStart = distanceToStart <= distanceToEnd
                return combinedDistance(
                    (if (useStart) distanceToStart else distanceToEnd) * EARTH_RADIUS_METERS,
                    if (useStart) 0.0 else 1.0,
                    pointAltitude
                )
            }

            private fun combinedDistance(
                horizontalDistance: Double,
                fraction: Double,
                pointAltitude: Double
            ): Double {
                if (startAltitude.isNaN() || endAltitude.isNaN() || pointAltitude.isNaN()) {
                    return horizontalDistance
                }
                val interpolatedAltitude = startAltitude * (1.0 - fraction) + endAltitude * fraction
                val verticalDeviation = pointAltitude - interpolatedAltitude
                return hypot(horizontalDistance, verticalDeviation)
            }

            private fun timeFraction(index: Int): Double {
                if (durationSeconds == 0.0) return 0.0
                return (secondsBetween(startIndex, index) / durationSeconds).coerceIn(0.0, 1.0)
            }

            private fun secondsBetween(fromIndex: Int, toIndex: Int): Double =
                (epochSeconds[toIndex] - epochSeconds[fromIndex]).toDouble() +
                    (nanos[toIndex] - nanos[fromIndex]) / 1_000_000_000.0
        }
    }

    private fun distanceToSegment(
        point: ExerciseRoute.Location,
        start: ExerciseRoute.Location,
        end: ExerciseRoute.Location
    ): Double {
        val pointVector = toVector(point)
        val startVector = toVector(start)
        val endVector = toVector(end)
        val startToEnd = angleBetween(startVector, endVector)
        val startAltitude = start.altitude?.inMeters?.takeIf { it.isFinite() }
        val endAltitude = end.altitude?.inMeters?.takeIf { it.isFinite() }
        val pointAltitude = point.altitude?.inMeters?.takeIf { it.isFinite() }

        fun combinedDistance(horizontalDistance: Double, fraction: Double): Double {
            if (startAltitude == null || endAltitude == null || pointAltitude == null) {
                return horizontalDistance
            }
            val interpolatedAltitude = startAltitude * (1.0 - fraction) + endAltitude * fraction
            val verticalDeviation = pointAltitude - interpolatedAltitude
            return hypot(horizontalDistance, verticalDeviation)
        }

        val normal = startVector.cross(endVector).normalizedOrNull()
            ?: return if (startToEnd <= MIN_VECTOR_LENGTH) {
                combinedDistance(
                    angleBetween(pointVector, startVector) * EARTH_RADIUS_METERS,
                    timeFraction(point, start, end)
                )
            } else {
                endpointDistance(pointVector, startVector, endVector, ::combinedDistance)
            }
        val projected = pointVector - normal * pointVector.dot(normal)
        val projectedVector = projected.normalizedOrNull()
            ?: return endpointDistance(pointVector, startVector, endVector, ::combinedDistance)

        val fromStart = angleBetween(startVector, projectedVector)
        val toEnd = angleBetween(projectedVector, endVector)
        if (fromStart + toEnd <= startToEnd + ARC_ANGLE_EPSILON) {
            val fraction = if (startToEnd <= MIN_VECTOR_LENGTH) 0.0 else (fromStart / startToEnd).coerceIn(0.0, 1.0)
            val horizontalDistance = angleBetween(pointVector, projectedVector) * EARTH_RADIUS_METERS
            return combinedDistance(horizontalDistance, fraction)
        }

        return endpointDistance(pointVector, startVector, endVector, ::combinedDistance)
    }

    private fun endpointDistance(
        point: Vector3,
        start: Vector3,
        end: Vector3,
        combine: (Double, Double) -> Double
    ): Double {
        val distanceToStart = angleBetween(point, start)
        val distanceToEnd = angleBetween(point, end)
        val useStart = distanceToStart <= distanceToEnd
        return combine(
            (if (useStart) distanceToStart else distanceToEnd) * EARTH_RADIUS_METERS,
            if (useStart) 0.0 else 1.0
        )
    }

    private fun timeFraction(
        point: ExerciseRoute.Location,
        start: ExerciseRoute.Location,
        end: ExerciseRoute.Location
    ): Double {
        val segmentDuration = secondsBetween(start.time, end.time)
        if (segmentDuration == 0.0) return 0.0
        return (secondsBetween(start.time, point.time) / segmentDuration).coerceIn(0.0, 1.0)
    }

    private fun secondsBetween(start: Instant, end: Instant): Double =
        (end.epochSecond - start.epochSecond).toDouble() + (end.nano - start.nano) / 1_000_000_000.0

    private fun toVector(location: ExerciseRoute.Location): Vector3 {
        val latitude = location.latitude.takeIf { it.isFinite() }?.coerceIn(-90.0, 90.0) ?: 0.0
        val longitude = normalizeLongitude(location.longitude)
        val latitudeRadians = Math.toRadians(latitude)
        val longitudeRadians = Math.toRadians(longitude)
        val horizontalScale = cos(latitudeRadians)
        return Vector3(
            horizontalScale * cos(longitudeRadians),
            horizontalScale * sin(longitudeRadians),
            sin(latitudeRadians)
        )
    }

    private fun normalizeLongitude(longitude: Double): Double {
        if (!longitude.isFinite()) return 0.0
        return ((longitude % 360.0) + 540.0) % 360.0 - 180.0
    }

    private fun angleBetween(first: Vector3, second: Vector3): Double {
        val dot = first.dot(second).coerceIn(-1.0, 1.0)
        val crossLength = first.cross(second).length()
        return atan2(crossLength, dot)
    }

    private fun angleBetween(
        firstX: Double,
        firstY: Double,
        firstZ: Double,
        secondX: Double,
        secondY: Double,
        secondZ: Double
    ): Double {
        val dot = (firstX * secondX + firstY * secondY + firstZ * secondZ).coerceIn(-1.0, 1.0)
        val crossX = firstY * secondZ - firstZ * secondY
        val crossY = firstZ * secondX - firstX * secondZ
        val crossZ = firstX * secondY - firstY * secondX
        val crossLength = sqrt(crossX * crossX + crossY * crossY + crossZ * crossZ)
        return atan2(crossLength, dot)
    }
}
