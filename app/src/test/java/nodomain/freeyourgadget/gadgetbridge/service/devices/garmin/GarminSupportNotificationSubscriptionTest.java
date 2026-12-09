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
package nodomain.freeyourgadget.gadgetbridge.service.devices.garmin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.robolectric.Shadows.shadowOf;
import static nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst.PREF_SEND_APP_NOTIFICATIONS;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.NotificationTestUtils.UPDATE_TYPE_ADD;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.NotificationTestUtils.UPDATE_TYPE_REMOVE;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.NotificationTestUtils.assertUpdate;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.NotificationTestUtils.notification;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.NotificationTestUtils.updateType;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothProfile;
import android.os.Looper;

import org.junit.After;
import org.junit.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.deviceevents.NotificationSubscriptionDeviceEvent;
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.messages.GFDIMessage;
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.messages.NotificationUpdateMessage;
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.messages.status.NotificationSubscriptionStatusMessage;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

public class GarminSupportNotificationSubscriptionTest extends TestBase {
    private final List<GarminSupport> supports = new ArrayList<>();

    @After
    public void disposeSupports() {
        for (final GarminSupport support : supports) {
            support.dispose();
        }
        supports.clear();
    }

    /**
     * Notification updates are built and sent under a lock, so that a removal does not overtake the
     * update of the notification it removes, whatever thread each of them comes from (e.g. held
     * back deletions are released on the Bluetooth thread when the watch subscribes). Otherwise the
     * notification would stay on the watch. Here the removal comes in on a second thread while held
     * back notifications are released at the end of the quiet phase.
     */
    @Test
    public void removalDuringReleaseOfHeldBackNotificationIsSentAfterIt() throws Exception {
        final List<byte[]> sent = Collections.synchronizedList(new ArrayList<>());
        final AtomicReference<Thread> removal = new AtomicReference<>();
        final AtomicReference<Throwable> removalFailure = new AtomicReference<>();

        final GarminSupport support = register(new GarminSupport() {
            @Override
            void sendOutgoingMessage(final String taskName, final GFDIMessage message) {
                if (!(message instanceof NotificationUpdateMessage)) {
                    return;
                }
                final byte[] bytes = message.getOutgoingMessage();
                if (removal.get() == null && updateType(bytes) == UPDATE_TYPE_ADD) {
                    // the phone removes the notification while its release is being sent
                    final Thread thread = new Thread(() -> onDeleteNotification(1));
                    thread.setUncaughtExceptionHandler((t, e) -> removalFailure.set(e));
                    removal.set(thread);
                    thread.start();
                    awaitBlockedInOrTerminated(thread, "onDeleteNotification");
                }
                sent.add(bytes);
            }
        });

        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.onNotificationConnectionInitialized();
        support.evaluateGBDeviceEvent(subscription(true));
        idleQuietPhase();

        assertNotNull("held back notification was not released", removal.get());
        removal.get().join(5000);
        if (removalFailure.get() != null) {
            throw new AssertionError("removal failed", removalFailure.get());
        }
        assertEquals(2, sent.size());
        assertUpdate(sent.get(0), UPDATE_TYPE_ADD, 1);
        assertUpdate(sent.get(1), UPDATE_TYPE_REMOVE, 1);
    }

    /**
     * Notifications are sent over BLE. A subscription on the RFCOMM link must neither release the
     * held back notifications, which would then be sent over RFCOMM, nor change the BLE state.
     */
    @Test
    public void subscriptionOnTheRfcommLinkDoesNotChangeTheBleNotificationState() {
        final List<GFDIMessage> sent = new ArrayList<>();
        final AtomicBoolean onRfcommThread = new AtomicBoolean(true);
        final GarminSupport support = register(new GarminSupport() {
            @Override
            boolean isRfcommThread() {
                return onRfcommThread.get();
            }

            @Override
            void sendOutgoingMessage(final String taskName, final GFDIMessage message) {
                if (message != null) {
                    sent.add(message);
                }
            }
        });

        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.onNotificationConnectionInitialized();
        support.evaluateGBDeviceEvent(subscription(false));
        support.evaluateGBDeviceEvent(subscription(true));

        // the subscription is answered on the RFCOMM link, but nothing else is sent there
        assertEquals(2, sent.size());
        assertTrue(sent.get(0) instanceof NotificationSubscriptionStatusMessage);
        assertTrue(sent.get(1) instanceof NotificationSubscriptionStatusMessage);
        assertTrue(support.getNotificationsHandler().isAwaitingSubscription());
        assertFalse(support.getNotificationsHandler().isSubscriptionBeingReset());
        assertFalse(support.getNotificationsHandler().isInQuietPhase());

        // the subscription on the BLE link releases the held back notification after the quiet phase
        onRfcommThread.set(false);
        support.evaluateGBDeviceEvent(subscription(true));
        assertEquals(3, sent.size());
        idleQuietPhase();

        assertEquals(4, sent.size());
        assertTrue(sent.get(2) instanceof NotificationSubscriptionStatusMessage);
        assertUpdate(sent.get(3).getOutgoingMessage(), UPDATE_TYPE_ADD, 1);
    }

