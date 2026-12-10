/*  Copyright (C) 2026 Daniel Vergien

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.oplayer;

import static nodomain.freeyourgadget.gadgetbridge.devices.oplayer.OPlayerConstants.*;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.widget.Toast;

import androidx.annotation.NonNull;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo;
import nodomain.freeyourgadget.gadgetbridge.devices.oplayer.OPlayerConstants;
import nodomain.freeyourgadget.gadgetbridge.devices.oplayer.OPlayerSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.Device;
import nodomain.freeyourgadget.gadgetbridge.entities.OPlayerActivitySample;
import nodomain.freeyourgadget.gadgetbridge.entities.User;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample;
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.model.RecordedDataTypes;
import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLESingleDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.util.GB;

/**
 * Crane SB1332HS (OPlayer protocol). Commands go to BAA1, answers come as notifications on BAA2.
 * Frame format: see {@link OPlayerProtocol}.
 */
public class OPlayerDeviceSupport extends AbstractBTLESingleDeviceSupport {
    private static final Logger LOG = LoggerFactory.getLogger(OPlayerDeviceSupport.class);

    /** The vendor app requests 512, the watch answers with 185. Watch frames are up to 113 bytes. */
    private static final int MTU = 512;

    /**
     * Normally the watch answers within ~100 ms, binding a new id takes ~600 ms, a day of
     * activity data up to 2 s. The vendor app waits 5 s for unanswered data requests.
     * A command sent while the watch is still busy gets lost, so only one command is in flight.
     */
    private static final int ANSWER_TIMEOUT_MS = 5000;

    private static final String PREF_BIND_ID = "oplayer_bind_id";

    /** The vendor app fetches today and the 6 days before. */
    private static final int FETCH_DAYS = 7;

    private int sequence = 0;

    /** Commands waiting to be sent, see {@link #enqueue}. Guarded by {@code this}. */
    private final Deque<byte[]> pendingCommands = new ArrayDeque<>();
    /** Sequence of the command we are waiting an answer for, or -1. Guarded by {@code this}. */
    private int awaitedSequence = -1;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable answerTimeout = this::onAnswerTimeout;
    /** Sequence of the last request of a running activity fetch, or -1. Guarded by {@code this}. */
    private int fetchLastSequence = -1;

    public OPlayerDeviceSupport() {
        super(LOG);
        addSupportedService(UUID_SERVICE_BAA0);
        addSupportedService(UUID_SERVICE_FEE7);
    }

    @NonNull
    @Override
    protected TransactionBuilder initializeDevice(@NonNull final TransactionBuilder builder) {
        resetCommandQueue();
        sequence = 0;
        builder.setDeviceState(GBDevice.State.INITIALIZING);
        builder.requestMtu(MTU);
        builder.notify(UUID_CHAR_BAA2_NOTIFY, true);

        // WeChat pedometer, only logged for now
        builder.notify(UUID_CHAR_FEA1_PEDOMETER, true);
        builder.read(UUID_CHAR_FEA1_PEDOMETER);

        builder.setDeviceState(GBDevice.State.INITIALIZED);

        // Same order as the vendor app: bind, confirm, then everything else.
        // Runs once the notifications above are enabled, so we see every answer.
        builder.run(() -> {
            final byte[] bindId = getBindId();
            final byte[] mac = OPlayerProtocol.macToBytes(getDevice().getAddress());
            enqueue(OPlayerProtocol.buildBind(bindId, mac, nextSequence()));
            enqueue(OPlayerProtocol.buildBindConfirm(bindId, mac, nextSequence()));
            enqueue(OPlayerProtocol.buildSetTime(Calendar.getInstance(), use12h(), nextSequence()));
            enqueue(OPlayerProtocol.buildBatteryRequest(nextSequence()));
        });
        return builder;
    }

    @Override
    public void dispose() {
        resetCommandQueue();
        super.dispose();
    }

    @Override
    public boolean useAutoConnect() {
        return true;
    }

    @Override
    public void onSetTime() {
        enqueue(OPlayerProtocol.buildSetTime(Calendar.getInstance(), use12h(), nextSequence()));
    }

    @Override
    public void onNotification(@NonNull final NotificationSpec notificationSpec) {
        final String text = joinNonEmpty(": ",
                notificationSpec.getSender() != null ? notificationSpec.getSender() : notificationSpec.getTitle(),
                notificationSpec.getBody());
        if (text.isEmpty()) {
            return;
        }
        final int type = OPlayerProtocol.notificationTypeFor(notificationSpec.getType());
        enqueue(OPlayerProtocol.buildNotification(type, text, nextSequence()));
    }

