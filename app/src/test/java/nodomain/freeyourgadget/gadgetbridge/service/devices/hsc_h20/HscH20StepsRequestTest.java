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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGattCharacteristic;

import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.devices.hsc_h20.HscH20Constants;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.btle.BtLEAction;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.btle.actions.WriteAction;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/**
 * TDD coverage for the missing phone-to-watch steps request.
 *
 * <p>[OSSERVAZIONE] The watch answers a phone request {@code key=1, cmd=4, empty payload}
 * with an {@code 0x62} frame ({@code BleServer.java:874-877}, frame format in
 * {@code com/hsc/bluetooth/d/a.java:50-57}). The vendor app sends it on screen refresh
 * and then every 300 s. GadgetBridge sent no such frame, so no {@code cmd=98} step
 * push was ever observed.</p>
 */
public class HscH20StepsRequestTest extends TestBase {
    private static final byte[] STEPS_REQUEST_FRAME =
            new byte[]{0x5b, 0x00, 0x00, 0x01, 0x04, 0x5d};

    private GBDevice device;
    private HscH20DeviceSupport support;

    @Before
    public void setUpSupport() {
        device = createDummyGDevice("00:00:00:00:00:02");
        // Expose writeable characteristics so TransactionBuilder actually records the
        // WriteActions emitted by initializeDevice() instead of dropping them.
        support = new HscH20DeviceSupport() {
            @Override
            public BluetoothGattCharacteristic getCharacteristic(final UUID uuid) {
                return new BluetoothGattCharacteristic(uuid,
                        BluetoothGattCharacteristic.PROPERTY_WRITE
                                | BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0);
            }
        };
        support.setContext(device, BluetoothAdapter.getDefaultAdapter(), getContext());
    }

    /** Runs the real initializeDevice() and decodes every frame written to the transport. */
    private List<byte[]> initializeWrittenFrames() {
        final TransactionBuilder builder = support.createTransactionBuilder("initialize");
        support.initializeDevice(builder);

        final ByteArrayOutputStream written = new ByteArrayOutputStream();
        for (final BtLEAction action : builder.getTransaction().getActions()) {
            if (action instanceof WriteAction) {
                final byte[] chunk = ((WriteAction) action).getValue();
                written.write(chunk, 0, chunk.length);
            }
        }

        final byte[] bytes = written.toByteArray();
        final List<byte[]> frames = new ArrayList<>();
        int offset = 0;
        while (offset < bytes.length) {
            assertTrue("truncated frame header at " + offset, offset + 6 <= bytes.length);
            assertEquals("frame must start with 0x5b", 0x5b, bytes[offset] & 0xff);
            final int length = ((bytes[offset + 1] & 0xff) << 8) | (bytes[offset + 2] & 0xff);
            final int frameLength = length + 6;
            assertTrue("truncated frame at " + offset, offset + frameLength <= bytes.length);
            assertEquals("frame must end with 0x5d", 0x5d, bytes[offset + frameLength - 1] & 0xff);
            frames.add(Arrays.copyOfRange(bytes, offset, offset + frameLength));
            offset += frameLength;
        }
        return frames;
    }

    @Test
    public void initializeSendsStepsRequestImmediatelyAfterHeartbeat() {
        final List<byte[]> frames = initializeWrittenFrames();
        assertTrue("initializeDevice() must write at least heartbeat + steps request", frames.size() >= 2);

        assertArrayEquals("first TX frame must be the heartbeat key=1/cmd=1",
                new byte[]{0x5b, 0x00, 0x01, 0x01, 0x01, 0x32, 0x5d}, frames.get(0));
        assertArrayEquals("second TX frame must be the empty-payload steps request key=1/cmd=4",
                STEPS_REQUEST_FRAME, frames.get(1));
    }

    @Test
    public void initializeSendsStepsRequestExactlyOnce() {
        final List<byte[]> frames = initializeWrittenFrames();
        int count = 0;
        for (final byte[] frame : frames) {
            if (Arrays.equals(STEPS_REQUEST_FRAME, frame)) {
                count++;
            }
        }
        assertEquals("steps request must be emitted exactly once on initialization", 1, count);
    }
}
