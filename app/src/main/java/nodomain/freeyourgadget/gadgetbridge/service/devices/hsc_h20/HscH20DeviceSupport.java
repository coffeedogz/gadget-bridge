/*  Copyright (C) 2026 Freeyourgadget

    This file is part of GadgetBridge.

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20;

import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Timer;
import java.util.TimerTask;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventCallControl;
import nodomain.freeyourgadget.gadgetbridge.devices.GenericHeartRateSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.GenericSpo2SampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.GloryFitStepsSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.hsc_h20.HscH20Battery63Parser;
import nodomain.freeyourgadget.gadgetbridge.devices.hsc_h20.HscH20BatteryParser;
import nodomain.freeyourgadget.gadgetbridge.devices.hsc_h20.HscH20Constants;
import nodomain.freeyourgadget.gadgetbridge.devices.hsc_h20.HsportProtocol;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.Device;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericHeartRateSample;
import nodomain.freeyourgadget.gadgetbridge.entities.GenericSpo2Sample;
import nodomain.freeyourgadget.gadgetbridge.entities.GloryFitStepsSample;
import nodomain.freeyourgadget.gadgetbridge.entities.GloryFitStepsSampleDao;
import nodomain.freeyourgadget.gadgetbridge.entities.User;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec;
import nodomain.freeyourgadget.gadgetbridge.model.Contact;
import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec;
import nodomain.freeyourgadget.gadgetbridge.model.MusicStateSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLESingleDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext.HscH20M99TransactionSource;
import nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext.M99ExtensionsAndroidDeviceSnapshot;
import nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext.M99ExtensionsProductionH20Presence;
import nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext.M99ExtensionsProductionTransportFactory;
import nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext.M99ExtensionsWiring;
import nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20_ext.M99ExtensionsWiringManager;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.MediaManager;
import nodomain.freeyourgadget.gadgetbridge.util.NotificationUtils;
import nodomain.freeyourgadget.gadgetbridge.util.StringUtils;

/** Device support for the ASCII-framed BLE protocol used by HiSportPro watches. */
public class HscH20DeviceSupport extends AbstractBTLESingleDeviceSupport {
    private static final Logger LOG = LoggerFactory.getLogger(HscH20DeviceSupport.class);

    // Vendor 1.0.11 schedules both 0x60 (HR) and 0x61 (SpO2) timers 6000 ms after the
    // last report (0x1770, g2/i.smali:413,832). Persistence eligibility is a separate
    // 5000 ms elapsed threshold (0x1388, g2/h.smali:39,97-105); see HscPersistWindow.

    private final ByteArrayOutputStream rxBuffer = new ByteArrayOutputStream();
    private final HeartRateBatch heartRateBatch = new HeartRateBatch();
    private Timer heartRateTimer;
    private final Spo2Batch spo2Batch = new Spo2Batch();
    private Timer spo2Timer;
    private volatile Timer stepsRequestTimer;
    private volatile boolean disposed;
    private final GBDeviceEventBatteryInfo batteryCmd = new GBDeviceEventBatteryInfo();
    // True once a valid 0x69 (primary) battery level has been received. 0x63 is only a
    // fallback and must never override a valid 0x69 level (see HscH20Battery63Parser).
    private boolean hasPrimaryBatteryLevel;
    private int mtu = 23;
    private MediaManager mediaManager;

    public HscH20DeviceSupport() {
        super(LOG);
        addSupportedService(HscH20Constants.UUID_SERVICE);
    }

