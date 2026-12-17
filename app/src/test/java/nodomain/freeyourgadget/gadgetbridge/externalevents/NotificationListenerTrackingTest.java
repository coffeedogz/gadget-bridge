/*  Copyright (C) 2026 Gadgetbridge contributors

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
package nodomain.freeyourgadget.gadgetbridge.externalevents;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.ActivityManager;
import android.app.Application;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Process;
import android.service.notification.StatusBarNotification;

import androidx.core.app.NotificationCompat;
import androidx.core.app.Person;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ServiceController;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.NotificationTracker;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppRepository;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationDefaultAction;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.service.DeviceCommunicationService;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

/**
 * Which phone notification is forwarded, updated and deleted under which id, end to end through
 * {@link NotificationListener}, observed in the intents it sends to the service.
 */
public class NotificationListenerTrackingTest extends TestBase {
    private static final String CHAT = "com.example.chat";
    private static final String OTHER = "com.example.other";
    private static final String DEVICE_ADDRESS = "AA:BB:CC:DD:EE:01";
    private static final String SECOND_DEVICE_ADDRESS = "AA:BB:CC:DD:EE:02";
    private static final String LISTENER_ACTIONS = "nodomain.freeyourgadget.gadgetbridge.notificationlistener.action.";

    private ServiceController<NotificationListener> controller;
    private NotificationListener listener;

    /// Strictly increasing, as a new notification of a package needs a newer `when` than the
    /// last one forwarded, or the repeat prevention drops it
    private long when = 1_000_000L;

    @Before
    @Override
    public void setUp() throws Exception {
        super.setUp();
        NotificationTracker.INSTANCE.reset();

        registerDevices(DEVICE_ADDRESS);

        setServiceRunning(true);
        GBApplication.getPrefs().getPreferences().edit()
                .putBoolean("notifications_generic_whenscreenon", true)
                .commit();

        createListener();
    }

    @After
    public void destroyListener() {
        if (controller != null) {
            controller.destroy();
        }
        NotificationTracker.INSTANCE.reset();
    }

    @Test
    public void manyOtherNotificationsDoNotDeleteAnActiveOne() {
        final StatusBarNotification a = post(CHAT, 1, text("A"));
        final NotificationSpec spec = forward(a);

        StatusBarNotification last = null;
        NotificationSpec lastSpec = null;
        for (int i = 0; i < 130; i++) {
            last = post(OTHER, 100 + i, text("other " + i));
            lastSpec = forward(last);
        }

        remove(last);
        assertEquals(Collections.singletonList(lastSpec.getId()), deletedIds());

        remove(a);
        assertEquals(Collections.singletonList(spec.getId()), deletedIds());
    }

    @Test
    public void updateIsForwardedUnderTheSameId() {
        final NotificationSpec v1 = forward(post(CHAT, 1, text("v1")));
        final NotificationSpec v2 = forward(post(CHAT, 1, text("v2")));

        assertEquals(v1.getId(), v2.getId());
        assertEquals("v2", v2.getBody());

        final StatusBarNotification other = post(CHAT, 2, text("other"));
        final NotificationSpec otherSpec = forward(other);
        remove(other);
        assertEquals(Collections.singletonList(otherSpec.getId()), deletedIds());
    }

    @Test
    public void filteredUpdateDoesNotDeleteTheNotification() {
        final StatusBarNotification a = post(CHAT, 1, text("v1"));
        final NotificationSpec spec = forward(a);
        // low priority without a picture is not forwarded
        final StatusBarNotification update = post(CHAT, 1, text("v2").setPriority(NotificationCompat.PRIORITY_LOW));
        assertNull(forwarded());

        final StatusBarNotification other = post(CHAT, 2, text("other"));
        final NotificationSpec otherSpec = forward(other);
        remove(other);
        assertEquals(Collections.singletonList(otherSpec.getId()), deletedIds());

        remove(update);
        assertEquals(Collections.singletonList(spec.getId()), deletedIds());
    }

