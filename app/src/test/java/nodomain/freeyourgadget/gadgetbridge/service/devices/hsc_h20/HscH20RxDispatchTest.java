/*  Copyright (C) 2026 Freeyourgadget

    This file is part of GadgetBridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    GadgetBridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGattCharacteristic;

import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventCallControl;
import nodomain.freeyourgadget.gadgetbridge.devices.hsc_h20.HscH20Constants;
import nodomain.freeyourgadget.gadgetbridge.devices.hsc_h20.HsportProtocol;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

public class HscH20RxDispatchTest extends TestBase {
    private GBDevice device;
    private HscH20DeviceSupport support;
    private BluetoothGattCharacteristic notifyChar;
    private final List<GBDeviceEvent> events = new ArrayList<>();

    @Before
    public void setUpSupport() {
        device = createDummyGDevice("00:00:00:00:00:03");
        support = new HscH20DeviceSupport() {
            @Override
            public void handleGBDeviceEvent(final GBDeviceEvent deviceEvent) {
                events.add(deviceEvent);
                super.handleGBDeviceEvent(deviceEvent);
            }
        };
        support.setContext(device, BluetoothAdapter.getDefaultAdapter(), getContext());
        notifyChar = new BluetoothGattCharacteristic(
                HscH20Constants.UUID_CHARACTERISTIC_NOTIFY,
                BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0);
        events.clear();
    }

    private static byte[] frame(final int cmd, final String payload) {
        return HsportProtocol.buildFrame(payload.getBytes(StandardCharsets.UTF_8),
                (byte) 0x03, (byte) cmd);
    }

    @Test
    public void battery63FallbackSetsLevelWhenNoPrimary() {
        assertTrue(support.onCharacteristicChanged(null, notifyChar,
                frame(HsportProtocol.RX_BATTERY_63, "67")));
        assertEquals(67, device.getBatteryLevel(0));
        assertEquals(BatteryState.UNKNOWN, device.getBatteryState(0));
    }

    @Test
    public void battery63DoesNotOverrideValid69Level() {
        assertTrue(support.onCharacteristicChanged(null, notifyChar,
                frame(HsportProtocol.RX_SYNC_REPLY, "73")));
        assertEquals(73, device.getBatteryLevel(0));
        assertTrue(support.onCharacteristicChanged(null, notifyChar,
                frame(HsportProtocol.RX_BATTERY_63, "67")));
        assertEquals(73, device.getBatteryLevel(0));
    }

    @Test
    public void battery69OverridesPrior63Fallback() {
        assertTrue(support.onCharacteristicChanged(null, notifyChar,
                frame(HsportProtocol.RX_BATTERY_63, "67")));
        assertEquals(67, device.getBatteryLevel(0));
        assertTrue(support.onCharacteristicChanged(null, notifyChar,
                frame(HsportProtocol.RX_SYNC_REPLY, "73")));
        assertEquals(73, device.getBatteryLevel(0));
    }

    @Test
    public void hangup0x65EmitsCallControlEnd() {
        assertTrue(support.onCharacteristicChanged(null, notifyChar,
                frame(HsportProtocol.RX_HANGUP, "1")));
        boolean found = false;
        for (final GBDeviceEvent e : events) {
            if (e instanceof GBDeviceEventCallControl) {
                assertEquals(GBDeviceEventCallControl.Event.END,
                        ((GBDeviceEventCallControl) e).event);
                found = true;
            }
        }
        assertTrue(found);
    }

    @Test
    public void disconnect0x71TriggersDisconnectWithoutCrash() {
        // mQueue is null in unit tests, so disconnect() is a safe no-op; just ensure no exception.
        assertTrue(support.onCharacteristicChanged(null, notifyChar,
                frame(HsportProtocol.RX_DISCONNECT_REQUEST, "1")));
    }
}
