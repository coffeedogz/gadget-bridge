package nodomain.freeyourgadget.gadgetbridge.service.devices.polar;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;
import com.google.protobuf.Parser;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import nodomain.freeyourgadget.gadgetbridge.devices.polar.PolarPftpSleepSessionProvider;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarActivityProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarRecoveryProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarSleepProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarTypesProto;

/**
 * Turns the health files of the Ignite 3 (activity samples, 24/7 heart rate, sleep, skin
 * temperature) into plain values. All times are seconds or milliseconds since the epoch.
 */
public final class PolarHealthData {
    private static final Logger LOG = LoggerFactory.getLogger(PolarHealthData.class);

    private PolarHealthData() {
    }

    /**
     * Parses a file the watch may still be writing to. Its last message can be cut off, and the
     * parser would throw away everything before the cut; this keeps what was read.
     */
    @SuppressWarnings("unchecked")
    public static <T extends MessageLite> T parseLenient(final Parser<T> parser, final byte[] data)
            throws InvalidProtocolBufferException {
        try {
            return parser.parseFrom(data);
        } catch (final InvalidProtocolBufferException e) {
            final MessageLite partial = e.getUnfinishedMessage();
            if (partial == null) {
                throw e;
            }
            LOG.debug("Using the readable part of a cut off file: {}", e.getMessage());
            return (T) partial;
        }
    }

    /** Steps and mean heart rate of one minute, -1 for "not measured". */
    public static final class Minute {
        public int steps = -1;
        /** The watch classed the minute as off the wrist. */
        public boolean nonWear;
        public int distanceCm;
        public int activeCalories;
        /** MET above resting times seconds, what the daily calories are shared by. */
        private double metExcess;
        private int heartRateSum;
        private int heartRateCount;

        public int heartRate() {
            return heartRateCount == 0 ? -1 : Math.round(heartRateSum / (float) heartRateCount);
        }
    }

    public static final class SleepStageValue {
        public final long startMillis;
        public final int durationSeconds;
        public final int stage;

        SleepStageValue(final long startMillis, final int durationSeconds, final int stage) {
            this.startMillis = startMillis;
            this.durationSeconds = durationSeconds;
            this.stage = stage;
        }
    }

    public static final class Temperature {
        public final long timestampMillis;
        public final float celsius;

        Temperature(final long timestampMillis, final float celsius) {
            this.timestampMillis = timestampMillis;
            this.celsius = celsius;
        }
    }

    /** One value of a time series, in milliseconds since the epoch. */
    public static final class Value {
        public final long timestampMillis;
        public final float value;

        Value(final long timestampMillis, final float value) {
            this.timestampMillis = timestampMillis;
            this.value = value;
        }
    }

    /** Cardio load of one day: the short (acute) and the long term (chronic) average. */
    public static final class TrainingLoad {
        public final long timestampMillis;
        public final float acute;
        public final float chronic;

        TrainingLoad(final long timestampMillis, final float acute, final float chronic) {
            this.timestampMillis = timestampMillis;
            this.acute = acute;
            this.chronic = chronic;
        }
    }

    /** Minutes by start second, rounded down to the minute. */
    public static Map<Long, Minute> newMinutes() {
        return new TreeMap<>();
    }

    private static Minute minute(final Map<Long, Minute> minutes, final long epochSecond) {
        return minutes.computeIfAbsent(epochSecond - Math.floorMod(epochSecond, 60L), k -> new Minute());
    }

    /** Zone of the watch while it recorded {@code start}, the phone's zone if the file has none. */
    public static ZoneId zone(@Nullable final PolarTypesProto.PbLocalDateTime start) {
        if (start != null && start.hasTimeZoneOffset()) {
            return ZoneOffset.ofTotalSeconds(start.getTimeZoneOffset() * 60);
        }
        return ZoneId.systemDefault();
    }

    static long epochMillis(final PolarTypesProto.PbLocalDateTime time, final ZoneId zone) {
        return epochSecond(time.getDate(), time.getTime(), zone) * 1000L + time.getTime().getMillis();
    }

    private static long epochSecond(final PolarTypesProto.PbDate date, final PolarTypesProto.PbTime time, final ZoneId zone) {
        return LocalDate.of(date.getYear(), date.getMonth(), date.getDay())
                .atTime(time.getHour(), time.getMinute(), time.getSeconds())
                .atZone(zone).toEpochSecond();
    }

