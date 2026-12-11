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

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.multipoint.MultipointDevice;
import nodomain.freeyourgadget.gadgetbridge.activities.multipoint.MultipointPairingActivity;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.freebuds7.Freebuds7Multipoint;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.freebuds7.Freebuds7Setting;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.util.GB;

/** Multipoint state and callbacks are confined to the main looper. */
class HuaweiFreebuds7Multipoint {
    private static final Logger LOG = LoggerFactory.getLogger(HuaweiFreebuds7Multipoint.class);
    private static final long TIMEOUT_MS = 8000;

    private final HuaweiFreebuds7Support support;
    private final Consumer<Boolean> setEnabled;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<Integer, Freebuds7Multipoint.Device> incoming = new HashMap<>();
    private final Runnable timeout = () -> finish(false);
    private final Runnable refresh = this::requestDevices;
    private final Runnable settle = this::settleDeviceList;
    private List<Freebuds7Multipoint.Device> devices = new ArrayList<>();
    private String localAddress;
    private boolean reading;
    private boolean refreshAfterRead;
    private boolean retriedList;
    private boolean actionAccepted;
    private boolean busy;
    private boolean disposed;
    private int expectedCount = -1;
    private int pendingAction;
    private String pendingAddress;

    HuaweiFreebuds7Multipoint(final HuaweiFreebuds7Support support, final Consumer<Boolean> setEnabled) {
        this.support = support;
        this.setEnabled = setEnabled;
        final IntentFilter filter = new IntentFilter();
        filter.addAction(MultipointPairingActivity.ACTION_MULTIPOINT_GET_STATUS);
        filter.addAction(MultipointPairingActivity.ACTION_MULTIPOINT_GET_DEVICES);
        filter.addAction(MultipointPairingActivity.ACTION_MULTIPOINT_ENABLE);
        filter.addAction(MultipointPairingActivity.ACTION_MULTIPOINT_DISABLE);
        filter.addAction(MultipointPairingActivity.ACTION_MULTIPOINT_CONNECT_DEVICE);
        filter.addAction(MultipointPairingActivity.ACTION_MULTIPOINT_DISCONNECT_DEVICE);
        filter.addAction(MultipointPairingActivity.ACTION_MULTIPOINT_FORGET_DEVICE);
        LocalBroadcastManager.getInstance(support.getContext()).registerReceiver(receiver, filter);
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(final Context context, final Intent intent) {
            final GBDevice device = intent.getParcelableExtra(GBDevice.EXTRA_DEVICE);
            if (disposed || device == null || !device.getAddress().equals(support.getDevice().getAddress())
                    || !support.getDevice().isInitialized() || intent.getAction() == null) {
                return;
            }
            switch (intent.getAction()) {
                case MultipointPairingActivity.ACTION_MULTIPOINT_GET_STATUS ->
                        send(Freebuds7Setting.MULTIPOINT.query(params()));
                case MultipointPairingActivity.ACTION_MULTIPOINT_GET_DEVICES -> requestDevices();
                case MultipointPairingActivity.ACTION_MULTIPOINT_ENABLE -> setEnabled.accept(true);
                case MultipointPairingActivity.ACTION_MULTIPOINT_DISABLE -> setEnabled.accept(false);
                case MultipointPairingActivity.ACTION_MULTIPOINT_CONNECT_DEVICE ->
                        changeDevice(intent, Freebuds7Multipoint.CONNECT);
                case MultipointPairingActivity.ACTION_MULTIPOINT_DISCONNECT_DEVICE ->
                        changeDevice(intent, Freebuds7Multipoint.DISCONNECT);
                case MultipointPairingActivity.ACTION_MULTIPOINT_FORGET_DEVICE ->
                        changeDevice(intent, Freebuds7Multipoint.FORGET);
            }
        }
    };