    @Override
    protected TransactionBuilder initializeDevice(final TransactionBuilder builder) {
        LOG.info("Initializing HSC H20");
        builder.setDeviceState(GBDevice.State.INITIALIZING);
        builder.setCallback(this);
        builder.notify(HscH20Constants.UUID_CHARACTERISTIC_NOTIFY, true);

        // Verified vendor post-connect sequence: subscribe, heartbeat, time synchronisation.
        // No request-info command is sent: 0x21 has no verified request semantics.
        writeRawFrame(builder, HsportProtocol.buildFrame(
                "2".getBytes(StandardCharsets.UTF_8),
                HsportProtocol.KEY_GENERAL,
                HsportProtocol.CMD_HEARTBEAT
        ));

        // [OSSERVAZIONE] The vendor requests the watch's step counter once after
        // connecting (key=1, cmd=4, empty payload); the watch then answers with 0x62
        // and refreshes it every 300 s. GB previously never sent this request, so
        // no cmd=98 frame was ever produced.
        writeRawFrame(builder, HsportProtocol.buildFrame(
                new byte[0],
                HsportProtocol.KEY_GENERAL,
                HsportProtocol.CMD_REQUEST_STEPS
        ));
        sendTime(builder);

        // The vendor also uploads the packages whose notifications the watch should
        // display (key=1, cmd=0x18) when its app list is saved. GadgetBridge forwards
        // every notification, so advertise every installed package rather than the
        // vendor's fixed default list.
        final List<String> notificationApps = new ArrayList<>(
                NotificationUtils.getAllApplications(GBApplication.getContext())
        );
        notificationApps.remove(GBApplication.getContext().getPackageName());
        writeRawFrame(builder, HsportProtocol.buildNoticeAppList(notificationApps));

        // The vendor enables call/notice handling with key=1, cmd=0x20, payload "1"
        // as the last step of its post-connect sequence. Without this the watch
        // acknowledges notifications but does not display them.
        writeRawFrame(builder, HsportProtocol.buildNoticeSwitch(true));

        startStepsRequestTimer();
        builder.setDeviceState(GBDevice.State.INITIALIZED);
        LOG.info("Initialization done");
        return builder;
    }

    @Override
    public boolean onCharacteristicChanged(final BluetoothGatt gatt,
                                           final BluetoothGattCharacteristic characteristic,
                                           final byte[] data) {
        if (super.onCharacteristicChanged(gatt, characteristic, data)) {
            return true;
        }
        if (!HscH20Constants.UUID_CHARACTERISTIC_NOTIFY.equals(characteristic.getUuid())) {
            return false;
        }
        if (data == null || data.length == 0) {
            return true;
        }
        // Raw GATT notification as it arrives on the wire (still escaped, possibly a partial
        // frame). Kept at DEBUG so it only appears when Gadgetbridge debug logging is enabled.
        LOG.debug("RX HSC notif {} bytes: {}", data.length, bytesToHex(data));

        synchronized (rxBuffer) {
            rxBuffer.write(data, 0, data.length);
            while (true) {
                byte[] buffered = rxBuffer.toByteArray();
                final int start = indexOf(buffered, 0, HsportProtocol.FRAME_START);
                if (start < 0) {
                    // Keep only a possible trailing start marker for the next write.
                    if (buffered.length > 1) {
                        rxBuffer.reset();
                        rxBuffer.write(buffered[buffered.length - 1]);
                    }
                    break;
                }
                if (start > 0) {
                    rxBuffer.reset();
                    rxBuffer.write(buffered, start, buffered.length - start);
                    buffered = rxBuffer.toByteArray();
                }
                // Minimum accepted frame is 7 bytes: '[' lenHi lenLo key cmd payload ']'.
                // Searching from byte 5 still lets the codec reject a 6-byte empty frame.
                final int end = indexOf(buffered, 5, HsportProtocol.FRAME_END);
                if (end < 0) {
                    break; // incomplete frame, wait for the next notification
                }
                final byte[] frame = Arrays.copyOfRange(buffered, 0, end + 1);
                final byte[] remaining = Arrays.copyOfRange(buffered, end + 1, buffered.length);
                rxBuffer.reset();
                if (remaining.length > 0) {
                    rxBuffer.write(remaining, 0, remaining.length);
                }
                handleFrame(frame);
            }
        }
        return true;
    }

    private static int indexOf(final byte[] bytes, final int from, final byte value) {
        for (int i = Math.max(0, from); i < bytes.length; i++) {
            if (bytes[i] == value) {
                return i;
            }
        }
        return -1;
    }