    @Test
    public void unchangedRepostIsNotForwarded() {
        // without a time, which the repeat prevention cannot tell a re-post by
        final long postTime = ++when;
        forward(post(CHAT, 1, text("same").setWhen(0), postTime));

        post(CHAT, 1, text("same").setWhen(0), postTime);

        assertNull(forwarded());
    }

    @Test
    public void sameTextAgainLaterIsForwardedUnderTheSameId() {
        // e.g. a camera app updating its "Motion detected" notification for the next motion
        final NotificationSpec first = forward(post(CHAT, 1, text("Motion detected")));
        final NotificationSpec again = forward(post(CHAT, 1, text("Motion detected")));

        assertEquals(first.getId(), again.getId());
    }

    @Test
    public void secondMessageWithTheSameTextIsForwarded() {
        // without a time and at the same post time, so only the messages tell the versions apart
        final long first = when;
        final long postTime = ++when;
        final NotificationSpec v1 = forward(post(CHAT, 1, messaging(first).setWhen(0), postTime));
        final NotificationSpec v2 = forward(post(CHAT, 1, messaging(first, first + 1).setWhen(0), postTime));

        assertEquals(v1.getId(), v2.getId());
    }

    @Test
    public void messageReplacedByOneWithTheSameTextIsForwarded() {
        // e.g. a chat showing only the newest message
        final long first = when;
        final long postTime = ++when;
        final NotificationSpec v1 = forward(post(CHAT, 1, messaging(first).setWhen(0), postTime));
        final NotificationSpec v2 = forward(post(CHAT, 1, messaging(first + 1).setWhen(0), postTime));

        assertEquals(v1.getId(), v2.getId());
    }

    @Test
    public void pictureAddedToANotificationUpdatesIt() {
        final long sameWhen = ++when;
        final NotificationSpec v1 = forward(post(CHAT, 1, text("photo").setWhen(sameWhen), sameWhen));
        // like WhatsApp: the same notification again, with the picture and low priority
        final NotificationSpec v2 = forward(post(CHAT, 1, withPicture(text("photo").setWhen(sameWhen))
                .setPriority(NotificationCompat.PRIORITY_LOW), sameWhen));

        assertEquals(v1.getId(), v2.getId());
        assertNotNull(v2.getPicturePath());
        assertTrue(new File(v2.getPicturePath()).exists());
    }

    @Test
    public void updateWithoutThePictureDropsIt() {
        final NotificationSpec v1 = forward(post(CHAT, 1, withPicture(text("photo"))));
        assertTrue(new File(v1.getPicturePath()).exists());

        final NotificationSpec v2 = forward(post(CHAT, 1, text("no photo")));

        assertEquals(v1.getId(), v2.getId());
        assertNull(v2.getPicturePath());
        assertFalse(new File(v1.getPicturePath()).exists());
    }

    @Test
    public void updateThatIsNotForwardedKeepsThePictureOfTheForwardedVersion() throws IOException {
        final NotificationSpec v1 = forward(post(CHAT, 1, withPicture(text("photo"), 4)));
        final File picture = new File(v1.getPicturePath());
        final byte[] forwardedPicture = Files.readAllBytes(picture.toPath());

        // a group summary without wearable actions is dropped only after it was dissected
        post(CHAT, 1, withPicture(text("other photo"), 8).setGroup("group").setGroupSummary(true));
        assertNull(forwarded());

        assertArrayEquals(forwardedPicture, Files.readAllBytes(picture.toPath()));
        final String[] pictures = picture.getParentFile().list();
        assertNotNull(pictures);
        assertEquals("no picture of the dropped version is left", Collections.singletonList(picture.getName()), Arrays.asList(pictures));
    }