    void receive(final HuaweiPacket packet) {
        if (disposed) {
            return;
        }
        try {
            if (Freebuds7Setting.MULTIPOINT.matchesResponse(packet)) {
                final Integer enabled = Freebuds7Setting.MULTIPOINT.read(packet);
                if (enabled != null) {
                    broadcast(new Intent(MultipointPairingActivity.ACTION_MULTIPOINT_STATUS_UPDATE)
                            .putExtra(MultipointPairingActivity.EXTRA_MULTIPOINT_ENABLED, enabled == 1)
                            .putExtra(MultipointPairingActivity.EXTRA_MULTIPOINT_DISABLE_SUPPORTED, true));
                }
            } else if (Freebuds7Multipoint.matches(packet)) {
                switch (packet.commandId) {
                    case Freebuds7Multipoint.LOCAL_ADDRESS -> {
                        localAddress = Freebuds7Multipoint.readLocalAddress(packet);
                        publishDevices();
                    }
                    case Freebuds7Multipoint.LIST -> {
                        if (reading) {
                            receiveDevice(Freebuds7Multipoint.readDevice(packet));
                        }
                    }
                    case Freebuds7Multipoint.ACTION -> {
                        if (pendingAction != 0) {
                            if (Freebuds7Multipoint.readActionResult(packet, pendingAction) != 0) {
                                finish(false);
                            } else {
                                actionAccepted = true;
                                scheduleRefresh();
                            }
                        }
                    }
                    case Freebuds7Multipoint.CHANGED -> {
                        if (pendingAction == Freebuds7Multipoint.FORGET && packet.getTlv().contains(7)
                                && pendingAddress.equals(Freebuds7Multipoint.readDeletedAddress(packet))) {
                            actionAccepted = true;
                        }
                        scheduleRefresh();
                    }
                }
            }
        } catch (final HuaweiPacket.ParseException | IllegalArgumentException e) {
            LOG.warn("Invalid FreeBuds 7 multipoint response", e);
        }
    }

    private void requestDevices() {
        if (disposed || reading || !support.getDevice().isInitialized()
                || (support.getDevice().isBusy() && !busy)) {
            return;
        }
        startBusy();
        reading = true;
        expectedCount = -1;
        retriedList = false;
        incoming.clear();
        send(Freebuds7Multipoint.requestLocalAddress(params()));
        if (reading) {
            send(Freebuds7Multipoint.requestDevices(params()));
        }
    }

    private void receiveDevice(final Freebuds7Multipoint.Device device) {
        if (expectedCount >= 0 && expectedCount != device.count()) {
            throw new IllegalArgumentException("Inconsistent multipoint device count");
        }
        expectedCount = device.count();
        if (device.count() > 0) {
            incoming.put(device.index(), device);
        }
        handler.removeCallbacks(settle);
        if (incoming.size() != expectedCount) {
            handler.postDelayed(settle, 700);
            return;
        }
        publishDeviceList();
    }

    private void settleDeviceList() {
        if (!reading) {
            return;
        }
        // Deleted slots can remain in the advertised count. Retry before accepting a quiet batch.
        if (!retriedList) {
            retriedList = true;
            send(Freebuds7Multipoint.requestDevices(params()));
            if (reading) {
                handler.postDelayed(settle, 1000);
            }
        } else {
            publishDeviceList();
        }
    }

    private void publishDeviceList() {
        handler.removeCallbacks(settle);
        final HashSet<String> addresses = new HashSet<>();
        for (final Freebuds7Multipoint.Device entry : incoming.values()) {
            if (!addresses.add(entry.address())) {
                LOG.warn("Duplicate FreeBuds 7 multipoint address");
                finish(false);
                return;
            }
        }
        devices = new ArrayList<>(incoming.values());
        devices.sort(Comparator.comparing(Freebuds7Multipoint.Device::connected).reversed()
                .thenComparingInt(Freebuds7Multipoint.Device::index));
        reading = false;
        publishDevices();
        if (refreshAfterRead) {
            refreshAfterRead = false;
            scheduleRefresh();
        } else if (pendingAction == 0 || actionConfirmed()) {
            finish(true);
        } else {
            scheduleRefresh();
        }
    }

