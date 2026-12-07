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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.NotificationTestUtils.OFFSET_CATEGORY;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.NotificationTestUtils.UPDATE_TYPE_ADD;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.NotificationTestUtils.UPDATE_TYPE_MODIFY;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.NotificationTestUtils.UPDATE_TYPE_REMOVE;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.NotificationTestUtils.assertRemovalWithoutType;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.NotificationTestUtils.assertUpdate;
import static nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.NotificationTestUtils.notification;

import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import nodomain.freeyourgadget.gadgetbridge.model.CallSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.messages.NotificationUpdateMessage;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

public class NotificationsHandlerTest extends TestBase {
    private static final String CALL_NUMBER = "+49123456789";
    private static final int CALL_ID = CALL_NUMBER.hashCode();

    private NotificationsHandler handler;

    @Before
    public void createHandler() {
        handler = new NotificationsHandler();
    }

    @Test
    public void notificationsAreSentDirectlyWhileSubscribed() {
        handler.onWatchSubscriptionChanged(true);

        final NotificationUpdateMessage update = handler.onNotification(notification(1));

        assertUpdate(update, UPDATE_TYPE_ADD, 1);
    }

    @Test
    public void notificationsAreHeldBackUntilTheWatchReSubscribes() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();

        assertNull(handler.onNotification(notification(1)));
        assertNull(handler.onNotification(notification(2)));

        // the watch first disables, then enables the subscription after reconnecting
        assertTrue(handler.onWatchSubscriptionChanged(false).isEmpty());
        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();

        assertEquals(2, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, 1);
        assertUpdate(released.get(1), UPDATE_TYPE_ADD, 2);

