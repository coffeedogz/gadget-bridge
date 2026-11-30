package nodomain.freeyourgadget.gadgetbridge.externalevents;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.app.PendingIntent;
import android.content.Intent;

import org.junit.Test;

import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceApp;

import java.nio.charset.StandardCharsets;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

public class IntentApiReceiverTest extends TestBase {
    private static final String ADDRESS = "AA:BB:CC:DD:EE:01";
    private static final String OTHER_ADDRESS = "AA:BB:CC:DD:EE:02";
    private static final String APP_ID = "org.example.watchapp";
    private static final String PAYLOAD = "{\"value\":1}";

    private final IntentApiReceiver receiver = new IntentApiReceiver();

    @Override
    public void setUp() throws Exception {
        super.setUp();
        WatchAppCompanionRegistry.getInstance().clear();
        WatchfaceIntents.clear();
        registerDeviceWithManager(new GBDevice(ADDRESS, "Testie", "Test Alias", "Test Folder", DeviceType.TEST));
        GBApplication.getDeviceSpecificSharedPrefs(ADDRESS).edit().clear().commit();
        GBApplication.getDeviceSpecificSharedPrefs(OTHER_ADDRESS).edit().clear().commit();
        while (nextStartedService() != null) {
            // Drain app startup noise so each test can assert only its own service invocation.
        }
    }

    @Test
    public void watchAppMessage_sentToDeviceThatAllowsIt() {
        allowWatchAppMessages(ADDRESS);

        receiver.onReceive(getContext(), watchAppMessage(ADDRESS));

        final Intent forwarded = nextStartedService();
        assertNotNull(forwarded);
        assertEquals(DeviceService.ACTION_SEND_WATCH_APP_MESSAGE, forwarded.getAction());
        assertEquals(APP_ID, forwarded.getStringExtra(DeviceService.EXTRA_WATCH_APP_ID));
        assertArrayEquals(PAYLOAD.getBytes(StandardCharsets.UTF_8),
                forwarded.getByteArrayExtra(DeviceService.EXTRA_WATCH_APP_PAYLOAD));
    }

    @Test
    public void watchAppMessage_rejectedWhenDeviceDoesNotAllowIt() {
        receiver.onReceive(getContext(), watchAppMessage(ADDRESS));

        assertNull(nextStartedService());
    }

    @Test
    public void watchAppMessage_permissionOfAnotherDeviceDoesNotCount() {
        allowWatchAppMessages(OTHER_ADDRESS);

        receiver.onReceive(getContext(), watchAppMessage(ADDRESS));

        assertNull(nextStartedService());
    }

    @Test
    public void watchAppMessage_rejectedWithoutDevice() {
        allowWatchAppMessages(ADDRESS);

        receiver.onReceive(getContext(), watchAppMessage(null));

        assertNull(nextStartedService());
    }

    @Test
    public void watchAppMessage_forwardsBase64TextUnchanged() {
        allowWatchAppMessages(ADDRESS);
        final String base64 = "YQ==";

        receiver.onReceive(getContext(), watchAppMessage(ADDRESS, APP_ID, base64));

        final Intent forwarded = nextStartedService();
        assertNotNull(forwarded);
        assertArrayEquals(base64.getBytes(StandardCharsets.UTF_8),
                forwarded.getByteArrayExtra(DeviceService.EXTRA_WATCH_APP_PAYLOAD));
    }

    @Test
    public void watchAppMessage_replyTargetBindsNumericAppWithoutSending() {
        allowWatchAppMessages(ADDRESS);
        final PendingIntent reply = PendingIntent.getBroadcast(
                getContext(), 0, new Intent("reply"), PendingIntent.FLAG_IMMUTABLE);

        final Intent intent = new Intent(IntentApiReceiver.COMMAND_SEND_WATCH_APP_MESSAGE)
                .putExtra(IntentApiReceiver.EXTRA_DEVICE, ADDRESS)
                .putExtra("appId", "0391257")
                .putExtra(WatchAppCompanionRegistry.EXTRA_REPLY_TO, reply);
        receiver.onReceive(getContext(), intent);

        assertNull(nextStartedService());
        assertEquals(getContext().getPackageName(),
                WatchAppCompanionRegistry.getInstance().packageFor(ADDRESS, "391257"));
    }

    @Test
    public void watchAppMessage_replyTargetDoesNotBindAPackageNameAppId() {
        allowWatchAppMessages(ADDRESS);
        final PendingIntent reply = PendingIntent.getBroadcast(
                getContext(), 0, new Intent("reply"), PendingIntent.FLAG_IMMUTABLE);

        receiver.onReceive(getContext(), watchAppMessage(ADDRESS).putExtra(WatchAppCompanionRegistry.EXTRA_REPLY_TO, reply));

        final Intent forwarded = nextStartedService();
        assertNotNull(forwarded);
        assertArrayEquals(PAYLOAD.getBytes(StandardCharsets.UTF_8),
                forwarded.getByteArrayExtra(DeviceService.EXTRA_WATCH_APP_PAYLOAD));
        assertNull(WatchAppCompanionRegistry.getInstance().packageFor(ADDRESS, APP_ID));
    }

    @Test
    public void watchAppMessage_optInOffDoesNotBindAReplyTarget() {
        final PendingIntent reply = PendingIntent.getBroadcast(
                getContext(), 0, new Intent("reply"), PendingIntent.FLAG_IMMUTABLE);
        final Intent intent = new Intent(IntentApiReceiver.COMMAND_SEND_WATCH_APP_MESSAGE)
                .putExtra(IntentApiReceiver.EXTRA_DEVICE, ADDRESS)
                .putExtra("appId", "391257")
                .putExtra(WatchAppCompanionRegistry.EXTRA_REPLY_TO, reply);

        receiver.onReceive(getContext(), intent);

        assertNull(nextStartedService());
        assertNull(WatchAppCompanionRegistry.getInstance().packageFor(ADDRESS, "391257"));
    }

