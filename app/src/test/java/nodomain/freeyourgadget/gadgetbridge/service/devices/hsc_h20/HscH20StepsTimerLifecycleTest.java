package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGattCharacteristic;

import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;

import org.junit.Before;
import org.junit.Test;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.btle.BtLEAction;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.btle.actions.WriteAction;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

public class HscH20StepsTimerLifecycleTest extends TestBase {
    private GBDevice device;
    private HscH20DeviceSupport support;

    @Before
    public void setUpSupport() {
        device = createDummyGDevice("00:00:00:00:00:06");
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

    private java.util.Timer getTimer() throws Exception {
        final Field f = HscH20DeviceSupport.class.getDeclaredField("stepsRequestTimer");
        f.setAccessible(true);
        return (java.util.Timer) f.get(support);
    }

    @Test
    public void timerStartedDuringInit() throws Exception {
        final TransactionBuilder builder = support.createTransactionBuilder("initialize");
        support.initializeDevice(builder);
        assertNotNull("stepsRequestTimer must be started during init", getTimer());
    }

    @Test
    public void timerCancelledDuringDispose() throws Exception {
        final TransactionBuilder builder = support.createTransactionBuilder("initialize");
        support.initializeDevice(builder);
        assertNotNull(getTimer());
        support.dispose();
        assertNull("stepsRequestTimer must be cancelled during dispose", getTimer());
    }
}