    private void handleFrame(final byte[] bytes) {
        final HsportProtocol.Frame frame = HsportProtocol.parseFrame(bytes);
        if (frame == null) {
            LOG.warn("Ignoring malformed HSC frame: {}", bytesToHex(bytes));
            return;
        }
        LOG.debug("RX HSC cmd={} key={} payload={}", frame.command & 0xff, frame.key & 0xff, bytesToHex(frame.payload));

        switch (frame.command & 0xff) {
            case HsportProtocol.RX_ACK:
                LOG.debug("HSC acknowledgement received");
                break;
            case HsportProtocol.RX_INFO:
                handleInfo(frame.payloadAsString());
                break;
            case HsportProtocol.RX_HEART_RATE:
                handleHeartRate(frame.payload);
                break;
            case HsportProtocol.RX_SPO2:
                handleSpo2(frame.payload);
                break;
            case HsportProtocol.RX_STEPS:
                handleSteps(frame.payload);
                break;
            case HsportProtocol.RX_SYNC:
                LOG.info("Historical data sync frame: {}", frame.payloadAsString());
                break;
            case HsportProtocol.RX_SYNC_REPLY:
                LOG.info("Sync reply: {}", frame.payloadAsString());
                {
                    final int level = HscH20BatteryParser.parseLevel(frame);
                    if (level != HscH20BatteryParser.INVALID_LEVEL) {
                        batteryCmd.level = level;
                        // 0x69 is the primary battery source: a valid level here takes
                        // precedence over any (current or future) 0x63 fallback value.
                        hasPrimaryBatteryLevel = true;
                        handleGBDeviceEvent(batteryCmd);
                    } else {
                        LOG.info("Sync reply payload is not a battery level: {}", frame.payloadAsString());
                    }
                }
                break;
            case HsportProtocol.RX_BATTERY_63:
                // [UNKNOWN] 0x63 (battery data) RX semantics are only partially evidenced:
                // vendor posts the raw String payload to RxBus and the UI does
                // setText(payload + "%") + Integer.parseInt(payload). No RX 0x63 frame has
                // been captured on-air; key byte and charging/voltage fields remain unknown.
                // GB therefore uses 0x63 ONLY as a fallback when 0x69 has not provided a
                // valid level, and never lets it override a valid 0x69 level.
                if (hasPrimaryBatteryLevel) {
                    LOG.debug("Ignoring 0x63 battery frame: a valid 0x69 level is already present");
                    break;
                }
                {
                    final int level63 = HscH20Battery63Parser.parseLevel(frame);
                    if (level63 != HscH20Battery63Parser.INVALID_LEVEL) {
                        batteryCmd.level = level63;
                        handleGBDeviceEvent(batteryCmd);
                    } else {
                        LOG.info("0x63 payload is not a battery level: {}", frame.payloadAsString());
                    }
                }
                break;
            case HsportProtocol.RX_HANGUP:
                // [UNKNOWN] Watch-originated 0x65 hangup/call-control semantics are not
                // evidenced; GB conservatively emits END (hang up) rather than REJECT.
                LOG.info("Watch hangup (0x65) received; emitting call-control END");
                handleGBDeviceEvent(new GBDeviceEventCallControl(GBDeviceEventCallControl.Event.END));
                break;
            case HsportProtocol.RX_DISCONNECT_REQUEST:
                LOG.info("Watch requested a reconnection");
                // Trigger the existing disconnect flow.
                disconnect();
                break;
            default:
                LOG.info("Unhandled HSC command {}: {}", frame.command & 0xff, frame.payloadAsString());
                break;
        }
    }

    private void handleInfo(final String payload) {
        // Vendor 0x64 is a 7-field support-function frame, not a firmware/hardware version
        // frame. The old fw/hw mapping was an invention and is intentionally not restored.
        // Field 1 is IMEI-like: keep the full frame and raw fields out of INFO logs.
        LOG.debug("HSC info/support frame (not mapped to GB version fields): {}", payload);
        final List<String> fields = HsportProtocol.splitInfoPayload(payload);
        for (int i = 0; i < fields.size(); i++) {
            LOG.debug("Support frame field {}: {}", i, i == 1 ? "<redacted>" : fields.get(i));
        }
        if (fields.size() > 5) {
            // Log-only capability decode: the vendor binds &4 to the SpO2 card and &2 to the
            // heart-rate card. Other bits stay undecoded; no device capability is disabled here.
            try {
                final int mask = HsportProtocol.parseSupportMask(fields.get(5));
                LOG.info("Support mask {}: SpO2 card={}, HR card={}",
                        mask,
                        HsportProtocol.supportsSpo2Card(mask),
                        HsportProtocol.supportsHeartRateCard(mask));
            } catch (final NumberFormatException e) {
                LOG.warn("Unparseable support mask field: {}", fields.get(5));
            }
        }
    }