    @Test
    public void knownLimitUpdateKeepingItsTimeAfterANewerNotificationOfTheAppIsDropped() {
        // documents a known limit, not a wish: the repeat prevention, which is kept as it is,
        // drops it, as before the notifications were tracked by their key
        final long firstWhen = ++when;
        forward(post(CHAT, 1, text("v1").setWhen(firstWhen), firstWhen));
        forward(post(CHAT, 2, text("newer")));

        post(CHAT, 1, text("v2").setWhen(firstWhen), firstWhen);

        assertNull(forwarded());
    }

    @Test
    public void removalIsDeletedAlthoughTheFiltersWouldRejectIt() {
        // forwarded only for its picture; the filters for posting are not applied to a removal
        final StatusBarNotification a = post(CHAT, 1, withPicture(text("photo")).setPriority(NotificationCompat.PRIORITY_LOW));
        final NotificationSpec spec = forward(a);

        remove(a);

        assertEquals(Collections.singletonList(spec.getId()), deletedIds());
    }

    @Test
    public void removalIsDeletedAfterTheAppIsNoLongerAllowed() {
        final StatusBarNotification a = post(CHAT, 1, text("A"));
        final NotificationSpec spec = forward(a);

        NotificationAppRepository.INSTANCE.setDefaultAction(NotificationDefaultAction.DO_NOT_SEND);
        try {
            remove(a);
        } finally {
            NotificationAppRepository.INSTANCE.setDefaultAction(NotificationDefaultAction.SEND);
        }

        assertEquals(Collections.singletonList(spec.getId()), deletedIds());
    }

    @Test
    public void removalOfANotificationNotForwardedIsNotDeleted() {
        final StatusBarNotification filtered = post(CHAT, 1, text("low").setPriority(NotificationCompat.PRIORITY_LOW));
        assertNull(forwarded());
        remove(filtered);
        assertEquals(Collections.emptyList(), deletedIds());

        final StatusBarNotification known = active(CHAT, 2, text("known"));
        listener.onListenerConnected();
        remove(known);
        assertEquals(Collections.emptyList(), deletedIds());
    }

    @Test
    public void sameIdAndTagInTwoPackagesAreTwoNotifications() {
        final StatusBarNotification chat = post(CHAT, 1, text("chat"));
        final NotificationSpec chatSpec = forward(chat);
        final NotificationSpec otherSpec = forward(post(OTHER, 1, text("other")));

        assertNotEquals(chatSpec.getId(), otherSpec.getId());

        remove(chat);
        assertEquals(Collections.singletonList(chatSpec.getId()), deletedIds());
    }

    @Test
    public void notificationForwardedBeforeTheListenerWasReboundIsDeleted() {
        final StatusBarNotification a = post(CHAT, 1, withPicture(text("photo")));
        final NotificationSpec spec = forward(a);
        assertTrue(new File(spec.getPicturePath()).exists());

        // Android rebinds the listener: the new one gets the active notifications, but not posted
        // again; an app may still post one again unchanged
        controller.destroy();
        createListener();
        shadowOf(listener).addActiveNotification(a);
        listener.onListenerConnected();
        assertTrue("the picture is kept while the notification may be shown", new File(spec.getPicturePath()).exists());
        assertEquals(Collections.emptyList(), deletedIds());

        listener.onNotificationPosted(a);
        assertNull("not forwarded again unchanged", forwarded());

        remove(a);

        assertEquals(Collections.singletonList(spec.getId()), deletedIds());
        assertFalse(new File(spec.getPicturePath()).exists());
    }

    @Test
    public void removalMissedWhileTheListenerWasNotConnectedIsDeleted() {
        final StatusBarNotification a = post(CHAT, 1, withPicture(text("photo")));
        final NotificationSpec spec = forward(a);
        final StatusBarNotification b = post(CHAT, 2, text("B"));
        final NotificationSpec stillActive = forward(b);

        listener.cancelNotification(a.getKey()); // without onNotificationRemoved
        listener.onListenerConnected();

        assertEquals(Collections.singletonList(spec.getId()), deletedIds());
        assertFalse(new File(spec.getPicturePath()).exists());

        remove(b);
        assertEquals("the one still active is still tracked", Collections.singletonList(stillActive.getId()), deletedIds());
    }

