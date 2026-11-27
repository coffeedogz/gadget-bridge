package nodomain.freeyourgadget.gadgetbridge.service.devices.polar;


import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.Date;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.devices.polar.PolarPftpActivitySampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary;
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummaryDao;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericHrvValueSample;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericRespiratoryRateSample;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericSleepScoreSample;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericMetricSample;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericSleepStageSample;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericTrainingLoadAcuteSample;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericTrainingLoadChronicSample;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericTemperatureSample;
import nodomain.freeyourgadget.gadgetbridge.entities.PolarPftpActivitySample;
import nodomain.freeyourgadget.gadgetbridge.entities.PolarPftpActivitySampleDao;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData;
import nodomain.freeyourgadget.gadgetbridge.model.MetricSample;
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarActivityProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarPftpProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarRecoveryProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarSleepProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarTrainingProto;
import nodomain.freeyourgadget.gadgetbridge.util.GB;

/**
 * Reads the health files of the watch and stores them in the Gadgetbridge database. The files are
 * only read, never deleted, so a sync can be repeated; samples are replaced by timestamp.
 */
public class PolarHealthSync {
    private static final Logger LOG = LoggerFactory.getLogger(PolarHealthSync.class);

    private static final String ROOT = "/U/0/";
    private static final Pattern DAY_DIRECTORY = Pattern.compile("^(\\d{4})(\\d{2})(\\d{2})/$");
    /** The 24/7 heart rate, in files the watch starts anew once Polar Flow took and deleted the last ones */
    private static final String AUTOMATIC_SAMPLES_DIRECTORY = "AUTOS/";
    private static final Pattern AUTOMATIC_SAMPLES_FILE = Pattern.compile("^AUTOS\\d{3}\\.(BPB|GZB)$");

    /** Reads a file of the watch and reports its content, or null when it could not be read. */
    public interface FileReader {
        void get(String path, BiConsumer<String, byte[]> callback);
    }

    private final GBDevice device;
    private final FileReader reader;
    private final Runnable onFinished;

    private final Map<Long, PolarHealthData.Minute> minutes = PolarHealthData.newMinutes();
    private final List<PolarHealthData.SleepStageValue> sleepStages = new ArrayList<>();
    private final List<PolarHealthData.Temperature> temperatures = new ArrayList<>();
    private final List<PolarHealthData.Night> nights = new ArrayList<>();
    private final List<PolarHealthData.Value> respiration = new ArrayList<>();
    private final List<PolarHealthData.Value> sleepScores = new ArrayList<>();
    private final List<PolarWorkouts.Workout> workouts = new ArrayList<>();
    /** The GPS track of the workouts that have one, by start time */
    private final Map<Long, byte[]> routes = new HashMap<>();
    private final List<PolarHealthData.TrainingLoad> trainingLoads = new ArrayList<>();
    private final List<PolarHealthData.Value> restingMetabolicRates = new ArrayList<>();
    private int pending;

    public PolarHealthSync(final GBDevice device, final FileReader reader, final Runnable onFinished) {
        this.device = device;
        this.reader = reader;
        this.onFinished = onFinished;
    }