        // afterwards notifications go out directly again
        assertUpdate(handler.onNotification(notification(3)), UPDATE_TYPE_ADD, 3);
    }

    @Test
    public void notificationsAreHeldBackOnAFreshConnection() {
        // a new connection starts unsubscribed
        handler.startAwaitingSubscription();

        assertNull(handler.onNotification(notification(1)));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, 1);
    }

    @Test
    public void heldBackNotificationRemovedInTheMeantimeIsNotSent() {
        handler.startAwaitingSubscription();

        assertNull(handler.onNotification(notification(1)));
        assertNull(handler.onDeleteNotification(1));

        assertTrue(subscribeAndEndQuietPhase().isEmpty());
    }

    @Test
    public void deletionOfANotificationAlreadyOnTheWatchIsHeldBack() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onDeleteNotification(1));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, 1);
    }

    @Test
    public void heldBackUpdateOfANotificationOnTheWatchRemovedInTheMeantimeIsDeleted() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(1))); // updated while reconnecting
        assertNull(handler.onDeleteNotification(1)); // then removed on the phone

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, 1);
    }

    @Test
    public void enablingFromThePreferenceDoesNotReleaseHeldBackNotifications() {
        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(1)));

        // toggling the "send app notifications" preference is not a subscription by the watch
        handler.setEnabled(true);
        assertNull(handler.onNotification(notification(2)));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(2, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, 1);
        assertUpdate(released.get(1), UPDATE_TYPE_ADD, 2);
    }

    @Test
    public void updatedNotificationIsOnlySentOnceInItsLatestVersionAndArrivalOrder() {
        handler.startAwaitingSubscription();

        assertNull(handler.onNotification(notification(1)));
        assertNull(handler.onNotification(notification(2)));
        final NotificationSpec updated = notification(1);
        updated.setPicturePath("/updated.png");
        assertNull(handler.onNotification(updated));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(2, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, 2);
        assertUpdate(released.get(1), UPDATE_TYPE_ADD, 1);
        assertEquals("/updated.png", handler.getNotificationAttachmentPath(1));
    }

    @Test
    public void heldBackDeletionsAreReleasedBeforeHeldBackNotifications() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(2)));
        assertNull(handler.onDeleteNotification(1));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(2, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, 1);
        assertUpdate(released.get(1), UPDATE_TYPE_ADD, 2);
    }

    @Test
    public void timeoutReleasesHeldBackNotificationsIfSubscribed() {
        // a watch that keeps its subscription and does not renew it after reconnecting
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(1)));

        final List<NotificationUpdateMessage> released = handler.onSubscriptionTimeout();

        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, 1);
    }

    @Test
    public void timeoutDropsHeldBackNotificationsIfNotSubscribed() {
        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(1)));

        assertTrue(handler.onSubscriptionTimeout().isEmpty());

        // a later subscription does not resurrect them
        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());
    }

    @Test
    public void notificationsAreDroppedWhileUnsubscribedOutsideOfAReconnection() {
        handler.onWatchSubscriptionChanged(true);
        handler.onWatchSubscriptionChanged(false);

        // unchanged behaviour: dropped while the watch is unsubscribed
        assertNull(handler.onNotification(notification(1)));
        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());
    }

    @Test
    public void heldBackNotificationsAreDroppedWhenTheConnectionIsLost() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        handler.onWatchSubscriptionChanged(false); // the watch resets its subscription
        assertNull(handler.onNotification(notification(1)));
        assertNull(handler.onSetCallState(incomingCall()));

        // the call may end while disconnected, which never reaches the handler
        handler.onDisconnected();

        // re-subscribing hours later must not show the outdated notification or ringing call
        assertTrue(handler.isAwaitingSubscription());
        assertTrue(subscribeAndEndQuietPhase().isEmpty());
    }

    @Test
    public void heldBackDeletionsAreKeptWhenTheConnectionIsLost() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onDeleteNotification(1));
        handler.onDisconnected();

        handler.startAwaitingSubscription();
        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, 1);
    }

    @Test
    public void notificationsAfterReconnectingAreStillHeldBack() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        handler.onDisconnected();

        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(2)));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, 2);
    }

    @Test
    public void heldBackNotificationsAreDroppedOnANewConnectionEvenWithoutDisconnectCallback() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        handler.onWatchSubscriptionChanged(false);
        assertNull(handler.onNotification(notification(1)));
        assertNull(handler.onSetCallState(incomingCall()));

        // the connection is lost without onDisconnected() being called, then re-established
        handler.startAwaitingSubscription();
        assertTrue(subscribeAndEndQuietPhase().isEmpty());
    }

    @Test
    public void heldBackDeletionsAreKeptOnANewConnection() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onDeleteNotification(1));

        handler.startAwaitingSubscription();
        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, 1);
    }

    @Test
    public void incomingCallIsSentRightAwayIfStillSubscribed() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();

        assertUpdate(handler.onSetCallState(incomingCall()), UPDATE_TYPE_ADD, CALL_ID);
        // other notifications are still held back
        assertNull(handler.onNotification(notification(1)));
    }

    @Test
    public void incomingCallSentRightAwayIsSentAgainWhenTheWatchReSubscribes() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNotNull(handler.onSetCallState(incomingCall()));

        // the watch resets its subscription, so the call sent right away was not shown
        assertTrue(handler.onWatchSubscriptionChanged(false).isEmpty());
        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();

        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, CALL_ID);
    }

    @Test
    public void incomingCallSentRightAwayIsNotSentAgainOnTimeout() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNotNull(handler.onSetCallState(incomingCall()));
        assertNull(handler.onNotification(notification(1)));

        // the watch kept its subscription and already shows the call
        final List<NotificationUpdateMessage> released = handler.onSubscriptionTimeout();

        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, 1);
    }

    @Test
    public void endOfACallSentRightAwayIsSentRightAway() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNotNull(handler.onSetCallState(incomingCall()));

        assertUpdate(handler.onSetCallState(callEnded()), UPDATE_TYPE_REMOVE, CALL_ID);

        assertTrue(subscribeAndEndQuietPhase().isEmpty());
    }

    @Test
    public void incomingCallIsHeldBackIfTheWatchHasResetItsSubscription() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        handler.onWatchSubscriptionChanged(false);

        assertNull(handler.onSetCallState(incomingCall()));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, CALL_ID);
    }

    @Test
    public void heldBackDeletionsAreKeptIfTheWatchDoesNotSubscribeInTime() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        handler.onWatchSubscriptionChanged(false);
        assertNull(handler.onNotification(notification(2)));
        assertNull(handler.onDeleteNotification(1));

        assertTrue(handler.onSubscriptionTimeout().isEmpty());

        // when the watch subscribes later, the notification still on it is removed
        final List<NotificationUpdateMessage> released = handler.onWatchSubscriptionChanged(true);
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, 1);
    }

    @Test
    public void heldBackDeletionDoesNotRemoveANotificationPostedAgainLater() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        handler.onWatchSubscriptionChanged(false);
        assertNull(handler.onDeleteNotification(1));
        assertTrue(handler.onSubscriptionTimeout().isEmpty());

        // notification 1 is posted again on the phone, while notifications are enabled by the
        // preference
        handler.setEnabled(true);
        assertNotNull(handler.onNotification(notification(1)));

        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());
    }

    @Test
    public void incomingCallSentRightAwayIsNotSentAgainIfTheWatchConfirmsItsSubscription() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNotNull(handler.onSetCallState(incomingCall()));
        assertNull(handler.onNotification(notification(1)));

        // the watch kept its subscription and confirms it without resetting it first, so it
        // already shows the call
        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();

        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, 1);
    }

    @Test
    public void subscriptionResetIsReportedUntilTheWatchReSubscribes() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertFalse(handler.isSubscriptionBeingReset());

        handler.onWatchSubscriptionChanged(false);
        assertTrue(handler.isSubscriptionBeingReset());

        handler.onWatchSubscriptionChanged(true);
        assertFalse(handler.isSubscriptionBeingReset());
        assertTrue(handler.isInQuietPhase());
    }

    @Test
    public void subscriptionResetIsNotReportedWhileConnected() {
        handler.onWatchSubscriptionChanged(true);
        handler.onWatchSubscriptionChanged(false);

        assertFalse(handler.isSubscriptionBeingReset());
    }

    @Test
    public void subscriptionResetIsForgottenOnANewConnection() {
        handler.startAwaitingSubscription();
        handler.onWatchSubscriptionChanged(false);

        handler.startAwaitingSubscription();

        assertFalse(handler.isSubscriptionBeingReset());
    }

    /**
     * Right after it has (re-)subscribed, the watch shows notifications without alerting, so they
     * are held back until its quiet phase is over.
     */
    @Test
    public void subscriptionWhileAwaitingStartsAQuietPhaseInsteadOfReleasing() {
        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(1)));

        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());
        assertTrue(handler.isInQuietPhase());
        assertTrue(handler.isAwaitingSubscription());
        assertFalse(handler.isSubscriptionBeingReset());

        // a notification during the quiet phase is held back as well
        assertNull(handler.onNotification(notification(2)));

        final List<NotificationUpdateMessage> released = handler.onSubscriptionTimeout();
        assertEquals(2, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, 1);
        assertUpdate(released.get(1), UPDATE_TYPE_ADD, 2);
        assertFalse(handler.isInQuietPhase());
        assertFalse(handler.isAwaitingSubscription());
        // the watch has subscribed, so nothing needs to be confirmed anymore
        assertFalse(handler.isAwaitingConfirmation());

        assertUpdate(handler.onNotification(notification(3)), UPDATE_TYPE_ADD, 3);
    }

    @Test
    public void incomingCallDuringTheQuietPhaseIsNotSentRightAway() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        // the watch confirms its subscription without resetting it, it would not ring now
        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());

        assertNull(handler.onSetCallState(incomingCall()));

        final List<NotificationUpdateMessage> released = handler.onSubscriptionTimeout();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, CALL_ID);
    }

    @Test
    public void incomingCallDuringTheQuietPhaseAfterAResetIsNotSentRightAway() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        handler.onWatchSubscriptionChanged(false);
        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());

        assertNull(handler.onSetCallState(incomingCall()));

        final List<NotificationUpdateMessage> released = handler.onSubscriptionTimeout();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, CALL_ID);
    }

    @Test
    public void disablingDuringTheQuietPhaseResetsTheSubscriptionAgain() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertUpdate(handler.onSetCallState(incomingCall()), UPDATE_TYPE_ADD, CALL_ID);
        assertNull(handler.onNotification(notification(1)));
        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());
        assertTrue(handler.isInQuietPhase());

        // the watch resets its subscription after all, so the call sent right away was not shown
        assertTrue(handler.onWatchSubscriptionChanged(false).isEmpty());
        assertFalse(handler.isInQuietPhase());
        assertTrue(handler.isSubscriptionBeingReset());
        assertTrue(handler.isAwaitingSubscription());

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(2, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, CALL_ID);
        assertUpdate(released.get(1), UPDATE_TYPE_ADD, 1);
    }

    @Test
    public void deletionDuringTheQuietPhaseIsReleasedWithTheHeldBackNotifications() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(2)));
        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());
        assertNull(handler.onDeleteNotification(1));

        final List<NotificationUpdateMessage> released = handler.onSubscriptionTimeout();
        assertEquals(2, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, 1);
        assertUpdate(released.get(1), UPDATE_TYPE_ADD, 2);
    }

    /**
     * After a manual reconnect, a new handler does not know the notifications the watch still
     * shows from the previous connection. Their deletions are sent without their type, which the
     * watch handles as well.
     */
    @Test
    public void deletionOfAnUnknownNotificationIsHeldBackAndSentWithoutItsType() {
        handler.startAwaitingSubscription();
        assertNull(handler.onDeleteNotification(1));
        assertNull(handler.onSetCallState(callEnded()));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(2, released.size());
        assertRemovalWithoutType(released.get(0), 1);
        assertRemovalWithoutType(released.get(1), CALL_ID);
    }

    @Test
    public void deletionOfANotificationOnlyHeldBackIsNotHeldBack() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        handler.onWatchSubscriptionChanged(false); // the watch resets its subscription
        assertNull(handler.onNotification(notification(1)));
        assertNull(handler.onSetCallState(incomingCall()));

        // neither was sent, so there is nothing to remove on the watch
        assertNull(handler.onDeleteNotification(1));
        assertNull(handler.onSetCallState(callEnded()));

        assertTrue(subscribeAndEndQuietPhase().isEmpty());
    }

    @Test
    public void deletionOfAnUnknownNotificationWhileNotSubscribedIsNotHeldBack() {
        handler.onWatchSubscriptionChanged(true);
        handler.onWatchSubscriptionChanged(false);

        // nothing is sent while the watch is not subscribed, so holding back the deletions of
        // unknown notifications would hold back every removal on the phone in the meantime
        assertNull(handler.onDeleteNotification(1));

        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());
    }

    @Test
    public void unknownDeletionSentWhileAwaitingConfirmationIsSentAgainIfTheWatchResetsItsSubscription() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertTrue(handler.onSubscriptionTimeout().isEmpty());
        assertTrue(handler.isAwaitingConfirmation());
        assertRemovalWithoutType(handler.onDeleteNotification(1), 1);

        handler.onWatchSubscriptionChanged(false);
        final List<NotificationUpdateMessage> resent = subscribeAndEndQuietPhase();
        assertEquals(1, resent.size());
        assertRemovalWithoutType(resent.get(0), 1);

        // the unknown notification was not put back into the queue, so it is new when posted again
        assertUpdate(handler.onNotification(notification(1)), UPDATE_TYPE_ADD, 1);
    }

    @Test
    public void unknownNotificationPostedAgainAfterItsDeletionWasLostByAResetIsSentAsNewNotification() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertTrue(handler.onSubscriptionTimeout().isEmpty());
        assertRemovalWithoutType(handler.onDeleteNotification(1), 1);
        assertUpdate(handler.onNotification(notification(1)), UPDATE_TYPE_ADD, 1);

        // It is not known whether the watch had the notification, so it is sent as a new one
        // again, which the watch shows either way. The deletion is obsolete.
        handler.onWatchSubscriptionChanged(false);
        final List<NotificationUpdateMessage> resent = subscribeAndEndQuietPhase();
        assertEquals(1, resent.size());
        assertUpdate(resent.get(0), UPDATE_TYPE_ADD, 1);
    }

    @Test
    public void deletionSentAfterADeletionWasHeldBackIsNotSentAgain() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        handler.onWatchSubscriptionChanged(false);
        assertNull(handler.onDeleteNotification(1));
        assertTrue(handler.onSubscriptionTimeout().isEmpty());

        // notifications are enabled by the preference, and notification 1 is removed again
        handler.setEnabled(true);
        assertUpdate(handler.onDeleteNotification(1), UPDATE_TYPE_REMOVE, 1);

        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());
    }

    @Test
    public void heldBackDeletionsAreBounded() {
        final int max = NotificationsHandler.MAX_QUEUED_NOTIFICATIONS;
        handler.onWatchSubscriptionChanged(true);
        for (int i = 0; i < max; i++) {
            assertNotNull(handler.onNotification(notification(i)));
        }

        // a connection on which the watch does not subscribe, the deletions are kept
        handler.startAwaitingSubscription();
        handler.onWatchSubscriptionChanged(false);
        for (int i = 0; i < max; i++) {
            assertNull(handler.onDeleteNotification(i));
        }
        assertTrue(handler.onSubscriptionTimeout().isEmpty());

        // enabled by the preference, another notification is sent and removed on the next connection
        handler.setEnabled(true);
        assertNotNull(handler.onNotification(notification(max)));
        handler.startAwaitingSubscription();
        assertNull(handler.onDeleteNotification(max));

        // the oldest held back deletion was dropped
        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(max, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, 1);
        assertUpdate(released.get(max - 1), UPDATE_TYPE_REMOVE, max);
    }

    @Test
    public void notificationsSentOnTimeoutAreSentAgainIfTheWatchResetsItsSubscriptionLater() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(1)));

        // the watch is busy and has not reset its subscription in time
        final List<NotificationUpdateMessage> released = handler.onSubscriptionTimeout();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, 1);
        assertTrue(handler.isAwaitingConfirmation());

        // the watch resets its subscription after all, so it has not shown the notification
        assertTrue(handler.onWatchSubscriptionChanged(false).isEmpty());
        assertFalse(handler.isAwaitingConfirmation());
        assertTrue(handler.isSubscriptionBeingReset());
        assertNull(handler.onNotification(notification(2)));

        final List<NotificationUpdateMessage> resent = subscribeAndEndQuietPhase();
        assertEquals(2, resent.size());
        assertUpdate(resent.get(0), UPDATE_TYPE_ADD, 1);
        assertUpdate(resent.get(1), UPDATE_TYPE_ADD, 2);
    }

    @Test
    public void notificationsSentAfterTheTimeoutAreSentAgainIfTheWatchResetsItsSubscriptionLater() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertTrue(handler.onSubscriptionTimeout().isEmpty());

        assertUpdate(handler.onNotification(notification(1)), UPDATE_TYPE_ADD, 1);

        handler.onWatchSubscriptionChanged(false);
        final List<NotificationUpdateMessage> resent = subscribeAndEndQuietPhase();
        assertEquals(1, resent.size());
        assertUpdate(resent.get(0), UPDATE_TYPE_ADD, 1);
    }

    @Test
    public void notificationAddedOnTimeoutAndRemovedIsNotSentAgain() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(1)));
        assertEquals(1, handler.onSubscriptionTimeout().size());

        assertUpdate(handler.onDeleteNotification(1), UPDATE_TYPE_REMOVE, 1);

        // a watch that resets its subscription after all never had the notification
        handler.onWatchSubscriptionChanged(false);
        assertTrue(subscribeAndEndQuietPhase().isEmpty());
    }

    @Test
    public void notificationOnTheWatchUpdatedOnTimeoutIsSentAgainAsModificationIfTheWatchResets() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(1)));
        final List<NotificationUpdateMessage> released = handler.onSubscriptionTimeout();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_MODIFY, 1);

        // the watch still has the version from the previous connection
        handler.onWatchSubscriptionChanged(false);
        final List<NotificationUpdateMessage> resent = subscribeAndEndQuietPhase();
        assertEquals(1, resent.size());
        assertUpdate(resent.get(0), UPDATE_TYPE_MODIFY, 1);
    }

    @Test
    public void notificationSentRightAwayIsForgottenIfDroppedAfterTheWatchReset() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertUpdate(handler.onSetCallState(incomingCall()), UPDATE_TYPE_ADD, CALL_ID);

        // the watch resets its subscription, but does not re-subscribe in time
        handler.onWatchSubscriptionChanged(false);
        assertTrue(handler.onSubscriptionTimeout().isEmpty());
        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());

        // the watch never had the call, so it is sent as a new notification
        assertUpdate(handler.onSetCallState(incomingCall()), UPDATE_TYPE_ADD, CALL_ID);
    }

    @Test
    public void resentDeletionKeepsTheTypeOfTheDeletedNotification() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onDeleteNotification(1));
        final List<NotificationUpdateMessage> released = handler.onSubscriptionTimeout();
        assertEquals(1, released.size());
        final byte[] removal = released.get(0).getOutgoingMessage();

        handler.onWatchSubscriptionChanged(false);
        final List<NotificationUpdateMessage> resent = subscribeAndEndQuietPhase();
        assertEquals(1, resent.size());
        assertUpdate(resent.get(0), UPDATE_TYPE_REMOVE, 1);
        assertEquals(removal[OFFSET_CATEGORY], resent.get(0).getOutgoingMessage()[OFFSET_CATEGORY]);
    }

    @Test
    public void notificationsSentOnTimeoutAreNotSentAgainIfTheWatchConfirmsItsSubscription() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(1)));
        assertEquals(1, handler.onSubscriptionTimeout().size());

        // the watch has kept its subscription and shows the notification
        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());
        assertFalse(handler.isAwaitingConfirmation());

        // a later subscription change while connected does not send it again
        handler.onWatchSubscriptionChanged(false);
        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());
    }

    @Test
    public void notificationsSentOnTimeoutAreForgottenAfterTheSecondTimeout() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(1)));
        assertEquals(1, handler.onSubscriptionTimeout().size());

        assertTrue(handler.onSubscriptionTimeout().isEmpty());
        assertFalse(handler.isAwaitingConfirmation());

        handler.onWatchSubscriptionChanged(false);
        assertFalse(handler.isSubscriptionBeingReset());
        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());
    }

    @Test
    public void notificationsSentOnTimeoutAreForgottenOnANewConnection() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(1)));
        assertEquals(1, handler.onSubscriptionTimeout().size());

        handler.onDisconnected();
        assertFalse(handler.isAwaitingConfirmation());
        handler.startAwaitingSubscription();

        handler.onWatchSubscriptionChanged(false);
        assertTrue(subscribeAndEndQuietPhase().isEmpty());
    }

    @Test
    public void incomingCallSentRightAwayIsSentAgainIfTheWatchResetsItsSubscriptionAfterTheTimeout() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNotNull(handler.onSetCallState(incomingCall()));
        assertTrue(handler.onSubscriptionTimeout().isEmpty());

        handler.onWatchSubscriptionChanged(false);
        final List<NotificationUpdateMessage> resent = subscribeAndEndQuietPhase();
        assertEquals(1, resent.size());
        assertUpdate(resent.get(0), UPDATE_TYPE_ADD, CALL_ID);
    }

    @Test
    public void updateOfAnIncomingCallIsSentRightAwayIfStillSubscribed() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertUpdate(handler.onSetCallState(incomingCall()), UPDATE_TYPE_ADD, CALL_ID);

        // the call is updated while awaiting the subscription, e.g. the caller's name is resolved
        assertUpdate(handler.onSetCallState(incomingCall()), UPDATE_TYPE_MODIFY, CALL_ID);

        // the watch confirms its subscription without resetting it, it already shows the call
        assertTrue(subscribeAndEndQuietPhase().isEmpty());
    }

    @Test
    public void heldBackUpdateOfANotificationSentRightAwayIsSentWhenTheWatchConfirmsItsSubscription() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNotNull(handler.onSetCallState(incomingCall()));

        // the notification is updated through onNotification(), this version was not sent yet
        assertNull(handler.onNotification(notification(CALL_ID)));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_MODIFY, CALL_ID);
    }

    @Test
    public void incomingCallSentRightAwayAndUpdatedAfterTheWatchResetIsSentAsNewNotification() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNotNull(handler.onSetCallState(incomingCall()));

        // the watch resets its subscription, so the call sent right away was not shown
        handler.onWatchSubscriptionChanged(false);
        assertNull(handler.onSetCallState(incomingCall()));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, CALL_ID);
    }

    @Test
    public void notificationSentOnTimeoutAndUpdatedAfterTheWatchResetIsSentAsNewNotification() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(1)));
        assertEquals(1, handler.onSubscriptionTimeout().size());

        // the watch resets its subscription after all, so it has not shown the notification
        handler.onWatchSubscriptionChanged(false);
        assertNull(handler.onNotification(notification(1)));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, 1);
    }

    @Test
    public void endOfACallSentRightAwayIsSentOnceIfTheWatchResetsItsSubscription() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNotNull(handler.onSetCallState(incomingCall()));

        // the watch resets its subscription, then the call ends
        handler.onWatchSubscriptionChanged(false);
        assertNull(handler.onSetCallState(callEnded()));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, CALL_ID);
    }

    @Test
    public void deletionSentOnTimeoutIsSentAgainIfTheWatchResetsItsSubscriptionLater() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onDeleteNotification(1));
        final List<NotificationUpdateMessage> released = handler.onSubscriptionTimeout();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, 1);

        // the watch resets its subscription after all, so the deletion did not reach it
        handler.onWatchSubscriptionChanged(false);
        final List<NotificationUpdateMessage> resent = subscribeAndEndQuietPhase();
        assertEquals(1, resent.size());
        assertUpdate(resent.get(0), UPDATE_TYPE_REMOVE, 1);
    }

    @Test
    public void deletionSentWhileAwaitingConfirmationIsSentAgainIfTheWatchResetsItsSubscription() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertTrue(handler.onSubscriptionTimeout().isEmpty());
        assertTrue(handler.isAwaitingConfirmation());
        assertUpdate(handler.onDeleteNotification(1), UPDATE_TYPE_REMOVE, 1);

        handler.onWatchSubscriptionChanged(false);
        final List<NotificationUpdateMessage> resent = subscribeAndEndQuietPhase();
        assertEquals(1, resent.size());
        assertUpdate(resent.get(0), UPDATE_TYPE_REMOVE, 1);
    }

    @Test
    public void deletionSentWhileAwaitingConfirmationIsReplacedByAModificationIfTheNotificationIsPostedAgain() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertTrue(handler.onSubscriptionTimeout().isEmpty());
        assertUpdate(handler.onDeleteNotification(1), UPDATE_TYPE_REMOVE, 1);
        assertUpdate(handler.onNotification(notification(1)), UPDATE_TYPE_ADD, 1);

        // the deletion did not reach the watch either, it still has the earlier version
        handler.onWatchSubscriptionChanged(false);
        final List<NotificationUpdateMessage> resent = subscribeAndEndQuietPhase();
        assertEquals(1, resent.size());
        assertUpdate(resent.get(0), UPDATE_TYPE_MODIFY, 1);
    }

    @Test
    public void deletionsSentOnTimeoutAreForgottenOnceTheWatchHasKeptItsSubscription() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onDeleteNotification(1));
        assertEquals(1, handler.onSubscriptionTimeout().size());
        assertTrue(handler.onSubscriptionTimeout().isEmpty());

        handler.onWatchSubscriptionChanged(false);
        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());
    }

    @Test
    public void timeoutDropsHeldBackNotificationsIfOnlyEnabledByThePreference() {
        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(1)));

        // the "send app notifications" preference is toggled, but the watch has not subscribed
        handler.setEnabled(true);

        assertTrue(handler.onSubscriptionTimeout().isEmpty());
        assertFalse(handler.isAwaitingConfirmation());
    }

    @Test
    public void incomingCallIsHeldBackIfOnlyEnabledByThePreference() {
        handler.startAwaitingSubscription();
        handler.setEnabled(true);

        assertNull(handler.onSetCallState(incomingCall()));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_ADD, CALL_ID);
    }

    @Test
    public void notificationPostedAgainAfterItsDeletionWasLostByAResetIsSentAsModification() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onDeleteNotification(1));
        assertEquals(1, handler.onSubscriptionTimeout().size());

        // the watch resets its subscription after all, so it still shows notification 1
        handler.onWatchSubscriptionChanged(false);
        assertNull(handler.onNotification(notification(1)));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_MODIFY, 1);
    }

    @Test
    public void deletionWhileTheWatchIsNotSubscribedAfterTheTimeoutIsSentOnceItSubscribes() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        // the watch resets its subscription, but is busy and does not re-subscribe in time
        handler.startAwaitingSubscription();
        handler.onWatchSubscriptionChanged(false);
        assertTrue(handler.onSubscriptionTimeout().isEmpty());

        assertNull(handler.onDeleteNotification(1));

        final List<NotificationUpdateMessage> released = handler.onWatchSubscriptionChanged(true);
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, 1);
    }

    @Test
    public void endOfACallWhileTheWatchIsNotSubscribedIsSentOnceItSubscribes() {
        handler.onWatchSubscriptionChanged(true);
        assertUpdate(handler.onSetCallState(incomingCall()), UPDATE_TYPE_ADD, CALL_ID);

        handler.onWatchSubscriptionChanged(false);
        assertNull(handler.onSetCallState(callEnded()));

        final List<NotificationUpdateMessage> released = handler.onWatchSubscriptionChanged(true);
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, CALL_ID);
    }

    @Test
    public void deletionSentOnTimeoutIsKeptIfTheConnectionIsLostBeforeTheWatchConfirms() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onDeleteNotification(1));
        assertEquals(1, handler.onSubscriptionTimeout().size());

        // the deletion may not have reached the watch before the connection was lost
        handler.onDisconnected();
        handler.startAwaitingSubscription();

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, 1);
    }

    @Test
    public void heldBackDeletionsAreKeptForTheNextConnectionWhenTheConnectionIsLostDuringTheQuietPhase() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(2)));
        assertNull(handler.onDeleteNotification(1));
        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());
        assertTrue(handler.isInQuietPhase());

        handler.onDisconnected();
        assertFalse(handler.isInQuietPhase());
        assertTrue(handler.isAwaitingSubscription());

        // the watch re-subscribes on the next connection
        handler.startAwaitingSubscription();
        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, 1);
    }

    @Test
    public void heldBackNotificationsAreDroppedRightAwayWhenTheConnectionIsLostDuringTheQuietPhase() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onNotification(notification(2)));
        assertNull(handler.onDeleteNotification(1));
        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());

        // without a new connection being started, the notification is already dropped
        handler.onDisconnected();

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_REMOVE, 1);
    }

    @Test
    public void deletionOfAnUnknownNotificationAfterTheWatchHasResetIsSentWithoutItsType() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        handler.onWatchSubscriptionChanged(false); // the watch resets its subscription

        // e.g. still on the watch from a previous connection of another instance
        assertNull(handler.onDeleteNotification(1));

        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertRemovalWithoutType(released.get(0), 1);
    }

    @Test
    public void deletionOfAnUnknownNotificationIsKeptForTheNextConnectionIfTheWatchDoesNotReSubscribe() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        handler.onWatchSubscriptionChanged(false);
        assertNull(handler.onDeleteNotification(1));

        // the watch does not re-subscribe in time
        assertTrue(handler.onSubscriptionTimeout().isEmpty());
        handler.onDisconnected();

        handler.startAwaitingSubscription();
        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertRemovalWithoutType(released.get(0), 1);
    }

    @Test
    public void notificationOnTheWatchDeletedAndPostedAgainWhileAwaitingIsSentOnceAsModification() {
        handler.onWatchSubscriptionChanged(true);
        assertNotNull(handler.onNotification(notification(1)));

        handler.startAwaitingSubscription();
        assertNull(handler.onDeleteNotification(1));
        assertNull(handler.onNotification(notification(1)));

        // the watch still has the earlier version, the deletion is obsolete
        final List<NotificationUpdateMessage> released = subscribeAndEndQuietPhase();
        assertEquals(1, released.size());
        assertUpdate(released.get(0), UPDATE_TYPE_MODIFY, 1);
    }

    @Test
    public void unknownDeletionReleasedOnTimeoutIsSentWithoutItsTypeAgainIfTheWatchResetsItsSubscription() {
        handler.onWatchSubscriptionChanged(true);
        handler.startAwaitingSubscription();
        assertNull(handler.onDeleteNotification(1));

        // the watch has kept its subscription and does not report it in time
        final List<NotificationUpdateMessage> released = handler.onSubscriptionTimeout();
        assertEquals(1, released.size());
        assertRemovalWithoutType(released.get(0), 1);
        assertTrue(handler.isAwaitingConfirmation());

        // the watch resets its subscription after all, so the deletion did not reach it
        assertTrue(handler.onWatchSubscriptionChanged(false).isEmpty());
        final List<NotificationUpdateMessage> resent = subscribeAndEndQuietPhase();
        assertEquals(1, resent.size());
        assertRemovalWithoutType(resent.get(0), 1);
    }

    @Test
    public void repeatedDeletionWhileAwaitingConfirmationKeepsTheTypeOfTheDeletedNotification() {
        handler.onWatchSubscriptionChanged(true);
        assertUpdate(handler.onSetCallState(incomingCall()), UPDATE_TYPE_ADD, CALL_ID);

        handler.startAwaitingSubscription();
        assertTrue(handler.onSubscriptionTimeout().isEmpty());
        assertTrue(handler.isAwaitingConfirmation());

        // the end of the call is reported twice, the second time the call is no longer known
        final NotificationUpdateMessage removal = handler.onSetCallState(callEnded());
        assertUpdate(removal, UPDATE_TYPE_REMOVE, CALL_ID);
        final byte category = removal.getOutgoingMessage()[OFFSET_CATEGORY];
        assertNotEquals("removal of the call has its type", 0, category);
        assertRemovalWithoutType(handler.onSetCallState(callEnded()), CALL_ID);

        // the watch resets its subscription after all, so it still shows the call
        handler.onWatchSubscriptionChanged(false);
        final List<NotificationUpdateMessage> resent = subscribeAndEndQuietPhase();
        assertEquals(1, resent.size());
        assertUpdate(resent.get(0), UPDATE_TYPE_REMOVE, CALL_ID);
        assertEquals(category, resent.get(0).getOutgoingMessage()[OFFSET_CATEGORY]);
    }

    /**
     * Best effort: without synchronization, reading the queue while it is modified on another
     * thread fails with a {@link java.util.ConcurrentModificationException} most of the time, but
     * not deterministically.
     */
    @Test(timeout = 30000)
    public void queueCanBeReadWhileNotificationsAreUpdatedOnAnotherThread() throws Exception {
        handler.onWatchSubscriptionChanged(true);
        for (int i = 0; i < 50; i++) {
            handler.onNotification(notification(i));
        }
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final Thread writer = new Thread(() -> {
            try {
                // every update moves the notification to the end of the queue
                for (int i = 0; i < 20000; i++) {
                    handler.onNotification(notification(i % 50));
                }
            } catch (final Throwable t) {
                failure.compareAndSet(null, t);
            }
        });
        writer.start();
        try {
            while (writer.isAlive() && failure.get() == null) {
                handler.getNotificationAttachmentPath(49);
            }
        } catch (final Throwable t) {
            failure.compareAndSet(null, t);
        }
        writer.join();
        if (failure.get() != null) {
            throw new AssertionError("concurrent access failed", failure.get());
        }
    }

    /**
     * The watch (re-)subscribes while notifications are held back, which releases nothing yet,
     * then its quiet phase ends.
     *
     * @return the held back updates released at the end of the quiet phase
     */
    private List<NotificationUpdateMessage> subscribeAndEndQuietPhase() {
        assertTrue(handler.onWatchSubscriptionChanged(true).isEmpty());
        assertTrue(handler.isInQuietPhase());
        return handler.onSubscriptionTimeout();
    }

    private static CallSpec incomingCall() {
        final CallSpec callSpec = new CallSpec();
        callSpec.setNumber(CALL_NUMBER);
        callSpec.setName("Caller");
        callSpec.setCommand(CallSpec.CALL_INCOMING);
        return callSpec;
    }

    private static CallSpec callEnded() {
        final CallSpec callSpec = new CallSpec();
        callSpec.setNumber(CALL_NUMBER);
        callSpec.setCommand(CallSpec.CALL_END);
        return callSpec;
    }

}