    @Test
    public void notificationActiveBeforeARestartIsNotForwardedAgainUnchanged() {
        final StatusBarNotification a = active(CHAT, 1, text("old"));
        listener.onListenerConnected();

        listener.onNotificationPosted(a);
        assertNull(forwarded());

        final NotificationSpec changed = forward(post(CHAT, 1, text("new")));
        assertEquals("new", changed.getBody());
    }

    @Test
    public void updateAfterTheListenerWasReboundKeepsItsId() {
        final StatusBarNotification a = post(CHAT, 1, text("v1"));
        final NotificationSpec v1 = forward(a);

        controller.destroy();
        createListener();
        shadowOf(listener).addActiveNotification(a);
        listener.onListenerConnected();

        final NotificationSpec v2 = forward(post(CHAT, 1, text("v2")));
        assertEquals(v1.getId(), v2.getId());
    }

    @Test
    public void notificationActiveBeforeARestartIsDeletedUnderTheIdOfItsUpdate() {
        final StatusBarNotification old = active(CHAT, 1, text("old"));
        listener.onListenerConnected();

        final StatusBarNotification update = post(CHAT, 1, text("new"));
        final NotificationSpec spec = forward(update);
        remove(update);

        assertEquals(Collections.singletonList(spec.getId()), deletedIds());
        assertEquals(old.getKey(), update.getKey());
    }

    @Test
    public void pictureReplacedByAnotherOneInAnUpdate() throws IOException {
        final NotificationSpec v1 = forward(post(CHAT, 1, withPicture(text("photo"), 4)));
        final byte[] firstPicture = Files.readAllBytes(new File(v1.getPicturePath()).toPath());

        final NotificationSpec v2 = forward(post(CHAT, 1, withPicture(text("other photo"), 8)));

        assertEquals(v1.getId(), v2.getId());
        final File picture = new File(v2.getPicturePath());
        assertFalse(Arrays.equals(firstPicture, Files.readAllBytes(picture.toPath())));
        assertEquals("only the picture of the update is left", Collections.singletonList(picture.getName()),
                Arrays.asList(picture.getParentFile().list()));
    }

    @Test
    public void picturesLeftBehindAreCleanedUpWhenTheListenerIsCreated() throws IOException {
        final NotificationSpec spec = forward(post(CHAT, 1, withPicture(text("photo"))));
        final File picture = new File(spec.getPicturePath());
        final File leftPending = new File(picture.getParentFile(), "123.pending");
        final File leftPicture = new File(picture.getParentFile(), "123");
        assertTrue(leftPending.createNewFile());
        assertTrue(leftPicture.createNewFile());

        controller.destroy();
        createListener();

        assertFalse(leftPending.exists());
        assertFalse(leftPicture.exists());
        assertTrue("the picture of a notification that may still be shown is kept", picture.exists());
    }

    @Test
    public void dismissOfAnUnknownNotificationFromTheWatchIsIgnored() {
        final StatusBarNotification a = post(CHAT, 1, text("A"));
        final NotificationSpec spec = forward(a);

        sendToListener(new Intent(NotificationListener.ACTION_DISMISS).putExtra("handle", (long) spec.getId() + 1));

        assertEquals(1, listener.getActiveNotifications().length);
        assertEquals(Collections.emptyList(), drain());
    }

    @Test
    public void notificationPostedAgainAfterItsRemovalIsANewOne() {
        final StatusBarNotification a = post(CHAT, 1, text("A"));
        final NotificationSpec first = forward(a);
        remove(a);
        assertEquals(Collections.singletonList(first.getId()), deletedIds());

        final NotificationSpec second = forward(post(CHAT, 1, text("A")));

        assertNotEquals(first.getId(), second.getId());
    }

