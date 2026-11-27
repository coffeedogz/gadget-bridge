package nodomain.freeyourgadget.gadgetbridge.service.devices.polar;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.time.ZoneId;

import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarTrainingProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarTypesProto;

/** A training session of the watch (E/&lt;time&gt;/), as shown in the workout list. */
public final class PolarWorkouts {
    private PolarWorkouts() {
    }

    public static final class Workout {
        public final long startMillis;
        public final long endMillis;
        public final ActivityKind kind;
        public final String summaryJson;
        /** The serialized {@code PbExerciseSamples}, from which the details are built. */
        public final byte[] samples;

        Workout(final long startMillis, final long endMillis, final ActivityKind kind, final String summaryJson,
                final byte[] samples) {
            this.startMillis = startMillis;
            this.endMillis = endMillis;
            this.kind = kind;
            this.summaryJson = summaryJson;
            this.samples = samples;
        }
    }

    /** Polar sport ids, as the watch names them in SYS/SPORT/<id>/SPORT.BPB */
    static ActivityKind kind(final long sport) {
        switch ((int) sport) {
            case 1: // Running
            case 4: // Jogging
            case 19: // Road running
            case 72: // Triathlon running
            case 75: // Duathlon running
                return ActivityKind.RUNNING;
            case 2: // Cycling
            case 74: // Triathlon cycling
            case 76: // Duathlon cycling
                return ActivityKind.CYCLING;
            case 3: // Walking
            case 9: // Nordic walking
                return ActivityKind.WALKING;
            case 5: // Mountain biking
            case 79: // Off-road triathlon cycling
            case 81: // Off-road duathlon cycling
                return ActivityKind.MOUNTAIN_BIKE;
            case 6: // Cross-country skiing
                return ActivityKind.CROSS_COUNTRY_SKIING;
            case 7: // Downhill skiing
            case 112: // Telemark skiing
                return ActivityKind.SKIING;
            case 8: // Rowing
                return ActivityKind.ROWING;
            case 10: // Skating
                return ActivityKind.SKATING;
            case 11: // Hiking
                return ActivityKind.HIKING;
            case 12: // Tennis
                return ActivityKind.TENNIS;
            case 13: // Squash
                return ActivityKind.SQUASH;
            case 14: // Badminton
                return ActivityKind.BADMINTON;
            case 15: // Strength training
                return ActivityKind.STRENGTH_TRAINING;
            case 17: // Treadmill running
                return ActivityKind.TREADMILL;
            case 18: // Indoor cycling
                return ActivityKind.INDOOR_CYCLING;
            case 20: // Circuit training
                return ActivityKind.TRAINING;
            case 21: // Gym
                return ActivityKind.INDOOR_FITNESS;
            case 22: // Snowboarding
                return ActivityKind.SNOWBOARDING;
            case 23: // Swimming
                return ActivityKind.SWIMMING;
            case 24: // Freestyle XC skiing
                return ActivityKind.XC_SKATE_SKI;
            case 25: // Classic XC skiing
                return ActivityKind.XC_CLASSIC_SKI;
            case 27: // Trail running
            case 77: // Off-road triathlon running
            case 80: // Off-road duathlon running
                return ActivityKind.TRAIL_RUN;
            case 28: // Ice skating
                return ActivityKind.ICE_SKATING;
            case 29: // Inline skating
                return ActivityKind.INLINE_SKATING;
            case 30: // Roller blading
                return ActivityKind.ROLLER_SKATING;
            case 32: // Group exercise
                return ActivityKind.FITNESS_EXERCISES;
            case 33: // Yoga
                return ActivityKind.YOGA;
            case 34: // HIIT
                return ActivityKind.HIIT;
            case 35: // Golf
                return ActivityKind.GOLF;
            case 36: // Track and field running
                return ActivityKind.TRACK_RUN;
            case 38: // Road cycling
                return ActivityKind.ROAD_BIKE;
            case 39: // Soccer
                return ActivityKind.SOCCER;
            case 40: // Cricket
                return ActivityKind.CRICKET;
            case 41: // Basketball
                return ActivityKind.BASKETBALL;
            case 42: // Baseball
            case 104: // Finnish baseball
                return ActivityKind.BASEBALL;
            case 43: // Rugby
                return ActivityKind.RUGBY;
            case 44: // Field hockey
                return ActivityKind.HOCKEY;
            case 45: // Volleyball
                return ActivityKind.VOLLEYBALL;
            case 46: // Ice hockey
                return ActivityKind.ICE_HOCKEY;
            case 47: // American football
                return ActivityKind.AMERICAN_FOOTBALL;
            case 48: // Handball
                return ActivityKind.HANDBALL;
            case 49: // Beach volleyball
                return ActivityKind.BEACH_VOLLEYBALL;
            case 50: // Futsal
                return ActivityKind.FUTSAL;
            case 51: // Floorball
                return ActivityKind.FLOORBALL;
            case 52: // Dancing
            case 121: // Show
                return ActivityKind.DANCE;
            case 119: // Street
                return ActivityKind.STREET_DANCE;
            case 120: // Latin
                return ActivityKind.LATIN_DANCE;
            case 122: // Ballet
                return ActivityKind.BALLET;
            case 123: // Jazz
                return ActivityKind.JAZZ_DANCE;
            case 124: // Modern
                return ActivityKind.MODERN_DANCE;
            case 125: // Ballroom
                return ActivityKind.BALLROOM_DANCE;
            case 53: // Trotting
                return ActivityKind.EQUESTRIAN;
            case 54: // Riding
                return ActivityKind.HORSE_RIDING;
            case 55: // Cross-trainer
                return ActivityKind.CROSS_TRAINER;
            case 56: // Martial arts
                return ActivityKind.MARTIAL_ARTS;
            case 57: // Functional training
                return ActivityKind.FUNCTIONAL_TRAINING;
            case 61: // Aerobics
                return ActivityKind.AEROBICS;
            case 63: // Step workout
                return ActivityKind.STEP_AEROBICS;
            case 64: // Body&Mind
                return ActivityKind.MIND_AND_BODY;
            case 65: // Pilates
                return ActivityKind.PILATES;
            case 66: // Stretching
                return ActivityKind.STRETCHING;
            case 68: // Triathlon
            case 70: // Off-road triathlon
                return ActivityKind.TRIATHLON;
            case 69: // Duathlon
            case 71: // Off-road duathlon
            case 82: // Multisport
                return ActivityKind.MULTISPORT;
            case 73: // Triathlon swimming
            case 78: // Off-road triathlon swimming
            case 105: // Open water swimming
                return ActivityKind.SWIMMING_OPENWATER;
            case 84: // Orienteering
            case 85: // Ski orienteering
            case 86: // Mountain bike orienteering
                return ActivityKind.ORIENTEERING;
            case 87: // Biathlon
                return ActivityKind.BIATHLON;
            case 88: // Sailing
                return ActivityKind.SAILING;
            case 89: // Wheelchair racing
            case 192: // Wheelchair basketball
                return ActivityKind.PARA_SPORT;
            case 90: // Disc golf
                return ActivityKind.DISC_GOLF;
            case 91: // Table tennis
                return ActivityKind.TABLE_TENNIS;
            case 92: // Ultra running
                return ActivityKind.ULTRA_RUN;
            case 93: // Outdoor climbing
            case 179: // Climbing (outdoor)
                return ActivityKind.ROCK_CLIMBING;
            case 94: // Climbing (indoor)
                return ActivityKind.CLIMB_INDOOR;
            case 95: // Kayaking
                return ActivityKind.KAYAKING;
            case 96: // Canoeing
                return ActivityKind.CANOEING;
            case 97: // Enduro
            case 98: // Road racing
            case 174: // Hard enduro
            case 180: // Enduro
            case 181: // Road racing
                return ActivityKind.MOTORCYCLING;
            case 173: // Motor sports
                return ActivityKind.MOTOR_SPORT;
            case 175: // Car racing
                return ActivityKind.AUTO_RACING;
            case 183: // Motocross
                return ActivityKind.MOTOCROSS;
            case 99: // Snowcross
            case 182: // Snocross
                return ActivityKind.SNOWMOBILING;
            case 100: // Kitesurfing
                return ActivityKind.KITESURFING;
            case 101: // Windsurfing
                return ActivityKind.WINDSURFING;
            case 102: // Surfing
                return ActivityKind.SURFING;
            case 103: // Pool swimming
                return ActivityKind.POOL_SWIM;
            case 107: // Wakeboarding
                return ActivityKind.WAKEBOARDING;
            case 108: // Water skiing
            case 196: // Adaptive water skiing
                return ActivityKind.WATER_SKIING;
            case 109: // Boxing
                return ActivityKind.BOXING;
            case 110: // Kickboxing
                return ActivityKind.KICKBOXING;
            case 111: // Mobility (dynamic)
            case 127: // Mobility (static)
                return ActivityKind.MOBILITY;
            case 113: // Backcountry skiing
                return ActivityKind.BACKCOUNTRY_SKIING;
            case 114: // Gymnastics
                return ActivityKind.GYMNASTICS;
            case 115: // Judo
                return ActivityKind.JUDO;
            case 116: // Snowshoe trekking
                return ActivityKind.SNOWSHOE;
            case 117: // Indoor rowing
                return ActivityKind.ROWING_MACHINE;
            case 118: // Spinning
                return ActivityKind.SPINNING;
            case 126: // Core
                return ActivityKind.CORE_TRAINING;
            case 147: // Curling
                return ActivityKind.CURLING;
            case 153: // Obstacle course racing
                return ActivityKind.OBSTACLE_RACE;
            case 156: // Skateboarding
                return ActivityKind.SKATEBOARDING;
            case 157: // SUP
                return ActivityKind.STAND_UP_PADDLEBOARDING;
            case 158: // Taekwondo
                return ActivityKind.TAEKWONDO;
            case 164: // Water sports
                return ActivityKind.OTHER_WATER_SPORTS;
            case 176: // Padel
                return ActivityKind.PADEL;
            case 177: // Electric biking
                return ActivityKind.E_BIKE;
            case 178: // Cross-country running
                return ActivityKind.CROSS_COUNTRY_RUNNING;
            case 184: // Rope skipping
                return ActivityKind.JUMP_ROPING;
            case 185: // Stair workout
                return ActivityKind.STAIRS;
            case 186: // Ultimate
                return ActivityKind.ULTIMATE_DISC;
            case 189: // Handcycling
                return ActivityKind.HANDCYCLING;
            case 191: // Esports
                return ActivityKind.ESPORTS;
            case 194: // Shooting (indoor)
                return ActivityKind.SHOOTING;
            case 195: // Gravel cycling
                return ActivityKind.GRAVEL_BIKE;
            default:
                return ActivityKind.EXERCISE;
        }
    }

