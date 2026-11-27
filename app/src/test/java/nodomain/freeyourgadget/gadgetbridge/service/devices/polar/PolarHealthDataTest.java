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
package nodomain.freeyourgadget.gadgetbridge.service.devices.polar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.protobuf.ByteString;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import nodomain.freeyourgadget.gadgetbridge.devices.polar.PolarPftpSleepSessionProvider;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarActivityProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarRecoveryProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarSleepProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarTypesProto;

public class PolarHealthDataTest {
    private static final ZoneOffset PLUS_TWO = ZoneOffset.ofHours(2);
    // 2026-10-22 00:00 at +02:00
    private static final long MIDNIGHT = LocalDate.of(2026, 10, 22).atStartOfDay(PLUS_TWO).toEpochSecond();

    private static PolarTypesProto.PbDate date() {
        return PolarTypesProto.PbDate.newBuilder().setYear(2026).setMonth(10).setDay(22).build();
    }

    private static PolarTypesProto.PbTime time(final int hour, final int minute, final int second) {
        return PolarTypesProto.PbTime.newBuilder().setHour(hour).setMinute(minute).setSeconds(second).build();
    }

    private static PolarTypesProto.PbLocalDateTime local(final int hour, final int minute, final int second) {
        return PolarTypesProto.PbLocalDateTime.newBuilder().setDate(date()).setTime(time(hour, minute, second))
                .setTimeZoneOffset(120).build();
    }

    private static PolarTypesProto.PbDuration seconds(final int seconds) {
        return PolarTypesProto.PbDuration.newBuilder().setMinutes(seconds / 60).setSeconds(seconds % 60).build();
    }

    @Test
    public void stepsAreBucketedPerMinuteInTheZoneOfTheWatch() {
        final Map<Long, PolarHealthData.Minute> minutes = PolarHealthData.newMinutes();
        PolarHealthData.addSteps(minutes, PolarActivityProto.PbActivitySamples.newBuilder()
                .setStartTime(local(0, 0, 0))
                .setStepsRecordingInterval(seconds(60))
                .addAllStepsSamples(List.of(0, 5, 7))
                .build());

        assertEquals(3, minutes.size());
        assertEquals(0, minutes.get(MIDNIGHT).steps);
        assertEquals(5, minutes.get(MIDNIGHT + 60).steps);
        assertEquals(7, minutes.get(MIDNIGHT + 120).steps);
    }

    @Test
    public void minutesOffTheWristAreMarked() {
        final Map<Long, PolarHealthData.Minute> minutes = PolarHealthData.newMinutes();
        PolarHealthData.addSteps(minutes, PolarActivityProto.PbActivitySamples.newBuilder()
                .setStartTime(local(0, 0, 0))
                .setStepsRecordingInterval(seconds(60))
                .addAllStepsSamples(List.of(3, 0, 0, 0, 4))
                .addActivityInfo(PolarActivityProto.PbActivityInfo.newBuilder()
                        .setValue(PolarActivityProto.PbActivityInfo.ActivityClass.LIGHT).setTimeStamp(local(0, 0, 0)))
                .addActivityInfo(PolarActivityProto.PbActivityInfo.newBuilder()
                        .setValue(PolarActivityProto.PbActivityInfo.ActivityClass.NON_WEAR).setTimeStamp(local(0, 1, 30)))
                .addActivityInfo(PolarActivityProto.PbActivityInfo.newBuilder()
                        .setValue(PolarActivityProto.PbActivityInfo.ActivityClass.LIGHT).setTimeStamp(local(0, 4, 0)))
                .build());

        assertFalse(minutes.get(MIDNIGHT).nonWear);
        assertTrue(minutes.get(MIDNIGHT + 60).nonWear);
        assertTrue(minutes.get(MIDNIGHT + 180).nonWear);
        assertFalse(minutes.get(MIDNIGHT + 240).nonWear);
    }

    @Test
    public void heartRatesAreAveragedPerMinute() {
        final Map<Long, PolarHealthData.Minute> minutes = PolarHealthData.newMinutes();
        PolarHealthData.addHeartRates(minutes, PolarActivityProto.PbAutomaticSampleSessions.newBuilder()
                .setDay(date())
                .addSamples(PolarActivityProto.PbAutomaticHeartRateSamples.newBuilder().setTime(time(0, 1, 5)).addHeartRate(60))
                .addSamples(PolarActivityProto.PbAutomaticHeartRateSamples.newBuilder().setTime(time(0, 1, 35)).addHeartRate(70))
                .build(), PLUS_TWO);

        assertEquals(65, minutes.get(MIDNIGHT + 60).heartRate());
    }