    @Test
    public void pictureIsDeletedWithItsNotification() {
        final StatusBarNotification a = post(CHAT, 1, withPicture(text("photo")));
        final NotificationSpec spec = forward(a);
        assertTrue(new File(spec.getPicturePath()).exists());

        remove(a);

        assertFalse(new File(spec.getPicturePath()).exists());
    }

    @Test
    public void replyAfterAnUpdateUsesTheActionOfTheUpdate() {
        final NotificationSpec v1 = forward(post(CHAT, 1, withAction(text("v1"), "first")));
        final NotificationSpec v2 = forward(post(CHAT, 1, withAction(text("v2"), "second")));
        assertEquals(customActionHandle(v1), customActionHandle(v2));

        reply(customActionHandle(v2));

        assertEquals("second", lastBroadcastAction());
    }

    @Test
    public void removalIsDeletedOnlyFromTheDevicesThatDoNotKeepIt() {
        registerDevices(DEVICE_ADDRESS, SECOND_DEVICE_ADDRESS);
        GBApplication.getDeviceSpecificSharedPrefs(SECOND_DEVICE_ADDRESS).edit()
                .putBoolean("autoremove_notifications", false)
                .commit();
        final StatusBarNotification a = post(CHAT, 1, text("A"));
        final NotificationSpec spec = forward(a);

        remove(a);

        final List<String> deletedFrom = new ArrayList<>();
        for (final Intent intent : drain()) {
            if (DeviceService.ACTION_DELETE_NOTIFICATION.equals(intent.getAction())) {
                assertEquals(spec.getId(), intent.getIntExtra(DeviceService.EXTRA_NOTIFICATION_ID, -1));
                final GBDevice device = intent.getParcelableExtra(GBDevice.EXTRA_DEVICE);
                deletedFrom.add(device.getAddress());
            }
        }
        assertEquals(Collections.singletonList(DEVICE_ADDRESS), deletedFrom);
    }

    @Test
    public void openFromTheWatchOpensTheCurrentVersion() {
        final NotificationSpec v1 = forward(post(CHAT, 1, text("v1").setContentIntent(broadcast("open v1"))));
        final StatusBarNotification v2 = post(CHAT, 1, text("v2").setContentIntent(broadcast("open v2")));
        forward(v2);

        open(v1.getId());
        assertEquals("open v2", lastBroadcastAction());

        controller.destroy();
        createListener();
        shadowOf(listener).addActiveNotification(v2);
        listener.onListenerConnected();

        open(v1.getId());
        assertEquals("also after the listener was rebound", "open v2", lastBroadcastAction());
    }

    @Test
    public void dismissFromTheWatchCancelsTheNotificationAlsoAfterManyOthers() {
        final StatusBarNotification a = post(CHAT, 1, text("A"));
        final NotificationSpec spec = forward(a);
        for (int i = 0; i < 130; i++) {
            forward(post(OTHER, 100 + i, text("other " + i)));
        }

        sendToListener(new Intent(NotificationListener.ACTION_DISMISS).putExtra("handle", (long) spec.getId()));

        for (final StatusBarNotification sbn : listener.getActiveNotifications()) {
            assertNotEquals(a.getKey(), sbn.getKey());
        }
        assertEquals(130, listener.getActiveNotifications().length);
    }

    @Test
    public void notificationDismissedFromTheWatchIsDeletedOnce() {
        final StatusBarNotification a = post(CHAT, 1, text("A"));
        final NotificationSpec spec = forward(a);

        sendToListener(new Intent(NotificationListener.ACTION_DISMISS).putExtra("handle", (long) spec.getId()));
        assertEquals(Collections.emptyList(), deletedIds());

        // Android reports the cancellation as a removal
        listener.onNotificationRemoved(a);
        assertEquals(Collections.singletonList(spec.getId()), deletedIds());

        listener.onNotificationRemoved(a);
        assertEquals(Collections.emptyList(), deletedIds());
    }