    /**
     * A watch that is busy after reconnecting may reset its subscription only after the fallback
     * timeout has sent the held back notifications. They are then sent again once it has
     * re-subscribed.
     */
    @Test
    public void notificationsSentOnTimeoutAreSentAgainIfTheWatchResetsItsSubscriptionLater() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);

        // subscribed on the previous connection
        support.evaluateGBDeviceEvent(subscription(true));
        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.onNotificationConnectionInitialized();

        idleSeconds(4);
        assertTrue(sent.isEmpty());
        idleSeconds(1);
        assertEquals(1, sent.size());
        assertUpdate(sent.get(0), UPDATE_TYPE_ADD, 1);

        // 8 s after initialization the watch resets its subscription
        idleSeconds(3);
        support.evaluateGBDeviceEvent(subscription(false));
        support.evaluateGBDeviceEvent(subscription(true));
        idleQuietPhase();

        assertEquals(2, sent.size());
        assertUpdate(sent.get(1), UPDATE_TYPE_ADD, 1);
        assertNoTaskPending();
    }

    @Test
    public void notificationsSentOnTimeoutAreNotSentAgainOnceTheWatchHasKeptItsSubscription() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);

        support.evaluateGBDeviceEvent(subscription(true));
        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.onNotificationConnectionInitialized();

        idleSeconds(5);
        assertEquals(1, sent.size());
        assertTrue(support.getNotificationsHandler().isAwaitingConfirmation());

        // the watch does not reset its subscription in time, so it has kept it
        idleSeconds(30);
        assertFalse(support.getNotificationsHandler().isAwaitingConfirmation());

        support.evaluateGBDeviceEvent(subscription(false));
        support.evaluateGBDeviceEvent(subscription(true));
        assertEquals(1, sent.size());
    }

    /**
     * A watch that has disabled its subscription while it was awaited is resetting it, and gets
     * more time than the regular timeout to enable it again.
     */
    @Test
    public void watchResettingItsSubscriptionGetsMoreTimeToReSubscribe() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);

        support.evaluateGBDeviceEvent(subscription(true));
        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.evaluateGBDeviceEvent(subscription(false));
        support.onNotificationConnectionInitialized();

        idleSeconds(20);
        assertTrue(sent.isEmpty());
        assertTrue(support.getNotificationsHandler().isAwaitingSubscription());

        support.evaluateGBDeviceEvent(subscription(true));
        idleQuietPhase();
        assertEquals(1, sent.size());
        assertUpdate(sent.get(0), UPDATE_TYPE_ADD, 1);
    }

    /**
     * Right after it has subscribed, the watch shows notifications without alerting, so held back
     * notifications are only sent once its quiet phase is over, even if the regular timeout would
     * have expired in the meantime.
     */
    @Test
    public void heldBackNotificationsAreSentOnlyAfterTheQuietPhase() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);

        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.onNotificationConnectionInitialized();

        idleSeconds(3);
        support.evaluateGBDeviceEvent(subscription(true));
        assertTrue(sent.isEmpty());
        assertTrue(support.getNotificationsHandler().isInQuietPhase());

        idleMillis(GarminSupport.NOTIFICATION_QUIET_PHASE_MS - 1);
        assertTrue(sent.isEmpty());
        idleMillis(1);
        assertEquals(1, sent.size());
        assertUpdate(sent.get(0), UPDATE_TYPE_ADD, 1);
        assertFalse(support.getNotificationsHandler().isAwaitingSubscription());
        assertNoTaskPending();
    }

    @Test
    public void quietPhaseStartsWithInitializationIfTheWatchHasSubscribedBefore() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);

        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.evaluateGBDeviceEvent(subscription(true));
        assertNoTaskPending();

        support.onNotificationConnectionInitialized();
        idleMillis(GarminSupport.NOTIFICATION_QUIET_PHASE_MS - 1);
        assertTrue(sent.isEmpty());
        idleMillis(1);
        assertEquals(1, sent.size());
        assertUpdate(sent.get(0), UPDATE_TYPE_ADD, 1);
    }

    @Test
    public void watchResettingItsSubscriptionDuringTheQuietPhaseGetsMoreTimeToReSubscribe() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);

        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.onNotificationConnectionInitialized();
        support.evaluateGBDeviceEvent(subscription(true));
        support.evaluateGBDeviceEvent(subscription(false));

        idleSeconds(20);
        assertTrue(sent.isEmpty());
        assertTrue(support.getNotificationsHandler().isSubscriptionBeingReset());

        support.evaluateGBDeviceEvent(subscription(true));
        assertTrue(sent.isEmpty());
        idleQuietPhase();
        assertEquals(1, sent.size());
        assertUpdate(sent.get(0), UPDATE_TYPE_ADD, 1);
    }

    @Test
    public void heldBackNotificationsAreDroppedIfTheWatchDoesNotReSubscribeAfterResetting() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);

        support.evaluateGBDeviceEvent(subscription(true));
        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.evaluateGBDeviceEvent(subscription(false));
        support.onNotificationConnectionInitialized();

        idleSeconds(29);
        assertTrue(support.getNotificationsHandler().isAwaitingSubscription());
        idleSeconds(1);
        assertFalse(support.getNotificationsHandler().isAwaitingSubscription());
        assertTrue(sent.isEmpty());

        // a later subscription does not show the outdated notification
        support.evaluateGBDeviceEvent(subscription(true));
        assertTrue(sent.isEmpty());
    }

    @Test
    public void timeoutIsNotStartedBeforeInitializationHasCompleted() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);

        support.evaluateGBDeviceEvent(subscription(true));
        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        // a subscription change before initialization has completed does not start the timeout
        support.evaluateGBDeviceEvent(subscription(false));

        assertNoTaskPending();
        assertTrue(support.getNotificationsHandler().isAwaitingSubscription());
    }

    @Test
    public void disconnectionStopsTheTimeoutAndDropsHeldBackNotifications() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);

        support.evaluateGBDeviceEvent(subscription(true));
        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.onNotificationConnectionInitialized();
        assertTaskPending();

        support.onConnectionStateChange(mock(BluetoothGatt.class), 0, BluetoothProfile.STATE_DISCONNECTED);
        assertNoTaskPending();

        // the held back notification was dropped right away, not only on the next connection:
        // a subscription without a new connection being established does not release it
        support.onNotificationConnectionInitialized();
        support.evaluateGBDeviceEvent(subscription(true));
        idleQuietPhase();
        idleSeconds(30);
        assertTrue(sent.isEmpty());
    }

    @Test
    public void disposeStopsTheTimeout() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);

        support.evaluateGBDeviceEvent(subscription(true));
        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.onNotificationConnectionInitialized();
        assertTaskPending();

        support.dispose();
        supports.remove(support);

        assertNoTaskPending();
        idleSeconds(60);
        assertTrue(sent.isEmpty());
    }

    /**
     * Like a disconnection, disposing drops the held back notifications right away, so that a
     * subscription without a new connection being established does not release them.
     */
    @Test
    public void disposeDropsHeldBackNotifications() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);

        support.evaluateGBDeviceEvent(subscription(true));
        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));

        support.dispose();
        supports.remove(support);

        support.onNotificationConnectionInitialized();
        support.evaluateGBDeviceEvent(subscription(true));
        idleQuietPhase();
        idleSeconds(30);
        assertTrue(sent.isEmpty());
    }

    /**
     * An initialization that completes while the instance is being disposed must not start the
     * timeout again, which could release held back deletions into a disposed connection.
     */
    @Test
    public void initializationAfterDisposeDoesNotStartTheTimeout() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);

        support.startAwaitingNotificationSubscription();
        support.onDeleteNotification(1);
        support.dispose();
        supports.remove(support);

        support.onNotificationConnectionInitialized();
        assertNoTaskPending();
        support.evaluateGBDeviceEvent(subscription(true));
        idleQuietPhase();
        idleSeconds(30);
        assertTrue(sent.isEmpty());
    }

    /**
     * Disposing waits for a notification update that is being sent, here the release of a held
     * back notification at the end of the quiet phase, before it resets the notification state.
     * Detects the wait by the dispose thread being blocked in resetNotificationConnection(), the
     * method that takes the lock.
     */
    @Test
    public void disposeWaitsForNotificationUpdateBeingSent() throws Exception {
        final List<byte[]> sent = Collections.synchronizedList(new ArrayList<>());
        final AtomicReference<Thread> dispose = new AtomicReference<>();
        final AtomicReference<Throwable> disposeFailure = new AtomicReference<>();
        final AtomicBoolean disposeWaited = new AtomicBoolean();

        final GarminSupport support = register(new GarminSupport() {
            @Override
            void sendOutgoingMessage(final String taskName, final GFDIMessage message) {
                if (!(message instanceof NotificationUpdateMessage)) {
                    return;
                }
                if (dispose.get() == null) {
                    final Thread thread = new Thread(this::dispose);
                    thread.setUncaughtExceptionHandler((t, e) -> disposeFailure.set(e));
                    dispose.set(thread);
                    thread.start();
                    disposeWaited.set(awaitBlockedInOrTerminated(thread, "resetNotificationConnection"));
                }
                sent.add(message.getOutgoingMessage());
            }
        });

        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.onNotificationConnectionInitialized();
        support.evaluateGBDeviceEvent(subscription(true));
        idleQuietPhase();

        assertNotNull("held back notification was not released", dispose.get());
        dispose.get().join(5000);
        assertFalse("dispose did not finish", dispose.get().isAlive());
        supports.remove(support);
        if (disposeFailure.get() != null) {
            throw new AssertionError("dispose failed", disposeFailure.get());
        }
        assertTrue("dispose did not wait for the notification update being sent", disposeWaited.get());
        assertEquals(1, sent.size());
        assertUpdate(sent.get(0), UPDATE_TYPE_ADD, 1);
        assertNoTaskPending();
    }

    /**
     * Toggling the "send app notifications" preference is not a subscription by the watch and must
     * not release held back notifications.
     */
    @Test
    public void preferenceChangeDoesNotReleaseHeldBackNotifications() {
        final List<GFDIMessage> sent = new ArrayList<>();
        final GarminSupport support = register(new GarminSupport() {
            @Override
            void sendOutgoingMessage(final String taskName, final GFDIMessage message) {
                if (message != null) {
                    sent.add(message);
                }
            }
        });

        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.onNotificationConnectionInitialized();
        support.onSendConfiguration(PREF_SEND_APP_NOTIFICATIONS);

        // only the status is sent
        assertEquals(1, sent.size());
        assertTrue(sent.get(0) instanceof NotificationSubscriptionStatusMessage);
        assertTrue(support.getNotificationsHandler().isAwaitingSubscription());

        support.evaluateGBDeviceEvent(subscription(true));
        idleQuietPhase();
        assertEquals(3, sent.size());
        assertUpdate(sent.get(2).getOutgoingMessage(), UPDATE_TYPE_ADD, 1);
    }

    @Test
    public void disconnectionDuringTheQuietPhaseStopsItsTimerAndDropsHeldBackNotifications() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);

        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.onNotificationConnectionInitialized();
        support.evaluateGBDeviceEvent(subscription(true));
        assertTrue(support.getNotificationsHandler().isInQuietPhase());
        assertTaskPending();

        support.onConnectionStateChange(mock(BluetoothGatt.class), 0, BluetoothProfile.STATE_DISCONNECTED);
        assertNoTaskPending();
        assertFalse(support.getNotificationsHandler().isInQuietPhase());

        idleQuietPhase();
        idleSeconds(30);
        assertTrue(sent.isEmpty());
    }

    @Test
    public void disposeDuringTheQuietPhaseStopsItsTimer() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);

        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.onNotificationConnectionInitialized();
        support.evaluateGBDeviceEvent(subscription(true));
        assertTrue(support.getNotificationsHandler().isInQuietPhase());
        assertTaskPending();

        support.dispose();
        supports.remove(support);

        assertNoTaskPending();
        idleQuietPhase();
        idleSeconds(60);
        assertTrue(sent.isEmpty());
    }

    @Test
    public void repeatedSubscriptionDuringTheQuietPhaseRestartsIt() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);
        final long halfQuietPhase = GarminSupport.NOTIFICATION_QUIET_PHASE_MS / 2;

        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.onNotificationConnectionInitialized();
        support.evaluateGBDeviceEvent(subscription(true));

        idleMillis(halfQuietPhase);
        support.evaluateGBDeviceEvent(subscription(true));

        // nothing is sent when the quiet phase of the first subscription would have ended
        idleMillis(GarminSupport.NOTIFICATION_QUIET_PHASE_MS - halfQuietPhase);
        assertTrue(sent.isEmpty());
        assertTrue(support.getNotificationsHandler().isInQuietPhase());

        // but once the quiet phase after the second one is over
        idleMillis(halfQuietPhase - 1);
        assertTrue(sent.isEmpty());
        idleMillis(1);
        assertEquals(1, sent.size());
        assertUpdate(sent.get(0), UPDATE_TYPE_ADD, 1);
        assertNoTaskPending();
    }

    /**
     * Toggling the "send app notifications" preference during the quiet phase neither ends the
     * quiet phase early nor stops its timer.
     */
    @Test
    public void preferenceChangeDuringTheQuietPhaseDoesNotChangeItsEnd() {
        final List<byte[]> sent = new ArrayList<>();
        final GarminSupport support = recordingNotificationUpdates(sent);
        final long halfQuietPhase = GarminSupport.NOTIFICATION_QUIET_PHASE_MS / 2;

        support.startAwaitingNotificationSubscription();
        support.onNotification(notification(1));
        support.onNotificationConnectionInitialized();
        support.evaluateGBDeviceEvent(subscription(true));

        idleMillis(halfQuietPhase);
        support.onSendConfiguration(PREF_SEND_APP_NOTIFICATIONS);
        assertTrue(sent.isEmpty());
        assertTrue(support.getNotificationsHandler().isInQuietPhase());
        assertTaskPending();

        idleMillis(GarminSupport.NOTIFICATION_QUIET_PHASE_MS - halfQuietPhase - 1);
        assertTrue(sent.isEmpty());
        idleMillis(1);
        assertEquals(1, sent.size());
        assertUpdate(sent.get(0), UPDATE_TYPE_ADD, 1);
        assertNoTaskPending();
    }

    private GarminSupport recordingNotificationUpdates(final List<byte[]> sent) {
        return register(new GarminSupport() {
            @Override
            void sendOutgoingMessage(final String taskName, final GFDIMessage message) {
                if (message instanceof NotificationUpdateMessage) {
                    sent.add(message.getOutgoingMessage());
                }
            }
        });
    }

    private GarminSupport register(final GarminSupport support) {
        support.setContext(createDummyGDevice("AA:BB:CC:DD:EE:FF"), (BluetoothAdapter) null, getContext());
        supports.add(support);
        return support;
    }

    private static NotificationSubscriptionDeviceEvent subscription(final boolean enable) {
        final NotificationSubscriptionDeviceEvent subscription = new NotificationSubscriptionDeviceEvent();
        subscription.enable = enable;
        return subscription;
    }

    /**
     * Waits until the thread is blocked on entering the lock in the given method of
     * {@link GarminSupport}, which the current thread holds while sending, or has terminated.
     *
     * @return whether the thread is blocked in the given method
     */
    private static boolean awaitBlockedInOrTerminated(final Thread thread, final String methodName) {
        final long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            final Thread.State state = thread.getState();
            if (state == Thread.State.TERMINATED) {
                return false;
            }
            if (state == Thread.State.BLOCKED) {
                final StackTraceElement[] stackTrace = thread.getStackTrace();
                if (stackTrace.length > 0
                        && GarminSupport.class.getName().equals(stackTrace[0].getClassName())
                        && methodName.equals(stackTrace[0].getMethodName())) {
                    return true;
                }
            }
            Thread.yield();
        }
        fail("thread neither blocked in " + methodName + " nor finished");
        return false;
    }

    private static void idleSeconds(final long seconds) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds));
    }

    private static void idleMillis(final long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    /**
     * Lets the quiet phase after the watch has (re-)subscribed pass, after which the held back
     * notifications are sent.
     */
    private static void idleQuietPhase() {
        idleMillis(GarminSupport.NOTIFICATION_QUIET_PHASE_MS);
    }

    private static void assertNoTaskPending() {
        assertEquals(Duration.ZERO, shadowOf(Looper.getMainLooper()).getNextScheduledTaskTime());
    }

    private static void assertTaskPending() {
        assertNotEquals(Duration.ZERO, shadowOf(Looper.getMainLooper()).getNextScheduledTaskTime());
    }
}