    private void handleHeartRate(final byte[] payload) {
        final int bpm;
        try {
            bpm = HsportProtocol.parseDecimalPayload(payload);
        } catch (final NumberFormatException e) {
            LOG.warn("Ignoring non-decimal heart rate payload {}", bytesToHex(payload));
            return;
        }
        // Vendor m5/f.smali:659-663 ignores exactly zero and applies no numeric range cap.
        if (bpm == 0) {
            LOG.debug("Ignoring zero heart rate sample");
            return;
        }
        synchronized (heartRateBatch) {
            heartRateBatch.add(bpm, System.currentTimeMillis());
        }
        scheduleHeartRatePersist();
    }

    private void scheduleHeartRatePersist() {
        synchronized (heartRateBatch) {
            if (heartRateTimer != null) {
                heartRateTimer.cancel();
            }
            heartRateTimer = new Timer("hsc-hr-persist", true);
            heartRateTimer.schedule(new TimerTask() {
                @Override
                public void run() {
                    persistPendingHeartRate();
                }
            }, HscPersistWindow.timerDelayMs());
        }
    }

    private void persistPendingHeartRate() {
        final int bpm;
        final int min;
        final int max;
        final long timestamp;
        synchronized (heartRateBatch) {
            timestamp = System.currentTimeMillis();
            if (!heartRateBatch.hasSample || !HscPersistWindow.windowElapsed(heartRateBatch.lastReceivedAt, timestamp)) {
                return;
            }
            bpm = heartRateBatch.average();
            min = heartRateBatch.min;
            max = heartRateBatch.max;
            heartRateBatch.reset();
        }
        try (DBHandler handler = GBApplication.acquireDB()) {
            final DaoSession session = handler.getDaoSession();
            final Device device = DBHelper.findDevice(getDevice(), session);
            final User user = DBHelper.getUser(session);
            if (device == null || user == null) {
                LOG.warn("Unable to store heart rate: device/user not found");
                return;
            }
            new GenericHeartRateSampleProvider(getDevice(), session).addSample(
                    new GenericHeartRateSample(timestamp, device.getId(), user.getId(), bpm)
            );
            LOG.info("Stored averaged heart rate {} bpm (min {}, max {}) at {}", bpm, min, max, timestamp);
        } catch (final Exception e) {
            LOG.warn("Unable to store heart rate", e);
        }
    }

    private void handleSpo2(final byte[] payload) {
        final int value;
        try {
            value = HsportProtocol.parseDecimalPayload(payload);
        } catch (final NumberFormatException e) {
            LOG.warn("Ignoring non-decimal SpO2 payload {}", bytesToHex(payload));
            return;
        }
        synchronized (spo2Batch) {
            if (!spo2Batch.add(value, System.currentTimeMillis())) {
                LOG.debug("Ignoring zero SpO2 sample");
                return;
            }
        }
        scheduleSpo2Persist();
    }

    private void scheduleSpo2Persist() {
        synchronized (spo2Batch) {
            if (spo2Timer != null) {
                spo2Timer.cancel();
            }
            spo2Timer = new Timer("hsc-spo2-persist", true);
            spo2Timer.schedule(new TimerTask() {
                @Override
                public void run() {
                    persistPendingSpo2();
                }
            }, HscPersistWindow.timerDelayMs());
        }
    }