    @Override
    public void onSetCallState(final CallSpec callSpec) {
        // Only incoming calls are known; the vendor app sends nothing when a call is accepted or ended,
        // and the watch keeps vibrating until it times out.
        if (callSpec.getCommand() != CallSpec.CALL_INCOMING) {
            return;
        }
        final String caller = callSpec.getName() != null ? callSpec.getName() : callSpec.getNumber();
        if (caller == null || caller.isEmpty()) {
            return;
        }
        enqueue(OPlayerProtocol.buildNotification(OPlayerProtocol.NOTIFICATION_TYPE_CALL, caller, nextSequence()));
    }

    private static String joinNonEmpty(final String separator, final String... parts) {
        final StringBuilder sb = new StringBuilder();
        for (final String part : parts) {
            if (part == null || part.trim().isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(separator);
            }
            sb.append(part.trim());
        }
        return sb.toString();
    }

    @Override
    public void onSendConfiguration(final String config) {
        if (OPlayerConstants.ACTION_UNBIND.equals(config)) {
            unbind();
            return;
        }
        super.onSendConfiguration(config);
    }

    /**
     * Sends 0x04/0x42 right away, bypassing the command queue, because Gadgetbridge disconnects
     * right after {@code prepareDeviceForDeletion()}. The watch answers within ~80 ms.
     */
    private void unbind() {
        LOG.info("Releasing binding on the watch");
        resetCommandQueue();
        try {
            final TransactionBuilder builder = createTransactionBuilder("unbind");
            builder.write(UUID_CHAR_BAA1_WRITE, OPlayerProtocol.buildUnbind(nextSequence()));
            builder.queueImmediately();
            Thread.sleep(500);
        } catch (final IOException e) {
            LOG.warn("Could not release binding", e);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Requests the hourly steps of the last {@link #FETCH_DAYS} days, one 0x0a/0xa0 per day.
     * The answers (0x0a/0xa3) are stored as they come in, see {@link #saveHourlySteps}.
     */
    @Override
    public void onFetchRecordedData(final int dataTypes) {
        if ((dataTypes & RecordedDataTypes.TYPE_ACTIVITY) == 0) {
            return;
        }
        final Calendar now = Calendar.getInstance();
        final List<byte[]> requests = new ArrayList<>(FETCH_DAYS);
        for (int daysAgo = FETCH_DAYS - 1; daysAgo >= 0; daysAgo--) {
            final Calendar day = (Calendar) now.clone();
            day.add(Calendar.DAY_OF_MONTH, -daysAgo);
            requests.add(OPlayerProtocol.buildDayDataRequest(OPlayerProtocol.DATA_TYPE_STEPS, day, now, nextSequence()));
        }
        synchronized (this) {
            if (fetchLastSequence >= 0) {
                LOG.info("Activity fetch already running");
                return;
            }
            // set before the first request goes out, so an early answer cannot end the fetch
            fetchLastSequence = OPlayerProtocol.sequenceOf(requests.get(requests.size() - 1));
        }
        getDevice().setBusyTask(R.string.busy_task_fetch_activity_data, getContext());
        getDevice().sendDeviceUpdateIntent(getContext());
        for (final byte[] request : requests) {
            enqueue(request);
        }
    }

    /** Called when the last request of a fetch was answered or timed out, or the connection is reset. */
    private void finishFetch() {
        synchronized (this) {
            if (fetchLastSequence < 0) {
                return;
            }
            fetchLastSequence = -1;
        }
        LOG.info("Activity fetch finished");
        if (getDevice().isBusy()) {
            getDevice().unsetBusyTask();
            getDevice().sendDeviceUpdateIntent(getContext());
        }
        GB.signalActivityDataFinish(getDevice());
    }

    private synchronized boolean isLastFetchRequest(final int sequence) {
        return fetchLastSequence >= 0 && sequence == fetchLastSequence;
    }

    /**
     * Stores one sample per hour with the steps within that hour, overwriting the samples
     * of an earlier fetch. For today only the hours up to now are stored.
     */
    private void saveHourlySteps(final OPlayerProtocol.HourlySteps data) {
        final Calendar now = Calendar.getInstance();
        final Calendar hour = Calendar.getInstance();
        hour.clear();
        hour.set(data.year, data.month - 1, data.day);
        if (hour.after(now)) {
            LOG.warn("Ignoring steps for a day in the future: {}-{}-{}", data.year, data.month, data.day);
            return;
        }
        final boolean today = hour.get(Calendar.YEAR) == now.get(Calendar.YEAR)
                && hour.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR);
        final int[] steps = data.stepsPerHour(today ? now.get(Calendar.HOUR_OF_DAY) : 23);

        try (DBHandler db = GBApplication.acquireDB()) {
            final DaoSession session = db.getDaoSession();
            final OPlayerSampleProvider provider = new OPlayerSampleProvider(getDevice(), session);
            final Device device = DBHelper.getDevice(getDevice(), session);
            final User user = DBHelper.getUser(session);
            final List<OPlayerActivitySample> samples = new ArrayList<>(steps.length);
            for (int h = 0; h < steps.length; h++) {
                hour.set(Calendar.HOUR_OF_DAY, h);
                final OPlayerActivitySample sample = new OPlayerActivitySample();
                sample.setTimestamp((int) (hour.getTimeInMillis() / 1000));
                sample.setDeviceId(device.getId());
                sample.setUserId(user.getId());
                sample.setProvider(provider);
                sample.setSteps(steps[h]);
                sample.setRawKind(steps[h] > 0 ? ActivityKind.ACTIVITY.getCode() : ActivityKind.UNKNOWN.getCode());
                sample.setRawIntensity(ActivitySample.NOT_MEASURED);
                samples.add(sample);
            }
            provider.addGBActivitySamples(samples);
            LOG.info("Stored {} hourly samples for {}-{}-{}, {} steps",
                    samples.size(), data.year, data.month, data.day, data.cumulative[steps.length - 1]);
        } catch (final Exception e) {
            LOG.error("Could not store steps", e);
        }
    }

    @Override
    public void onFindDevice(final boolean start) {
        // The watch stops by itself, there is no "stop" command known
        if (start) {
            enqueue(OPlayerProtocol.buildFindDevice(nextSequence()));
        }
    }

    @Override
    public boolean onCharacteristicChanged(final BluetoothGatt gatt,
                                           final BluetoothGattCharacteristic characteristic,
                                           final byte[] value) {
        return handle("notify", characteristic.getUuid(), value)
                || super.onCharacteristicChanged(gatt, characteristic, value);
    }

    @Override
    public boolean onCharacteristicRead(final BluetoothGatt gatt,
                                        final BluetoothGattCharacteristic characteristic,
                                        final byte[] value,
                                        final int status) {
        if (status != BluetoothGatt.GATT_SUCCESS) {
            LOG.warn("read {} failed: status {}", characteristic.getUuid(), status);
            return super.onCharacteristicRead(gatt, characteristic, value, status);
        }
        return handle("read", characteristic.getUuid(), value)
                || super.onCharacteristicRead(gatt, characteristic, value, status);
    }

    private boolean handle(final String kind, final UUID uuid, final byte[] value) {
        LOG.debug("{} {}: {}", kind, uuid, GB.hexdump(value));

        if (UUID_CHAR_BAA2_NOTIFY.equals(uuid)) {
            handleFrame(value);
            return true;
        }
        if (UUID_CHAR_FEA1_PEDOMETER.equals(uuid)) {
            handleWeChatPedometer(value);
            return true;
        }
        return false;
    }

    private void handleFrame(final byte[] value) {
        final OPlayerProtocol.Frame frame = OPlayerProtocol.parse(value);
        if (frame == null) {
            LOG.warn("Invalid frame: {}", GB.hexdump(value));
            return;
        }

        if (OPlayerProtocol.isBindRejected(frame)) {
            // The watch is bound to another phone/app and ignores us on this connection.
            // Checked before onAnswer(), so no further command is sent.
            LOG.warn("Watch rejected our bind id");
            resetCommandQueue();
            GB.toast(getContext(), R.string.oplayer_bound_to_other_app, Toast.LENGTH_LONG, GB.WARN);
            return;
        }
        onAnswer(frame.sequence);

        if (frame.is(OPlayerProtocol.GROUP_BIND, OPlayerProtocol.CMD_BIND_RESPONSE)) {
            LOG.info("Bind answer, stored on watch: {}", GB.hexdump(frame.payload));
            return;
        }

        if (frame.is(OPlayerProtocol.GROUP_DATA, OPlayerProtocol.CMD_HOURLY_STEPS)) {
            final OPlayerProtocol.HourlySteps steps = OPlayerProtocol.parseHourlySteps(frame);
            if (steps != null) {
                saveHourlySteps(steps);
            } else {
                LOG.debug("No steps for the requested day");
            }
            if (isLastFetchRequest(frame.sequence)) {
                finishFetch();
            }
            return;
        }

        final OPlayerProtocol.LiveData live = OPlayerProtocol.parseLiveData(frame);
        if (live != null) {
            // also sent unrequested while connected; only logged for now
            LOG.info("Today: {} steps, {} kcal, {} km", live.steps, live.kcal, live.distanceKm);
            return;
        }

        final int battery = OPlayerProtocol.parseBatteryLevel(frame);
        if (battery >= 0) {
            LOG.info("Battery: {}%", battery);
            final GBDeviceEventBatteryInfo event = new GBDeviceEventBatteryInfo();
            event.level = battery;
            evaluateGBDeviceEvent(event);
            return;
        }

        LOG.debug("Unhandled frame {}/{}: {}",
                String.format("%02x", frame.group), String.format("%02x", frame.command), GB.hexdump(frame.payload));
    }

    /**
     * WeChat sport profile: 1 byte flags (bit0 steps, bit1 distance, bit2 kcal),
     * followed by 3 bytes little endian each, in this order.
     */
    private void handleWeChatPedometer(final byte[] v) {
        if (v == null || v.length < 4) return;
        final int flags = v[0] & 0xff;
        int pos = 1;
        Integer steps = null, distanceM = null, kcal = null;
        if ((flags & 0x01) != 0 && v.length >= pos + 3) { steps = u24(v, pos); pos += 3; }
        if ((flags & 0x02) != 0 && v.length >= pos + 3) { distanceM = u24(v, pos); pos += 3; }
        if ((flags & 0x04) != 0 && v.length >= pos + 3) { kcal = u24(v, pos); }
        LOG.info("WeChat pedometer: steps={} distance={}m kcal={}", steps, distanceM, kcal);
    }

    private static int u24(final byte[] b, final int off) {
        return (b[off] & 0xff) | (b[off + 1] & 0xff) << 8 | (b[off + 2] & 0xff) << 16;
    }

    /**
     * Random id that identifies this Gadgetbridge installation to the watch.
     * Stored globally and not per device: the device specific settings are deleted when the user
     * removes the watch in Gadgetbridge, but the watch stays bound to the id until it gets 0x04/0x42.
     */
    private byte[] getBindId() {
        final SharedPreferences prefs = GBApplication.getPrefs().getPreferences();
        final String stored = prefs.getString(PREF_BIND_ID, null);
        if (stored != null && stored.length() == 2 * OPlayerProtocol.BIND_ID_LENGTH) {
            return GB.hexStringToByteArray(stored);
        }
        final byte[] id = new byte[OPlayerProtocol.BIND_ID_LENGTH];
        new SecureRandom().nextBytes(id);
        prefs.edit().putString(PREF_BIND_ID, GB.hexdump(id)).apply();
        LOG.info("Created new bind id {}", GB.hexdump(id));
        return id;
    }

    private boolean use12h() {
        return !DateFormat.is24HourFormat(getContext());
    }

    private int nextSequence() {
        final int seq = sequence;
        sequence = (sequence + 1) & 0xffff;
        return seq;
    }

    /** Queue a command; it is sent once the watch has answered the previous one. */
    private synchronized void enqueue(final byte[] frame) {
        pendingCommands.add(frame);
        if (awaitedSequence < 0) {
            sendNextCommand();
        }
    }

    private synchronized void sendNextCommand() {
        final byte[] frame = pendingCommands.poll();
        if (frame == null) {
            awaitedSequence = -1;
            return;
        }
        awaitedSequence = OPlayerProtocol.sequenceOf(frame);
        handler.postDelayed(answerTimeout, ANSWER_TIMEOUT_MS);

        final TransactionBuilder builder = createTransactionBuilder("command " + String.format("%04x", awaitedSequence));
        builder.write(UUID_CHAR_BAA1_WRITE, frame);
        builder.queue();
    }

    /** Called for every frame from the watch: if it answers the command in flight, send the next one. */
    private synchronized void onAnswer(final int answeredSequence) {
        if (answeredSequence != awaitedSequence) {
            return;
        }
        handler.removeCallbacks(answerTimeout);
        sendNextCommand();
    }

    private void onAnswerTimeout() {
        final int timedOut;
        synchronized (this) {
            timedOut = awaitedSequence;
            LOG.warn("No answer for command {}, sending next", String.format("%04x", timedOut));
            sendNextCommand();
        }
        if (isLastFetchRequest(timedOut)) {
            finishFetch();
        }
    }

    private void resetCommandQueue() {
        synchronized (this) {
            handler.removeCallbacks(answerTimeout);
            pendingCommands.clear();
            awaitedSequence = -1;
        }
        finishFetch();
    }
}
