/*  Copyright (C) 2025-2026 Gideon Zenz, José Rebelo, Manuel, Thomas Kuehne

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

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrack
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.enums.ExerciseCategory
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.fit.enums.GarminSport
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.RecordType
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class WorkoutSyncerUtilsTest {
    private val deviceNamespace = "5b8f29f6-4d82-4c87-87c7-241ca645f42a"

    @Test
    fun workoutMetricChunkWindowsRefuseSpansBeyondHealthConnectSessionLimit() {
        val start = Instant.parse("1970-01-01T00:00:00Z")
        val end = start.plusSeconds(WorkoutSyncerUtils.MAX_WORKOUT_DURATION_SECONDS + 60L)

        assertTrue(
            WorkoutSyncerUtils.workoutMetricChunkWindowStarts(start, end).isEmpty()
        )
    }

    @Test
    fun workoutClientRecordIds_stableAndUniquePerRecordType() {
        val summaryId = 1234L

        val sessionId = WorkoutSyncerUtils.workoutClientRecordId(
            deviceNamespace,
            WorkoutSyncerUtils.RECORD_TYPE_SESSION,
            summaryId
        )
        assertEquals(sessionId, WorkoutSyncerUtils.workoutClientRecordId(
            deviceNamespace,
            WorkoutSyncerUtils.RECORD_TYPE_SESSION,
            summaryId
        ))

        val ids = WorkoutSyncerUtils.WORKOUT_RECORD_TYPES
            .map { WorkoutSyncerUtils.workoutClientRecordId(deviceNamespace, it.kind, summaryId) }

        assertEquals(WorkoutSyncerUtils.WORKOUT_RECORD_TYPES.size, ids.toSet().size)
    }

    @Test
    fun `given different application UUIDs when hashing workout IDs then IDs are stable and distinct`() {
        val firstUuid = "8c52bd31-32df-4792-8932-564c3299f0c0"
        val secondUuid = "fba26ab4-7a17-4dd9-9b34-107637663a50"

        val firstId = WorkoutSyncerUtils.workoutClientRecordId(
            deviceNamespace,
            WorkoutSyncerUtils.RECORD_TYPE_SESSION,
            1234L,
            firstUuid
        )

        assertEquals(
            firstId,
            WorkoutSyncerUtils.workoutClientRecordId(
                deviceNamespace,
                WorkoutSyncerUtils.RECORD_TYPE_SESSION,
                1234L,
                firstUuid
            )
        )
        assertNotEquals(
            firstId,
            WorkoutSyncerUtils.workoutClientRecordId(
                deviceNamespace,
                WorkoutSyncerUtils.RECORD_TYPE_SESSION,
                1234L,
                secondUuid
            )
        )

        val firstChunkId = WorkoutSyncerUtils.workoutMetricChunkClientRecordId(
            deviceNamespace,
            WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE,
            1234L,
            1_700_000_040L,
            firstUuid
        )
        assertEquals(
            firstChunkId,
            WorkoutSyncerUtils.workoutMetricChunkClientRecordId(
                deviceNamespace,
                WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE,
                1234L,
                1_700_000_040L,
                firstUuid
            )
        )
        assertNotEquals(
            firstChunkId,
            WorkoutSyncerUtils.workoutMetricChunkClientRecordId(
                deviceNamespace,
                WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE,
                1234L,
                1_700_000_040L,
                secondUuid
            )
        )
    }

    @Test
    fun clientRecordIds_areNamespacedByGadgetbridgeDevice() {
        val firstDeviceId = clientRecordId(deviceNamespace, RecordType.STEPS, "1700000000")
        val sameEventForSecondDevice = clientRecordId(
            "b2442c9c-9a65-4e8d-a638-71a5060fe2f5",
            RecordType.STEPS,
            "1700000000"
        )

        assertNotEquals(firstDeviceId, sameEventForSecondDevice)
        assertEquals(64, firstDeviceId.length)
        assertEquals(firstDeviceId, clientRecordId(deviceNamespace, RecordType.STEPS, "1700000000"))
    }

    @Test
    fun clientRecordMetadata_usesNamespaceAndStableEventKey() {
        val device = Device(type = Device.TYPE_WATCH, manufacturer = "Acme", model = "Band")
        val base = metadataWithClientRecordNamespace(Metadata.autoRecorded(device), deviceNamespace)

        val firstWrite = clientRecordMetadata(base, RecordType.WEIGHT, 1_700_000_000L, 10L)
        val correction = clientRecordMetadata(base, RecordType.WEIGHT, 1_700_000_000L, 11L)

        assertEquals(firstWrite.clientRecordId, correction.clientRecordId)
        assertEquals(clientRecordId(deviceNamespace, RecordType.WEIGHT, "1700000000"), firstWrite.clientRecordId)
        assertEquals(11L, correction.clientRecordVersion)
    }

    @Test
    fun workoutMetricChunkClientRecordIds_areStableAndUniquePerWindow() {
        val summaryId = 1234L
        val windowStart = 1_700_000_040L
        val id = WorkoutSyncerUtils.workoutMetricChunkClientRecordId(
            deviceNamespace,
            WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE,
            summaryId,
            windowStart
        )

        assertEquals(id, WorkoutSyncerUtils.workoutMetricChunkClientRecordId(
            deviceNamespace,
            WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE,
            summaryId,
            windowStart
        ))
        assertNotEquals(id, WorkoutSyncerUtils.workoutMetricChunkClientRecordId(
            deviceNamespace,
            WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE,
            summaryId,
            windowStart + WorkoutSyncerUtils.METRIC_CHUNK_INTERVAL_SECONDS
        ))
        assertNotEquals(id, WorkoutSyncerUtils.workoutMetricChunkClientRecordId(
            deviceNamespace,
            WorkoutSyncerUtils.RECORD_TYPE_SPEED,
            summaryId,
            windowStart
        ))
        assertNotEquals(
            WorkoutSyncerUtils.workoutClientRecordId(
                deviceNamespace,
                WorkoutSyncerUtils.RECORD_TYPE_HEART_RATE,
                summaryId
            ),
            id
        )
    }

    @Test
    fun workoutRecordMetadata_carriesStableClientIdAndSuppliedVersion() {
        val base = metadataWithClientRecordNamespace(
            Metadata.autoRecorded(Device(Device.TYPE_WATCH, "Acme", "Band")),
            deviceNamespace
        )
        val version = 1_700_000_500_000L

        val metadata = WorkoutSyncerUtils.workoutRecordMetadata(
            base,
            WorkoutSyncerUtils.RECORD_TYPE_DISTANCE,
            1234L,
            version
        )

        assertEquals(
            WorkoutSyncerUtils.workoutClientRecordId(
                deviceNamespace,
                WorkoutSyncerUtils.RECORD_TYPE_DISTANCE,
                1234L
            ),
            metadata.clientRecordId
        )
        assertEquals(version, metadata.clientRecordVersion)
    }

    @Test
    fun workoutRecordMetadata_keepsActiveAndUsesAutomaticForOtherMethods() {
        val device = Device(Device.TYPE_WATCH, "Acme", "Band")
        val active = WorkoutSyncerUtils.workoutRecordMetadata(
            Metadata.activelyRecorded(device),
            WorkoutSyncerUtils.RECORD_TYPE_SESSION,
            1234L,
            1L
        )
        val nonActiveMetadata = listOf(
            Metadata.autoRecorded(device),
            Metadata.manualEntry(device),
            Metadata.unknownRecordingMethod("base", 1L, device)
        ).map { base ->
            WorkoutSyncerUtils.workoutRecordMetadata(
                base,
                WorkoutSyncerUtils.RECORD_TYPE_SESSION,
                1234L,
                1L
            )
        }

        assertEquals(Metadata.RECORDING_METHOD_ACTIVELY_RECORDED, active.recordingMethod)
        assertTrue(nonActiveMetadata.all {
            it.recordingMethod == Metadata.RECORDING_METHOD_AUTOMATICALLY_RECORDED
        })
    }

    @Test
    fun testMapActivityKind_running() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.RUNNING)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.OUTDOOR_RUNNING)
        )
    }

    @Test
    fun testMapActivityKind_walking() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.WALKING)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.OUTDOOR_WALKING)
        )
    }

    @Test
    fun testMapActivityKind_cycling() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.CYCLING)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.OUTDOOR_CYCLING)
        )
    }

    @Test
    fun testMapActivityKind_indoorCycling() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.INDOOR_CYCLING)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.SPINNING)
        )
    }

    @Test
    fun testMapActivityKind_swimming() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.SWIMMING)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.POOL_SWIM)
        )
    }

    @Test
    fun testMapActivityKind_openWaterSwimming() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.SWIMMING_OPENWATER)
        )
    }

    @Test
    fun testMapActivityKind_treadmill() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.TREADMILL)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.INDOOR_RUNNING)
        )
    }

    @Test
    fun testMapActivityKind_strengthTraining() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.STRENGTH_TRAINING)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.WEIGHTLIFTING)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_BOOT_CAMP,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.CROSSFIT)
        )
    }

    @Test
    fun testMapActivityKind_yoga() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_YOGA,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.YOGA)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_YOGA,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.TAI_CHI)
        )
    }

    @Test
    fun testMapActivityKind_sports() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_SOCCER,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.SOCCER)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.BASKETBALL)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_TENNIS,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.TENNIS)
        )
    }

    @Test
    fun testMapActivityKind_hiking() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_HIKING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.HIKING)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_HIKING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.TREKKING)
        )
    }

    @Test
    fun testMapActivityKind_climbing() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_ROCK_CLIMBING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.CLIMBING)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_ROCK_CLIMBING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.ROCK_CLIMBING)
        )
    }

    @Test
    fun testMapActivityKind_skiing() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_SKIING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.SKIING)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_SNOWBOARDING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.SNOWBOARDING)
        )
    }

    @Test
    fun testMapActivityKind_martialArts() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_MARTIAL_ARTS,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.MARTIAL_ARTS)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_MARTIAL_ARTS,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.KARATE)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_MARTIAL_ARTS,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.TAEKWONDO)
        )
    }

    @Test
    fun testMapActivityKind_dancing() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_DANCING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.DANCE)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_DANCING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.ZUMBA)
        )
    }

    @Test
    fun testGarminSports_all() {
        val expectedByType = mapOf(
            ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON to listOf(
                GarminSport.BADMINTON
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_BASEBALL to listOf(
                GarminSport.BASEBALL
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL to listOf(
                GarminSport.BASKETBALL
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING to listOf(
                GarminSport.CYCLING, GarminSport.STREET_CYCLING, GarminSport.ROAD_BIKE,
                GarminSport.MTB, GarminSport.CYCLING_DOWNHILL, GarminSport.CYCLOCROSS,
                GarminSport.E_BIKE, GarminSport.BMX, GarminSport.GRAVEL_BIKE, GarminSport.E_MTB,
                GarminSport.BIKE_COMMUTE, GarminSport.BIKE_TOUR, GarminSport.E_BIKING
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY to listOf(
                GarminSport.CYCLING_SPIN, GarminSport.HANDCYCLING, GarminSport.VIRTUAL_CYCLING,
                GarminSport.BIKE_INDOOR, GarminSport.HANDCYCLING_INDOOR
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_BOXING to listOf(
                GarminSport.BOXING
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_CRICKET to listOf(
                GarminSport.CRICKET
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_DANCING to listOf(
                GarminSport.DANCE
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL to listOf(
                GarminSport.ELLIPTICAL_TRAINER, GarminSport.ELLIPTICAL
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_FOOTBALL_AMERICAN to listOf(
                GarminSport.AMERICAN_FOOTBALL
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_FRISBEE_DISC to listOf(
                GarminSport.DISC_GOLF, GarminSport.ULTIMATE_DISC
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_GOLF to listOf(
                GarminSport.GOLF
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_GUIDED_BREATHING to listOf(
                GarminSport.BREATHING, GarminSport.BREATHWORK, GarminSport.MEDITATION
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_GYMNASTICS to listOf(
                GarminSport.JUMP_ROPE
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING to listOf(
                GarminSport.HIIT
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_HIKING to listOf(
                GarminSport.EXPEDITION, GarminSport.HIKING, GarminSport.TRAIL_HIKE,
                GarminSport.GEOCACHING
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_ICE_HOCKEY to listOf(
                GarminSport.HOCKEY, GarminSport.ICE_HOCKEY, GarminSport.FIELD_HOCKEY,
                GarminSport.LACROSSE
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_ICE_SKATING to listOf(
                GarminSport.ICE_SKATING
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_MARTIAL_ARTS to listOf(
                GarminSport.MIXED_MARTIAL_ARTS, GarminSport.MMA_HIIT
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT to listOf(
                GarminSport.GENERIC, GarminSport.EXERCISE, GarminSport.NAVIGATE,
                GarminSport.TRACK_ME, GarminSport.MAP, GarminSport.ADVENTURE_RACE,
                GarminSport.ANCHOR, GarminSport.INDOOR_TRACK, GarminSport.OBSTACLE_RACING,
                GarminSport.TRANSITION, GarminSport.FITNESS_EQUIPMENT, GarminSport.TRAINING,
                GarminSport.CARDIO, GarminSport.FLYING, GarminSport.MOTORCYCLING, GarminSport.ATV,
                GarminSport.MOTOCROSS, GarminSport.BOATING, GarminSport.DRIVING,
                GarminSport.HORSEBACK_RIDING, GarminSport.HUNTING, GarminSport.FISHING,
                GarminSport.SNOWMOBILING, GarminSport.TACTICAL, GarminSport.STOPWATCH,
                GarminSport.SHOOTING, GarminSport.AUTO_RACING, GarminSport.WINTER_SPORT,
                GarminSport.GRINDING, GarminSport.HEALTH_MONITORING, GarminSport.MARINE,
                GarminSport.VIDEO_GAMING, GarminSport.GAMING, GarminSport.RACKET,
                GarminSport.PARA_SPORT, GarminSport.TEAM_SPORT, GarminSport.WATER_TUBING,
                GarminSport.WATER_SPORT, GarminSport.ARCHERY, GarminSport.MOTOR_SPORTS,
                GarminSport.OVERLAND, GarminSport.TROLLING_MOTOR
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_PADDLING to listOf(
                GarminSport.STAND_UP_PADDLEBOARDING
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_PARAGLIDING to listOf(
                GarminSport.HANG_GLIDING, GarminSport.SKY_DIVING, GarminSport.JUMPMASTER
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_PILATES to listOf(
                GarminSport.PILATES
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_RACQUETBALL to listOf(
                GarminSport.RACQUETBALL
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_ROCK_CLIMBING to listOf(
                GarminSport.MOUNTAINEERING, GarminSport.BACKCOUNTRY_MOUNTAINEERING,
                GarminSport.ROCK_CLIMBING, GarminSport.CLIMB_INDOOR, GarminSport.BOULDERING
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_ROWING to listOf(
                GarminSport.ROWING, GarminSport.PADDLING, GarminSport.KAYAKING,
                GarminSport.RAFTING, GarminSport.CANOEING
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE to listOf(
                GarminSport.INDOOR_ROWING, GarminSport.ROW_INDOOR
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_RUGBY to listOf(
                GarminSport.RUGBY
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING to listOf(
                GarminSport.RUNNING, GarminSport.STREET_RUN, GarminSport.TRAIL_RUN,
                GarminSport.TRACK_RUN, GarminSport.ORIENTEERING, GarminSport.VIRTUAL_RUN,
                GarminSport.ULTRA_RUN, GarminSport.MULTISPORT
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL to listOf(
                GarminSport.TREADMILL
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_SAILING to listOf(
                GarminSport.SAILING, GarminSport.SAIL_RACE, GarminSport.SAIL_EXPEDITION
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_SCUBA_DIVING to listOf(
                GarminSport.DIVING, GarminSport.MULTI_GAS_DIVING, GarminSport.SINGLE_GAS_DIVING,
                GarminSport.GAUGE_DIVING, GarminSport.APNEA_HUNTING, GarminSport.APNEA_DIVING,
                GarminSport.CCR_DIVING, GarminSport.SNORKELING, GarminSport.POOL_APNEA
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_SKATING to listOf(
                GarminSport.INLINE_SKATING
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_SKIING to listOf(
                GarminSport.INDOOR_SKIING, GarminSport.CROSS_COUNTRY_SKIING,
                GarminSport.XC_SKATE_SKI, GarminSport.ALPINE_SKIING,
                GarminSport.TELEMARK_SKIING, GarminSport.BACKCOUNTRY_SKI
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_SNOWBOARDING to listOf(
                GarminSport.SNOWBOARDING, GarminSport.BACKCOUNTRY_SNOWBOARD
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_SNOWSHOEING to listOf(
                GarminSport.SNOWSHOEING
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_SOCCER to listOf(
                GarminSport.SOCCER
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_SOFTBALL to listOf(
                GarminSport.SOFTBALL_FAST_PITCH, GarminSport.SOFTBALL_SLOW_PITCH
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_SQUASH to listOf(
                GarminSport.SQUASH
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING to listOf(
                GarminSport.FLOOR_CLIMBING
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE to listOf(
                GarminSport.STAIR_STEPPER
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING to listOf(
                GarminSport.CALISTHENICS, GarminSport.STRENGTH
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING to listOf(
                GarminSport.STRETCHING, GarminSport.MOBILITY
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_SURFING to listOf(
                GarminSport.SURFING, GarminSport.WAKEBOARDING, GarminSport.WATER_SKIING,
                GarminSport.WINDSURFING, GarminSport.KITESURFING, GarminSport.WAKESURFING
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER to listOf(
                GarminSport.OPENWATER, GarminSport.OPEN_WATER
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL to listOf(
                GarminSport.SWIMMING, GarminSport.POOL_SWIM
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_TABLE_TENNIS to listOf(
                GarminSport.TABLE_TENNIS
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_TENNIS to listOf(
                GarminSport.TENNIS, GarminSport.PLATFORM_TENNIS, GarminSport.PICKLEBALL,
                GarminSport.PADEL
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_VOLLEYBALL to listOf(
                GarminSport.VOLLEYBALL
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING to listOf(
                GarminSport.WALKING, GarminSport.STREET_WALKING, GarminSport.WALK_INDOOR
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_WHEELCHAIR to listOf(
                GarminSport.WHEELCHAIR_PUSH_WALK, GarminSport.INDOOR_PUSH_WALK_SPEED,
                GarminSport.WHEELCHAIR_PUSH_RUN, GarminSport.INDOOR_PUSH_RUN_SPEED
            ),
            ExerciseSessionRecord.EXERCISE_TYPE_YOGA to listOf(
                GarminSport.YOGA_EQUIPMENT, GarminSport.YOGA
            )
        )
        val expected = expectedByType.entries.flatMap { (exerciseType, sports) ->
            sports.map { sport -> sport to exerciseType }
        }.toMap()

        assertEquals(
            "Every GarminSport entry must have an explicit expected Health Connect type",
            GarminSport.entries.toSet(),
            expected.keys
        )

        for ((sport, expectedType) in expected) {
            assertEquals(
                sport.name,
                expectedType,
                WorkoutSyncerUtils.mapActivityKindToExerciseType(sport.activityKind)
            )
        }

        assertNotEquals(
            "Cardio must not be reported as dancing",
            WorkoutSyncerUtils.mapActivityKindToExerciseType(GarminSport.DANCE.activityKind),
            WorkoutSyncerUtils.mapActivityKindToExerciseType(GarminSport.CARDIO.activityKind)
        )
        assertNotEquals(
            "Floor climbing must not be reported as rock climbing",
            WorkoutSyncerUtils.mapActivityKindToExerciseType(GarminSport.ROCK_CLIMBING.activityKind),
            WorkoutSyncerUtils.mapActivityKindToExerciseType(GarminSport.FLOOR_CLIMBING.activityKind)
        )
    }

    @Test
    fun testMapActivityKind_hiit() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.HIIT)
        )
    }

    @Test
    fun testMapActivityKind_pilates() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_PILATES,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.PILATES)
        )
    }

    @Test
    fun testMapActivityKind_rowing() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_ROWING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.ROWING)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.ROWING_MACHINE)
        )
    }

    @Test
    fun testMapActivityKind_golf() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_GOLF,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.GOLF)
        )
    }

    @Test
    fun testMapActivityKind_guidedBreathing() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_GUIDED_BREATHING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.BREATHWORK)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_GUIDED_BREATHING,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.MEDITATION)
        )
    }

    @Test
    fun testMapActivityKind_unknownActivity() {
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.UNKNOWN)
        )
        assertEquals(
            ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT,
            WorkoutSyncerUtils.mapActivityKindToExerciseType(ActivityKind.ARCHERY)
        )
    }

    @Test
    fun testMapActivityKind_allTypesMapToValidExerciseType() {
        // Test that all activity kinds map to a valid exercise type (no exceptions thrown)
        for (activityKind in ActivityKind.entries) {
            val exerciseType = WorkoutSyncerUtils.mapActivityKindToExerciseType(activityKind)
            assertTrue("Exercise type should be a valid int", exerciseType >= 0)
        }
    }

    @Test
    fun buildExerciseSegments_skipsNonStrengthSessions() {
        val sets = listOf(set(1000L, 60.0, 10, ExerciseCategory.CATEGORY_SQUAT))

        val segments = WorkoutSyncerUtils.buildExerciseSegments(
            sets,
            Instant.ofEpochSecond(900),
            Instant.ofEpochSecond(3000),
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
        )

        assertTrue(segments.isEmpty())
    }

    @Test
    fun buildExerciseSegments_mapsActiveSetsAndSkipsRest() {
        val sets = listOf(
            set(1000L, 45.0, 10, ExerciseCategory.CATEGORY_SQUAT),
            set(1075L, 60.0, null, null, setType = 0),
            set(1160L, 30.0, 8, ExerciseCategory.CATEGORY_BENCH_PRESS)
        )

        val segments = WorkoutSyncerUtils.buildExerciseSegments(
            sets,
            Instant.ofEpochSecond(900),
            Instant.ofEpochSecond(3000),
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        )

        assertEquals(2, segments.size)
        assertEquals(Instant.ofEpochSecond(1000), segments[0].startTime)
        assertEquals(Instant.ofEpochSecond(1045), segments[0].endTime)
        assertEquals(10, segments[0].repetitions)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT, segments[0].segmentType)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS, segments[1].segmentType)
    }

    @Test
    fun buildExerciseSegments_clipsToSessionBoundsAndProducesValidSession() {
        val sessionStart = Instant.ofEpochSecond(1000)
        val sessionEnd = Instant.ofEpochSecond(2000)
        val sets = listOf(
            set(900L, 200.0, 5, ExerciseCategory.CATEGORY_SQUAT),
            set(1100L, 300.0, 5, ExerciseCategory.CATEGORY_DEADLIFT),
            set(2500L, 30.0, 5, ExerciseCategory.CATEGORY_PLANK),
            set(1500L, null, 5, ExerciseCategory.CATEGORY_LUNGE)
        )

        val segments = WorkoutSyncerUtils.buildExerciseSegments(
            sets,
            sessionStart,
            sessionEnd,
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        )

        assertEquals(3, segments.size)
        assertEquals(sessionStart, segments.first().startTime)
        assertTrue(segments.all { !it.startTime.isBefore(sessionStart) && !it.endTime.isAfter(sessionEnd) })
        assertTrue(segments.zipWithNext().all { (a, b) -> !a.endTime.isAfter(b.startTime) })

        // Health Connect validates segment bounds, ordering, and session compatibility
        // in the record constructor, so a segment list it rejects never reaches the service.
        ExerciseSessionRecord(
            startTime = sessionStart,
            startZoneOffset = ZoneOffset.UTC,
            endTime = sessionEnd,
            endZoneOffset = ZoneOffset.UTC,
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
            segments = segments,
            metadata = metadata()
        )
    }

    @Test
    fun buildExerciseSegments_clipsSetThatRunsIntoTheNextOne() {
        val sets = listOf(
            set(1000L, 600.0, 5, ExerciseCategory.CATEGORY_SQUAT),
            set(1200L, 60.0, 5, ExerciseCategory.CATEGORY_BENCH_PRESS)
        )

        val segments = WorkoutSyncerUtils.buildExerciseSegments(
            sets,
            Instant.ofEpochSecond(900),
            Instant.ofEpochSecond(3000),
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        )

        assertEquals(2, segments.size)
        assertEquals(Instant.ofEpochSecond(1000), segments[0].startTime)
        assertEquals(Instant.ofEpochSecond(1200), segments[0].endTime)
        assertEquals(Instant.ofEpochSecond(1200), segments[1].startTime)
        assertEquals(Instant.ofEpochSecond(1260), segments[1].endTime)
    }

    @Test
    fun buildExerciseSegments_clipsSetThatOverrunsTheSessionEnd() {
        val sessionEnd = Instant.ofEpochSecond(2000)
        val sets = listOf(set(1500L, 5000.0, 5, ExerciseCategory.CATEGORY_SQUAT))

        val segments = WorkoutSyncerUtils.buildExerciseSegments(
            sets,
            Instant.ofEpochSecond(1000),
            sessionEnd,
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        )

        assertEquals(1, segments.size)
        assertEquals(Instant.ofEpochSecond(1500), segments[0].startTime)
        assertEquals(sessionEnd, segments[0].endTime)
    }

    @Test
    fun mapExerciseCategoryToSegmentType_fallsBackForUnmappedCategories() {
        assertEquals(
            ExerciseSegment.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT,
            WorkoutSyncerUtils.mapExerciseCategoryToSegmentType(null)
        )
        assertEquals(
            ExerciseSegment.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT,
            WorkoutSyncerUtils.mapExerciseCategoryToSegmentType(ExerciseCategory.CATEGORY_UNKNOWN)
        )
        assertEquals(
            ExerciseSegment.EXERCISE_SEGMENT_TYPE_OTHER_WORKOUT,
            WorkoutSyncerUtils.mapExerciseCategoryToSegmentType(ExerciseCategory.CATEGORY_ROW)
        )
    }

    @Test
    fun mapExerciseCategoryToSegmentType_mapsEachKnownCategory() {
        val expected = mapOf(
            ExerciseCategory.CATEGORY_BENCH_PRESS to ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS,
            ExerciseCategory.CATEGORY_CRUNCH to ExerciseSegment.EXERCISE_SEGMENT_TYPE_CRUNCH,
            ExerciseCategory.CATEGORY_CURL to ExerciseSegment.EXERCISE_SEGMENT_TYPE_ARM_CURL,
            ExerciseCategory.CATEGORY_DEADLIFT to ExerciseSegment.EXERCISE_SEGMENT_TYPE_DEADLIFT,
            ExerciseCategory.CATEGORY_HIP_RAISE to ExerciseSegment.EXERCISE_SEGMENT_TYPE_HIP_THRUST,
            ExerciseCategory.CATEGORY_HIP_SWING to ExerciseSegment.EXERCISE_SEGMENT_TYPE_KETTLEBELL_SWING,
            ExerciseCategory.CATEGORY_HYPEREXTENSION to ExerciseSegment.EXERCISE_SEGMENT_TYPE_BACK_EXTENSION,
            ExerciseCategory.CATEGORY_LATERAL_RAISE to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LATERAL_RAISE,
            ExerciseCategory.CATEGORY_LEG_CURL to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_CURL,
            ExerciseCategory.CATEGORY_LEG_RAISE to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LEG_RAISE,
            ExerciseCategory.CATEGORY_LUNGE to ExerciseSegment.EXERCISE_SEGMENT_TYPE_LUNGE,
            ExerciseCategory.CATEGORY_PLANK to ExerciseSegment.EXERCISE_SEGMENT_TYPE_PLANK,
            ExerciseCategory.CATEGORY_PULL_UP to ExerciseSegment.EXERCISE_SEGMENT_TYPE_PULL_UP,
            ExerciseCategory.CATEGORY_SHOULDER_PRESS to ExerciseSegment.EXERCISE_SEGMENT_TYPE_SHOULDER_PRESS,
            ExerciseCategory.CATEGORY_SIT_UP to ExerciseSegment.EXERCISE_SEGMENT_TYPE_SIT_UP,
            ExerciseCategory.CATEGORY_SQUAT to ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT
        )

        for ((category, segmentType) in expected) {
            assertEquals(category.name, segmentType, WorkoutSyncerUtils.mapExerciseCategoryToSegmentType(category))
        }
    }

    @Test
    fun mapExerciseCategoryToSegmentType_allCategoriesAreValidInsideStrengthSessions() {
        val start = Instant.ofEpochSecond(1000)
        val end = Instant.ofEpochSecond(2000)
        val sessionTypes = listOf(
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
            ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING
        )

        for (category in ExerciseCategory.entries) {
            val segment = ExerciseSegment(
                start,
                end,
                WorkoutSyncerUtils.mapExerciseCategoryToSegmentType(category),
                0
            )
            for (sessionType in sessionTypes) {
                ExerciseSessionRecord(
                    startTime = start,
                    startZoneOffset = ZoneOffset.UTC,
                    endTime = end,
                    endZoneOffset = ZoneOffset.UTC,
                    exerciseType = sessionType,
                    segments = listOf(segment),
                    metadata = metadata()
                )
            }
        }
    }

    @Test
    fun buildExerciseSegments_treatsMissingSetTypeAsActive() {
        val sets = listOf(set(1000L, 30.0, 10, ExerciseCategory.CATEGORY_SQUAT, setType = null))

        val segments = WorkoutSyncerUtils.buildExerciseSegments(
            sets,
            Instant.ofEpochSecond(900),
            Instant.ofEpochSecond(3000),
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        )

        assertEquals(1, segments.size)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT, segments[0].segmentType)
    }

    @Test
    fun buildExerciseSegments_usesNextSetStartWhenDurationIsMissing() {
        val sets = listOf(
            set(1000L, null, 10, ExerciseCategory.CATEGORY_SQUAT),
            set(1300L, 30.0, 8, ExerciseCategory.CATEGORY_BENCH_PRESS)
        )

        val segments = WorkoutSyncerUtils.buildExerciseSegments(
            sets,
            Instant.ofEpochSecond(900),
            Instant.ofEpochSecond(3000),
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        )

        assertEquals(2, segments.size)
        assertEquals(Instant.ofEpochSecond(1000), segments[0].startTime)
        assertEquals(Instant.ofEpochSecond(1300), segments[0].endTime)
        assertEquals(Instant.ofEpochSecond(1300), segments[1].startTime)
        assertEquals(Instant.ofEpochSecond(1330), segments[1].endTime)
    }

    @Test
    fun buildExerciseSegments_clipsDurationlessSetAtTheNextSetOfAnyType() {
        val sets = listOf(
            set(1000L, null, 10, ExerciseCategory.CATEGORY_SQUAT),
            set(1060L, 60.0, null, null, setType = 0),
            set(1120L, 30.0, 8, ExerciseCategory.CATEGORY_BENCH_PRESS)
        )

        val segments = WorkoutSyncerUtils.buildExerciseSegments(
            sets,
            Instant.ofEpochSecond(900),
            Instant.ofEpochSecond(3000),
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        )

        assertEquals(2, segments.size)
        assertEquals(Instant.ofEpochSecond(1000), segments[0].startTime)
        assertEquals(Instant.ofEpochSecond(1060), segments[0].endTime)
        assertEquals(Instant.ofEpochSecond(1120), segments[1].startTime)
        assertEquals(Instant.ofEpochSecond(1150), segments[1].endTime)
    }

    @Test
    fun `given infinite duration and a same-time rest set when building segments then uses the next active set`() {
        val sets = listOf(
            set(1000L, Double.POSITIVE_INFINITY, 10, ExerciseCategory.CATEGORY_SQUAT),
            set(1000L, 60.0, null, null, setType = 0),
            set(1100L, 30.0, 8, ExerciseCategory.CATEGORY_BENCH_PRESS)
        )

        val segments = WorkoutSyncerUtils.buildExerciseSegments(
            sets,
            Instant.ofEpochSecond(900),
            Instant.ofEpochSecond(3000),
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        )

        assertEquals(2, segments.size)
        assertEquals(Instant.ofEpochSecond(1000), segments[0].startTime)
        assertEquals(Instant.ofEpochSecond(1100), segments[0].endTime)
        assertEquals(Instant.ofEpochSecond(1100), segments[1].startTime)
        assertEquals(Instant.ofEpochSecond(1130), segments[1].endTime)
    }

    @Test
    fun buildExerciseSegments_dropsTrailingSetWithoutDuration() {
        val sets = listOf(set(1000L, null, 10, ExerciseCategory.CATEGORY_SQUAT))

        val segments = WorkoutSyncerUtils.buildExerciseSegments(
            sets,
            Instant.ofEpochSecond(900),
            Instant.ofEpochSecond(3000),
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        )

        assertTrue(segments.isEmpty())
    }

    private fun set(
        startTimeSec: Long,
        durationSec: Double?,
        repetitions: Int?,
        category: ExerciseCategory?,
        setType: Int? = 1
    ) = ActivityTrack.SetInfo(startTimeSec, durationSec, repetitions, null, setType, null, null, category, null)

    private fun metadata() = Metadata.autoRecorded(Device(Device.TYPE_WATCH, "Acme", "Test"))
}