    private void persistPendingSpo2() {
        final int average;
        final int min;
        final int max;
        final long timestamp = System.currentTimeMillis();
        synchronized (spo2Batch) {
            if (!spo2Batch.ready(timestamp)) {
                return;
            }
            average = spo2Batch.average(); // vendor d2/a.smali:46-70: round((min + max) / 2)
            min = spo2Batch.min();
            max = spo2Batch.max();
            spo2Batch.reset();
        }
        try (DBHandler handler = GBApplication.acquireDB()) {
            final DaoSession session = handler.getDaoSession();
            final Device device = DBHelper.findDevice(getDevice(), session);
            final User user = DBHelper.getUser(session);
            if (device == null || user == null) {
                LOG.warn("Unable to store SpO2: device/user not found");
                return;
            }
            new GenericSpo2SampleProvider(getDevice(), session).addSample(
                    new GenericSpo2Sample(timestamp, device.getId(), user.getId(), average)
            );
            LOG.info("Stored SpO2 {} (min {}, max {}) at {}", average, min, max, timestamp);
        } catch (final Exception e) {
            LOG.warn("Unable to store SpO2", e);
        }
    }

    private void handleSteps(final byte[] payload) {
        final int total;
        try {
            total = HsportProtocol.parseDecimalPayload(payload);
        } catch (final NumberFormatException e) {
            LOG.warn("Ignoring non-decimal step payload {}", bytesToHex(payload));
            return;
        }
        // Vendor m5/f.smali:529-574 ignores exactly zero, then replaces the day's row
        // with the absolute total instead of computing a delta.
        if (total == 0) {
            LOG.debug("Ignoring zero step sample");
            return;
        }
        try (DBHandler handler = GBApplication.acquireDB()) {
            final DaoSession session = handler.getDaoSession();
            final Device device = DBHelper.findDevice(getDevice(), session);
            final User user = DBHelper.getUser(session);
            if (device == null || user == null) {
                LOG.warn("Unable to store steps: device/user not found");
                return;
            }
            final Calendar midnight = GregorianCalendar.getInstance();
            midnight.set(Calendar.HOUR_OF_DAY, 0);
            midnight.set(Calendar.MINUTE, 0);
            midnight.set(Calendar.SECOND, 0);
            midnight.set(Calendar.MILLISECOND, 0);
            final long now = System.currentTimeMillis();
            final GloryFitStepsSampleProvider provider = new GloryFitStepsSampleProvider(getDevice(), session);
            final List<GloryFitStepsSample> existing = provider.getAllSamples(midnight.getTimeInMillis(), now);
            if (!existing.isEmpty()) {
                provider.getSampleDao().queryBuilder()
                        .where(
                                GloryFitStepsSampleDao.Properties.DeviceId.eq(device.getId()),
                                GloryFitStepsSampleDao.Properties.Timestamp.ge(midnight.getTimeInMillis()),
                                GloryFitStepsSampleDao.Properties.Timestamp.le(now)
                        )
                        .buildDelete()
                        .executeDeleteWithoutDetachingEntities();
            }
            // ActivityAnalysis only keeps an ActivityAmount when it has a positive duration,
            // which needs at least two samples. Keep a zero-step anchor at midnight so the
            // absolute total is not discarded by DailyTotals. Both rows are replaced on the
            // next push by the deletion above.
            provider.addSample(new GloryFitStepsSample(
                    midnight.getTimeInMillis(), device.getId(), user.getId(), 0, 0, 0, 0, 0, 0, 0
            ));
            provider.addSample(new GloryFitStepsSample(
                    now, device.getId(), user.getId(), total, 0, 0, 0, 0, 0, 0
            ));
            LOG.info("Stored absolute HSC step total {} with midnight anchor", total);
        } catch (final Exception e) {
            LOG.warn("Unable to store steps", e);
        }
    }

    private static final class HeartRateBatch {
        private int min;
        private int max;
        private long lastReceivedAt;
        private boolean hasSample;

        private void add(final int value, final long now) {
            if (!hasSample || min == 0 || value < min) {
                min = value;
            }
            if (!hasSample || max == 0 || value > max) {
                max = value;
            }
            hasSample = true;
            lastReceivedAt = now;
        }

        private int average() {
            return (int) Math.round(((long) min + (long) max) / 2.0);
        }

        private void reset() {
            min = 0;
            max = 0;
            lastReceivedAt = 0;
            hasSample = false;
        }
    }

