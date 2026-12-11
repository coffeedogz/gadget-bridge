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
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Looper;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.activities.multipoint.MultipointDevice;
import nodomain.freeyourgadget.gadgetbridge.activities.multipoint.MultipointPairingActivity;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.freebuds7.Freebuds7Setting;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

public class HuaweiFreebuds7MultipointTest extends TestBase {
    private static final String PHONE = "02:00:00:00:00:01";
    private static final String LAPTOP = "02:00:00:00:00:02";
    private GBDevice device;
    private HuaweiFreebuds7Support support;
    private HuaweiFreebuds7Multipoint multipoint;
    private final List<HuaweiPacket> sent = new ArrayList<>();
    private ArrayList<MultipointDevice> published;
    private boolean failSending;
    private LocalBroadcastManager broadcasts;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(final Context context, final Intent intent) {
            published = intent.getParcelableArrayListExtra(MultipointPairingActivity.EXTRA_DEVICE_LIST);
        }
    };

    @Before
    public void setUpMultipoint() {
        device = new GBDevice("02:00:00:00:00:74", "HUAWEI FreeBuds 7", null, null, DeviceType.HUAWEI_FREEBUDS7);
        device.setState(GBDevice.State.INITIALIZED);
        support = new HuaweiFreebuds7Support() {
            @Override
            void send(final HuaweiPacket packet) throws IOException {
                if (failSending) {
                    throw new IOException("Simulated transport failure");
                }
                sent.add(packet);
            }
        };
        support.setContext(device, BluetoothAdapter.getDefaultAdapter(), getContext());
        multipoint = new HuaweiFreebuds7Multipoint(support, enabled -> {});
        broadcasts = LocalBroadcastManager.getInstance(getContext());
        broadcasts.registerReceiver(receiver, new IntentFilter(MultipointPairingActivity.ACTION_MULTIPOINT_DEVICE_LIST));
    }

    @After
    public void disposeMultipoint() {
        multipoint.dispose();
        broadcasts.unregisterReceiver(receiver);
        support.dispose();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private HuaweiPacket packet(final int command, final HuaweiTLV tlv) {
        return Freebuds7Setting.packet(new HuaweiPacket.ParamsProvider(), 0x2b, command, tlv);
    }

    private HuaweiPacket entry(final int count, final int index, final int address, final boolean connected) {
        return packet(0x31, new HuaweiTLV().put(2, (byte) count).put(3, (byte) index)
                .put(4, new byte[]{(byte) address, 0, 0, 0, 0, 2}).put(5, (byte) (connected ? 1 : 0))
                .put(9, address == 1 ? "Test phone" : "Test laptop"));
    }

    private void action(final String action, final String address) {
        broadcasts.sendBroadcast(new Intent(action).putExtra(GBDevice.EXTRA_DEVICE, device)
                .putExtra(MultipointPairingActivity.EXTRA_DEVICE_ADDRESS, address));
        shadowOf(Looper.getMainLooper()).idle();
    }

    private void loadDevices() {
        action(MultipointPairingActivity.ACTION_MULTIPOINT_GET_DEVICES, null);
        multipoint.receive(packet(0x35, new HuaweiTLV().put(4, new byte[]{1, 0, 0, 0, 0, 2})));
        multipoint.receive(entry(2, 0, 1, true));
        multipoint.receive(entry(2, 1, 2, true));
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void collectsDeviceRecordsAndProtectsCurrentPhone() {
        action(MultipointPairingActivity.ACTION_MULTIPOINT_GET_DEVICES, null);
        multipoint.receive(entry(2, 1, 2, true));
        shadowOf(Looper.getMainLooper()).idle();
        assertNull(published);
        assertTrue(device.isBusy());
        multipoint.receive(entry(2, 0, 1, true));
        multipoint.receive(packet(0x35, new HuaweiTLV().put(4, new byte[]{1, 0, 0, 0, 0, 2})));
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(device.isBusy());
        assertEquals(2, published.size());
        assertEquals(PHONE, published.get(0).getAddress());
        assertFalse(published.get(0).getCanForget());
        assertTrue(published.get(1).getCanForget());
    }

    @Test
    public void missingListsTimeOutWithoutPublishingState() {
        action(MultipointPairingActivity.ACTION_MULTIPOINT_GET_DEVICES, null);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(9));
        assertFalse(device.isBusy());
        assertNull(published);
    }

    @Test
    public void doesNotTrustForgetAcknowledgementUntilDeviceIsAbsent() {
        loadDevices();
        action(MultipointPairingActivity.ACTION_MULTIPOINT_FORGET_DEVICE, LAPTOP);
        assertTrue(device.isBusy());
        multipoint.receive(packet(0x33, new HuaweiTLV().put(0x1e, (byte) 3).put(0x1f, (byte) 0)));
        assertEquals(2, published.size());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350));
        multipoint.receive(entry(1, 0, 1, true));
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(device.isBusy());
        assertEquals(1, published.size());
    }

    @Test
    public void rejectsUnknownTargetsAndForgettingCurrentPhone() {
        loadDevices();
        final int count = sent.size();
        action(MultipointPairingActivity.ACTION_MULTIPOINT_FORGET_DEVICE, PHONE);
        action(MultipointPairingActivity.ACTION_MULTIPOINT_FORGET_DEVICE, "02:00:00:00:00:99");
        assertEquals(count, sent.size());
        assertFalse(device.isBusy());
    }

    @Test
    public void ignoresActionsForAnotherPairOfEarbuds() {
        final GBDevice other = new GBDevice("02:00:00:00:00:75", "Other", null, null, DeviceType.HUAWEI_FREEBUDS7);
        other.setState(GBDevice.State.INITIALIZED);
        broadcasts.sendBroadcast(new Intent(MultipointPairingActivity.ACTION_MULTIPOINT_GET_DEVICES)
                .putExtra(GBDevice.EXTRA_DEVICE, other));
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(sent.isEmpty());
    }

    @Test
    public void failedActionsKeepConfirmedDevicesAndReleaseBusyState() {
        loadDevices();
        action(MultipointPairingActivity.ACTION_MULTIPOINT_DISCONNECT_DEVICE, LAPTOP);
        multipoint.receive(packet(0x33, new HuaweiTLV().put(0x1e, (byte) 2).put(0x1f, (byte) 1)));
        assertFalse(device.isBusy());
        assertTrue(published.get(1).isConnected());
    }

    @Test
    public void transportFailureAndDisposalReleaseBusyState() {
        failSending = true;
        action(MultipointPairingActivity.ACTION_MULTIPOINT_GET_DEVICES, null);
        assertFalse(device.isBusy());
        failSending = false;
        action(MultipointPairingActivity.ACTION_MULTIPOINT_GET_DEVICES, null);
        assertTrue(device.isBusy());
        multipoint.dispose();
        assertFalse(device.isBusy());
        final int count = sent.size();
        action(MultipointPairingActivity.ACTION_MULTIPOINT_GET_DEVICES, null);
        assertEquals(count, sent.size());
    }

    @Test
    public void staleAdvertisedCountIsRetriedBeforePublishingRemainingDevices() {
        action(MultipointPairingActivity.ACTION_MULTIPOINT_GET_DEVICES, null);
        multipoint.receive(entry(2, 0, 1, true));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(750));
        assertEquals(3, sent.size());
        assertNull(published);
        multipoint.receive(entry(2, 0, 1, true));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(750));
        assertFalse(device.isBusy());
        assertEquals(1, published.size());
    }

    @Test
    public void duplicateAddressesInQuietBatchKeepPreviousDevices() {
        loadDevices();
        action(MultipointPairingActivity.ACTION_MULTIPOINT_GET_DEVICES, null);
        multipoint.receive(entry(3, 0, 1, true));
        multipoint.receive(entry(3, 1, 1, true));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertFalse(device.isBusy());
        assertEquals(2, published.size());
        assertEquals(LAPTOP, published.get(1).getAddress());
    }

    @Test
    public void missingDeviceAloneDoesNotConfirmForgetWithoutAcknowledgement() {
        loadDevices();
        action(MultipointPairingActivity.ACTION_MULTIPOINT_FORGET_DEVICE, LAPTOP);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350));
        multipoint.receive(entry(1, 0, 1, true));
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(device.isBusy());
        multipoint.receive(packet(0x36, new HuaweiTLV().put(7, new byte[]{2, 0, 0, 0, 0, 2})));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350));
        multipoint.receive(entry(1, 0, 1, true));
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(device.isBusy());
    }

    @Test
    public void stateNotificationsRequestACompleteNewList() {
        loadDevices();
        final int count = sent.size();
        multipoint.receive(packet(0x36, new HuaweiTLV().put(5, new byte[]{2, 0, 0, 0, 0, 2, 0})));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(350));
        assertEquals(count + 2, sent.size());
        multipoint.receive(entry(2, 0, 1, true));
        multipoint.receive(entry(2, 1, 2, false));
        shadowOf(Looper.getMainLooper()).idle();
        assertFalse(published.get(1).isConnected());
    }
}