    @Test
    public void removalWhileTheServiceIsNotRunningDoesNotStartIt() {
        final StatusBarNotification a = post(CHAT, 1, text("A"));
        forward(a);
        setServiceRunning(false);

        remove(a);

        assertEquals(Collections.emptyList(), drain());
        assertNull("the notification is forgotten anyway", NotificationTracker.INSTANCE.idFor(a.getKey()));
    }

    private void createListener() {
        controller = Robolectric.buildService(NotificationListener.class).create();
        listener = controller.get();
        drain();
    }

    /// Registers initialized devices with the device manager, in place of the ones before, as
    /// known and as selected devices; deletions go to the selected ones
    @SuppressWarnings("unchecked")
    private void registerDevices(final String... addresses) {
        try {
            final DeviceManager deviceManager = GBApplication.app().getDeviceManager();
            final Field deviceListField = DeviceManager.class.getDeclaredField("deviceList");
            deviceListField.setAccessible(true);
            final List<GBDevice> deviceList = (List<GBDevice>) deviceListField.get(deviceManager);
            final Field selectedDevicesField = DeviceManager.class.getDeclaredField("selectedDevices");
            selectedDevicesField.setAccessible(true);
            final List<GBDevice> selectedDevices = (List<GBDevice>) selectedDevicesField.get(deviceManager);
            deviceList.clear();
            selectedDevices.clear();
            for (final String address : addresses) {
                final GBDevice device = createDummyGDevice(address);
                device.setState(GBDevice.State.INITIALIZED);
                deviceList.add(device);
                selectedDevices.add(device);
            }
        } catch (final ReflectiveOperationException e) {
            throw new AssertionError("Failed to register the devices", e);
        }
    }

    private void setServiceRunning(final boolean running) {
        final List<ActivityManager.RunningServiceInfo> services = new ArrayList<>();
        if (running) {
            final ActivityManager.RunningServiceInfo info = new ActivityManager.RunningServiceInfo();
            info.service = new ComponentName(app, DeviceCommunicationService.class);
            services.add(info);
        }
        shadowOf((ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE)).setServices(services);
    }