    @Test
    public void watchAppMessage_rejectedForUnknownDevice() {
        allowWatchAppMessages(OTHER_ADDRESS);

        receiver.onReceive(getContext(), watchAppMessage(OTHER_ADDRESS));

        assertNull(nextStartedService());
    }

    @Test
    public void watchfaces_requestDispatchesAndBindsSender() {
        allowWatchAppMessages(ADDRESS);

        receiver.onReceive(getContext(), watchfaceCommand(IntentApiReceiver.COMMAND_WATCHFACES_REQUEST, null, true));

        final Intent forwarded = nextStartedService();
        assertNotNull(forwarded);
        assertEquals(DeviceService.ACTION_REQUEST_APPINFO, forwarded.getAction());
        assertTrue(WatchfaceIntents.packagesFor(ADDRESS).contains(getContext().getPackageName()));
    }

    @Test
    public void watchfaces_ignoredWhenGateIsOff() {
        receiver.onReceive(getContext(), watchfaceCommand(IntentApiReceiver.COMMAND_WATCHFACES_REQUEST, null, true));

        assertNull(nextStartedService());
        assertTrue(WatchfaceIntents.packagesFor(ADDRESS).isEmpty());
    }

    @Test
    public void watchfaces_ignoredWithoutReplyTo() {
        allowWatchAppMessages(ADDRESS);

        receiver.onReceive(getContext(), watchfaceCommand(IntentApiReceiver.COMMAND_WATCHFACES_REQUEST, null, false));

        assertNull(nextStartedService());
    }

    @Test
    public void watchfaces_setWithoutIdIsIgnoredAndNotBound() {
        allowWatchAppMessages(ADDRESS);

        receiver.onReceive(getContext(), watchfaceCommand(IntentApiReceiver.COMMAND_WATCHFACE_SET, null, true));

        assertNull(nextStartedService());
        assertTrue(WatchfaceIntents.packagesFor(ADDRESS).isEmpty());
    }

    @Test
    public void watchfaces_setDispatchesAnyIdIncludingUnsigned() {
        allowWatchAppMessages(ADDRESS);

        receiver.onReceive(getContext(), watchfaceCommand(IntentApiReceiver.COMMAND_WATCHFACE_SET, 0xF0000001, true));

        final Intent forwarded = nextStartedService();
        assertNotNull(forwarded);
        assertEquals(DeviceService.ACTION_STARTAPP, forwarded.getAction());
    }

    @Test
    public void watchfaces_deleteOfIdNotInWatchfaceListIsNotDispatched() {
        allowWatchAppMessages(ADDRESS);
        WatchfaceIntents.remember(ADDRESS, List.of(new GBDeviceApp(WatchfaceIntents.uuidOf(0x2CF1), "", "", "",
                GBDeviceApp.Type.WATCHFACE)));

        receiver.onReceive(getContext(), watchfaceCommand(IntentApiReceiver.COMMAND_WATCHFACE_DELETE, 0x1234, true));

        assertNull(nextStartedService());
        assertTrue(WatchfaceIntents.packagesFor(ADDRESS).isEmpty());
    }

    @Test
    public void watchfaces_deleteOfListedIdIsDispatched() {
        allowWatchAppMessages(ADDRESS);
        WatchfaceIntents.remember(ADDRESS, List.of(new GBDeviceApp(WatchfaceIntents.uuidOf(0x1234), "", "", "",
                GBDeviceApp.Type.WATCHFACE)));

        receiver.onReceive(getContext(), watchfaceCommand(IntentApiReceiver.COMMAND_WATCHFACE_DELETE, 0x1234, true));

        final Intent forwarded = nextStartedService();
        assertNotNull(forwarded);
        assertEquals(DeviceService.ACTION_DELETEAPP, forwarded.getAction());
    }

    private Intent watchfaceCommand(final String action, final Integer id, final boolean withReplyTo) {
        final Intent intent = new Intent(action).putExtra(IntentApiReceiver.EXTRA_DEVICE, ADDRESS);
        if (id != null) {
            intent.putExtra("id", (int) id);
        }
        if (withReplyTo) {
            intent.putExtra(WatchAppCompanionRegistry.EXTRA_REPLY_TO, PendingIntent.getBroadcast(
                    getContext(), 0, new Intent("reply"), PendingIntent.FLAG_IMMUTABLE));
        }
        return intent;
    }

    private void allowWatchAppMessages(final String address) {
        GBApplication.getDeviceSpecificSharedPrefs(address).edit()
                .putBoolean(IntentApiReceiver.THIRD_PARTY_APPS_WATCH_APP_MESSAGES, true)
                .commit();
    }

    private Intent watchAppMessage(final String address) {
        return watchAppMessage(address, APP_ID, PAYLOAD);
    }

    private Intent watchAppMessage(final String address, final String appId, final String payload) {
        final Intent intent = new Intent(IntentApiReceiver.COMMAND_SEND_WATCH_APP_MESSAGE)
                .putExtra("appId", appId)
                .putExtra("payload", payload);
        if (address != null) {
            intent.putExtra(IntentApiReceiver.EXTRA_DEVICE, address);
        }
        return intent;
    }

    private Intent nextStartedService() {
        return shadowOf((Application) app).getNextStartedService();
    }
}