    public static void addSteps(final Map<Long, Minute> minutes, final PolarActivityProto.PbActivitySamples samples) {
        if (!samples.hasStartTime() || !samples.getStartTime().hasDate()) {
            return;
        }
        final PolarTypesProto.PbLocalDateTime start = samples.getStartTime();
        final PolarTypesProto.PbDuration interval = samples.getStepsRecordingInterval();
        final int intervalSeconds = interval.getHours() * 3600 + interval.getMinutes() * 60 + interval.getSeconds();
        if (intervalSeconds <= 0) {
            return;
        }
        final long first = epochSecond(start.getDate(), start.getTime(), zone(start));
        final PolarTypesProto.PbDuration metInterval = samples.getMetRecordingInterval();
        final int metSeconds = metInterval.getHours() * 3600 + metInterval.getMinutes() * 60 + metInterval.getSeconds();
        if (metSeconds > 0) {
            int metIndex = 0;
            for (final float met : samples.getMetSamplesList()) {
                minute(minutes, first + (long) metIndex++ * metSeconds).metExcess += Math.max(met - 1f, 0f) * metSeconds;
            }
        }
        int index = 0;
        for (final int steps : samples.getStepsSamplesList()) {
            final Minute minute = minute(minutes, first + (long) index++ * intervalSeconds);
            minute.steps = Math.max(minute.steps, 0) + steps;
        }
        // Each activity class holds from its time stamp until the next one, the last until the end
        // of the step samples
        final long end = first + (long) index * intervalSeconds;
        final List<PolarActivityProto.PbActivityInfo> infos = samples.getActivityInfoList();
        for (int i = 0; i < infos.size(); i++) {
            final PolarActivityProto.PbActivityInfo info = infos.get(i);
            if (info.getValue() != PolarActivityProto.PbActivityInfo.ActivityClass.NON_WEAR || !info.hasTimeStamp()) {
                continue;
            }
            final long from = epochSecond(info.getTimeStamp().getDate(), info.getTimeStamp().getTime(), zone(start));
            final long to = i + 1 < infos.size() && infos.get(i + 1).hasTimeStamp()
                    ? epochSecond(infos.get(i + 1).getTimeStamp().getDate(), infos.get(i + 1).getTimeStamp().getTime(), zone(start))
                    : end;
            for (long second = from - Math.floorMod(from, 60L); second < to; second += 60) {
                minute(minutes, second).nonWear = true;
            }
        }
    }

    /**
     * Spreads the calories and distance the watch counted for {@code day} over that day's minutes:
     * calories by MET above rest, distance by steps, so the daily totals stay exactly the watch's.
     */
    public static void addDailySummary(final Map<Long, Minute> minutes, final PolarActivityProto.PbDailySummary summary,
                                       final LocalDate day, final ZoneId zone) {
        final long from = day.atStartOfDay(zone).toEpochSecond();
        final Map<Long, Minute> dayMinutes = ((TreeMap<Long, Minute>) minutes).subMap(from, day.plusDays(1).atStartOfDay(zone).toEpochSecond());
        double excess = 0;
        long steps = 0;
        for (final Minute minute : dayMinutes.values()) {
            excess += minute.metExcess;
            steps += Math.max(minute.steps, 0);
        }
        // The rounding error is carried to the next minute, so the day adds up to the watch's totals
        double caloriesCarry = 0;
        double distanceCarry = 0;
        for (final Minute minute : dayMinutes.values()) {
            if (excess > 0) {
                caloriesCarry += summary.getActivityCalories() * minute.metExcess / excess;
                minute.activeCalories = (int) Math.floor(caloriesCarry);
                caloriesCarry -= minute.activeCalories;
            }
            if (steps > 0 && summary.hasActivityDistance()) {
                distanceCarry += summary.getActivityDistance() * 100.0 * Math.max(minute.steps, 0) / steps;
                minute.distanceCm = (int) Math.floor(distanceCarry);
                distanceCarry -= minute.distanceCm;
            }
        }
    }

    public static void addHeartRates(final Map<Long, Minute> minutes, final PolarActivityProto.PbAutomaticSampleSessions sessions,
                                     final ZoneId zone) {
        if (!sessions.hasDay()) {
            return;
        }
        for (final PolarActivityProto.PbAutomaticHeartRateSamples sample : sessions.getSamplesList()) {
            if (!sample.hasTime()) {
                continue;
            }
            final long second = epochSecond(sessions.getDay(), sample.getTime(), zone);
            for (final int heartRate : sample.getHeartRateList()) {
                if (heartRate > 0) {
                    final Minute minute = minute(minutes, second);
                    minute.heartRateSum += heartRate;
                    minute.heartRateCount++;
                }
            }
        }
    }

