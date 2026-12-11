/* Copyright (C) 2026 Fabian Pegel

   This file is part of Gadgetbridge.

   Gadgetbridge is free software: you can redistribute it and/or modify
   it under the terms of the GNU Affero General Public License as published
   by the Free Software Foundation, either version 3 of the License, or
   (at your option) any later version.

   Gadgetbridge is distributed in the hope that it will be useful,
   but WITHOUT ANY WARRANTY; without even the implied warranty of
   MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
   GNU Affero General Public License for more details.

   You should have received a copy of the GNU Affero General Public License
   along with this program. If not, see <https://www.gnu.org/licenses/>. */

package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei;

import android.bluetooth.BluetoothAdapter;
import android.os.Looper;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.robolectric.shadows.ShadowLog;

import java.io.IOException;
import java.time.Duration;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.freebuds7.Freebuds7Setting;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;
import nodomain.freeyourgadget.gadgetbridge.util.GB;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

public class HuaweiFreebuds7RefreshTest extends TestBase {
    private GBDevice device;
    private HuaweiFreebuds7Support support;
    private boolean failSending;
    private int queries;

    @Before
    public void setUpSupport() {
        device = new GBDevice("00:00:00:00:00:74", "HUAWEI FreeBuds 7", null, null, DeviceType.HUAWEI_FREEBUDS7);
        device.setState(GBDevice.State.INITIALIZED);
        support = new HuaweiFreebuds7Support() {
            @Override
            void send(final HuaweiPacket packet) throws IOException {
                queries++;
                if (failSending) {
                    throw new IOException("Simulated transport failure");
                }
            }
        };
        support.setContext(device, BluetoothAdapter.getDefaultAdapter(), getContext());
        ShadowLog.clear();
    }

    @After
    public void disposeSupport() {
        support.dispose();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private String latestFeedback() {
        // GB.toast logs messages without displaying Android toasts in local tests.
        final var messages = ShadowLog.getLogsForTag(GB.class.getName());
        return messages.isEmpty() ? null : messages.get(messages.size() - 1).msg;
    }

    @Test
    public void missingResponsesReportFailureAndReleaseBusyState() {
        support.onSendConfiguration(Freebuds7Setting.PREF_REFRESH);
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(device.isBusy());
        assertEquals(getContext().getString(R.string.huawei_freebuds7_refresh_started), latestFeedback());

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(15));
        assertFalse(device.isBusy());
        assertEquals(getContext().getString(R.string.huawei_freebuds7_refresh_failed), latestFeedback());
    }

    @Test
    public void transportFailureDoesNotReportSuccess() {
        failSending = true;
        support.onSendConfiguration(Freebuds7Setting.PREF_REFRESH);
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(device.isBusy());
        assertEquals(getContext().getString(R.string.huawei_freebuds7_refresh_failed), latestFeedback());
    }

    @Test
    public void repeatedRefreshDoesNotStartAnotherBatch() {
        support.onSendConfiguration(Freebuds7Setting.PREF_REFRESH);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4));
        final int firstBatchQueries = queries;
        assertTrue(firstBatchQueries > 0);
        support.onSendConfiguration(Freebuds7Setting.PREF_REFRESH);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4));
        assertEquals(firstBatchQueries, queries);
    }

    @Test
    public void disposingDuringRefreshReportsFailure() {
        support.onSendConfiguration(Freebuds7Setting.PREF_REFRESH);
        shadowOf(Looper.getMainLooper()).idle();
        support.dispose();
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(device.isBusy());
        assertEquals(getContext().getString(R.string.huawei_freebuds7_refresh_failed), latestFeedback());
    }
}