    @Override
    public void onNotification(final NotificationSpec notificationSpec) {
        final String title = StringUtils.ensureNotNull(notificationSpec.getTitle());
        String pkg = StringUtils.ensureNotNull(notificationSpec.getSourceAppId());
        if (pkg.isEmpty()) {
            pkg = StringUtils.ensureNotNull(notificationSpec.getSourceName());
        }
        final String body = StringUtils.ensureNotNull(notificationSpec.getBody());
        try {
            final TransactionBuilder builder = performInitialized("sendNotification");
            writeRawFrame(builder, HsportProtocol.buildNotification(title, pkg, body));
            builder.queue();
        } catch (final IOException e) {
            LOG.warn("Unable to send notification", e);
        }
    }

    @Override
    public void onSetCallState(final CallSpec callSpec) {
        final int command = callSpec.getCommand();
        if (command != CallSpec.CALL_INCOMING && command != CallSpec.CALL_END) {
            return;
        }
        try {
            final TransactionBuilder builder = performInitialized("sendCallState");
            if (command == CallSpec.CALL_INCOMING) {
                final String name = StringUtils.ensureNotNull(callSpec.getName());
                final String number = StringUtils.ensureNotNull(callSpec.getNumber());
                writeRawFrame(builder, HsportProtocol.buildCallStart(number, name));
            } else {
                writeRawFrame(builder, HsportProtocol.buildCallEnd());
            }
            builder.queue();
        } catch (final IOException e) {
            LOG.warn("Unable to send call state", e);
        }
    }

    @Override
    public void onSetTime() {
        try {
            final TransactionBuilder builder = performInitialized("setTime");
            sendTime(builder);
            builder.queue();
        } catch (final IOException e) {
            LOG.warn("Unable to set time", e);
        }
    }

    @Override
    public void onSetContacts(final ArrayList<? extends Contact> contacts) {
        if (contacts == null) {
            return;
        }
        try {
            final TransactionBuilder builder = performInitialized("setContacts");
            writeRawFrame(builder, HsportProtocol.buildContacts(contacts));
            builder.queue();
        } catch (final IOException e) {
            LOG.warn("Unable to set contacts", e);
        }
    }

    @Override
    public void onFactoryReset() {
        try {
            final TransactionBuilder builder = performInitialized("factoryReset");
            writeRawFrame(builder, HsportProtocol.buildFactoryReset());
            builder.queue();
        } catch (final IOException e) {
            LOG.warn("Unable to factory reset", e);
        }
    }

    @Override
    public void onChangePhoneSilentMode(final int ringerMode) {
        // Phone ringer mode is not a time-based DND schedule; no defensible mapping
        // to the 0x19 payload is known, so do not send an invented schedule.
        LOG.debug("Ignoring phone silent mode change (no defensible DND mapping): {}", ringerMode);
    }

    private void sendTime(final TransactionBuilder builder) {
        final String now = String.valueOf(System.currentTimeMillis());
        writeFrame(builder, now.getBytes(StandardCharsets.UTF_8), HsportProtocol.KEY_GENERAL, HsportProtocol.CMD_SET_TIME);
        writeFrame(builder, now.getBytes(StandardCharsets.UTF_8), HsportProtocol.KEY_GENERAL, HsportProtocol.CMD_SYNC_DATA_TIME);
    }

    private void writeFrame(final TransactionBuilder builder, final byte[] payload, final byte key, final byte command) {
        writeRawFrame(builder, HsportProtocol.buildFrame(payload, key, command));
    }

    private void writeRawFrame(final TransactionBuilder builder, final byte[] frame) {
        LOG.debug("TX HSC frame: {}", bytesToHex(frame));
        final List<byte[]> chunks = HsportProtocol.chunkForGatt(frame, mtu);
        for (final byte[] chunk : chunks) {
            LOG.debug("TX HSC chunk {} bytes: {}", chunk.length, bytesToHex(chunk));
            builder.write(HscH20Constants.UUID_CHARACTERISTIC_WRITE, chunk);
        }
    }

    @Override
    public void onMtuChanged(final BluetoothGatt gatt, final int mtu, final int status) {
        super.onMtuChanged(gatt, mtu, status);
        if (status == BluetoothGatt.GATT_SUCCESS) {
            this.mtu = mtu;
        }
    }