    @NonNull
    public static List<SleepStageValue> sleepStages(final PolarSleepProto.PbSleepAnalysisResult result) {
        final List<SleepStageValue> stages = new ArrayList<>();
        if (!result.hasSleepStartTime() || !result.getSleepStartTime().hasDate() || !result.hasSleepEndTime()
                || !result.getSleepEndTime().hasDate()) {
            return stages;
        }
        final PolarTypesProto.PbLocalDateTime start = result.getSleepStartTime();
        final PolarTypesProto.PbLocalDateTime end = result.getSleepEndTime();
        final long startSecond = epochSecond(start.getDate(), start.getTime(), zone(start));
        final long endSecond = epochSecond(end.getDate(), end.getTime(), zone(end));
        final List<PolarSleepProto.PbSleepWakePhase> phases = result.getSleepwakePhasesList();
        for (int i = 0; i < phases.size(); i++) {
            final long phaseStart = startSecond + phases.get(i).getSecondsFromSleepStart();
            final long phaseEnd = i + 1 < phases.size() ? startSecond + phases.get(i + 1).getSecondsFromSleepStart() : endSecond;
            final int stage = stage(phases.get(i).getSleepwakeState());
            if (stage != 0 && phaseEnd > phaseStart) {
                stages.add(new SleepStageValue(phaseStart * 1000L, (int) (phaseEnd - phaseStart), stage));
            }
        }
        return stages;
    }

    private static int stage(final PolarSleepProto.PbSleepWakeState state) {
        switch (state) {
            case PB_WAKE:
                return PolarPftpSleepSessionProvider.Stage.AWAKE;
            case PB_NONREM12:
                return PolarPftpSleepSessionProvider.Stage.LIGHT;
            case PB_NONREM3:
                return PolarPftpSleepSessionProvider.Stage.DEEP;
            case PB_REM:
                return PolarPftpSleepSessionProvider.Stage.REM;
            default:
                return 0;
        }
    }

    @NonNull
    public static List<Temperature> skinTemperatures(final PolarRecoveryProto.PbSkinTemperatureContinuous temperatures,
                                                     final LocalDate day, final ZoneId zone) {
        final long midnight = day.atStartOfDay(zone).toEpochSecond() * 1000L;
        final List<Temperature> result = new ArrayList<>();
        for (final PolarRecoveryProto.PbSkinTemperatureSample sample : temperatures.getSamplesList()) {
            if (sample.hasTemperature()) {
                result.add(new Temperature(midnight + sample.getOffsetMillis(), sample.getTemperature()));
            }
        }
        return result;
    }

    /** The day's training load, stamped at the start of the day; null if the watch could not calculate it. */
    @Nullable
    public static TrainingLoad trainingLoad(final PolarRecoveryProto.PbDailyTrainingLoadAndRecoveryStatus status,
                                            final LocalDate day, final ZoneId zone) {
        if (!status.hasCardioLoads()) {
            return null;
        }
        final PolarRecoveryProto.PbDailyCardioLoads loads = status.getCardioLoads();
        if (loads.getChronicLoad() <= 0 && loads.getAcuteLoad() <= 0) {
            return null;
        }
        return new TrainingLoad(day.atStartOfDay(zone).toEpochSecond() * 1000L, loads.getAcuteLoad(), loads.getChronicLoad());
    }

    /** System times of the watch are UTC. */
    private static long millis(final PolarTypesProto.PbSystemDateTime time) {
        return epochSecond(time.getDate(), time.getTime(), ZoneOffset.UTC) * 1000L;
    }

    /** Mean breathing rate of every minute, from the one per second values of the watch. */
    @NonNull
    public static List<Value> respirationRates(final PolarRecoveryProto.PbRespirationRate rates, final ZoneId zone) {
        final Map<Long, float[]> sums = new TreeMap<>();
        if (rates.hasDay()) {
            for (final PolarRecoveryProto.PbRespirationRateChunk chunk : rates.getChunksList()) {
                final java.nio.FloatBuffer values = chunk.getBreathsPerMinute().asReadOnlyByteBuffer()
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
                final long start = epochSecond(rates.getDay(), chunk.getStartTime(), zone);
                for (int i = 0; values.hasRemaining(); i++) {
                    final float value = values.get();
                    if (value > 0) {
                        final long second = start + i;
                        final float[] sum = sums.computeIfAbsent(second - Math.floorMod(second, 60L), k -> new float[2]);
                        sum[0] += value;
                        sum[1]++;
                    }
                }
            }
        }
        final List<Value> result = new ArrayList<>(sums.size());
        for (final Map.Entry<Long, float[]> entry : sums.entrySet()) {
            result.add(new Value(entry.getKey() * 1000L, entry.getValue()[0] / entry.getValue()[1]));
        }
        return result;
    }

