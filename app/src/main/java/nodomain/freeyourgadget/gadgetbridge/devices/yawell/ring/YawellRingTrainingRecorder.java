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

import android.content.Context;
import android.widget.Toast;

import androidx.annotation.NonNull;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Date;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryData;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries;
import nodomain.freeyourgadget.gadgetbridge.util.GB;

/**
 * Stores a finished phone-side training session as a workout (BaseActivitySummary), which is
 * then shown in the workouts list and synced to Health Connect.
 */
public final class YawellRingTrainingRecorder {
    private static final Logger LOG = LoggerFactory.getLogger(YawellRingTrainingRecorder.class);

    private YawellRingTrainingRecorder() {
    }

    public static void save(@NonNull final GBDevice device, @NonNull final Context context,
                            @NonNull final YawellRingTraining.Summary summary) {
        if (summary.activeSeconds < 60) {
            LOG.info("Training too short ({} s), not saved", summary.activeSeconds);
            GB.toast(context, context.getString(R.string.yawell_training_too_short), Toast.LENGTH_LONG, GB.INFO);
            return;
        }
        final ActivitySummaryData data = new ActivitySummaryData();
        data.add(ActivitySummaryEntries.ACTIVE_SECONDS, summary.activeSeconds, ActivitySummaryEntries.UNIT_SECONDS);
        if (summary.avgBpm > 0) {
            data.add(ActivitySummaryEntries.HR_AVG, summary.avgBpm, ActivitySummaryEntries.UNIT_BPM);
            data.add(ActivitySummaryEntries.HR_MIN, summary.minBpm, ActivitySummaryEntries.UNIT_BPM);
            data.add(ActivitySummaryEntries.HR_MAX, summary.maxBpm, ActivitySummaryEntries.UNIT_BPM);
        }
        final long kcalActive = Math.round(summary.kcalActive());
        if (summary.kcalTotal > 0) {
            data.add(ActivitySummaryEntries.CALORIES_BURNT, kcalActive, ActivitySummaryEntries.UNIT_KCAL);
            data.add(ActivitySummaryEntries.CALORIES_RESTING, Math.round(summary.kcalResting), ActivitySummaryEntries.UNIT_KCAL);
            data.add(ActivitySummaryEntries.CALORIES_TOTAL, Math.round(summary.kcalTotal), ActivitySummaryEntries.UNIT_KCAL);
        }

        final BaseActivitySummary workout = new BaseActivitySummary();
        workout.setStartTime(new Date(summary.startMillis));
        workout.setEndTime(new Date(summary.endMillis));
        workout.setActivityKind(summary.activityKind != 0 ? summary.activityKind : ActivityKind.STRENGTH_TRAINING.getCode());
        workout.setSummaryData(data.toString());

        try (DBHandler db = GBApplication.acquireDB()) {
            final DaoSession session = db.getDaoSession();
            workout.setDevice(DBHelper.getDevice(device, session));
            workout.setUser(DBHelper.getUser(session));
            session.getBaseActivitySummaryDao().insertOrReplace(workout);
            LOG.info("Saved training: {} s active, {} kcal active / {} kcal total, HR avg {} min {} max {}",
                    summary.activeSeconds, kcalActive, Math.round(summary.kcalTotal),
                    summary.avgBpm, summary.minBpm, summary.maxBpm);
        } catch (final Exception e) {
            LOG.error("Failed to save training", e);
            GB.toast(context, context.getString(R.string.yawell_training_save_error), Toast.LENGTH_LONG, GB.ERROR, e);
            return;
        }

        GB.toast(context, context.getString(R.string.yawell_training_saved,
                YawellRingTrainingCardItems.formatDuration(summary.activeSeconds), (int) kcalActive, summary.avgBpm),
                Toast.LENGTH_LONG, GB.INFO);
        // Lets the workouts list refresh and triggers the Health Connect sync on new data
        GB.signalActivityDataFinish(device);
    }
}