    private boolean actionConfirmed() {
        final Freebuds7Multipoint.Device device = findDevice(pendingAddress);
        return switch (pendingAction) {
            case Freebuds7Multipoint.CONNECT -> device != null && device.connected();
            case Freebuds7Multipoint.DISCONNECT -> device != null && !device.connected();
            case Freebuds7Multipoint.FORGET -> actionAccepted && device == null;
            default -> false;
        };
    }

    private Freebuds7Multipoint.Device findDevice(final String address) {
        return devices.stream().filter(device -> device.address().equals(address)).findFirst().orElse(null);
    }

    private void changeDevice(final Intent intent, final int action) {
        final String address = intent.getStringExtra(MultipointPairingActivity.EXTRA_DEVICE_ADDRESS);
        if (support.getDevice().isBusy() || findDevice(address) == null
                || (action == Freebuds7Multipoint.FORGET && (localAddress == null || localAddress.equals(address)))) {
            return;
        }
        pendingAction = action;
        actionAccepted = false;
        pendingAddress = address;
        startBusy();
        send(Freebuds7Multipoint.deviceAction(params(), address, action));
        if (pendingAction != 0) {
            scheduleRefresh();
        }
    }

    private void scheduleRefresh() {
        if (reading) {
            refreshAfterRead = true;
            return;
        }
        handler.removeCallbacks(refresh);
        handler.postDelayed(refresh, 300);
    }

    private void startBusy() {
        if (busy) {
            return;
        }
        busy = true;
        support.getDevice().setBusyTask(R.string.bluetooth_multipoint_pairing, support.getContext());
        support.getDevice().sendDeviceUpdateIntent(support.getContext());
        handler.postDelayed(timeout, TIMEOUT_MS);
    }

    private void finish(final boolean success) {
        handler.removeCallbacks(timeout);
        handler.removeCallbacks(refresh);
        handler.removeCallbacks(settle);
        reading = false;
        refreshAfterRead = false;
        incoming.clear();
        if (busy) {
            busy = false;
            support.getDevice().unsetBusyTask();
            support.getDevice().sendDeviceUpdateIntent(support.getContext());
            if (!success) {
                GB.toast(support.getContext(), pendingAction == 0 ? R.string.huawei_freebuds7_refresh_failed
                        : R.string.huawei_freebuds7_setting_unconfirmed, Toast.LENGTH_LONG, GB.WARN);
            }
        }
        pendingAction = 0;
        actionAccepted = false;
        pendingAddress = null;
    }

    private HuaweiPacket.ParamsProvider params() {
        return support.getSupportProvider().getParamsProvider();
    }

    private void send(final HuaweiPacket packet) {
        try {
            support.send(packet);
        } catch (final IOException e) {
            LOG.warn("Failed to send FreeBuds 7 multipoint command", e);
            finish(false);
        }
    }

    private void publishDevices() {
        final ArrayList<MultipointDevice> result = new ArrayList<>();
        for (final Freebuds7Multipoint.Device device : devices) {
            result.add(new MultipointDevice(device.address(), device.name(), device.connected(), device.active(),
                    localAddress != null && !localAddress.equals(device.address())));
        }
        broadcast(new Intent(MultipointPairingActivity.ACTION_MULTIPOINT_DEVICE_LIST)
                .putParcelableArrayListExtra(MultipointPairingActivity.EXTRA_DEVICE_LIST, result));
    }

    private void broadcast(final Intent intent) {
        intent.putExtra(GBDevice.EXTRA_DEVICE, support.getDevice());
        LocalBroadcastManager.getInstance(support.getContext()).sendBroadcast(intent);
    }

    void dispose() {
        disposed = true;
        handler.removeCallbacksAndMessages(null);
        LocalBroadcastManager.getInstance(support.getContext()).unregisterReceiver(receiver);
        finish(false);
    }
}
