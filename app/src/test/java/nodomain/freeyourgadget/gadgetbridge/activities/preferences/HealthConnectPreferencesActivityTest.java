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
package nodomain.freeyourgadget.gadgetbridge.activities.preferences;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.os.Bundle;

import androidx.fragment.app.Fragment;
import androidx.work.Configuration;
import androidx.work.WorkManager;

import org.junit.Before;
import org.junit.Test;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ActivityController;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment;
import nodomain.freeyourgadget.gadgetbridge.activities.HealthConnectInitialSyncDialog;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.PermissionsResultOutcome;

public class HealthConnectPreferencesActivityTest extends TestBase {
    @Before
    public void initializeWorkManager() {
        if (!WorkManager.isInitialized()) {
            final Executor executor = Executors.newSingleThreadExecutor(runnable -> {
                final Thread thread = new Thread(runnable, "health-connect-test-worker");
                thread.setDaemon(true);
                return thread;
            });
            WorkManager.initialize(
                    app,
                    new Configuration.Builder()
                            .setExecutor(executor)
                            .setTaskExecutor(executor)
                            .build());
        }
    }

    @Test
    public void initialSyncDialogIsDeferredUntilFragmentResumes() {
        final ActivityController<HealthConnectPreferencesActivity> controller =
                Robolectric.buildActivity(HealthConnectPreferencesActivity.class).setup();
        final HealthConnectPreferencesActivity activity = controller.get();
        final HealthConnectPreferencesActivity.HealthConnectPreferencesFragment fragment =
                (HealthConnectPreferencesActivity.HealthConnectPreferencesFragment)
                        activity.getSupportFragmentManager()
                                .findFragmentByTag(AbstractPreferenceFragment.FRAGMENT_TAG);
        assertNotNull(fragment);

        controller.pause();
        final Bundle savedState = new Bundle();
        controller.saveInstanceState(savedState);
        controller.stop();
        assertTrue(activity.getSupportFragmentManager().isStateSaved());

        fragment.applyPermissionResult(
                new PermissionsResultOutcome(true, null, null, 0, false, true, false));

        assertFalse(hasInitialSyncDialog(activity));

        controller.start().resume();
        activity.getSupportFragmentManager().executePendingTransactions();

        assertTrue(hasInitialSyncDialog(activity));
    }

    @Test
    public void detachedPermissionResultDoesNotWritePreferencesOrCrash() {
        final ActivityController<HealthConnectPreferencesActivity> controller =
                Robolectric.buildActivity(HealthConnectPreferencesActivity.class).setup();
        final HealthConnectPreferencesActivity activity = controller.get();
        final HealthConnectPreferencesActivity.HealthConnectPreferencesFragment fragment =
                (HealthConnectPreferencesActivity.HealthConnectPreferencesFragment)
                        activity.getSupportFragmentManager()
                                .findFragmentByTag(AbstractPreferenceFragment.FRAGMENT_TAG);
        assertNotNull(fragment);
        final boolean enabledBefore = nodomain.freeyourgadget.gadgetbridge.GBApplication.getPrefs()
                .getBoolean(nodomain.freeyourgadget.gadgetbridge.util.GBPrefs.HEALTH_CONNECT_ENABLED, false);

        controller.pause().stop().destroy();
        fragment.applyPermissionResult(
                new PermissionsResultOutcome(true, null, null, 0, false, true, false));

        assertEquals(
                enabledBefore,
                nodomain.freeyourgadget.gadgetbridge.GBApplication.getPrefs()
                        .getBoolean(nodomain.freeyourgadget.gadgetbridge.util.GBPrefs.HEALTH_CONNECT_ENABLED, false));
    }

    private static boolean hasInitialSyncDialog(HealthConnectPreferencesActivity activity) {
        for (Fragment fragment : activity.getSupportFragmentManager().getFragments()) {
            if (fragment instanceof HealthConnectInitialSyncDialog) {
                return true;
            }
        }
        return false;
    }
}