    @Test
    public void dailySummaryIsSpreadOverTheDayWithoutLosingAnything() {
        final Map<Long, PolarHealthData.Minute> minutes = PolarHealthData.newMinutes();
        final PolarActivityProto.PbActivitySamples.Builder samples = PolarActivityProto.PbActivitySamples.newBuilder()
                .setStartTime(local(0, 0, 0))
                .setStepsRecordingInterval(seconds(60))
                .setMetRecordingInterval(seconds(60));
        for (int i = 0; i < 100; i++) {
            samples.addStepsSamples(i % 3);
            samples.addMetSamples(1f + (i % 7) * 0.1f);
        }
        PolarHealthData.addSteps(minutes, samples.build());
        PolarHealthData.addDailySummary(minutes, PolarActivityProto.PbDailySummary.newBuilder()
                .setActivityCalories(132).setActivityDistance(176.8f).build(), LocalDate.of(2026, 10, 22), PLUS_TWO);

        int calories = 0;
        int distanceCm = 0;
        for (final PolarHealthData.Minute minute : minutes.values()) {
            calories += minute.activeCalories;
            distanceCm += minute.distanceCm;
        }
        // The last fraction stays in the carry, the totals are exact up to one unit
        assertEquals(132, calories, 1);
        assertEquals(17680, distanceCm, 1);
    }

    @Test
    public void sleepPhasesBecomeStagesUntilTheNextPhaseOrTheEnd() {
        final List<PolarHealthData.SleepStageValue> stages = PolarHealthData.sleepStages(
                PolarSleepProto.PbSleepAnalysisResult.newBuilder()
                        .setSleepStartTime(PolarTypesProto.PbLocalDateTime.newBuilder().setDate(date()).setTime(time(3, 0, 0))
                                .setTimeZoneOffset(120))
                        .setSleepEndTime(PolarTypesProto.PbLocalDateTime.newBuilder().setDate(date()).setTime(time(4, 0, 0))
                                .setTimeZoneOffset(120))
                        .addSleepwakePhases(PolarSleepProto.PbSleepWakePhase.newBuilder().setSecondsFromSleepStart(0)
                                .setSleepwakeState(PolarSleepProto.PbSleepWakeState.PB_WAKE))
                        .addSleepwakePhases(PolarSleepProto.PbSleepWakePhase.newBuilder().setSecondsFromSleepStart(600)
                                .setSleepwakeState(PolarSleepProto.PbSleepWakeState.PB_NONREM3))
                        .addSleepwakePhases(PolarSleepProto.PbSleepWakePhase.newBuilder().setSecondsFromSleepStart(1800)
                                .setSleepwakeState(PolarSleepProto.PbSleepWakeState.PB_REM))
                        .build());

        assertEquals(3, stages.size());
        assertEquals(PolarPftpSleepSessionProvider.Stage.AWAKE, stages.get(0).stage);
        assertEquals(600, stages.get(0).durationSeconds);
        assertEquals(PolarPftpSleepSessionProvider.Stage.DEEP, stages.get(1).stage);
        assertEquals(1200, stages.get(1).durationSeconds);
        assertEquals((MIDNIGHT + 3 * 3600 + 1800) * 1000L, stages.get(2).startMillis);
        assertEquals(1800, stages.get(2).durationSeconds);
    }

    @Test
    public void respirationIsAveragedPerMinute() {
        final ByteBuffer values = ByteBuffer.allocate(120 * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 120; i++) {
            values.putFloat(i < 60 ? 12f : 16f);
        }
        final List<PolarHealthData.Value> rates = PolarHealthData.respirationRates(PolarRecoveryProto.PbRespirationRate.newBuilder()
                .setDay(date())
                .addChunks(PolarRecoveryProto.PbRespirationRateChunk.newBuilder().setStartTime(time(0, 0, 0))
                        .setBreathsPerMinute(ByteString.copyFrom(values.array())))
                .build(), PLUS_TWO);

        assertEquals(2, rates.size());
        assertEquals(12f, rates.get(0).value, 0.001f);
        assertEquals(16f, rates.get(1).value, 0.001f);
        assertEquals((MIDNIGHT + 60) * 1000L, rates.get(1).timestampMillis);
    }

