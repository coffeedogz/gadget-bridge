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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGattCharacteristic;

import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import nodomain.freeyourgadget.gadgetbridge.devices.hsc_h20.HscH20Constants;
import nodomain.freeyourgadget.gadgetbridge.devices.hsc_h20.HsportProtocol;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/**
 * TDD coverage for battery decoding from the HSC H20 0x69 Sync reply frame.
 *
 * <p>[OSSERVAZIONE] Correlated 2026-11-29 18:25-18:27 CET (SSH ground truth):
 * ASCII payloads "73" and "74" matched {@code /sys/class/power_supply/battery/capacity}
 * in 3/3 close couples. Raw frames: 5B0002036937335D, 5B0002036937345D.</p>
 *
 * <p>[OSSERVAZIONE] 0x69 remains the vendor "Sync reply" event; only its ASCII payload
 * is interpreted as a battery level when it is a strict decimal 0..100 value.</p>
 */
public class HscH20SyncReplyBatteryTest extends TestBase {
    private GBDevice device;
    private HscH20DeviceSupport support;
    private BluetoothGattCharacteristic notifyChar;

    @Before
    public void setUpSupport() {
        device = createDummyGDevice("00:00:00:00:00:01");
        support = new HscH20DeviceSupport();
        support.setContext(device, BluetoothAdapter.getDefaultAdapter(), getContext());
        notifyChar = new BluetoothGattCharacteristic(
                HscH20Constants.UUID_CHARACTERISTIC_NOTIFY,
                BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0);
    }

    private static byte[] syncReplyFrame(final String payload) {
        return HsportProtocol.buildFrame(
                payload.getBytes(StandardCharsets.UTF_8),
                (byte) 0x03,
                HsportProtocol.RX_SYNC_REPLY
        );
    }

    private static byte[] rawSyncReply(final byte... payload) {
        return HsportProtocol.buildFrame(payload, (byte) 0x03, HsportProtocol.RX_SYNC_REPLY);
    }

    @Test
    public void syncReplyPayload73SetsBatteryLevel73() {
        assertTrue(support.onCharacteristicChanged(null, notifyChar, syncReplyFrame("73")));
        assertEquals(73, device.getBatteryLevel(0));
        assertEquals(BatteryState.UNKNOWN, device.getBatteryState(0));
    }

    @Test
    public void syncReplyPayload74SetsBatteryLevel74() {
        assertTrue(support.onCharacteristicChanged(null, notifyChar, syncReplyFrame("74")));
        assertEquals(74, device.getBatteryLevel(0));
        assertEquals(BatteryState.UNKNOWN, device.getBatteryState(0));
    }

    @Test
    public void syncReplyUpdatesLevelWhenValueChanges() {
        assertTrue(support.onCharacteristicChanged(null, notifyChar, syncReplyFrame("73")));
        assertEquals(73, device.getBatteryLevel(0));
        assertTrue(support.onCharacteristicChanged(null, notifyChar, syncReplyFrame("74")));
        assertEquals(74, device.getBatteryLevel(0));
    }

    @Test
    public void emptyPayloadIsIgnoredWithoutException() {
        final int before = device.getBatteryLevel(0);
        // Empty payload cannot be encoded as a valid HSC frame by HsportProtocol.buildFrame
        // (codec rejects 6-byte frames), so exercise the defensive path with a non-decimal
        // empty-looking payload is not possible on-wire; verify a direct empty raw payload
        // is ignored by routing through a frame that the codec cannot produce by sending
        // a non-decodable payload that represents "empty" semantics: zero-length payload
        // is rejected by parseFrame, so we assert no battery change after a malformed frame.
        assertTrue(support.onCharacteristicChanged(null, notifyChar,
                new byte[]{0x5b, 0x00, 0x00, 0x03, 0x69, 0x5d}));
        assertEquals(before, device.getBatteryLevel(0));
    }

    @Test
    public void nonNumericPayloadIsIgnoredWithoutException() {
        final int before = device.getBatteryLevel(0);
        assertTrue(support.onCharacteristicChanged(null, notifyChar, syncReplyFrame("abc")));
        assertEquals(before, device.getBatteryLevel(0));
    }

    @Test
    public void outOfRangePayloadIsIgnoredWithoutException() {
        final int before = device.getBatteryLevel(0);
        assertTrue(support.onCharacteristicChanged(null, notifyChar, syncReplyFrame("101")));
        assertEquals(before, device.getBatteryLevel(0));
        assertTrue(support.onCharacteristicChanged(null, notifyChar, syncReplyFrame("-1")));
        assertEquals(before, device.getBatteryLevel(0));
    }

    @Test
    public void nonDecimalPayloadIsIgnoredWithoutException() {
        final int before = device.getBatteryLevel(0);
        assertTrue(support.onCharacteristicChanged(null, notifyChar, syncReplyFrame("73%")));
        assertEquals(before, device.getBatteryLevel(0));
        assertTrue(support.onCharacteristicChanged(null, notifyChar, syncReplyFrame(" 73")));
        assertEquals(before, device.getBatteryLevel(0));
    }

    @Test
    public void notificationCommand0x70PathIsNotTouched() {
        // 0x70 is RX_ACK in HsportProtocol; sending it must not change battery level.
        final int before = device.getBatteryLevel(0);
        final byte[] ackFrame = HsportProtocol.buildFrame(
                "ok".getBytes(StandardCharsets.UTF_8),
                HsportProtocol.KEY_GENERAL,
                HsportProtocol.RX_ACK
        );
        assertTrue(support.onCharacteristicChanged(null, notifyChar, ackFrame));
        assertEquals(before, device.getBatteryLevel(0));
    }
}
