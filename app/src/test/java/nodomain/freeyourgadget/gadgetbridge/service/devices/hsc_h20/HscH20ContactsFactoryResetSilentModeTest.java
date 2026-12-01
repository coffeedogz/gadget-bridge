package nodomain.freeyourgadget.gadgetbridge.service.devices.hsc_h20;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGattCharacteristic;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.Before;
import org.junit.Test;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.Contact;
import nodomain.freeyourgadget.gadgetbridge.service.btle.BtLEAction;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.btle.actions.WriteAction;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

public class HscH20ContactsFactoryResetSilentModeTest extends TestBase {
    private GBDevice device;
    private HscH20DeviceSupport support;
    private TransactionBuilder lastBuilder;

    @Before
    public void setUpSupport() {
        device = createDummyGDevice("00:00:00:00:00:05");
        lastBuilder = null;
        support = new HscH20DeviceSupport() {
            @Override
            public BluetoothGattCharacteristic getCharacteristic(final UUID uuid) {
                return new BluetoothGattCharacteristic(uuid,
                        BluetoothGattCharacteristic.PROPERTY_WRITE
                                | BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0);
            }

            @Override
            public TransactionBuilder performInitialized(final String taskName) {
                lastBuilder = createTransactionBuilder(taskName);
                return lastBuilder;
            }
        };
        support.setContext(device, BluetoothAdapter.getDefaultAdapter(), getContext());
    }

    private int writeActionCount() {
        if (lastBuilder == null) {
            return 0;
        }
        int count = 0;
        for (final BtLEAction action : lastBuilder.getTransaction().getActions()) {
            if (action instanceof WriteAction) {
                count++;
            }
        }
        return count;
    }

    @Test
    public void onSetContactsSendsTxWhenContactsProvided() {
        final ArrayList<Contact> contacts = new ArrayList<>();
        support.onSetContacts(contacts);
        assertNotNull("onSetContacts must call performInitialized", lastBuilder);
        assertTrue("onSetContacts must write at least one frame", writeActionCount() > 0);
    }

    @Test
    public void onSetContactsDoesNothingWhenContactsNull() {
        support.onSetContacts(null);
        assertNull("onSetContacts(null) must not send TX", lastBuilder);
    }

    @Test
    public void onFactoryResetSendsTx() {
        support.onFactoryReset();
        assertNotNull("onFactoryReset must call performInitialized", lastBuilder);
        assertTrue("onFactoryReset must write at least one frame", writeActionCount() > 0);
    }

    @Test
    public void onChangePhoneSilentModeSendsNoTx() {
        support.onChangePhoneSilentMode(0);
        assertNull("onChangePhoneSilentMode must be a no-op (no TX)", lastBuilder);
    }
}