    private NotificationCompat.Builder text(final String text) {
        return new NotificationCompat.Builder(app, "channel")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Title")
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH);
    }

    /// A conversation whose messages all read "ok", sent at the timestamps
    private NotificationCompat.Builder messaging(final long... timestamps) {
        final NotificationCompat.MessagingStyle style = new NotificationCompat.MessagingStyle(new Person.Builder().setName("Me").build());
        final Person sender = new Person.Builder().setName("Alice").build();
        for (final long timestamp : timestamps) {
            style.addMessage("ok", timestamp, sender);
        }
        return text("ok").setStyle(style);
    }

    private static NotificationCompat.Builder withPicture(final NotificationCompat.Builder builder) {
        return withPicture(builder, 4);
    }

    /// Adds a picture of the size, so pictures of different sizes differ
    private static NotificationCompat.Builder withPicture(final NotificationCompat.Builder builder, final int size) {
        return builder.setStyle(new NotificationCompat.BigPictureStyle()
                .bigPicture(Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)));
    }

    /// Adds an action that broadcasts an intent with the action name
    private NotificationCompat.Builder withAction(final NotificationCompat.Builder builder, final String name) {
        return builder.addAction(android.R.drawable.ic_menu_send, "Action " + name, broadcast(name));
    }

    private PendingIntent broadcast(final String action) {
        return PendingIntent.getBroadcast(app, 0, new Intent(action), PendingIntent.FLAG_IMMUTABLE);
    }

    /// A notification that is active, posted with a newer `when` than the ones before
    private StatusBarNotification active(final String packageName, final int id, final NotificationCompat.Builder builder) {
        when += 1000;
        return active(packageName, id, builder.setWhen(when).build(), when);
    }

    private StatusBarNotification active(final String packageName, final int id, final Notification notification, final long postTime) {
        final StatusBarNotification sbn = new StatusBarNotification(packageName, packageName, id, "tag",
                10123, 0, 0, notification, Process.myUserHandle(), postTime);
        // an update replaces the notification with the same key: in Robolectric, cancelling only
        // takes it out of the shadow's list of active notifications, without onNotificationRemoved
        listener.cancelNotification(sbn.getKey());
        shadowOf(listener).addActiveNotification(sbn);
        return sbn;
    }

    private StatusBarNotification post(final String packageName, final int id, final NotificationCompat.Builder builder) {
        final StatusBarNotification sbn = active(packageName, id, builder);
        listener.onNotificationPosted(sbn);
        return sbn;
    }

    /// Posts with the `when` the builder has, at the post time
    private StatusBarNotification post(final String packageName, final int id, final NotificationCompat.Builder builder, final long postTime) {
        final StatusBarNotification sbn = active(packageName, id, builder.build(), postTime);
        listener.onNotificationPosted(sbn);
        return sbn;
    }

    private void remove(final StatusBarNotification sbn) {
        listener.cancelNotification(sbn.getKey());
        listener.onNotificationRemoved(sbn);
    }

    private void reply(final int handle) {
        shadowOf((Application) app).clearBroadcastIntents();
        sendToListener(new Intent(NotificationListener.ACTION_REPLY)
                .putExtra("handle", (long) handle)
                .putExtra("reply", "Hi"));
    }

    private void open(final int notificationId) {
        shadowOf((Application) app).clearBroadcastIntents();
        sendToListener(new Intent(NotificationListener.ACTION_OPEN).putExtra("handle", (long) notificationId));
    }

    private void sendToListener(final Intent intent) {
        LocalBroadcastManager.getInstance(app).sendBroadcastSync(intent);
    }

    /// The action of the last intent a notification broadcast, `null` if none did
    private String lastBroadcastAction() {
        final List<Intent> broadcasts = shadowOf((Application) app).getBroadcastIntents();
        for (int i = broadcasts.size() - 1; i >= 0; i--) {
            final String action = broadcasts.get(i).getAction();
            if (action != null && !action.startsWith(LISTENER_ACTIONS)) {
                return action;
            }
        }
        return null;
    }

    private static int customActionHandle(final NotificationSpec spec) {
        for (final NotificationSpec.Action action : spec.getAttachedActions()) {
            if (action.getType() == NotificationSpec.Action.TYPE_CUSTOM_SIMPLE) {
                return (int) action.getHandle();
            }
        }
        throw new AssertionError("no custom action in " + spec);
    }

    /// The notification the last post forwarded, asserting there was exactly one
    private NotificationSpec forward(final StatusBarNotification sbn) {
        final NotificationSpec spec = forwarded();
        assertNotNull("not forwarded: " + sbn.getKey(), spec);
        assertEquals(sbn.getKey(), spec.getKey());
        return spec;
    }

    /// The notification the last post forwarded, if any, asserting it deleted none
    private NotificationSpec forwarded() {
        NotificationSpec spec = null;
        for (final Intent intent : drain()) {
            assertNotEquals("a post deleted a notification", DeviceService.ACTION_DELETE_NOTIFICATION, intent.getAction());
            if (DeviceService.ACTION_NOTIFICATION.equals(intent.getAction())) {
                assertNull("more than one notification forwarded", spec);
                spec = intent.getParcelableExtra(DeviceService.EXTRA_NOTIFICATION_SPEC);
            }
        }
        return spec;
    }

    /// The ids deleted since the last check, asserting nothing else was sent
    private List<Integer> deletedIds() {
        final List<Integer> ids = new ArrayList<>();
        for (final Intent intent : drain()) {
            assertEquals("not a deletion", DeviceService.ACTION_DELETE_NOTIFICATION, intent.getAction());
            ids.add(intent.getIntExtra(DeviceService.EXTRA_NOTIFICATION_ID, -1));
        }
        return ids;
    }

    private List<Intent> drain() {
        final List<Intent> intents = new ArrayList<>();
        Intent intent;
        while ((intent = shadowOf((Application) app).getNextStartedService()) != null) {
            intents.add(intent);
        }
        return intents;
    }
}