    /** Overnight HRV (RMSSD in ms) and breathing rate of one night. */
    public static final class Night {
        public final long timestampMillis;
        /** 0 if not measured */
        public final int rmssd;
        /** breaths per minute, 0 if not measured */
        public final float respirationRate;

        Night(final long timestampMillis, final int rmssd, final float respirationRate) {
            this.timestampMillis = timestampMillis;
            this.rmssd = rmssd;
            this.respirationRate = respirationRate;
        }
    }

    /**
     * Nightly values are stamped in the middle of the night they belong to, so they fall into
     * that night's sleep session; 04:00 of the day the night ended is inside it for most sleepers.
     */
    private static long nightTimestamp(final LocalDate day, final ZoneId zone) {
        return day.atTime(4, 0).atZone(zone).toEpochSecond() * 1000L;
    }

    /** The interval between breaths in milliseconds, as breaths per minute */
    private static float breathsPerMinute(final int intervalMillis) {
        return intervalMillis > 0 ? 60000f / intervalMillis : 0f;
    }

    /** The night the watch computed its Nightly Recharge for. */
    @Nullable
    public static Night nightlyRecovery(final PolarRecoveryProto.PbNightlyRecoveryStatus status, final ZoneId zone) {
        // recovery_indicator 0: the watch had no result for the night, yet may keep RMSSD and breathing values
        if (!status.hasSleepResultDate() || status.getRecoveryIndicator() <= 0) {
            return null;
        }
        final PolarTypesProto.PbDate date = status.getSleepResultDate();
        final int rmssd = status.getMeanNightlyRecoveryRMSSD();
        final int breathInterval = status.getMeanNightlyRecoveryRespirationInterval();
        return new Night(nightTimestamp(LocalDate.of(date.getYear(), date.getMonth(), date.getDay()), zone),
                rmssd > 0 && rmssd <= 200 ? rmssd : 0,
                breathInterval >= 2000 && breathInterval <= 15000 ? breathsPerMinute(breathInterval) : 0f);
    }

    /** The nights the watch keeps for its baseline, about four weeks back. */
    @NonNull
    public static List<Night> nightlyHistory(final PolarRecoveryProto.PbNightlyRecoveryHistory history, final ZoneId zone) {
        final List<Night> nights = new ArrayList<>();
        if (!history.hasLastModified() || !history.getLastModified().hasDate()) {
            return nights;
        }
        final PolarTypesProto.PbDate date = history.getLastModified().getDate();
        final LocalDate newest = LocalDate.of(date.getYear(), date.getMonth(), date.getDay());
        final int count = history.getNightlyRecoveryRmssdValuesCount();
        for (int i = 0; i < count; i++) {
            final int rmssd = history.getNightlyRecoveryRmssdValues(i);
            final int interval = i < history.getNightlyRecoveryMeanRespintValuesCount()
                    ? history.getNightlyRecoveryMeanRespintValues(i) : -1;
            if (rmssd <= 0 && interval <= 0) {
                continue;
            }
            nights.add(new Night(nightTimestamp(newest.minusDays(count - 1 - i), zone),
                    Math.max(rmssd, 0), breathsPerMinute(interval)));
        }
        return nights;
    }

    @NonNull
    public static List<Value> sleepScore(final PolarSleepProto.PbSleepScore score, final ZoneId zone) {
        final List<Value> result = new ArrayList<>(1);
        if (score.getSleepScore() <= 0) {
            return result;
        }
        // created_timestamp is the watch's system clock, which may never have been set
        if (score.hasSleepResultDate()) {
            final PolarTypesProto.PbDate date = score.getSleepResultDate();
            result.add(new Value(nightTimestamp(LocalDate.of(date.getYear(), date.getMonth(), date.getDay()), zone),
                    Math.round(score.getSleepScore())));
        } else if (score.hasCreatedTimestamp() && score.getCreatedTimestamp().hasDate()) {
            result.add(new Value(millis(score.getCreatedTimestamp()), Math.round(score.getSleepScore())));
        }
        return result;
    }
}
