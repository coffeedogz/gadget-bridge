package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.ExerciseLap
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.units.Length
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class OversizedRouteTest {

    private val start: Instant = Instant.parse("2026-05-26T08:00:00Z")

    private fun location(
        index: Int,
        latitude: Double = 52.5,
        longitude: Double = 13.4,
        altitude: Double? = null
    ) = ExerciseRoute.Location(
        time = start.plusSeconds(index.toLong()),
        latitude = latitude,
        longitude = longitude,
        altitude = altitude?.let(Length::meters),
        horizontalAccuracy = Length.meters(2.0),
        verticalAccuracy = Length.meters(3.0)
    )

    private fun route(points: Int): ExerciseRoute = ExerciseRoute((0 until points).map(::location))

    private fun route(points: Int, coordinates: (Int) -> Pair<Double, Double>): ExerciseRoute =
        ExerciseRoute((0 until points).map { index ->
            val (latitude, longitude) = coordinates(index)
            location(index, latitude, longitude)
        })

    private fun session(
        points: Int,
        route: ExerciseRoute? = route(points),
        title: String = "ride",
        plannedExerciseSessionId: String? = null
    ): ExerciseSessionRecord {
        return ExerciseSessionRecord(
            startTime = start,
            startZoneOffset = ZoneOffset.UTC,
            endTime = start.plusSeconds(points.toLong()),
            endZoneOffset = ZoneOffset.UTC,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
            title = title,
            notes = "ride notes",
            laps = listOf(ExerciseLap(startTime = start, endTime = start.plusSeconds(1), length = Length.meters(50.0))),
            segments = listOf(
                ExerciseSegment(
                    startTime = start,
                    endTime = start.plusSeconds(1),
                    segmentType = ExerciseSegment.EXERCISE_SEGMENT_TYPE_BIKING
                )
            ),
            exerciseRoute = route,
            plannedExerciseSessionId = plannedExerciseSessionId,
            metadata = Metadata.autoRecorded(Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"))
        )
    }

    private fun sizeError(limit: Long, was: Long) = IllegalStateException(
        "android.health.connect.HealthConnectException: Record size exceeded the " +
            "single record size limit: $limit, was: $was"
    )

    private fun routeOf(record: Record): List<ExerciseRoute.Location> {
        val session = record as ExerciseSessionRecord
        return (session.exerciseRouteResult as ExerciseRouteResult.Data).exerciseRoute.route
    }

    private fun stepsRecord(count: Long) = StepsRecord(
        startTime = start,
        startZoneOffset = ZoneOffset.UTC,
        endTime = start.plusSeconds(60),
        endZoneOffset = ZoneOffset.UTC,
        count = count,
        metadata = Metadata.autoRecorded(Device(type = Device.TYPE_WATCH, manufacturer = "test", model = "test"))
    )

    private fun client(onInsert: suspend (List<Record>) -> Unit): HealthConnectClient = mockk {
        coEvery { insertRecords(any()) } coAnswers {
            val records = firstArg<List<Record>>()
            onInsert(records)
            InsertRecordsResponse(records.map { "id" })
        }
    }

    private val stringProvider = object : HealthConnectStringProvider {
        override fun getString(resourceId: Int, vararg arguments: Any): String = resourceId.toString()
    }

    @Test
    fun invalidSingletonIsSkippedWithoutRetryingTheChunk() = runBlocking {
        var attempts = 0
        val client = client {
            attempts++
            throw IllegalArgumentException("Invalid record")
        }

        val skipped = HealthConnectRecordWriter(stringProvider, retryDelay = {})
            .insertRecords(listOf(stepsRecord(1)), client)

        assertEquals(1, attempts)
        assertEquals(1, skipped)
    }

    @Test
    fun routeBearingSessions_areInsertedAloneAndPreserveRecordOrder() = runBlocking {
        val firstSteps = stepsRecord(1)
        val secondSteps = stepsRecord(2)
        val firstRoute = session(100)
        val thirdSteps = stepsRecord(3)
        val fourthSteps = stepsRecord(4)
        val secondRoute = session(200)
        val fifthSteps = stepsRecord(5)
        val records = listOf<Record>(firstSteps, secondSteps, firstRoute, thirdSteps, fourthSteps, secondRoute, fifthSteps)
        val insertedChunks = mutableListOf<List<Record>>()

        HealthConnectRecordWriter.insertRouteAwareInChunks(records, 2) {
            insertedChunks.add(it)
            0
        }

        assertEquals(listOf(2, 1, 2, 1, 1), insertedChunks.map { it.size })
        assertSame(firstRoute, insertedChunks[1].single())
        assertSame(secondRoute, insertedChunks[3].single())
        records.zip(insertedChunks.flatten()).forEach { (expected, actual) -> assertSame(expected, actual) }
    }

    @Test
    fun pointBudget_usesFifteenPercentHeadroomAndAlwaysAllowsEndpoints() {
        assertEquals(72, HealthConnectRecordWriter.estimateRoutePointBudget(100, 850, 1_000))
        assertEquals(85, HealthConnectRecordWriter.estimateRoutePointBudget(100, 100, 100))
        assertEquals(2, HealthConnectRecordWriter.estimateRoutePointBudget(100, 1, 100_000))
        assertEquals(2, HealthConnectRecordWriter.estimateRoutePointBudget(3, 100, 100))
        assertEquals(2, HealthConnectRecordWriter.estimateRoutePointBudget(2, 1, 100))
    }

    @Test
    fun rdpRetainsEndpointsSharpBendAndFullLocationValuesWithinBudget() {
        val locations = (0 until 7).map { index ->
            location(index, latitude = if (index == 3) 0.00003 else 0.0, longitude = index * 0.00001)
        }

        val simplified = ExerciseRouteSimplifier.simplify(locations, 3)

        assertTrue(simplified.size <= 3)
        assertSame(locations.first(), simplified.first())
        assertSame(locations.last(), simplified.last())
        assertTrue(simplified.any { it === locations[3] })
        assertEquals(Length.meters(2.0), simplified.first().horizontalAccuracy)
        assertEquals(Length.meters(3.0), simplified.first().verticalAccuracy)
    }

    @Test
    fun altitudeDeviationCanRetainPointOnStraightHorizontalRoute() {
        val locations = (0 until 7).map { index ->
            location(
                index,
                latitude = 0.0,
                longitude = index * 0.00001,
                altitude = if (index == 3) 50.0 else 0.0
            )
        }

        val simplified = ExerciseRouteSimplifier.simplify(locations, 3)

        assertTrue(simplified.size <= 3)
        assertTrue(simplified.any { it === locations[3] })
    }

    @Test
    fun stationaryRouteInterpolatesAltitudeByTimeForDistance() {
        val locations = (0 until 7).map { index ->
            location(index, latitude = 52.5, longitude = 13.4, altitude = index * 10.0)
        }

        val simplified = ExerciseRouteSimplifier.simplify(locations, 2)

        assertEquals(listOf(locations.first(), locations.last()), simplified)
    }

    @Test
    fun sphericalDistancesHandleHighLatitudesAndAntimeridian() {
        val highLatitudePoint = location(1, latitude = 80.0, longitude = 0.0)
        val highLatitudeStart = location(0, latitude = 80.0, longitude = -30.0)
        val highLatitudeEnd = location(2, latitude = 80.0, longitude = 30.0)
        val highLatitudeDistance = ExerciseRouteSimplifier.pointToSegmentDistanceMeters(
            highLatitudePoint,
            highLatitudeStart,
            highLatitudeEnd
        )

        val beforeDateLine = location(0, latitude = 0.0, longitude = 179.9)
        val acrossDateLine = location(1, latitude = 0.0, longitude = 180.0)
        val afterDateLine = location(2, latitude = 0.0, longitude = -179.9)
        val antimeridianDistance = ExerciseRouteSimplifier.pointToSegmentDistanceMeters(
            acrossDateLine,
            beforeDateLine,
            afterDateLine
        )

        assertTrue(highLatitudeDistance > 100_000.0)
        assertTrue(antimeridianDistance < 0.01)
    }

    @Test
    fun straightRouteSimplifiesWithinBudgetAndRetainsEndpoints() {
        val locations = (0 until 100).map { index -> location(index, latitude = 0.0, longitude = index * 0.00001) }

        val simplified = ExerciseRouteSimplifier.simplify(locations, 10)

        assertTrue(simplified.size < locations.size)
        assertTrue(simplified.size <= 10)
        assertSame(locations.first(), simplified.first())
        assertSame(locations.last(), simplified.last())
    }

    @Test
    fun denseNoisyRouteStaysWithinBudget() {
        val locations = (0 until 200).map { index ->
            location(index, latitude = if (index % 2 == 0) 0.0 else 0.0002, longitude = index * 0.000001)
        }

        val simplified = ExerciseRouteSimplifier.simplify(locations, 30)

        assertTrue(simplified.size <= 30)
        assertSame(locations.first(), simplified.first())
        assertSame(locations.last(), simplified.last())
    }

    @Test
    fun lazyRdpUsesFullBudgetForNoisyAltitudeRoute() {
        val locations = (0 until 200).map { index ->
            location(
                index,
                latitude = if (index % 2 == 0) 0.0 else 0.0002,
                longitude = index * 0.000001,
                altitude = ((index * 37) % 50).toDouble()
            )
        }

        val simplified = ExerciseRouteSimplifier.simplify(locations, 40)

        assertEquals(40, simplified.size)
        assertSame(locations.first(), simplified.first())
        assertSame(locations.last(), simplified.last())
        assertEquals(
            simplified.map { it.time },
            simplified.map { it.time }.sorted()
        )
    }

    @Test
    fun lazyRdpSplitsDescendantWhoseDeviationExceedsItsParent() {
        val locations = listOf(
            location(0, latitude = 0.0, longitude = 0.0),
            location(1, latitude = 0.00001, longitude = 0.00001),
            location(2, latitude = 0.0, longitude = 0.00002),
            location(3, latitude = 0.0, longitude = 0.00003),
            location(4, latitude = 0.0, longitude = 0.00004),
            location(5, latitude = -0.00001, longitude = 0.00009),
            location(6, latitude = 0.0, longitude = 0.00010)
        )

        val simplified = ExerciseRouteSimplifier.simplify(locations, 4)

        assertEquals(
            listOf(0, 1, 5, 6),
            simplified.map { (it.time.epochSecond - start.epochSecond).toInt() }
        )
    }

    @Test
    fun routeSimplificationObservesCancellationChecks() {
        val locations = (0 until 1_000).map { index ->
            location(index, latitude = if (index % 2 == 0) 0.0 else 0.0002, longitude = index * 0.000001)
        }
        val cancellation = CancellationException("route sync cancelled")
        var checks = 0

        try {
            ExerciseRouteSimplifier.simplify(locations, maximumPointCount = 30) {
                if (++checks == 3) throw cancellation
            }
            fail("Expected cancellation to propagate")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
    }

    @Test
    fun oversizedRoute_usesErrorBudgetAndPreservesEndpoints() {
        val original = 10_000
        val records = listOf(session(original))
        val simplified = HealthConnectRecordWriter.shrinkOversizedRoute(records, sizeError(850, 1_000))

        assertNotNull(simplified)
        val newPoints = routeOf(simplified!![0])
        assertTrue(newPoints.size <= HealthConnectRecordWriter.estimateRoutePointBudget(original, 850, 1_000))
        assertTrue(newPoints.size < original)
        assertEquals(start, newPoints.first().time)
        assertEquals(start.plusSeconds(9_999), newPoints.last().time)
        assertEquals(newPoints.size, newPoints.map { it.time }.toSet().size)
    }

    @Test
    fun `given wrapped route size error when recovering then finds the nested size limit`() {
        val wrappedSizeError = IllegalStateException("insert failed", sizeError(850, 1_000))

        val recovered = HealthConnectRecordWriter.shrinkOversizedRoute(listOf(session(100)), wrappedSizeError)

        assertNotNull(recovered)
        assertTrue(routeOf(recovered!![0]).size < 100)
    }

    @Test
    fun writerSubmitsTwoSimplifiedCandidatesThenRouteLessFallbackPreservingSessionFields() = runBlocking {
        val points = route(100) { index ->
            (if (index % 2 == 0) 0.0 else 0.0002) to index * 0.000001
        }
        val original = session(100, points, plannedExerciseSessionId = "planned-session")
        val submitted = mutableListOf<ExerciseSessionRecord>()
        val client = client { records ->
            val session = records.single() as ExerciseSessionRecord
            submitted.add(session)
            if (session.exerciseRouteResult is ExerciseRouteResult.Data) throw sizeError(85, 100)
        }

        HealthConnectRecordWriter(stringProvider, retryDelay = {}).insertRecords(listOf(original), client)

        assertEquals(4, submitted.size)
        val originalPointCount = routeOf(submitted[0]).size
        val firstCandidateCount = routeOf(submitted[1]).size
        val secondCandidateCount = routeOf(submitted[2]).size
        assertEquals(100, originalPointCount)
        assertTrue(firstCandidateCount < originalPointCount)
        assertTrue(secondCandidateCount < firstCandidateCount)
        assertFalse(submitted.last().exerciseRouteResult is ExerciseRouteResult.Data)
        assertEquals(original.startTime, submitted.last().startTime)
        assertEquals(original.startZoneOffset, submitted.last().startZoneOffset)
        assertEquals(original.endTime, submitted.last().endTime)
        assertEquals(original.endZoneOffset, submitted.last().endZoneOffset)
        assertEquals(original.exerciseType, submitted.last().exerciseType)
        assertEquals(original.title, submitted.last().title)
        assertEquals(original.notes, submitted.last().notes)
        assertEquals(original.laps, submitted.last().laps)
        assertEquals(original.segments, submitted.last().segments)
        assertEquals(original.plannedExerciseSessionId, submitted.last().plannedExerciseSessionId)
        assertSame(original.metadata, submitted.last().metadata)
    }

    @Test
    fun noProgressImmediatelySubmitsRouteLessCandidateWithoutDuplicateRouteAttempt() = runBlocking {
        val submitted = mutableListOf<ExerciseSessionRecord>()
        val client = client { records ->
            val session = records.single() as ExerciseSessionRecord
            submitted.add(session)
            if (session.exerciseRouteResult is ExerciseRouteResult.Data) throw sizeError(85, 100)
        }

        HealthConnectRecordWriter(stringProvider, retryDelay = {}).insertRecords(listOf(session(2)), client)

        assertEquals(2, submitted.size)
        assertEquals(2, routeOf(submitted.first()).size)
        assertFalse(submitted.last().exerciseRouteResult is ExerciseRouteResult.Data)
    }

    @Test
    fun recoveryCandidatesAreIndependentForDistinctSessions() = runBlocking {
        val sessions = listOf(session(100, route(100) { index ->
            (if (index % 2 == 0) 0.0 else 0.0002) to index * 0.000001
        }, title = "first"), session(100, route(100) { index ->
            (if (index % 2 == 0) 0.0 else 0.0002) to index * 0.000001
        }, title = "second"))
        val submitted = mutableListOf<ExerciseSessionRecord>()
        val client = client { records ->
            val session = records.single() as ExerciseSessionRecord
            submitted.add(session)
            if (session.exerciseRouteResult is ExerciseRouteResult.Data) throw sizeError(85, 100)
        }

        HealthConnectRecordWriter(stringProvider, retryDelay = {}).insertRecords(sessions, client)

        assertEquals(8, submitted.size)
        for (title in listOf("first", "second")) {
            val sessionAttempts = submitted.filter { it.title == title }
            assertEquals(4, sessionAttempts.size)
            assertTrue(routeOf(sessionAttempts[1]).size < routeOf(sessionAttempts[0]).size)
            assertTrue(routeOf(sessionAttempts[2]).size < routeOf(sessionAttempts[1]).size)
            assertFalse(sessionAttempts.last().exerciseRouteResult is ExerciseRouteResult.Data)
        }
    }

    @Test
    fun transformedCandidatesAreSubmittedEvenAfterOrdinaryRetriesAreExhausted() = runBlocking {
        val submitted = mutableListOf<ExerciseSessionRecord>()
        val client = client { records ->
            val session = records.single() as ExerciseSessionRecord
            submitted.add(session)
            when {
                submitted.size <= 5 -> throw IllegalStateException("temporary failure")
                session.exerciseRouteResult is ExerciseRouteResult.Data -> throw sizeError(85, 100)
            }
        }

        HealthConnectRecordWriter(stringProvider, retryDelay = {}).insertRecords(
            listOf(session(100, route(100) { index ->
                (if (index % 2 == 0) 0.0 else 0.0002) to index * 0.000001
            })),
            client
        )

        assertEquals(9, submitted.size)
        assertTrue(routeOf(submitted[6]).size < routeOf(submitted[5]).size)
        assertTrue(routeOf(submitted[7]).size < routeOf(submitted[6]).size)
        assertFalse(submitted.last().exerciseRouteResult is ExerciseRouteResult.Data)
    }

    @Test
    fun routeLessFallbackFailureUsesOrdinaryRetriesWithoutFurtherRecovery() = runBlocking {
        val submitted = mutableListOf<ExerciseSessionRecord>()
        val client = client { records ->
            val session = records.single() as ExerciseSessionRecord
            submitted.add(session)
            throw sizeError(85, 100)
        }
        val exception = try {
            HealthConnectRecordWriter(stringProvider, retryDelay = {}).insertRecords(
                listOf(session(100, route(100) { index ->
                    (if (index % 2 == 0) 0.0 else 0.0002) to index * 0.000001
                })),
                client
            )
            null
        } catch (e: SyncException) {
            e
        }

        assertNotNull(exception)
        assertEquals(9, submitted.size)
        assertEquals(6, submitted.takeLast(6).count { it.exerciseRouteResult !is ExerciseRouteResult.Data })
    }

    @Test
    fun unrelatedErrorsRetryWithoutRemovingRoute() = runBlocking {
        val submitted = mutableListOf<ExerciseSessionRecord>()
        val client = client { records ->
            submitted.add(records.single() as ExerciseSessionRecord)
            throw IllegalStateException("permission denied")
        }
        val exception = try {
            HealthConnectRecordWriter(stringProvider, retryDelay = {}).insertRecords(listOf(session(100)), client)
            null
        } catch (e: SyncException) {
            e
        }

        assertNotNull(exception)
        assertEquals(6, submitted.size)
        assertTrue(submitted.all { it.exerciseRouteResult is ExerciseRouteResult.Data })
    }

    @Test
    fun malformedErrorsNonExerciseRecordsAndAlreadyRouteLessSessionsAreNotTransformed() = runBlocking {
        val records = listOf(session(100))
        assertNull(HealthConnectRecordWriter.shrinkOversizedRoute(records, IllegalStateException("permission denied")))
        assertNull(HealthConnectRecordWriter.shrinkOversizedRoute(records, sizeError(100, 100)))
        assertNull(HealthConnectRecordWriter.shrinkOversizedRoute(records, IllegalStateException("limit: 100, was: 200")))

        val steps = stepsRecord(100)
        assertNull(HealthConnectRecordWriter.shrinkOversizedRoute(listOf(steps), sizeError(85, 100)))

        val submitted = mutableListOf<ExerciseSessionRecord>()
        val routeLessSession = session(100, route = null)
        val client = client { attempt ->
            submitted.add(attempt.single() as ExerciseSessionRecord)
            throw sizeError(85, 100)
        }
        val exception = try {
            HealthConnectRecordWriter(stringProvider, retryDelay = {}).insertRecords(listOf(routeLessSession), client)
            null
        } catch (e: SyncException) {
            e
        }

        assertNotNull(exception)
        assertEquals(6, submitted.size)
        assertTrue(submitted.all { it.exerciseRouteResult !is ExerciseRouteResult.Data })
    }
}
