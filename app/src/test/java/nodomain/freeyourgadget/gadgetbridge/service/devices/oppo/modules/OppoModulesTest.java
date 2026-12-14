/*  Copyright (C) 2026 NTeditor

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.modules;

import android.content.Context;

import org.junit.Assert;
import org.junit.Test;
import org.mockito.Mockito;

import java.nio.ByteOrder;
import java.util.List;
import java.util.Set;

import nodomain.freeyourgadget.gadgetbridge.activities.multipoint.MultipointDevice;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventFindPhone;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences;
import nodomain.freeyourgadget.gadgetbridge.devices.oppo.OppoHeadphonesPreferences;
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.AncConfigType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.AncConfigValue;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.EarbudsStatusSide;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.EarbudsStatusValue;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.MiscConfigType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.OppoCommand;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.OppoMessage;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.TouchConfigSide;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.TouchConfigType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.commands.TouchConfigValue;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.deviceevents.OppoEarbudsStatusEvent;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.deviceevents.OppoMultipointDevicesEvent;
import nodomain.freeyourgadget.gadgetbridge.service.devices.oppo.deviceevents.OppoMultipointStatusEvent;

public class OppoModulesTest {
    private final Context context = Mockito.mock(Context.class);

    @Test
    public void testBatteryDecodesAllBatteries() {
        final BatteryModule module = new BatteryModule(context);

        final List<GBDeviceEventBatteryInfo> events = module.decodeRet(
            new byte[]{0x00, 0x03, 0x01, 0x64, 0x02, 0x64, 0x03, 0x46});

        Assert.assertEquals(3, events.size());
        assertBattery(events.get(0), 0, 100, BatteryState.BATTERY_NORMAL);
        assertBattery(events.get(1), 1, 100, BatteryState.BATTERY_NORMAL);
        assertBattery(events.get(2), 2, 70, BatteryState.BATTERY_NORMAL);
    }

    @Test
    public void testBatteryFillsMissingBatteries() {
        final BatteryModule module = new BatteryModule(context);

        final List<GBDeviceEventBatteryInfo> events = module.decodeRet(
            new byte[]{0x00, 0x01, 0x01, 0x64});

        Assert.assertEquals(3, events.size());
        assertBattery(events.get(0), 0, 100, BatteryState.BATTERY_NORMAL);
        assertBattery(events.get(1), 1, -1, BatteryState.UNKNOWN);
        assertBattery(events.get(2), 2, -1, BatteryState.UNKNOWN);
    }

    @Test
    public void testTouchConfigEncodeSet() {
        final TouchConfigModule module = new TouchConfigModule(context);

        final OppoMessage message = module.encodeSet(
            TouchConfigSide.LEFT,
            TouchConfigType.TAP_2,
            TouchConfigValue.PLAY_PAUSE);

        Assert.assertEquals(OppoCommand.TOUCH_CONFIG_SET, message.command());
        Assert.assertArrayEquals(
            new byte[]{0x01, 0x01, 0x01, 0x02, 0x01},
            message.payload());
    }

    @Test
    public void testTouchConfigDecodeRet() {
        final TouchConfigModule module = new TouchConfigModule(context);

        final GBDeviceEventUpdatePreferences event = module.decodeRet(
            new byte[]{0x00, 0x00, 0x01, 0x01, 0x02, 0x01});

        Assert.assertEquals(
            TouchConfigValue.PLAY_PAUSE.name().toLowerCase(),
            event.preferences.get(
                OppoHeadphonesPreferences.getTouchKey(
                    TouchConfigSide.LEFT,
                    TouchConfigType.TAP_2)));
    }

    @Test
    public void testTouchConfigDecodeMultipleEntries() {
        final TouchConfigModule module = new TouchConfigModule(context);

        final GBDeviceEventUpdatePreferences event = module.decodeRet(new byte[]{
            0x00, 0x02,
            0x01, 0x01, 0x02, 0x01,
            0x02, 0x01, 0x02, 0x01,
        });

        Assert.assertEquals(2, event.preferences.size());
        Assert.assertEquals(
            TouchConfigValue.PLAY_PAUSE.name().toLowerCase(),
            event.preferences.get(OppoHeadphonesPreferences.getTouchKey(
                TouchConfigSide.LEFT, TouchConfigType.TAP_2)));
        Assert.assertEquals(
            TouchConfigValue.PLAY_PAUSE.name().toLowerCase(),
            event.preferences.get(OppoHeadphonesPreferences.getTouchKey(
                TouchConfigSide.RIGHT, TouchConfigType.TAP_2)));
    }

    @Test
    public void testFindPhoneDecodeRet() {
        final FindModule module = new FindModule(context);

        Assert.assertEquals(
            GBDeviceEventFindPhone.Event.START,
            module.decodeRet(new byte[]{0x05}).event);
        Assert.assertEquals(
            GBDeviceEventFindPhone.Event.STOP,
            module.decodeRet(new byte[]{0x06}).event);
    }

    @Test
    public void testAncConfigDecodesDifferentTypes() {
        final AncConfigModule module = new AncConfigModule(context, true);

        final GBDeviceEventUpdatePreferences modeEvent = module.decodeRet(
            new byte[]{0x00, (byte) AncConfigType.MODE.getCode(), (byte) AncConfigValue.ON.getCode()});
        Assert.assertEquals(
            AncConfigValue.ON.getPrefId(),
            modeEvent.preferences.get(OppoHeadphonesPreferences.ANC_SELECTOR));

        final GBDeviceEventUpdatePreferences dynamicEvent = module.decodeRet(
            new byte[]{0x00, (byte) AncConfigType.DYNAMIC_LEVEL.getCode(),
                (byte) AncConfigValue.Level.HIGH.getCode()});
        Assert.assertEquals(
            AncConfigValue.Level.HIGH.getPrefId(),
            dynamicEvent.preferences.get(OppoHeadphonesPreferences.ANC_LEVEL_DYNAMIC));
    }

    @Test
    public void testAncConfigDecodesTouchCycleModes() {
        final AncConfigModule module = new AncConfigModule(context, false);
        final int mask = AncConfigValue.toMask(Set.of(AncConfigValue.ON, AncConfigValue.TRANSPARENCY));

        final GBDeviceEventUpdatePreferences event = module.decodeRet(
            new byte[]{0x00, (byte) AncConfigType.TOUCH_CYCLE_MODES.getCode(), (byte) mask});

        Assert.assertEquals(
            Set.of(AncConfigValue.ON.getPrefId(), AncConfigValue.TRANSPARENCY.getPrefId()),
            event.preferences.get(OppoHeadphonesPreferences.ANC_TOUCH_CYCLE_MODES));
    }

    @Test
    public void testSubscriptionGameMode() {
        final SubscriptionModule module = createSubscriptionModule();

        final List<GBDeviceEvent> events = module.decodeRet(
            new byte[]{0x05, 0x01});

        Assert.assertEquals(1, events.size());
        final GBDeviceEventUpdatePreferences event =
            (GBDeviceEventUpdatePreferences) events.get(0);
        Assert.assertEquals(
            Boolean.TRUE,
            event.preferences.get(OppoHeadphonesPreferences.GAME_MODE));
    }

    @Test
    public void testSubscriptionBattery() {
        final SubscriptionModule module = createSubscriptionModule();

        final List<GBDeviceEvent> events = module.decodeRet(
            new byte[]{0x01, 0x03, 0x01, 0x64, 0x02, 0x64, 0x03, 0x46});

        Assert.assertEquals(3, events.size());
    }

    @Test
    public void testSubscriptionEarbudsStatus() {
        final SubscriptionModule module = createSubscriptionModule();

        final List<GBDeviceEvent> events = module.decodeRet(
            new byte[]{0x02, 0x02, 0x01, 0x03, 0x02, 0x01});

        Assert.assertEquals(1, events.size());
        final OppoEarbudsStatusEvent event = (OppoEarbudsStatusEvent) events.get(0);
        Assert.assertEquals(
            EarbudsStatusValue.READY,
            event.getStatus().get(EarbudsStatusSide.LEFT));
        Assert.assertEquals(
            EarbudsStatusValue.OFF_EAR,
            event.getStatus().get(EarbudsStatusSide.RIGHT));
    }

    @Test
    public void testSubscriptionMultipoint() {
        final SubscriptionModule module = createSubscriptionModule();

        final List<GBDeviceEvent> events = module.decodeRet(new byte[]{
            0x06, 0x01,
            0x01, 0x02, 0x03, 0x04, 0x05, 0x06,
            0x00, 0x02, 0x01, 0x03,
            'A', 'B', 'C',
        });

        Assert.assertEquals(1, events.size());
        final OppoMultipointDevicesEvent event = (OppoMultipointDevicesEvent) events.get(0);
        Assert.assertEquals(1, event.getDevices().size());

        final MultipointDevice device = event.getDevices().get(0);
        Assert.assertEquals("01:02:03:04:05:06", device.getAddress());
        Assert.assertEquals("ABC", device.getName());
        Assert.assertTrue(device.isConnected());
        Assert.assertFalse(device.getCanForget());
    }

    @Test
    public void testMiscConfigDecodeRet() {
        final MiscConfigModule module = new MiscConfigModule(context);

        final List<GBDeviceEvent> events = module.decodeRet(
            new byte[]{0x00, 0x02, 0x18, 0x01, 0x06, 0x00});

        Assert.assertEquals(2, events.size());

        boolean foundHiRes = false;
        boolean foundGameMode = false;
        for (final GBDeviceEvent event : events) {
            final GBDeviceEventUpdatePreferences update = (GBDeviceEventUpdatePreferences) event;
            if (update.preferences.containsKey(OppoHeadphonesPreferences.HI_RES_CODEC)) {
                foundHiRes = true;
                Assert.assertEquals(Boolean.TRUE, update.preferences.get(OppoHeadphonesPreferences.HI_RES_CODEC));
            }
            if (update.preferences.containsKey(OppoHeadphonesPreferences.GAME_MODE)) {
                foundGameMode = true;
                Assert.assertEquals(Boolean.FALSE, update.preferences.get(OppoHeadphonesPreferences.GAME_MODE));
            }
        }
        Assert.assertTrue(foundHiRes);
        Assert.assertTrue(foundGameMode);

        final List<GBDeviceEvent> multipointEvents = module.decodeRet(
            new byte[]{0x00, 0x01, (byte) MiscConfigType.MULTIPOINT.getCode(), 0x01});

        Assert.assertEquals(1, multipointEvents.size());
        final OppoMultipointStatusEvent multipointEvent =
            (OppoMultipointStatusEvent) multipointEvents.get(0);
        Assert.assertTrue(multipointEvent.isEnabled());
    }

    @Test
    public void testModulesDeclareOwnCommands() {
        Assert.assertEquals(Set.of(OppoCommand.BATTERY_RET), new BatteryModule(context).commands());
        Assert.assertEquals(Set.of(OppoCommand.EARBUDS_STATUS_RET),
            new EarbudsStatusModule(context).commands());
        Assert.assertEquals(Set.of(OppoCommand.FIRMWARE_RET),
            new FirmwareVersionModule(context).commands());
        Assert.assertEquals(Set.of(OppoCommand.TOUCH_CONFIG_ACK, OppoCommand.TOUCH_CONFIG_RET),
            new TouchConfigModule(context).commands());
        Assert.assertEquals(Set.of(OppoCommand.MISC_CONFIG_ACK, OppoCommand.MISC_CONFIG_RET),
            new MiscConfigModule(context).commands());
        Assert.assertEquals(Set.of(OppoCommand.ANC_CONFIG_ACK, OppoCommand.ANC_CONFIG_RET),
            new AncConfigModule(context, false).commands());
        Assert.assertEquals(Set.of(OppoCommand.FIND_DEVICE_ACK, OppoCommand.FIND_PHONE),
            new FindModule(context).commands());
        Assert.assertEquals(Set.of(OppoCommand.MULTIPOINT_DEVICES_ACK, OppoCommand.MULTIPOINT_DEVICES_RET),
            new MultipointDevicesModule(context, ByteOrder.BIG_ENDIAN).commands());
        Assert.assertEquals(Set.of(OppoCommand.SUBSCRIPTION_ACK, OppoCommand.SUBSCRIPTION_RET),
            createSubscriptionModule().commands());
    }

    @Test
    public void testBatteryDecodeValidatesZeroByte() {
        final BatteryModule module = new BatteryModule(context);

        Assert.assertTrue(module.decode(
            OppoCommand.BATTERY_RET, new byte[]{0x01, 0x03, 0x01, 0x64}).isEmpty());
        Assert.assertEquals(3, module.decode(
            OppoCommand.BATTERY_RET, new byte[]{0x00, 0x03, 0x01, 0x64, 0x02, 0x64, 0x03, 0x46}).size());
    }

    @Test
    public void testDecodeIgnoresForeignCommand() {
        Assert.assertTrue(new BatteryModule(context)
            .decode(OppoCommand.TOUCH_CONFIG_RET, new byte[]{0x00}).isEmpty());
        Assert.assertTrue(new TouchConfigModule(context)
            .decode(OppoCommand.BATTERY_RET, new byte[]{0x00}).isEmpty());
    }

    @Test
    public void testAckEventsAreEmpty() {
        Assert.assertTrue(new TouchConfigModule(context)
            .decode(OppoCommand.TOUCH_CONFIG_ACK, new byte[]{0x00}).isEmpty());
        Assert.assertTrue(new MiscConfigModule(context)
            .decode(OppoCommand.MISC_CONFIG_ACK, new byte[]{0x00}).isEmpty());
        Assert.assertTrue(new AncConfigModule(context, false)
            .decode(OppoCommand.ANC_CONFIG_ACK, new byte[]{0x00}).isEmpty());
        Assert.assertTrue(new FindModule(context)
            .decode(OppoCommand.FIND_DEVICE_ACK, new byte[]{0x00}).isEmpty());
        Assert.assertTrue(new MultipointDevicesModule(context, ByteOrder.BIG_ENDIAN)
            .decode(OppoCommand.MULTIPOINT_DEVICES_ACK, new byte[]{0x00}).isEmpty());
        Assert.assertTrue(createSubscriptionModule()
            .decode(OppoCommand.SUBSCRIPTION_ACK, new byte[]{0x00}).isEmpty());
    }

    @Test
    public void testEarbudsStatusDecodeReturnsEvent() {
        final List<GBDeviceEvent> events = new EarbudsStatusModule(context).decode(
            OppoCommand.EARBUDS_STATUS_RET,
            new byte[]{0x00, 0x02, 0x01, 0x03, 0x02, 0x01});

        Assert.assertEquals(1, events.size());
        final OppoEarbudsStatusEvent event = (OppoEarbudsStatusEvent) events.get(0);
        Assert.assertEquals(
            EarbudsStatusValue.READY, event.getStatus().get(EarbudsStatusSide.LEFT));
    }

    @Test
    public void testFindDecodeReturnsEvent() {
        final List<GBDeviceEvent> events = new FindModule(context).decode(
            OppoCommand.FIND_PHONE, new byte[]{0x05});

        Assert.assertEquals(1, events.size());
        Assert.assertEquals(
            GBDeviceEventFindPhone.Event.START, ((GBDeviceEventFindPhone) events.get(0)).event);
    }

    @Test
    public void testAncDecodeReturnsEvent() {
        final List<GBDeviceEvent> events = new AncConfigModule(context, true).decode(
            OppoCommand.ANC_CONFIG_RET,
            new byte[]{0x00, (byte) AncConfigType.MODE.getCode(), (byte) AncConfigValue.ON.getCode()});

        Assert.assertEquals(1, events.size());
        final GBDeviceEventUpdatePreferences event = (GBDeviceEventUpdatePreferences) events.get(0);
        Assert.assertTrue(event.preferences.containsKey(OppoHeadphonesPreferences.ANC_SELECTOR));
    }

    @Test
    public void testSubscriptionDecodeHandlesTypeByte() {
        final List<GBDeviceEvent> events = createSubscriptionModule().decode(
            OppoCommand.SUBSCRIPTION_RET, new byte[]{0x05, 0x01});

        Assert.assertEquals(1, events.size());
        final GBDeviceEventUpdatePreferences event = (GBDeviceEventUpdatePreferences) events.get(0);
        Assert.assertEquals(Boolean.TRUE, event.preferences.get(OppoHeadphonesPreferences.GAME_MODE));
    }

    private SubscriptionModule createSubscriptionModule() {
        return new SubscriptionModule(
            context,
            new BatteryModule(context),
            new EarbudsStatusModule(context),
            new AncConfigModule(context, false),
            new MultipointDevicesModule(context, ByteOrder.BIG_ENDIAN));
    }

    private static void assertBattery(final GBDeviceEventBatteryInfo event,
                                      final int index,
                                      final int level,
                                      final BatteryState state) {
        Assert.assertEquals(index, event.batteryIndex);
        Assert.assertEquals(level, event.level);
        Assert.assertEquals(state, event.state);
    }
}