    @Override
    public void onSetMusicInfo(final MusicSpec musicSpec) {
        final MediaManager mm = mediaManager();
        boolean changed = true;
        if (mm != null) {
            changed = mm.onSetMusicInfo(musicSpec);
        }
        if (mm != null && !changed) {
            return;
        }
        delegateM99Music(mm == null ? musicSpec : mm.getBufferMusicSpec(),
                mm == null ? null : mm.getBufferMusicStateSpec());
    }

    @Override
    public void onSetMusicState(final MusicStateSpec stateSpec) {
        final MediaManager mm = mediaManager();
        boolean changed = true;
        if (mm != null) {
            changed = mm.onSetMusicState(stateSpec);
        }
        if (mm != null && !changed) {
            return;
        }
        delegateM99Music(mm == null ? null : mm.getBufferMusicSpec(),
                mm == null ? stateSpec : mm.getBufferMusicStateSpec());
    }

    private MediaManager mediaManager() {
        if (mediaManager == null) {
            try {
                mediaManager = new MediaManager(GBApplication.getContext());
            } catch (final Exception e) {
                LOG.warn("Unable to create MediaManager for M99 music hooks", e);
            }
        }
        return mediaManager;
    }

    private void ensureM99WiringInstalled() {
        try {
            M99ExtensionsWiring.instance();
        } catch (final IllegalStateException e) {
            try {
                M99ExtensionsWiring.install(new M99ExtensionsWiringManager(
                        new M99ExtensionsProductionH20Presence(new M99ExtensionsAndroidDeviceSnapshot()),
                        new M99ExtensionsProductionTransportFactory(new HscH20M99TransactionSource())));
            } catch (final RuntimeException ignored) {
                // no-op safe
            }
        }
    }

    private void delegateM99Music(final MusicSpec spec, final MusicStateSpec state) {
        ensureM99WiringInstalled();
        try {
            M99ExtensionsWiring.instance().onMusicState(spec, state);
        } catch (final IllegalStateException ignored) {
            // M99 extension unavailable: no-op
        } catch (final RuntimeException e) {
            LOG.warn("Failed to delegate M99 music state", e);
        }
    }

    private void startStepsRequestTimer() {
        if (disposed) {
            return;
        }
        synchronized (this) {
            if (disposed) {
                return;
            }
            cancelStepsRequestTimerLocked();
            stepsRequestTimer = new Timer("hsc-steps-request", true);
            stepsRequestTimer.scheduleAtFixedRate(new TimerTask() {
                @Override
                public void run() {
                    requestSteps();
                }
            }, 5L * 60L * 1000L, 5L * 60L * 1000L);
        }
    }

    private void requestSteps() {
        if (disposed) {
            return;
        }
        try {
            if (disposed) {
                return;
            }
            final TransactionBuilder builder = performInitialized("requestSteps");
            if (disposed) {
                return;
            }
            writeRawFrame(builder, HsportProtocol.buildRequestSteps());
            builder.queue();
        } catch (final Exception e) {
            LOG.warn("Unable to request steps periodically", e);
        }
    }

    private void cancelStepsRequestTimer() {
        synchronized (this) {
            cancelStepsRequestTimerLocked();
        }
    }

    private void cancelStepsRequestTimerLocked() {
        if (stepsRequestTimer != null) {
            stepsRequestTimer.cancel();
            stepsRequestTimer = null;
        }
    }

    @Override
    public void dispose() {
        disposed = true;
        synchronized (heartRateBatch) {
            if (heartRateTimer != null) {
                heartRateTimer.cancel();
                heartRateTimer = null;
            }
            heartRateBatch.reset();
        }
        synchronized (spo2Batch) {
            if (spo2Timer != null) {
                spo2Timer.cancel();
                spo2Timer = null;
            }
            spo2Batch.reset();
        }
        synchronized (this) {
            cancelStepsRequestTimer();
        }
        super.dispose();
    }

    @Override
    public boolean useAutoConnect() {
        return true;
    }

    @Override
    public boolean getImplicitCallbackModify() {
        return true;
    }

    @Override
    public boolean getSendWriteRequestResponse() {
        return false;
    }

    private static String bytesToHex(final byte[] bytes) {
        final StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (final byte b : bytes) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }
}
