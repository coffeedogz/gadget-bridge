/*  Copyright (C) 2024 José Rebelo
    Copyright (C) 2026 NTeditor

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.oppo;

import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.multipoint.MultipointPairingActivity;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo;
import nodomain.freeyourgadget.gadgetbridge.devices.oppo.OppoHeadphonesCoordinator;
import nodomain.freeyourgadget.gadgetbridge.devices.oppo.OppoHeadphonesPreferences;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.AbstractHeadphoneBTBRDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.btbr.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.AncConfigType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.AncConfigValue;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.EarbudsStatusSide;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.EarbudsStatusValue;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.MiscConfigType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.MultipointDeviceAction;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.OppoCommand;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.OppoMessage;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.SubscriptionType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.TouchConfigSide;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.TouchConfigType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.TouchConfigValue;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.deviceevents.OppoEarbudsStatusEvent;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.deviceevents.OppoMultipointDevicesEvent;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.modules.AncConfigModule;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.modules.BatteryModule;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.modules.EarbudsStatusModule;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.modules.FindModule;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.modules.FirmwareVersionModule;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.modules.MiscConfigModule;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.modules.MultipointDevicesModule;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.modules.SubscriptionModule;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.modules.TouchConfigModule;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.LEB128Utils;

public class OppoHeadphonesSupport extends AbstractHeadphoneBTBRDeviceSupport {
    public static final byte CMD_PREAMBLE = (byte) 0xAA;
    public static final short CMD_MASK_RESPONSE = (short) 0x8000;
    private static final Logger LOG = LoggerFactory.getLogger(OppoHeadphonesSupport.class);
    private static final int MAX_MTU = 2048;
    private final ByteBuffer packetBuffer = ByteBuffer.allocate(MAX_MTU).order(ByteOrder.LITTLE_ENDIAN);
    private final Queue<OppoMessage> messageQueue = new LinkedList<>();
    private final Handler timeoutHandler = new Handler();
    private int seqNum = 0;
    private Map<EarbudsStatusSide, EarbudsStatusValue> earbudsStatus = new HashMap<>();
    private OppoMessage pendingMessage = null;
    private int timeoutRetries = 0;

    private Map<OppoCommand, ResponseHandler> responseHandlers;
    private final BroadcastReceiver multipointReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) {
                return;
            }

            final GBDevice device = intent.getParcelableExtra(GBDevice.EXTRA_DEVICE);
            if (device == null || !device.getAddress().equals(getDevice().getAddress())) {
                return;
            }

            final String action = intent.getAction();
            if (action == null) {
                return;
            }

            switch (action) {
                case MultipointPairingActivity.ACTION_MULTIPOINT_ENABLE -> {
                    queueCommand(getMiscConfigModule().encodeSet(MiscConfigType.MULTIPOINT, true));
                    queueCommand(getMiscConfigModule().encodeReq(MiscConfigType.MULTIPOINT));
                }
                case MultipointPairingActivity.ACTION_MULTIPOINT_DISABLE -> {
                    queueCommand(getMiscConfigModule().encodeSet(MiscConfigType.MULTIPOINT, false));
                    queueCommand(getMiscConfigModule().encodeReq(MiscConfigType.MULTIPOINT));
                }
                case MultipointPairingActivity.ACTION_MULTIPOINT_GET_STATUS -> {
                    queueCommand(getMiscConfigModule().encodeReq(MiscConfigType.MULTIPOINT));
                }
                case MultipointPairingActivity.ACTION_MULTIPOINT_GET_DEVICES -> {
                    queueCommand(getMultipointDevicesModule().encodeReq());
                }
                case MultipointPairingActivity.ACTION_MULTIPOINT_CONNECT_DEVICE -> {
                    final String macAddress = intent.getStringExtra(MultipointPairingActivity.EXTRA_DEVICE_ADDRESS);
                    queueCommand(getMultipointDevicesModule().encodeDeviceAction(
                        macAddress, MultipointDeviceAction.CONNECT));
                }
                case MultipointPairingActivity.ACTION_MULTIPOINT_DISCONNECT_DEVICE -> {
                    final String macAddress = intent.getStringExtra(MultipointPairingActivity.EXTRA_DEVICE_ADDRESS);
                    queueCommand(getMultipointDevicesModule().encodeDeviceAction(
                        macAddress, MultipointDeviceAction.DISCONNECT));
                }
                case MultipointPairingActivity.ACTION_MULTIPOINT_FORGET_DEVICE -> {
                    final String macAddress = intent.getStringExtra(MultipointPairingActivity.EXTRA_DEVICE_ADDRESS);
                    queueCommand(getMultipointDevicesModule().encodeDeviceAction(
                        macAddress, MultipointDeviceAction.FORGET));
                }
            }
        }
    };

    @FunctionalInterface
    private interface ResponseHandler {
        void handle(@NonNull OppoCommand command, @NonNull byte[] payload);
    }

    public OppoHeadphonesSupport() {
        super(LOG, MAX_MTU);
    }

    @Override
    public UUID getSupportedService() {
        return getCoordinator().ctrlUuid(getDevice()).getUuid();
    }

    @Override
    public boolean useAutoConnect() {
        return true;
    }

    @Override
    public void setContext(@NonNull GBDevice gbDevice, @NonNull BluetoothAdapter btAdapter, @NonNull Context context) {
        super.setContext(gbDevice, btAdapter, context);
        if (getCoordinator().supportsMultipoint(getDevice())) {
            multipointReceiverSetup();
        }
    }

    @Override
    protected TransactionBuilder initializeDevice(final TransactionBuilder builder) {
        packetBuffer.clear();
        timeoutHandler.removeCallbacksAndMessages(null);
        messageQueue.clear();
        pendingMessage = null;
        timeoutRetries = 0;
        seqNum = 0;

        queueCommand(getBatteryModule().encodeReq());
        queueCommand(getMiscConfigModule().encodeReq(getMiscSupports()));
        queueCommand(getEarbudsStatusModule().encodeReq());
        queueCommand(getAncConfigModule().encodeReq(getAncSupports()));
        queueCommand(getTouchConfigModule().encodeReq());
        subscriptionSet();
        queueCommand(getFwVersionModule().encodeReq());

        builder.setDeviceState(GBDevice.State.INITIALIZED);
        return builder;
    }

    private EnumSet<MiscConfigType> getMiscSupports() {
        final EnumSet<MiscConfigType> supports = EnumSet.noneOf(MiscConfigType.class);
        if (getCoordinator().supportsHiResCodec(getDevice()))
            supports.add(MiscConfigType.HI_RES_CODEC);
        if (getCoordinator().supportsMultipoint(getDevice()))
            supports.add(MiscConfigType.MULTIPOINT);
        if (getCoordinator().supportsGameMode(getDevice()))
            supports.add(MiscConfigType.GAME_MODE);
        if (getCoordinator().supportsFindPhone(getDevice()))
            supports.add(MiscConfigType.FIND_PHONE);
        return supports;
    }

    private EnumSet<AncConfigType> getAncSupports() {
        final EnumSet<AncConfigType> supports = EnumSet.noneOf(AncConfigType.class);
        if (getCoordinator().supportsAnc(getDevice())) {
            supports.add(AncConfigType.MODE);
            supports.add(AncConfigType.TOUCH_CYCLE_MODES);
        }
        if (getCoordinator().supportsAncLevel(getDevice())) {
            supports.add(AncConfigType.DYNAMIC_LEVEL);
        }
        return supports;
    }

    @Override
    public void dispose() {
        synchronized (ConnectionMonitor) {
            timeoutHandler.removeCallbacksAndMessages(null);
            if (getCoordinator().supportsMultipoint(getDevice())) {
                LocalBroadcastManager.getInstance(getContext()).unregisterReceiver(multipointReceiver);
            }
            super.dispose();
        }
    }

    @Override
    public void onSocketRead(final byte[] data) {
        packetBuffer.put(data);
        packetBuffer.flip();

        while (packetBuffer.hasRemaining()) {
            packetBuffer.mark();

            if (packetBuffer.remaining() < 2) {
                packetBuffer.reset();
                break;
            }

            final byte preamble = packetBuffer.get();
            if (preamble != CMD_PREAMBLE) {
                LOG.warn("Unexpected preamble {}, skipping 1 byte", preamble);
                continue;
            }

            int totalLength;
            try {
                totalLength = (int) LEB128Utils.decodeUnsigned(packetBuffer);
            } catch (BufferUnderflowException e) {
                packetBuffer.reset();
                break;
            }
            if (packetBuffer.remaining() < totalLength) {
                LOG.info("Got partial response with {} bytes, expected {}",
                    packetBuffer.remaining(), totalLength);
                packetBuffer.reset();
                break;
            }

            final byte[] packet = new byte[totalLength];
            packetBuffer.get(packet);
            handlePacket(packet);
        }

        packetBuffer.compact();
    }

    protected void handlePacket(final byte[] packet) {
        final ByteBuffer buf = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN);
        final short zero = buf.getShort();
        if (zero != 0 && zero != 4) {
            // 0 on oppo, 4 on realme?
            // 8 on realme buds t200?
            LOG.warn("Unexpected bytes: {}, expected 0 or 4", zero);
        }

        final short code = buf.getShort();
        final OppoCommand command = OppoCommand.fromCode(code);
        if (command == null) {
            LOG.warn("Unknown command code 0x{}", OppoUtils.numberToHex(code, 4));
            return;
        }

        final int seq = buf.get();
        final int payloadLength = buf.getShort() & 0xFFFF;
        final int expectedPayloadLength = buf.capacity() - 7;
        if (payloadLength != expectedPayloadLength) {
            LOG.error("Unexpected payload length: {}, expected {}", payloadLength, expectedPayloadLength);
            return;
        }

        final byte[] payload = new byte[payloadLength];
        buf.get(payload);

        boolean sendNext;
        try {
            handleCommand(command, payload);
            if (pendingMessage != null) {
                sendNext = (pendingMessage.command().getCode() | CMD_MASK_RESPONSE) == command.getCode();
            } else {
                sendNext = false;
            }
        } catch (Exception e) {
            LOG.error("Failed to handle command", e);
            sendNext = true;
        }

        if (sendNext) {
            sendNextCommand();
        }
    }

    @Override
    public void onSendConfiguration(String config) {
        if (config.startsWith(OppoHeadphonesPreferences.TOUCH_PREFIX)) {
            touchConfigSet(config);
            return;
        }

        switch (config) {
            case OppoHeadphonesPreferences.HI_RES_CODEC -> sendMiscConfig(
                MiscConfigType.HI_RES_CODEC, OppoHeadphonesPreferences.HI_RES_CODEC);
            case OppoHeadphonesPreferences.GAME_MODE -> sendMiscConfig(
                MiscConfigType.GAME_MODE, OppoHeadphonesPreferences.GAME_MODE);
            case OppoHeadphonesPreferences.FIND_PHONE -> sendMiscConfig(
                MiscConfigType.FIND_PHONE, OppoHeadphonesPreferences.FIND_PHONE);
            case OppoHeadphonesPreferences.ANC_SELECTOR,
                 OppoHeadphonesPreferences.ANC_LEVEL_SELECTOR -> sendAncMode();
            case OppoHeadphonesPreferences.ANC_TOUCH_CYCLE_MODES -> sendAncTouchCycleModes();
            default -> super.onSendConfiguration(config);
        }
    }

    private void sendMiscConfig(@NonNull final MiscConfigType type, @NonNull final String prefKey) {
        final boolean isEnabled = getDevicePrefs().getBoolean(prefKey, false);
        queueCommand(getMiscConfigModule().encodeSet(type, isEnabled));
    }

    private void sendAncMode() {
        final String valuePrefId = getDevicePrefs().getString(
            OppoHeadphonesPreferences.ANC_SELECTOR,
            AncConfigValue.OFF.getPrefId());
        final AncConfigValue value = AncConfigValue.fromPrefId(valuePrefId);
        if (value == null) {
            LOG.warn("Unknown ANC prefId = \"{}\"", valuePrefId);
            return;
        }

        if (!getCoordinator().canApplyAncMode(getDevice(), earbudsStatus, value)) {
            queueCommand(getAncConfigModule().encodeReq(AncConfigType.MODE));
            final String message = getContext().getString(R.string.activity_type_not_worn);
            GB.toast(getContext(), message, Toast.LENGTH_LONG, GB.WARN);
            return;
        }

        if (getCoordinator().supportsAncLevel(getDevice()) && value == AncConfigValue.ON) {
            final String valueLevelPrefId = getDevicePrefs().getString(
                OppoHeadphonesPreferences.ANC_LEVEL_SELECTOR,
                AncConfigValue.Level.HIGH.getPrefId());
            final AncConfigValue.Level valueLevel = AncConfigValue.Level.fromPrefId(valueLevelPrefId);
            if (valueLevel == null) {
                LOG.warn("Unknown ANC level prefId = \"{}\"", valueLevelPrefId);
                return;
            }

            queueCommand(getAncConfigModule().encodeSetMode(valueLevel));
        } else {
            queueCommand(getAncConfigModule().encodeSetMode(value));
        }
    }

    private void sendAncTouchCycleModes() {
        final Set<String> valuePrefIds = getDevicePrefs().getStringSet(
            OppoHeadphonesPreferences.ANC_TOUCH_CYCLE_MODES,
            Set.of(AncConfigValue.ON.getPrefId(), AncConfigValue.TRANSPARENCY.getPrefId()));
        final EnumSet<AncConfigValue> values = AncConfigValue.fromPrefIds(valuePrefIds);
        if (values.size() < 2) {
            queueCommand(getAncConfigModule().encodeReq(AncConfigType.TOUCH_CYCLE_MODES));
            LOG.warn("ANC cycle must contain at least 2 values. Current selection: {}", values);
            final String message = getContext().getString(R.string.select_at_least_option, 2);
            GB.toast(getContext(), message, Toast.LENGTH_LONG, GB.WARN);
            return;
        }
        queueCommand(getAncConfigModule().encodeSetTouchCycleModes(values));
    }

    protected void handleCommand(OppoCommand command, byte[] payload) {
        final ResponseHandler handler = getResponseHandlers().get(command);
        if (handler == null) {
            LOG.warn("Unhandled command {}", command);
            return;
        }

        handler.handle(command, payload);
    }

    private Map<OppoCommand, ResponseHandler> getResponseHandlers() {
        if (responseHandlers == null) {
            final Map<OppoCommand, ResponseHandler> handlers = new EnumMap<>(OppoCommand.class);
            handlers.put(OppoCommand.SUBSCRIPTION_ACK, this::handleAck);
            handlers.put(OppoCommand.TOUCH_CONFIG_ACK, this::handleAck);
            handlers.put(OppoCommand.MISC_CONFIG_ACK, this::handleAck);
            handlers.put(OppoCommand.ANC_CONFIG_ACK, this::handleAck);
            handlers.put(OppoCommand.FIND_DEVICE_ACK, this::handleAck);
            handlers.put(OppoCommand.MULTIPOINT_DEVICES_ACK, this::handleAck);
            handlers.put(OppoCommand.BATTERY_RET, this::handleBatteryRet);
            handlers.put(OppoCommand.SUBSCRIPTION_RET, this::handleSubscriptionRet);
            handlers.put(OppoCommand.FIRMWARE_RET, this::handleFirmwareRet);
            handlers.put(OppoCommand.TOUCH_CONFIG_RET, this::handleTouchConfigRet);
            handlers.put(OppoCommand.MISC_CONFIG_RET, this::handleMiscConfigRet);
            handlers.put(OppoCommand.ANC_CONFIG_RET, this::handleAncConfigRet);
            handlers.put(OppoCommand.FIND_PHONE, this::handleFindPhone);
            handlers.put(OppoCommand.MULTIPOINT_DEVICES_RET, this::handleMultipointDevicesRet);
            handlers.put(OppoCommand.EARBUDS_STATUS_RET, this::handleEarbudsStatusRet);
            responseHandlers = handlers;
        }

        return responseHandlers;
    }

    @Override
    public void evaluateGBDeviceEvent(final GBDeviceEvent event) {
        if (event instanceof OppoEarbudsStatusEvent earbudsStatusEvent) {
            earbudsStatus = earbudsStatusEvent.getStatus();
            return;
        }

        super.evaluateGBDeviceEvent(event);
    }

    private void handleAck(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        if (!validateZeroByte(command, payload)) {
            return;
        }

        LOG.debug("Got {}", command);
    }

    private void handleBatteryRet(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        if (!validateZeroByte(command, payload)) {
            return;
        }

        for (GBDeviceEventBatteryInfo event : getBatteryModule().decodeRet(payload)) {
            evaluateGBDeviceEvent(event);
        }
    }

    private void handleSubscriptionRet(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        for (GBDeviceEvent event : getSubscriptionModule().decodeRet(payload)) {
            evaluateGBDeviceEvent(event);
        }
    }

    private void handleFirmwareRet(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        if (!validateZeroByte(command, payload)) {
            return;
        }

        evaluateGBDeviceEvent(getFwVersionModule().decodeRet(payload));
    }

    private void handleTouchConfigRet(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        if (!validateZeroByte(command, payload)) {
            return;
        }

        evaluateGBDeviceEvent(getTouchConfigModule().decodeRet(payload));
    }

    private void handleMiscConfigRet(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        if (!validateZeroByte(command, payload)) {
            return;
        }

        for (GBDeviceEvent event : getMiscConfigModule().decodeRet(payload)) {
            evaluateGBDeviceEvent(event);
        }
    }

    private void handleAncConfigRet(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        if (!validateZeroByte(command, payload)) {
            return;
        }

        evaluateGBDeviceEvent(getAncConfigModule().decodeRet(payload));
    }

    private void handleFindPhone(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        LOG.debug("Got {}", command);
        evaluateGBDeviceEvent(getFindModule().decodeRet(payload));
    }

    private void handleMultipointDevicesRet(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        evaluateGBDeviceEvent(new OppoMultipointDevicesEvent(
            getMultipointDevicesModule().decodeRet(payload)));
    }

    private void handleEarbudsStatusRet(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        evaluateGBDeviceEvent(new OppoEarbudsStatusEvent(
            getEarbudsStatusModule().decodeRet(payload)));
    }

    private boolean validateZeroByte(@NonNull final OppoCommand command, @NonNull final byte[] payload) {
        if (payload.length < 1) {
            LOG.warn("Unexpected empty payload for {}", command);
            return false;
        }

        final int zero = payload[0];
        if (zero != 0) {
            LOG.warn("Unexpected non-zero byte 0x{} for {}", OppoUtils.numberToHex(zero, 2), command);
            return false;
        }

        return true;
    }

    private void subscriptionSet() {
        final List<SubscriptionType> types = new ArrayList<>();
        types.add(SubscriptionType.BATTERY);
        types.add(SubscriptionType.EARBUDS_STATUS);
        if (getCoordinator().supportsAnc(getDevice()))
            types.add(SubscriptionType.ANC_SELECTOR);
        if (getCoordinator().supportsGameMode(getDevice()))
            types.add(SubscriptionType.GAME_MODE);
        if (getCoordinator().supportsMultipoint(getDevice()))
            types.add(SubscriptionType.MULTIPOINT);

        queueCommand(getSubscriptionModule().encodeSet(types));
    }

    private void touchConfigSet(final String config) {
        final String[] parts = config.split("__");
        final TouchConfigSide side = TouchConfigSide.valueOf(parts[1].toUpperCase(Locale.ROOT));
        final TouchConfigType type = TouchConfigType.valueOf(parts[2].toUpperCase(Locale.ROOT));
        final String valueCode = getDevicePrefs().getString(OppoHeadphonesPreferences.getTouchKey(side, type), null);
        if (valueCode == null) {
            LOG.warn("Failed to get touch option value for {}/{}", side, type);
            return;
        }
        final TouchConfigValue value = TouchConfigValue.valueOf(valueCode.toUpperCase(Locale.ROOT));

        queueCommand(getTouchConfigModule().encodeSet(side, type, value));
    }

    @Override
    public void onFindDevice(boolean start) {
        queueCommand(getFindModule().encodeFindDevice(start));
    }

    private void multipointReceiverSetup() {
        final IntentFilter intentFilter = new IntentFilter();
        intentFilter.addAction(MultipointPairingActivity.ACTION_MULTIPOINT_ENABLE);
        intentFilter.addAction(MultipointPairingActivity.ACTION_MULTIPOINT_DISABLE);
        intentFilter.addAction(MultipointPairingActivity.ACTION_MULTIPOINT_GET_DEVICES);
        intentFilter.addAction(MultipointPairingActivity.ACTION_MULTIPOINT_GET_STATUS);
        intentFilter.addAction(MultipointPairingActivity.ACTION_MULTIPOINT_CONNECT_DEVICE);
        intentFilter.addAction(MultipointPairingActivity.ACTION_MULTIPOINT_DISCONNECT_DEVICE);
        intentFilter.addAction(MultipointPairingActivity.ACTION_MULTIPOINT_FORGET_DEVICE);

        LocalBroadcastManager.getInstance(getContext()).registerReceiver(multipointReceiver, intentFilter);
    }

    private void queueCommand(final OppoCommand command, final byte[] payload) {
        queueCommand(new OppoMessage(command, payload));
    }

    private void queueCommand(final List<OppoMessage> messages) {
        for (OppoMessage message : messages) {
            queueCommand(message);
        }
    }

    private void queueCommand(final OppoMessage message) {
        if (message != null) {
            messageQueue.add(message);

            if (pendingMessage == null) {
                sendNextCommand();
            }
        }
    }

    private void onCommandTimeout() {
        if (timeoutRetries++ < 3) {
            LOG.warn("Timed out waiting for response, retrying attempt {}", timeoutRetries);
            if (pendingMessage != null) {
                sendMessage(pendingMessage);
                return;
            }
        }
        LOG.warn("Timed out waiting for response, giving up");
        sendNextCommand();
    }

    private void sendNextCommand() {
        timeoutHandler.removeCallbacksAndMessages(null);
        timeoutRetries = 0;

        pendingMessage = messageQueue.poll();
        if (pendingMessage != null) {
            LOG.debug("Sending next command in queue: {}", pendingMessage.command());
            sendMessage(pendingMessage);
            return;
        }
        LOG.debug("No more commands in the queue");
    }

    private void sendMessage(OppoMessage message) {
        final TransactionBuilder builder = createTransactionBuilder(message.command().name().toLowerCase());
        builder.write(encodeCommand(message.command(), message.payload()));
        builder.queue();
        timeoutHandler.postDelayed(() -> onCommandTimeout(), 2000L);
    }

    byte[] encodeCommand(final OppoCommand command, final byte[] payload) {
        final int totalLength = 7 + payload.length;
        final byte[] totalLengthBytes = LEB128Utils.encodeUnsigned(totalLength);
        final ByteBuffer buf = ByteBuffer.allocate(1 + totalLengthBytes.length + totalLength)
            .order(ByteOrder.LITTLE_ENDIAN);
        buf.put(CMD_PREAMBLE);
        buf.put(totalLengthBytes);
        buf.put((byte) 0);
        buf.put((byte) 0);
        buf.putShort(command.getCode());
        buf.put((byte) (seqNum++ & 0xff));
        buf.putShort((short) payload.length);
        buf.put(payload);
        return buf.array();
    }

    protected FirmwareVersionModule getFwVersionModule() {
        return new FirmwareVersionModule(getContext());
    }

    protected MiscConfigModule getMiscConfigModule() {
        return new MiscConfigModule(getContext());
    }

    protected AncConfigModule getAncConfigModule() {
        return new AncConfigModule(
            getContext(),
            getCoordinator().supportsAncLevel(getDevice()));
    }

    protected EarbudsStatusModule getEarbudsStatusModule() {
        return new EarbudsStatusModule(getContext());
    }

    protected MultipointDevicesModule getMultipointDevicesModule() {
        return new MultipointDevicesModule(
            getContext(),
            getCoordinator().multipointMacOrder(getDevice()));
    }

    protected BatteryModule getBatteryModule() {
        return new BatteryModule(getContext());
    }

    protected TouchConfigModule getTouchConfigModule() {
        return new TouchConfigModule(getContext());
    }

    protected FindModule getFindModule() {
        return new FindModule(getContext());
    }

    protected SubscriptionModule getSubscriptionModule() {
        return new SubscriptionModule(
            getContext(),
            getBatteryModule(),
            getEarbudsStatusModule(),
            getAncConfigModule(),
            getMultipointDevicesModule());
    }

    @Override
    protected OppoHeadphonesCoordinator getCoordinator() {
        return (OppoHeadphonesCoordinator) getDevice().getDeviceCoordinator();
    }
}