    private static long seconds(final PolarTypesProto.PbDuration duration) {
        return duration.getHours() * 3600L + duration.getMinutes() * 60L + duration.getSeconds();
    }

    @Nullable
    public static Workout parse(@NonNull final PolarTrainingProto.PbTrainingSession session,
                                @Nullable final PolarTrainingProto.PbExerciseBase base, @Nullable final byte[] samples) {
        if (!session.hasStart() || !session.getStart().hasDate()) {
            return null;
        }
        final ZoneId zone = PolarHealthData.zone(session.getStart());
        final long start = PolarHealthData.epochMillis(session.getStart(), zone);
        final long durationSeconds = seconds(session.getDuration());
        final long end = session.hasEnd() && session.getEnd().hasDate()
                ? PolarHealthData.epochMillis(session.getEnd(), PolarHealthData.zone(session.getEnd()))
                : start + durationSeconds * 1000L;
        final long sport = session.hasSport() ? session.getSport().getValue()
                : base != null && base.hasSport() ? base.getSport().getValue() : 0;

        final ActivitySummaryData data = new ActivitySummaryData();
        data.add(ActivitySummaryEntries.ACTIVE_SECONDS, durationSeconds, ActivitySummaryEntries.UNIT_SECONDS);
        if (session.hasCalories()) {
            data.add(ActivitySummaryEntries.CALORIES_BURNT, session.getCalories(), ActivitySummaryEntries.UNIT_KCAL);
        }
        if (session.getDistance() > 0) {
            data.add(ActivitySummaryEntries.DISTANCE_METERS, session.getDistance(), ActivitySummaryEntries.UNIT_METERS);
        }
        if (session.hasHeartRate()) {
            data.add(ActivitySummaryEntries.HR_AVG, session.getHeartRate().getAverage(), ActivitySummaryEntries.UNIT_BPM);
            data.add(ActivitySummaryEntries.HR_MAX, session.getHeartRate().getMaximum(), ActivitySummaryEntries.UNIT_BPM);
        }
        final String[] zoneKeys = {
                ActivitySummaryEntries.HR_ZONE_WARM_UP, ActivitySummaryEntries.HR_ZONE_EASY,
                ActivitySummaryEntries.HR_ZONE_AEROBIC, ActivitySummaryEntries.HR_ZONE_THRESHOLD,
                ActivitySummaryEntries.HR_ZONE_MAXIMUM};
        for (int i = 0; i < zoneKeys.length && i < session.getHeartRateZoneDurationCount(); i++) {
            data.add(zoneKeys[i], seconds(session.getHeartRateZoneDuration(i)), ActivitySummaryEntries.UNIT_SECONDS);
        }
        if (session.hasCardioLoad() && session.getCardioLoad().getExerciseLoad() > 0) {
            data.add(ActivitySummaryEntries.TRAINING_LOAD, session.getCardioLoad().getExerciseLoad(),
                    ActivitySummaryEntries.UNIT_NONE);
        }
        if (session.hasTrainingLoad() && session.getTrainingLoad().hasRecoveryTime()) {
            data.add(ActivitySummaryEntries.RECOVERY_TIME, seconds(session.getTrainingLoad().getRecoveryTime()),
                    ActivitySummaryEntries.UNIT_SECONDS);
        }
        return new Workout(start, end, kind(sport), data.toJson(), samples == null ? new byte[0] : samples);
    }
}