    @Test
    public void skinTemperatureIsOffsetFromMidnight() {
        final List<PolarHealthData.Temperature> temperatures = PolarHealthData.skinTemperatures(
                PolarRecoveryProto.PbSkinTemperatureContinuous.newBuilder()
                        .addSamples(PolarRecoveryProto.PbSkinTemperatureSample.newBuilder().setTemperature(32.5f))
                        .addSamples(PolarRecoveryProto.PbSkinTemperatureSample.newBuilder().setOffsetMillis(300000).setTemperature(33f))
                        .build(), LocalDate.of(2026, 10, 22), PLUS_TWO);

        assertEquals(2, temperatures.size());
        assertEquals(MIDNIGHT * 1000L + 300000, temperatures.get(1).timestampMillis);
        assertEquals(33f, temperatures.get(1).celsius, 0.001f);
    }

    @Test
    public void cutOffFilesKeepWhatWasWritten() throws Exception {
        final byte[] whole = PolarActivityProto.PbAutomaticSampleSessions.newBuilder()
                .setDay(date())
                .addSamples(PolarActivityProto.PbAutomaticHeartRateSamples.newBuilder()
                        .setTime(PolarTypesProto.PbTime.newBuilder().setHour(1).setMinute(0).setSeconds(0))
                        .addHeartRate(55))
                .addSamples(PolarActivityProto.PbAutomaticHeartRateSamples.newBuilder()
                        .setTime(PolarTypesProto.PbTime.newBuilder().setHour(2).setMinute(0).setSeconds(0))
                        .addHeartRate(60).addHeartRate(61).addHeartRate(62))
                .build().toByteArray();
        final byte[] cut = java.util.Arrays.copyOf(whole, whole.length - 2);

        final PolarActivityProto.PbAutomaticSampleSessions sessions =
                PolarHealthData.parseLenient(PolarActivityProto.PbAutomaticSampleSessions.parser(), cut);

        assertEquals(1, sessions.getSamplesCount());
        assertEquals(55, sessions.getSamples(0).getHeartRate(0));
    }

    @Test
    public void nightlyHistoryEndsOnTheDayItWasWritten() {
        final PolarRecoveryProto.PbNightlyRecoveryHistory history = PolarRecoveryProto.PbNightlyRecoveryHistory.newBuilder()
                .setLastModified(PolarTypesProto.PbSystemDateTime.newBuilder().setDate(date())
                        .setTime(PolarTypesProto.PbTime.newBuilder().setHour(10).setMinute(0).setSeconds(0)))
                .addNightlyRecoveryRmssdValues(56).addNightlyRecoveryRmssdValues(-1).addNightlyRecoveryRmssdValues(80)
                .addNightlyRecoveryMeanRespintValues(4000).addNightlyRecoveryMeanRespintValues(-1).addNightlyRecoveryMeanRespintValues(5000)
                .build();

        final List<PolarHealthData.Night> nights = PolarHealthData.nightlyHistory(history, PLUS_TWO);

        // the middle night was not measured
        assertEquals(2, nights.size());
        assertEquals((MIDNIGHT - 2 * 86400 + 4 * 3600) * 1000L, nights.get(0).timestampMillis);
        assertEquals(56, nights.get(0).rmssd);
        assertEquals(15f, nights.get(0).respirationRate, 0.001f);
        assertEquals((MIDNIGHT + 4 * 3600) * 1000L, nights.get(1).timestampMillis);
        assertEquals(80, nights.get(1).rmssd);
        assertEquals(12f, nights.get(1).respirationRate, 0.001f);
    }

    @Test
    public void nightlyRecoveryIsStampedInItsNight() {
        final PolarHealthData.Night night = PolarHealthData.nightlyRecovery(PolarRecoveryProto.PbNightlyRecoveryStatus.newBuilder()
                .setSleepResultDate(date())
                .setRecoveryIndicator(3)
                .setMeanNightlyRecoveryRMSSD(80)
                .setMeanNightlyRecoveryRespirationInterval(4000)
                .build(), PLUS_TWO);

        assertEquals((MIDNIGHT + 4 * 3600) * 1000L, night.timestampMillis);
        assertEquals(80, night.rmssd);
        assertEquals(15f, night.respirationRate, 0.001f);

        assertNull(PolarHealthData.nightlyRecovery(PolarRecoveryProto.PbNightlyRecoveryStatus.newBuilder()
                .setSleepResultDate(date())
                .setRecoveryIndicator(0)
                .setMeanNightlyRecoveryRMSSD(80)
                .build(), PLUS_TWO));
    }
}
