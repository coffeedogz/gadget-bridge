package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind;

public class YawellRingTrainingTest {
    private static final YawellRingTraining.UserData MALE_30_80KG = new YawellRingTraining.UserData(true, 80, 180, 30);

    @Test
    public void keytelFormula() {
        // -55.0969 + 0.6309 * 130 + 0.1988 * 80 + 0.2017 * 30 = 48.875 kJ/min
        assertEquals(48.875 / 4.184, YawellRingTraining.keytelKcalPerMinute(130, MALE_30_80KG), 0.01);
    }

    @Test
    public void restingRate() {
        // Mifflin-St Jeor: 10 * 80 + 6.25 * 180 - 5 * 30 + 5 = 1780 kcal/day
        assertEquals(1780 / 1440.0, YawellRingTraining.restingKcalPerMinute(MALE_30_80KG), 0.0001);
    }

    @Test
    public void sessionExcludesPausesAndGaps() {
        final YawellRingTraining t = new YawellRingTraining();
        final long t0 = 1_000_000L;
        t.start(t0, ActivityKind.STRENGTH_TRAINING.getCode());
        long now = t0;
        for (int i = 1; i <= 600; i++) {
            now = t0 + i * 1000L;
            t.addSample(now, 130, MALE_30_80KG);
        }
        t.pause(now);
        final long pauseStart = now;
        for (int i = 1; i <= 120; i++) {
            t.addSample(pauseStart + i * 1000L, 100, MALE_30_80KG); // ignored while paused
        }
        now = pauseStart + 120_000L;
        t.resume(now);
        for (int i = 1; i <= 300; i++) {
            now += 1000;
            t.addSample(now, 150, MALE_30_80KG);
        }
        now += 30_000; // gap without samples, e.g. while disconnected
        for (int i = 1; i <= 60; i++) {
            now += 1000;
            t.addSample(now, 140, MALE_30_80KG);
        }

        final YawellRingTraining.Summary s = t.stop(now);
        assertEquals(YawellRingTraining.State.IDLE, t.getState());
        assertEquals(ActivityKind.STRENGTH_TRAINING.getCode(), s.activityKind);
        assertEquals(ActivityKind.STRENGTH_TRAINING.getCode(), t.getLastActivityKind());
        assertEquals(600 + 300 + 30 + 60, s.activeSeconds);
        assertEquals(130, s.minBpm);
        assertEquals(150, s.maxBpm);

        // The first sample after start, resume or a gap is not integrated
        final double expectedTotal = 599 / 60.0 * YawellRingTraining.keytelKcalPerMinute(130, MALE_30_80KG)
                + 299 / 60.0 * YawellRingTraining.keytelKcalPerMinute(150, MALE_30_80KG)
                + 59 / 60.0 * YawellRingTraining.keytelKcalPerMinute(140, MALE_30_80KG);
        assertEquals(expectedTotal, s.kcalTotal, 0.5);
        assertTrue(s.kcalActive() > 0 && s.kcalActive() < s.kcalTotal);
    }

    @Test
    public void stopWhilePausedCountsThePauseOnce() {
        final YawellRingTraining t = new YawellRingTraining();
        final long t0 = 1_000_000L;
        t.start(t0, ActivityKind.STRENGTH_TRAINING.getCode());
        t.pause(t0 + 600_000L);

        // The running pause is excluded from the active time while paused...
        assertEquals(600, t.snapshot(t0 + 720_000L).activeSeconds);

        // ...and only once when the session is stopped while paused
        final YawellRingTraining.Summary s = t.stop(t0 + 900_000L);
        assertEquals(600, s.activeSeconds);
        assertEquals(t0 + 900_000L, s.endMillis);
        assertEquals(YawellRingTraining.State.IDLE, t.getState());
    }

    @Test
    public void lowHeartRateNeverBelowResting() {
        final YawellRingTraining.UserData u = new YawellRingTraining.UserData(false, 60, 165, 40);
        final YawellRingTraining t = new YawellRingTraining();
        t.start(0, ActivityKind.RUNNING.getCode());
        for (int i = 1; i <= 61; i++) {
            t.addSample(i * 1000L, 50, u);
        }
        final YawellRingTraining.Summary s = t.stop(61_000);
        assertEquals(0, s.kcalActive(), 0.0001);
        assertEquals(YawellRingTraining.restingKcalPerMinute(u), s.kcalTotal, 0.001);
    }
}
