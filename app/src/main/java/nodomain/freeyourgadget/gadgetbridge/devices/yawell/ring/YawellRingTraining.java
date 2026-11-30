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
package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring;

import androidx.annotation.NonNull;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Phone-side training session for devices that stream heart rate during a sport session (H59).
 * <p>
 * The state is kept per device address in a static map, so that it survives a reconnection
 * (the device support instance is recreated) and can be read by the device card.
 */
public final class YawellRingTraining {
    public enum State { IDLE, ACTIVE, PAUSED }

    /** Samples further apart than this are not integrated (e.g. while disconnected). */
    static final long MAX_SAMPLE_GAP_MS = 5000;

    private static final Map<String, YawellRingTraining> SESSIONS = new HashMap<>();

    @NonNull
    public static synchronized YawellRingTraining get(@NonNull final String address) {
        final String key = address.toUpperCase(Locale.ROOT);
        YawellRingTraining t = SESSIONS.get(key);
        if (t == null) {
            t = new YawellRingTraining();
            SESSIONS.put(key, t);
        }
        return t;
    }

    private State state = State.IDLE;
    private int activityKind;
    private int lastActivityKind;
    private long startMillis;
    private long pauseStartedMillis;
    private long pausedMillis;
    private long lastSampleMillis;
    private int lastBpm;
    private int hrCount;
    private long hrSum;
    private int hrMin;
    private int hrMax;
    private double kcalTotal;
    private double kcalResting;

    YawellRingTraining() {
    }

    public synchronized State getState() {
        return state;
    }

    public synchronized boolean isRunning() {
        return state != State.IDLE;
    }

    /** The activity kind used last, offered first when starting a new session (0 if unknown). */
    public synchronized int getLastActivityKind() {
        return lastActivityKind;
    }

    public synchronized void setLastActivityKind(final int activityKindCode) {
        lastActivityKind = activityKindCode;
    }

    public synchronized int getActivityKind() {
        return activityKind;
    }

    public synchronized void start(final long now, final int activityKindCode) {
        state = State.ACTIVE;
        activityKind = activityKindCode;
        lastActivityKind = activityKindCode;
        startMillis = now;
        pauseStartedMillis = 0;
        pausedMillis = 0;
        lastSampleMillis = 0;
        lastBpm = 0;
        hrCount = 0;
        hrSum = 0;
        hrMin = 0;
        hrMax = 0;
        kcalTotal = 0;
        kcalResting = 0;
    }

    public synchronized void pause(final long now) {
        if (state != State.ACTIVE) return;
        state = State.PAUSED;
        pauseStartedMillis = now;
        lastSampleMillis = 0;
    }

    public synchronized void resume(final long now) {
        if (state != State.PAUSED) return;
        state = State.ACTIVE;
        pausedMillis += now - pauseStartedMillis;
        pauseStartedMillis = 0;
        lastSampleMillis = 0;
    }

    /** Ends the session and returns a snapshot of it. */
    @NonNull
    public synchronized Summary stop(final long now) {
        if (state == State.PAUSED) {
            pausedMillis += now - pauseStartedMillis;
        }
        final Summary s = snapshot(now);
        state = State.IDLE;
        return s;
    }

    /**
     * Adds a heart rate sample of the active session and integrates the calories since the
     * previous sample.
     */
    public synchronized void addSample(final long now, final int bpm, @NonNull final UserData user) {
        if (state != State.ACTIVE || bpm <= 0) return;
        lastBpm = bpm;
        hrCount++;
        hrSum += bpm;
        if (hrMin == 0 || bpm < hrMin) hrMin = bpm;
        if (bpm > hrMax) hrMax = bpm;
        if (lastSampleMillis > 0) {
            final long dt = now - lastSampleMillis;
            if (dt > 0 && dt <= MAX_SAMPLE_GAP_MS) {
                final double minutes = dt / 60000.0;
                final double resting = restingKcalPerMinute(user);
                final double total = Math.max(keytelKcalPerMinute(bpm, user), resting);
                kcalTotal += total * minutes;
                kcalResting += resting * minutes;
            }
        }
        lastSampleMillis = now;
    }

    @NonNull
    public synchronized Summary snapshot(final long now) {
        long paused = pausedMillis;
        if (state == State.PAUSED) paused += now - pauseStartedMillis;
        final long activeMs = Math.max(0, now - startMillis - paused);
        return new Summary(activityKind, startMillis, now, activeMs / 1000, lastBpm,
                hrCount > 0 ? (int) Math.round((double) hrSum / hrCount) : 0,
                hrMin, hrMax, kcalTotal, kcalResting);
    }

    public static final class Summary {
        public final int activityKind;
        public final long startMillis;
        public final long endMillis;
        public final long activeSeconds;
        public final int lastBpm;
        public final int avgBpm;
        public final int minBpm;
        public final int maxBpm;
        public final double kcalTotal;
        public final double kcalResting;

        Summary(int activityKind, long startMillis, long endMillis, long activeSeconds, int lastBpm,
                int avgBpm, int minBpm, int maxBpm, double kcalTotal, double kcalResting) {
            this.activityKind = activityKind;
            this.startMillis = startMillis;
            this.endMillis = endMillis;
            this.activeSeconds = activeSeconds;
            this.lastBpm = lastBpm;
            this.avgBpm = avgBpm;
            this.minBpm = minBpm;
            this.maxBpm = maxBpm;
            this.kcalTotal = kcalTotal;
            this.kcalResting = kcalResting;
        }

        public double kcalActive() {
            return Math.max(0, kcalTotal - kcalResting);
        }
    }

    /** The user profile values the calorie estimate needs. */
    public static final class UserData {
        public final boolean male;
        public final int weightKg;
        public final int heightCm;
        public final int age;

        public UserData(boolean male, int weightKg, int heightCm, int age) {
            this.male = male;
            this.weightKg = weightKg;
            this.heightCm = heightCm;
            this.age = age;
        }
    }

    /**
     * Energy expenditure from heart rate, Keytel et al. 2005
     * (J Sports Sci 23(3):289-297), in kcal/min. Can be negative at very low heart rates.
     */
    public static double keytelKcalPerMinute(final int bpm, @NonNull final UserData u) {
        final double kj;
        if (u.male) {
            kj = -55.0969 + 0.6309 * bpm + 0.1988 * u.weightKg + 0.2017 * u.age;
        } else {
            kj = -20.4022 + 0.4472 * bpm - 0.1263 * u.weightKg + 0.074 * u.age;
        }
        return kj / 4.184;
    }

    /** Basal metabolic rate (Mifflin-St Jeor), in kcal/min. */
    public static double restingKcalPerMinute(@NonNull final UserData u) {
        final double perDay = 10.0 * u.weightKg + 6.25 * u.heightCm - 5.0 * u.age + (u.male ? 5 : -161);
        return Math.max(0, perDay) / 1440.0;
    }
}