    public void start() {
        pending = 1;
        reader.get(ROOT, (path, payload) -> {
            if (payload != null) {
                try {
                    for (final PolarPftpProto.PbPFtpEntry entry : PolarPftpProto.PbPFtpDirectory.parseFrom(payload).getEntriesList()) {
                        final Matcher matcher = DAY_DIRECTORY.matcher(entry.getName());
                        if (matcher.matches()) {
                            readDay(LocalDate.of(Integer.parseInt(matcher.group(1)),
                                    Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(3))), ROOT + entry.getName());
                        } else if (AUTOMATIC_SAMPLES_DIRECTORY.equals(entry.getName())) {
                            readAutomaticSamples(ROOT + entry.getName());
                        }
                    }
                } catch (final InvalidProtocolBufferException e) {
                    LOG.warn("Unreadable directory listing", e);
                }
            }
            finishOne();
        });
        read(ROOT + "NR/NRHIST.BPB", payload -> nights.addAll(PolarHealthData.nightlyHistory(
                PolarRecoveryProto.PbNightlyRecoveryHistory.parseFrom(payload), ZoneId.systemDefault())));
    }

    private void readAutomaticSamples(final String directory) {
        pending++;
        reader.get(directory, (path, payload) -> {
            if (payload != null) {
                try {
                    for (final PolarPftpProto.PbPFtpEntry entry : PolarPftpProto.PbPFtpDirectory.parseFrom(payload).getEntriesList()) {
                        final String name = entry.getName();
                        if (AUTOMATIC_SAMPLES_FILE.matcher(name).matches()) {
                            read(directory + name, data -> PolarHealthData.addHeartRates(minutes, PolarHealthData.parseLenient(
                                    PolarActivityProto.PbAutomaticSampleSessions.parser(), name.endsWith(".GZB") ? gunzip(data) : data),
                                    ZoneId.systemDefault()));
                        }
                    }
                } catch (final InvalidProtocolBufferException e) {
                    LOG.warn("Unreadable directory listing {}", directory, e);
                }
            }
            finishOne();
        });
    }

    private void readDay(final LocalDate day, final String directory) {
        // Files are answered in order, so the zone is known once the activity file is parsed
        final ZoneId[] zone = {ZoneId.systemDefault()};
        read(directory + "ACT/ASAMPL0.BPB", payload -> {
            final PolarActivityProto.PbActivitySamples samples = PolarHealthData.parseLenient(PolarActivityProto.PbActivitySamples.parser(), payload);
            zone[0] = PolarHealthData.zone(samples.getStartTime());
            PolarHealthData.addSteps(minutes, samples);
        });
        read(directory + "DSUM/DSUM.BPB", payload -> {
            final PolarActivityProto.PbDailySummary summary = PolarActivityProto.PbDailySummary.parseFrom(payload);
            PolarHealthData.addDailySummary(minutes, summary, day, zone[0]);
            // Until the day is over the watch reports the calories burnt so far, not the rate
            if (summary.getBmrCalories() > 0 && day.isBefore(LocalDate.now(zone[0]))) {
                restingMetabolicRates.add(new PolarHealthData.Value(day.atStartOfDay(zone[0]).toEpochSecond() * 1000L,
                        summary.getBmrCalories()));
            }
        });
        read(directory + "NR/AUTOS.BPB", payload -> {
            final PolarActivityProto.PbAutomaticSampleSessions sessions = PolarHealthData.parseLenient(PolarActivityProto.PbAutomaticSampleSessions.parser(), payload);
            PolarHealthData.addHeartRates(minutes, sessions, zone[0]);
        });
        read(directory + "NR/RESPRATE.BPB", payload ->
                respiration.addAll(PolarHealthData.respirationRates(
                        PolarHealthData.parseLenient(PolarRecoveryProto.PbRespirationRate.parser(), payload), zone[0])));
        read(directory + "NR/NR.BPB", payload -> {
            final PolarHealthData.Night night = PolarHealthData.nightlyRecovery(
                    PolarRecoveryProto.PbNightlyRecoveryStatus.parseFrom(payload), zone[0]);
            if (night != null) {
                nights.add(night);
            }
        });
        read(directory + "SLEEPSCO/SLEEPSCO.BPB", payload ->
                sleepScores.addAll(PolarHealthData.sleepScore(PolarSleepProto.PbSleepScore.parseFrom(payload), zone[0])));
        read(directory + "SLEEP/SLEEPRES.BPB", payload ->
                sleepStages.addAll(PolarHealthData.sleepStages(PolarSleepProto.PbSleepAnalysisResult.parseFrom(payload))));
        read(directory + "TL/DAILYTLR.BPB", payload -> {
            final PolarHealthData.TrainingLoad load = PolarHealthData.trainingLoad(
                    PolarRecoveryProto.PbDailyTrainingLoadAndRecoveryStatus.parseFrom(payload), day, zone[0]);
            if (load != null) {
                trainingLoads.add(load);
            }
        });
        readWorkouts(directory + "E/");
        read(directory + "SKINTEMP/TEMPCONT.BPB", payload ->
                temperatures.addAll(PolarHealthData.skinTemperatures(
                        PolarRecoveryProto.PbSkinTemperatureContinuous.parseFrom(payload), day, zone[0])));
    }

    private static final Pattern TIME_DIRECTORY = Pattern.compile("^\\d{6}/$");

    /** The sessions of a day, each in a directory named after its start time. */
    private void readWorkouts(final String directory) {
        pending++;
        reader.get(directory, (path, payload) -> {
            if (payload != null) {
                try {
                    for (final PolarPftpProto.PbPFtpEntry entry : PolarPftpProto.PbPFtpDirectory.parseFrom(payload).getEntriesList()) {
                        if (TIME_DIRECTORY.matcher(entry.getName()).matches()) {
                            readWorkout(directory + entry.getName());
                        }
                    }
                } catch (final InvalidProtocolBufferException e) {
                    LOG.warn("Unreadable directory listing {}", directory, e);
                }
            }
            finishOne();
        });
    }

    private void readWorkout(final String directory) {
        final PolarTrainingProto.PbTrainingSession[] session = new PolarTrainingProto.PbTrainingSession[1];
        final PolarTrainingProto.PbExerciseBase[] base = new PolarTrainingProto.PbExerciseBase[1];
        read(directory + "TSESS.BPB", payload -> session[0] = PolarTrainingProto.PbTrainingSession.parseFrom(payload), null);
        read(directory + "00/BASE.BPB", payload -> base[0] = PolarTrainingProto.PbExerciseBase.parseFrom(payload), null);
        final byte[][] samples = new byte[1][];
        read(directory + "00/SAMPLES.GZB", payload -> samples[0] = gunzip(payload), null);
        final byte[][] route = new byte[1][];
        read(directory + "00/ROUTE.GZB", payload -> route[0] = gunzip(payload), () -> {
            if (session[0] != null) {
                final PolarWorkouts.Workout workout = PolarWorkouts.parse(session[0], base[0], samples[0]);
                if (workout != null) {
                    workouts.add(workout);
                    if (route[0] != null && route[0].length > 0) {
                        routes.put(workout.startMillis, route[0]);
                    }
                }
            }
        });
    }

    private static byte[] gunzip(final byte[] data) throws InvalidProtocolBufferException {
        try (java.util.zip.GZIPInputStream in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(data))) {
            return readAll(in);
        } catch (final java.io.IOException e) {
            throw new InvalidProtocolBufferException(e);
        }
    }

    private static byte[] readAll(final java.io.InputStream in) throws java.io.IOException {
        final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) {
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private interface Parser {
        void parse(byte[] payload) throws InvalidProtocolBufferException;
    }

    private void read(final String path, final Parser parser) {
        read(path, parser, null);
    }

    /** {@code afterwards} runs once the answer is handled, also when the file is missing. */
    private void read(final String path, final Parser parser, @Nullable final Runnable afterwards) {
        pending++;
        reader.get(path, (p, payload) -> {
            if (payload != null) {
                try {
                    parser.parse(payload);
                } catch (final InvalidProtocolBufferException | RuntimeException e) {
                    LOG.warn("Unreadable {}", path, e);
                }
            }
            if (afterwards != null) {
                afterwards.run();
            }
            finishOne();
        });
    }

    private void finishOne() {
        if (--pending == 0) {
            store();
            onFinished.run();
        }
    }

    /** Keeps a GPS track as a file next to the other exported data, for the track provider. */
    @Nullable
    private String saveRoute(final long startMillis, final byte[] route) {
        try {
            final File file = new File(device.getDeviceCoordinator().getWritableExportDirectory(device, true),
                    "polarRoutes" + File.separator + startMillis + ".bpb");
            final File parent = file.getParentFile();
            if (parent != null) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(route);
            }
            return file.getAbsolutePath();
        } catch (final IOException e) {
            LOG.warn("Failed to save the route of the workout at {}", startMillis, e);
            return null;
        }
    }

    private static void storeWorkout(final DaoSession session, final Long deviceId, final Long userId,
                                     final PolarWorkouts.Workout workout, @Nullable final String routePath) {
        final BaseActivitySummaryDao dao = session.getBaseActivitySummaryDao();
        BaseActivitySummary summary = dao.queryBuilder().where(
                BaseActivitySummaryDao.Properties.DeviceId.eq(deviceId),
                BaseActivitySummaryDao.Properties.StartTime.eq(new Date(workout.startMillis))).unique();
        final boolean exists = summary != null;
        if (!exists) {
            summary = new BaseActivitySummary();
            summary.setDeviceId(deviceId);
            summary.setUserId(userId);
            summary.setStartTime(new Date(workout.startMillis));
        }
        summary.setEndTime(new Date(workout.endMillis));
        summary.setActivityKind(workout.kind.getCode());
        summary.setRawSummaryData(workout.samples);
        if (routePath != null) {
            summary.setRawDetailsPath(routePath);
            // The workout screen only shows a map for workouts flagged to have one
            final ActivitySummaryData data = ActivitySummaryData.fromJson(workout.summaryJson);
            if (data != null) {
                data.setHasGps(true);
                summary.setSummaryData(data.toJson());
            } else {
                summary.setSummaryData(workout.summaryJson);
            }
        } else {
            summary.setSummaryData(workout.summaryJson);
        }
        dao.insertOrReplace(summary);
    }

    private void store() {
        try (DBHandler db = GBApplication.acquireDB()) {
            final DaoSession session = db.getDaoSession();
            final Long userId = DBHelper.getUser(session).getId();
            final Long deviceId = DBHelper.getDevice(device, session).getId();

            // The watch rotates its files, so a minute may be stored already with values this sync
            // no longer has; keep those instead of overwriting them with "not measured"
            final Map<Integer, PolarPftpActivitySample> stored = new HashMap<>();
            if (!minutes.isEmpty()) {
                final TreeMap<Long, PolarHealthData.Minute> sorted = (TreeMap<Long, PolarHealthData.Minute>) minutes;
                for (final PolarPftpActivitySample sample : session.getPolarPftpActivitySampleDao().queryBuilder()
                        .where(PolarPftpActivitySampleDao.Properties.DeviceId.eq(deviceId),
                                PolarPftpActivitySampleDao.Properties.Timestamp.between(
                                        sorted.firstKey().intValue(), sorted.lastKey().intValue()))
                        .list()) {
                    stored.put(sample.getTimestamp(), sample);
                }
            }

            final List<PolarPftpActivitySample> activity = new ArrayList<>(minutes.size());
            for (final Map.Entry<Long, PolarHealthData.Minute> entry : minutes.entrySet()) {
                final PolarHealthData.Minute minute = entry.getValue();
                final PolarPftpActivitySample old = stored.get(entry.getKey().intValue());
                final PolarPftpActivitySample sample = new PolarPftpActivitySample();
                sample.setTimestamp(entry.getKey().intValue());
                sample.setDeviceId(deviceId);
                sample.setUserId(userId);
                if (minute.steps < 0 && old != null) {
                    sample.setSteps(old.getSteps());
                    sample.setDistanceCm(old.getDistanceCm());
                    sample.setActiveCalories(old.getActiveCalories());
                } else {
                    sample.setSteps(minute.steps);
                    sample.setDistanceCm(minute.distanceCm);
                    sample.setActiveCalories(minute.activeCalories);
                }
                sample.setHeartRate(minute.heartRate() < 0 && old != null ? old.getHeartRate() : minute.heartRate());
                if (minute.nonWear) {
                    sample.setRawKind(ActivityKind.NOT_WORN.getCode());
                } else if (sample.getSteps() >= 0 || sample.getHeartRate() > 0) {
                    sample.setRawKind(ActivityKind.ACTIVITY.getCode());
                } else {
                    sample.setRawKind(old != null ? old.getRawKind() : ActivitySample.NOT_MEASURED);
                }
                activity.add(sample);
            }
            new PolarPftpActivitySampleProvider(device, session).addGBActivitySamples(activity);

            final List<GenericSleepStageSample> stages = new ArrayList<>(sleepStages.size());
            for (final PolarHealthData.SleepStageValue stage : sleepStages) {
                final GenericSleepStageSample sample = new GenericSleepStageSample();
                sample.setTimestamp(stage.startMillis);
                sample.setDeviceId(deviceId);
                sample.setUserId(userId);
                sample.setDuration(stage.durationSeconds);
                sample.setStage(stage.stage);
                stages.add(sample);
            }
            session.getGenericSleepStageSampleDao().insertOrReplaceInTx(stages);

            final List<GenericTemperatureSample> skin = new ArrayList<>(temperatures.size());
            for (final PolarHealthData.Temperature temperature : temperatures) {
                final GenericTemperatureSample sample = new GenericTemperatureSample();
                sample.setTimestamp(temperature.timestampMillis);
                sample.setDeviceId(deviceId);
                sample.setUserId(userId);
                sample.setTemperature(temperature.celsius);
                sample.setTemperatureType(TemperatureSample.TYPE_SKIN);
                sample.setTemperatureLocation(TemperatureSample.LOCATION_WRIST);
                skin.add(sample);
            }
            session.getGenericTemperatureSampleDao().insertOrReplaceInTx(skin);

            final List<GenericHrvValueSample> hrvSamples = new ArrayList<>();
            for (final PolarHealthData.Night night : nights) {
                if (night.respirationRate > 0) {
                    respiration.add(new PolarHealthData.Value(night.timestampMillis, night.respirationRate));
                }
                if (night.rmssd <= 0) {
                    continue;
                }
                final GenericHrvValueSample sample = new GenericHrvValueSample();
                sample.setTimestamp(night.timestampMillis);
                sample.setDeviceId(deviceId);
                sample.setUserId(userId);
                sample.setValue(night.rmssd);
                hrvSamples.add(sample);
            }
            session.getGenericHrvValueSampleDao().insertOrReplaceInTx(hrvSamples);

            final List<GenericRespiratoryRateSample> breathing = new ArrayList<>();
            for (final PolarHealthData.Value value : respiration) {
                final GenericRespiratoryRateSample sample = new GenericRespiratoryRateSample();
                sample.setTimestamp(value.timestampMillis);
                sample.setDeviceId(deviceId);
                sample.setUserId(userId);
                sample.setRespiratoryRate(value.value);
                breathing.add(sample);
            }
            session.getGenericRespiratoryRateSampleDao().insertOrReplaceInTx(breathing);

            final List<GenericSleepScoreSample> scores = new ArrayList<>();
            for (final PolarHealthData.Value value : sleepScores) {
                final GenericSleepScoreSample sample = new GenericSleepScoreSample();
                sample.setTimestamp(value.timestampMillis);
                sample.setDeviceId(deviceId);
                sample.setUserId(userId);
                sample.setSleepScore((int) value.value);
                scores.add(sample);
            }
            session.getGenericSleepScoreSampleDao().insertOrReplaceInTx(scores);

            final List<GenericTrainingLoadAcuteSample> acute = new ArrayList<>();
            final List<GenericTrainingLoadChronicSample> chronic = new ArrayList<>();
            // 0 means "not computed yet": a new user has an acute load weeks before a chronic one
            for (final PolarHealthData.TrainingLoad load : trainingLoads) {
                if (Math.round(load.acute) > 0) {
                    final GenericTrainingLoadAcuteSample a = new GenericTrainingLoadAcuteSample();
                    a.setTimestamp(load.timestampMillis);
                    a.setDeviceId(deviceId);
                    a.setUserId(userId);
                    a.setValue(Math.round(load.acute));
                    acute.add(a);
                }
                if (Math.round(load.chronic) > 0) {
                    final GenericTrainingLoadChronicSample c = new GenericTrainingLoadChronicSample();
                    c.setTimestamp(load.timestampMillis);
                    c.setDeviceId(deviceId);
                    c.setUserId(userId);
                    c.setValue(Math.round(load.chronic));
                    chronic.add(c);
                }
            }
            session.getGenericTrainingLoadAcuteSampleDao().insertOrReplaceInTx(acute);
            session.getGenericTrainingLoadChronicSampleDao().insertOrReplaceInTx(chronic);

            final List<GenericMetricSample> metrics = new ArrayList<>();
            for (final PolarHealthData.Value value : restingMetabolicRates) {
                final GenericMetricSample sample = new GenericMetricSample();
                sample.setTimestamp(value.timestampMillis);
                sample.setDeviceId(deviceId);
                sample.setUserId(userId);
                sample.setMetric(MetricSample.Metric.GENERIC_RESTING_METABOLIC_RATE, value.value);
                metrics.add(sample);
            }
            session.getGenericMetricSampleDao().insertOrReplaceInTx(metrics);

            for (final PolarWorkouts.Workout workout : workouts) {
                final byte[] route = routes.get(workout.startMillis);
                storeWorkout(session, deviceId, userId, workout, route != null ? saveRoute(workout.startMillis, route) : null);
            }

            LOG.info("Stored {} workouts, {} training load days, {} resting metabolic rates", workouts.size(), trainingLoads.size(), metrics.size());
            LOG.info("Stored {} HRV, {} respiration, {} sleep score samples", hrvSamples.size(), breathing.size(), scores.size());
            LOG.info("Stored {} activity minutes, {} sleep stages, {} skin temperatures",
                    activity.size(), stages.size(), skin.size());
        } catch (final Exception e) {
            GB.toast("Polar sync failed: " + e.getMessage(), android.widget.Toast.LENGTH_LONG, GB.ERROR, e);
        }
    }
}
