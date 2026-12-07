package nodomain.freeyourgadget.gadgetbridge.service.devices.garmin;

import android.util.SparseArray;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import org.apache.commons.lang3.EnumUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventCallControl;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventNotificationControl;
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.messages.GFDIMessage;
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.messages.MessageWriter;
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.messages.NotificationControlMessage;
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.messages.NotificationDataMessage;
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.messages.NotificationUpdateMessage;
import nodomain.freeyourgadget.gadgetbridge.service.devices.garmin.messages.status.NotificationDataStatusMessage;
import nodomain.freeyourgadget.gadgetbridge.util.LimitedQueue;
import nodomain.freeyourgadget.gadgetbridge.util.NotificationUtils;

public class NotificationsHandler implements MessageHandler {
    public static final SimpleDateFormat NOTIFICATION_DATE_FORMAT = new SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.ROOT);
    private static final Logger LOG = LoggerFactory.getLogger(NotificationsHandler.class);
    @VisibleForTesting
    static final int MAX_QUEUED_NOTIFICATIONS = 64;
    private final Queue<NotificationSpec> notificationSpecQueue = new LinkedList<>();
    private final Upload upload = new Upload();
    // Whether notifications are sent: the subscription state reported by the watch, or enabled by
    // any change of the "send app notifications" preference (its actual state is only reported to
    // the watch in the subscription status, see GarminSupport.sendNotificationSubscriptionStatus()).
    private boolean enabled = false;
    // The subscription state last reported by the watch, possibly on a previous connection. Unlike
    // enabled, this is not changed by the preference.
    private boolean watchSubscribed = false;
    // After a (re)connection the watch usually resets its notification subscription (disable, then
    // enable). Notifications sent before the subscription is active again are acknowledged but
    // never displayed, so they are held back until the watch has (re-)subscribed and its quiet
    // phase after subscribing is over (see resubscribedWhileAwaiting).
    private boolean awaitingSubscription = false;
    // Whether the watch has disabled its subscription while it was awaited, i.e. it is resetting
    // it rather than keeping the subscription from the previous connection.
    private boolean subscriptionResetWhileAwaiting = false;
    // Whether the watch has (re-)subscribed while notifications were held back. Right after it has
    // subscribed, the watch shows notifications without alerting (no vibration, no ringing for
    // calls), so they are held back for a short quiet phase longer (see onSubscriptionTimeout()).
    private boolean resubscribedWhileAwaiting = false;
    private final Map<Integer, NotificationSpec> heldNotifications = new LinkedHashMap<>();
    // Deletions of notifications that may be on the watch, held back until it has (re-)subscribed,
    // with the deleted notification, or null if it is not known, e.g. because it was sent on a
    // previous connection by another instance. The deleted notifications stay in
    // notificationSpecQueue until then (unless evicted by its size limit), so that a new version of
    // a deleted notification is still sent as a modification of the one on the watch.
    private final Map<Integer, NotificationSpec> heldDeletions = new LinkedHashMap<>();
    // Held back incoming calls whose latest version was also sent right away while awaiting the
    // subscription, because the watch was still subscribed from the previous connection (see
    // onSetCallState()). If the watch has kept its subscription they are already shown and are not
    // sent again on release.
    private final Set<Integer> sentWhileAwaiting = new HashSet<>();
    // Notifications that were sent as new notifications (not as modifications of one already on
    // the watch) while the watch's subscription was possibly not active (see sentWhileAwaiting). If
    // the watch has reset its subscription, it does not know them: on release they are sent as new
    // notifications again, even if they were updated in the meantime, and if they are dropped
    // instead they are removed from notificationSpecQueue.
    private final Set<Integer> possiblyNotShown = new HashSet<>();
    // Whether held back notifications were sent by the fallback timeout, relying on the watch
    // having kept its subscription from the previous connection, and the watch has not reported
    // its subscription on this connection yet. If it resets its subscription after all, what was
    // sent in the meantime was not shown and is sent again once the watch has re-subscribed and
    // its quiet phase is over.
    private boolean awaitingConfirmation = false;
    private final Map<Integer, NotificationSpec> unconfirmedNotifications = new LinkedHashMap<>();
    // Unconfirmed notifications that were sent as new notifications (see possiblyNotShown).
    private final Set<Integer> unconfirmedAdditions = new HashSet<>();
    // Deletions of notifications the watch had before, released by the fallback or sent while
    // awaiting confirmation, with the deleted notification (null if not known, see heldDeletions).
    // Held back again if the watch resets its subscription or the connection is lost before the
    // watch has confirmed its subscription.
    private final Map<Integer, NotificationSpec> unconfirmedDeletions = new LinkedHashMap<>();
    // Keep track of Notification ID -> action handle, as BangleJSDeviceSupport.
    // TODO: This needs to be simplified.
    private final LimitedQueue<Integer, Long> mNotificationReplyAction = new LimitedQueue<>(32);


    private static void encodeNotificationAttribute(NotificationSpec notificationSpec, Map.Entry<NotificationAttribute, Integer> entry, MessageWriter messageWriter) {
        messageWriter.writeByte(entry.getKey().code);
        final byte[] bytes = entry.getKey().getNotificationSpecAttribute(notificationSpec, entry.getValue());
        messageWriter.writeShort(bytes.length);
        messageWriter.writeBytes(bytes);
//        LOG.info("ATTRIBUTE:{} value:{}/{} length:{}", entry.getKey(), new String(bytes), GB.hexdump(bytes), bytes.length);
    }


    private boolean addNotificationToQueue(NotificationSpec notificationSpec) {
        boolean found = false;
        Iterator<NotificationSpec> iterator = notificationSpecQueue.iterator();
        while (iterator.hasNext()) {
            NotificationSpec e = iterator.next();
            if (e.getId() == notificationSpec.getId()) {
                found = true;
                iterator.remove();
            }
        }
        notificationSpecQueue.offer(notificationSpec); // Add the notificationSpec to the front of the queue
        return found;
    }

    public synchronized NotificationUpdateMessage onSetCallState(CallSpec callSpec) {
        // An incoming call while (re)connecting is held back like any other notification and shown
        // once the watch has re-subscribed and its quiet phase is over, so that it rings. Ending the
        // call drops it again if still held.
        // If the watch is still subscribed from the previous connection, the call is also sent right
        // away instead of only after the fallback timeout: a watch that keeps its subscription shows
        // it immediately, a watch that resets its subscription gets it again when re-subscribing.
        // Not once the watch has re-subscribed on this connection: it would not ring for it.
        final int id = StringUtils.firstNonBlank(callSpec.getNumber(), "Gadgetbridge Call").hashCode();
        if (callSpec.getCommand() == CallSpec.CALL_INCOMING) {
            if (!enabled && !awaitingSubscription)
                return null;
            final String caller = StringUtils.firstNonBlank(callSpec.getName(), callSpec.getNumber(), GBApplication.getContext().getString(R.string.unknown));
            final NotificationSpec callNotificationSpec = new NotificationSpec(id);
            callNotificationSpec.setPhoneNumber(callSpec.getNumber());
            callNotificationSpec.setSourceAppId(callSpec.getSourceAppId());
            callNotificationSpec.setTitle(caller);
            callNotificationSpec.setType(NotificationType.GENERIC_PHONE);
            callNotificationSpec.setBody(caller);

            // add an empty bogus action to toggle the hasActions boolean. The actions are hardcoded on the watch in case of incoming calls.
            callNotificationSpec.setAttachedActions(new ArrayList<>());
            callNotificationSpec.getAttachedActions().add(0, new NotificationSpec.Action());

            if (awaitingSubscription && watchSubscribed && !resubscribedWhileAwaiting) {
                holdNotification(callNotificationSpec);
                sentWhileAwaiting.add(id);
                if (findInQueue(id) == null) {
                    possiblyNotShown.add(id);
                }
                LOG.info("Watch is still subscribed, also sending incoming call {} right away", id);
                return buildNotificationUpdate(callNotificationSpec);
            }
            return onNotification(callNotificationSpec);
        } else {
            if (awaitingSubscription && watchSubscribed && findInQueue(id) != null) {
                // The watch is still subscribed and may show the call, which was sent right away
                // (or is still from the previous connection), so its end is sent right away as well.
                heldNotifications.remove(id);
                heldDeletions.remove(id);
                sentWhileAwaiting.remove(id);
                possiblyNotShown.remove(id);
                return buildDeleteUpdate(id, null);
            }
            return onDeleteNotification(id);
        }
    }

    public synchronized NotificationUpdateMessage onNotification(NotificationSpec notificationSpec) {
        if (awaitingSubscription) {
            holdNotification(notificationSpec);
            LOG.info("{}, holding back notification {}", holdBackReason(), notificationSpec.getId());
            return null;
        }
        if (!enabled)
            return null;
        if (awaitingConfirmation) {
            // If its deletion was sent before, the watch still has the earlier version in case it
            // resets its subscription after all, as the deletion is then lost as well.
            // A notification that is not known (deleted without it) is sent as a new notification,
            // so it is also sent as such again, as the watch may not have it.
            if (unconfirmedDeletions.remove(notificationSpec.getId()) == null && findInQueue(notificationSpec.getId()) == null) {
                unconfirmedAdditions.add(notificationSpec.getId());
            }
            unconfirmedNotifications.remove(notificationSpec.getId()); // keep the latest version, in arrival order
            unconfirmedNotifications.put(notificationSpec.getId(), notificationSpec);
        }
        return buildNotificationUpdate(notificationSpec);
    }

    private void holdNotification(final NotificationSpec notificationSpec) {
        heldDeletions.remove(notificationSpec.getId());
        // this version was not sent yet, so it has to be sent on release in any case
        sentWhileAwaiting.remove(notificationSpec.getId());
        heldNotifications.remove(notificationSpec.getId()); // keep the latest version, in arrival order
        heldNotifications.put(notificationSpec.getId(), notificationSpec);
    }

    private NotificationUpdateMessage buildNotificationUpdate(final NotificationSpec notificationSpec) {
        // a deletion held back from an earlier connection must not remove the new notification
        heldDeletions.remove(notificationSpec.getId());
        final boolean isUpdate = addNotificationToQueue(notificationSpec);

        NotificationUpdateMessage.NotificationUpdateType notificationUpdateType = isUpdate ? NotificationUpdateMessage.NotificationUpdateType.MODIFY : NotificationUpdateMessage.NotificationUpdateType.ADD;

        limitQueueSize();

        final boolean hasActions = (null != notificationSpec.getAttachedActions() && !notificationSpec.getAttachedActions().isEmpty());
        if (hasActions) {
            for (int i = 0; i < notificationSpec.getAttachedActions().size(); i++) {
                final NotificationSpec.Action action = notificationSpec.getAttachedActions().get(i);

                if (action.isReply()) {
                    mNotificationReplyAction.add(notificationSpec.getId(), action.getHandle());
                }
            }
        }

        final boolean hasPicture = !StringUtils.isEmpty(notificationSpec.getPicturePath());
        return new NotificationUpdateMessage(notificationUpdateType, notificationSpec.getType(), getNotificationsCount(notificationSpec.getType()), notificationSpec.getId(), hasActions, hasPicture);
    }

    private int getNotificationsCount(NotificationType notificationType) {
        int count = 0;
        for (NotificationSpec e : notificationSpecQueue) {
            count += e.getType() == notificationType ? 1 : 0;
        }
        return count;
    }

    private void limitQueueSize() {
        if (notificationSpecQueue.size() > MAX_QUEUED_NOTIFICATIONS)
            notificationSpecQueue.poll(); //remove the oldest notification TODO: should send a delete notification message to watch!
    }

    private NotificationSpec getNotificationSpecFromQueue(int id) {
        final NotificationSpec notificationSpec = findInQueue(id);
        if (notificationSpec == null) {
            LOG.warn("Failed to find notificationSpec in queue for {}", id);
        }
        return notificationSpec;
    }

    public synchronized String getNotificationAttachmentPath(int notificationId) {
        NotificationSpec notificationSpec = getNotificationSpecFromQueue(notificationId);
        if (null != notificationSpec)
            return notificationSpec.getPicturePath();
        return null;
    }

    public synchronized NotificationUpdateMessage onDeleteNotification(int id) {
        if (awaitingSubscription) {
            final boolean wasHeld = heldNotifications.remove(id) != null;
            sentWhileAwaiting.remove(id);
            if (wasHeld) {
                LOG.info("Dropping held back notification {}, it was removed in the meantime", id);
            }
            // An earlier version was sent to the watch, it has to be removed there. If this
            // instance does not know the notification, it may still be on the watch from a previous
            // connection, e.g. when it was removed while the connection was being established.
            final NotificationSpec queued = findInQueue(id);
            if (queued != null || !wasHeld) {
                holdDeletion(id, queued);
                LOG.info("{}, holding back deletion of {}", holdBackReason(), id);
            }
            return null;
        }
        if (!enabled) {
            // The watch is not subscribed (anymore), but may still show the notification, e.g.
            // when it did not re-subscribe in time after reconnecting. Removed once it subscribes.
            // Not for unknown notifications: nothing is sent while not subscribed, so these would
            // be all the notifications removed on the phone in the meantime.
            final NotificationSpec queued = findInQueue(id);
            if (queued != null) {
                holdDeletion(id, queued);
                LOG.info("Watch is not subscribed to notifications, holding back deletion of {}", id);
            }
            return null;
        }
        // sent now, so a deletion still held back from a connection without subscription is obsolete
        heldDeletions.remove(id);
        unconfirmedNotifications.remove(id);
        if (awaitingConfirmation) {
            // a notification that was only added while awaiting confirmation is not on a watch
            // that resets its subscription after all, so its deletion need not be sent again
            if (!unconfirmedAdditions.remove(id)) {
                // A repeated deletion (e.g. of a call) must not forget the notification it deleted
                final NotificationSpec queued = findInQueue(id);
                if (queued != null || !unconfirmedDeletions.containsKey(id)) {
                    unconfirmedDeletions.put(id, queued);
                }
            }
        }
        return buildDeleteUpdate(id, null);
    }

    /**
     * @param deleted the deleted notification, or null if it is not known
     */
    private void holdDeletion(final int id, @Nullable final NotificationSpec deleted) {
        heldDeletions.remove(id); // keep arrival order
        heldDeletions.put(id, deleted);
        // bounded like notificationSpecQueue, as deletions may be kept across several connections
        if (heldDeletions.size() > MAX_QUEUED_NOTIFICATIONS) {
            final Iterator<Integer> oldest = heldDeletions.keySet().iterator();
            LOG.warn("Too many held back deletions, dropping the deletion of {}", oldest.next());
            oldest.remove();
        }
    }

    /**
     * @param deleted the deleted notification if it may no longer be in the queue, e.g. for a
     *                deletion that was held back, or null
     */
    private NotificationUpdateMessage buildDeleteUpdate(final int id, @Nullable final NotificationSpec deleted) {
        Iterator<NotificationSpec> iterator = notificationSpecQueue.iterator();
        while (iterator.hasNext()) {
            NotificationSpec e = iterator.next();
            if (e.getId() == id) {
                iterator.remove();
                return new NotificationUpdateMessage(NotificationUpdateMessage.NotificationUpdateType.REMOVE, e.getType(), getNotificationsCount(e.getType()), id, false, false);
            }
        }

        if (deleted != null) {
            return new NotificationUpdateMessage(NotificationUpdateMessage.NotificationUpdateType.REMOVE, deleted.getType(), getNotificationsCount(deleted.getType()), id, false, false);
        }

        // e.g. sent on a previous connection by another instance: the watch removes it without
        // knowing its type as well
        LOG.info("Notification {} is not known, removing it without its type", id);

        return new NotificationUpdateMessage(NotificationUpdateMessage.NotificationUpdateType.REMOVE, NotificationType.UNKNOWN, 0, id, false, false);
    }

    @Override
    public synchronized GFDIMessage handle(GFDIMessage message) {
        if (!enabled)
            return null;
        if (message instanceof NotificationControlMessage notificationControlMessage) {
            if (notificationControlMessage.getCommand() == NotificationsHandler.NotificationCommand.GET_APP_ATTRIBUTES) {
                return getAppAttributes(notificationControlMessage);
            }
            final NotificationSpec notificationSpec = getNotificationSpecFromQueue(notificationControlMessage.getNotificationId());
            if (notificationSpec != null) {
                switch (notificationControlMessage.getCommand()) {
                    case GET_NOTIFICATION_ATTRIBUTES:
                        return getNotificationDataMessage(notificationControlMessage, notificationSpec);
                    case PERFORM_LEGACY_NOTIFICATION_ACTION:
                        LOG.info("Legacy Notification: {}", notificationControlMessage.getLegacyNotificationAction());
                        break;
                    case PERFORM_NOTIFICATION_ACTION:
                        performNotificationAction(notificationControlMessage, notificationSpec);
                        break;

                    default:
                        LOG.error("NOT SUPPORTED: {}", (notificationControlMessage).getCommand());
                }
            }
        } else if (message instanceof NotificationDataStatusMessage) {
            return upload.processUploadProgress((NotificationDataStatusMessage) message);
        }

        return null;
    }

    private void performNotificationAction(NotificationControlMessage message, NotificationSpec notificationSpec) {
        final GBDeviceEventNotificationControl deviceEvtNotificationControl = new GBDeviceEventNotificationControl();
        deviceEvtNotificationControl.handle = notificationSpec.getId();
        final GBDeviceEventCallControl deviceEvtCallControl = new GBDeviceEventCallControl();
        switch (message.getNotificationAction()) {
            case REPLY_INCOMING_CALL:
                deviceEvtCallControl.event = GBDeviceEventCallControl.Event.REJECT;
                message.addGbDeviceEvent(deviceEvtCallControl);
            case REPLY_MESSAGES:
                deviceEvtNotificationControl.event = GBDeviceEventNotificationControl.Event.REPLY;
                deviceEvtNotificationControl.reply = message.getActionString();
                if (notificationSpec.getType().equals(NotificationType.GENERIC_PHONE) ||
                        (notificationSpec.getType().equals(NotificationType.GENERIC_SMS) && notificationSpec.getPhoneNumber() != null)) {
                    deviceEvtNotificationControl.phoneNumber = notificationSpec.getPhoneNumber();
                } else {
                    deviceEvtNotificationControl.handle = mNotificationReplyAction.lookup(notificationSpec.getId()); //handle of wearable action is needed
                }
                message.addGbDeviceEvent(deviceEvtNotificationControl);
                break;
            case ACCEPT_INCOMING_CALL:
                deviceEvtCallControl.event = GBDeviceEventCallControl.Event.ACCEPT;
                message.addGbDeviceEvent(deviceEvtCallControl);
                break;
            case REJECT_INCOMING_CALL:
                deviceEvtCallControl.event = GBDeviceEventCallControl.Event.REJECT;
                message.addGbDeviceEvent(deviceEvtCallControl);
                break;
            case DISMISS_NOTIFICATION:
                deviceEvtNotificationControl.event = GBDeviceEventNotificationControl.Event.DISMISS;
                message.addGbDeviceEvent(deviceEvtNotificationControl);
                break;
            case BLOCK_APPLICATION:
                deviceEvtNotificationControl.event = GBDeviceEventNotificationControl.Event.MUTE;
                message.addGbDeviceEvent(deviceEvtNotificationControl);
                break;
            case CUSTOM_ACTION_1:
            case CUSTOM_ACTION_2:
            case CUSTOM_ACTION_3:
            case CUSTOM_ACTION_4:
            case CUSTOM_ACTION_5:
                deviceEvtNotificationControl.event = GBDeviceEventNotificationControl.Event.REPLY;

                // We need to map back to the handle of the action - the custom actions are added in order
                final int customActionIndex = message.getNotificationAction().ordinal();
                int i = 0;
                for (NotificationSpec.Action attachedAction : notificationSpec.getAttachedActions()) {
                    if (attachedAction.getType() == NotificationSpec.Action.TYPE_WEARABLE_SIMPLE || attachedAction.getType() == NotificationSpec.Action.TYPE_CUSTOM_SIMPLE) {
                        if (i == customActionIndex) {
                            deviceEvtNotificationControl.handle = attachedAction.getHandle();
                            break;
                        } else {
                            i++;
                        }
                    }
                }
                message.addGbDeviceEvent(deviceEvtNotificationControl);
                break;
            default:
                LOG.warn("Unknown notification action {}", message.getNotificationAction());
        }
    }

    private NotificationDataMessage getNotificationDataMessage(NotificationControlMessage message, NotificationSpec notificationSpec) {
        final MessageWriter messageWriter = new MessageWriter();
        messageWriter.writeByte(NotificationCommand.GET_NOTIFICATION_ATTRIBUTES.code);
        messageWriter.writeInt(message.getNotificationId());
        Map.Entry<NotificationAttribute, Integer> lastEntry = null;
        for (Map.Entry<NotificationAttribute, Integer> entry : message.getNotificationAttributesMap().entrySet()) {
            if (!NotificationAttribute.MESSAGE_SIZE.equals(entry.getKey())) {
                encodeNotificationAttribute(notificationSpec, entry, messageWriter);
            } else {
                lastEntry = entry;
            }
        }
        if (lastEntry != null) {
            encodeNotificationAttribute(notificationSpec, lastEntry, messageWriter);
        }
        NotificationFragment notificationFragment = new NotificationFragment(messageWriter.getBytes());
        return upload.setCurrentlyUploading(notificationFragment);
    }

    private NotificationDataMessage getAppAttributes(NotificationControlMessage message) {
        final MessageWriter messageWriter = new MessageWriter();
        messageWriter.writeByte(NotificationCommand.GET_APP_ATTRIBUTES.code);
        messageWriter.writeBytes(message.getAppIdentifier().getBytes(StandardCharsets.UTF_8));
        messageWriter.writeByte(0);
        for (AppAttribute appAttribute : message.getAppAttributes()) {
            messageWriter.writeByte(appAttribute.code);
            switch (appAttribute) {
                case APP_NAME -> {
                    final byte[] sourceNameBytes = StringUtils.firstNonBlank(
                            NotificationUtils.getApplicationLabel(GBApplication.getContext(), message.getAppIdentifier()),
                            message.getAppIdentifier(),
                            "Unknown"
                    ).getBytes(StandardCharsets.UTF_8);
                    messageWriter.writeShort(sourceNameBytes.length);
                    messageWriter.writeBytes(sourceNameBytes);
                }
                default -> {
                    LOG.error("Unknow app attribute {}", appAttribute);
                    return null;
                }
            }
        }
        NotificationFragment notificationFragment = new NotificationFragment(messageWriter.getBytes());
        return upload.setCurrentlyUploading(notificationFragment);
    }

    /**
     * Sets whether notifications are sent, without this being a subscription by the watch. Does not
     * release notifications held back while (re)connecting.
     */
    public synchronized void setEnabled(boolean enable) {
        this.enabled = enable;
    }

    /**
     * Updates the subscription state as reported by the watch.
     * <p>
     * If the watch (re-)subscribes while notifications are held back after a (re)connection, they
     * are held back for its quiet phase longer ({@link #isInQuietPhase()}): right after it has
     * subscribed, the watch shows notifications without alerting. They are released by
     * {@link #onSubscriptionTimeout()} once the quiet phase is over.
     *
     * @return the held back deletions to send now, if this enables the subscription while they are
     * still held back from an earlier connection without subscription
     */
    public synchronized List<NotificationUpdateMessage> onWatchSubscriptionChanged(boolean enable) {
        this.enabled = enable;
        this.watchSubscribed = enable;
        if (!enable) {
            if (awaitingConfirmation) {
                holdUnconfirmedNotificationsAgain();
            }
            if (awaitingSubscription) {
                subscriptionResetWhileAwaiting = true;
                resubscribedWhileAwaiting = false;
            }
            return Collections.emptyList();
        }
        if (awaitingConfirmation) {
            // the watch has kept its subscription, so what the fallback sent is shown
            stopAwaitingConfirmation();
        }
        if (awaitingSubscription) {
            resubscribedWhileAwaiting = true;
            return Collections.emptyList();
        }
        if (heldDeletions.isEmpty()) {
            return Collections.emptyList();
        }
        // only deletions are held back, which do not alert anyway
        return releaseHeldUpdates(false);
    }

    /**
     * The watch resets its subscription although the fallback has already sent the held back
     * notifications, relying on the watch having kept its subscription. They were not shown, so
     * they are held back again and sent again once the watch has re-subscribed and its quiet phase
     * is over. The caller marks
     * the subscription as being reset, so that they are all sent again on release.
     */
    private void holdUnconfirmedNotificationsAgain() {
        LOG.info("Watch resets its notification subscription after all, holding back the {} notifications and {} deletions sent in the meantime again",
                unconfirmedNotifications.size(), unconfirmedDeletions.size());
        for (final NotificationSpec notificationSpec : unconfirmedNotifications.values()) {
            heldNotifications.put(notificationSpec.getId(), notificationSpec);
            if (unconfirmedAdditions.contains(notificationSpec.getId())) {
                possiblyNotShown.add(notificationSpec.getId());
            }
        }
        // the deletions were lost as well, so the watch still shows the deleted notifications
        holdUnconfirmedDeletionsAgain(true);
        stopAwaitingConfirmation();
        awaitingSubscription = true;
    }

    /**
     * Holds back the deletions sent while awaiting confirmation again, as they may not have reached
     * the watch. Sending them again later is harmless.
     *
     * @param restoreInQueue whether the deleted notifications are put back into the queue, because
     *                       the deletions are known to be lost and the watch still shows them
     */
    private void holdUnconfirmedDeletionsAgain(final boolean restoreInQueue) {
        for (final Map.Entry<Integer, NotificationSpec> deletion : unconfirmedDeletions.entrySet()) {
            final NotificationSpec deleted = deletion.getValue();
            if (restoreInQueue && deleted != null && findInQueue(deletion.getKey()) == null) {
                notificationSpecQueue.offer(deleted);
                limitQueueSize();
            }
            holdDeletion(deletion.getKey(), deleted);
        }
    }

    private void stopAwaitingConfirmation() {
        awaitingConfirmation = false;
        unconfirmedNotifications.clear();
        unconfirmedAdditions.clear();
        unconfirmedDeletions.clear();
    }

    /**
     * @return whether notifications are held back until the watch has re-subscribed, and the watch
     * has already disabled its subscription in the meantime, i.e. it is resetting the subscription
     * and will most likely enable it again
     */
    public synchronized boolean isSubscriptionBeingReset() {
        return awaitingSubscription && subscriptionResetWhileAwaiting && !resubscribedWhileAwaiting;
    }

    /**
     * @return whether notifications are held back until the watch has (re-)subscribed, or until
     * its quiet phase after it has (re-)subscribed is over
     */
    public synchronized boolean isAwaitingSubscription() {
        return awaitingSubscription;
    }

    private String holdBackReason() {
        return resubscribedWhileAwaiting
                ? "Watch is in its quiet phase after subscribing to notifications"
                : "Watch has not re-subscribed to notifications yet";
    }

    /**
     * @return whether the watch has (re-)subscribed while notifications were held back, and they
     * are still held back for its quiet phase, in which it would show them without alerting
     */
    public synchronized boolean isInQuietPhase() {
        return awaitingSubscription && resubscribedWhileAwaiting;
    }

    /**
     * @return whether the fallback has sent the held back notifications without the watch having
     * reported its subscription on this connection, so they are sent again if the watch resets its
     * subscription after all
     */
    public synchronized boolean isAwaitingConfirmation() {
        return awaitingConfirmation;
    }

    /**
     * @return the notification sent to the watch with this id, or null if there is none
     */
    @Nullable
    private NotificationSpec findInQueue(final int id) {
        for (final NotificationSpec notificationSpec : notificationSpecQueue) {
            if (notificationSpec.getId() == id) {
                return notificationSpec;
            }
        }
        return null;
    }

    /**
     * Holds back notifications until the watch has (re-)subscribed and its quiet phase after
     * subscribing is over. To be called when a connection to the watch is being established.
     * <p>
     * Notifications still held back at this point are dropped: they are only passed to initialized
     * devices, so they belong to the previous connection and may be long outdated. This also covers
     * disconnections that never reached {@link #onDisconnected()}. Held back deletions are kept,
     * as are deletions that were sent while awaiting confirmation of the subscription.
     */
    public synchronized void startAwaitingSubscription() {
        dropHeldNotifications("New connection");
        holdUnconfirmedDeletionsAgain(false);
        stopAwaitingConfirmation();
        awaitingSubscription = true;
        subscriptionResetWhileAwaiting = false;
        resubscribedWhileAwaiting = false;
    }

    private void dropHeldNotifications(final String reason) {
        if (!heldNotifications.isEmpty()) {
            LOG.info("{}, dropping {} held back notifications", reason, heldNotifications.size());
            heldNotifications.clear();
        }
        if (subscriptionResetWhileAwaiting && !possiblyNotShown.isEmpty()) {
            // the watch has reset its subscription, so it does not know the notifications that
            // were sent as new notifications in the meantime
            notificationSpecQueue.removeIf(e -> possiblyNotShown.contains(e.getId()));
            heldDeletions.keySet().removeAll(possiblyNotShown);
        }
        sentWhileAwaiting.clear();
        possiblyNotShown.clear();
    }

    /**
     * To be called when the connection to the watch is lost. Held back notifications are dropped:
     * by the time the watch re-subscribes they may be long outdated (e.g. a call that has ended in
     * the meantime), and removals on the phone while disconnected never reach this handler. Held
     * back deletions are kept, as are deletions that were sent while awaiting confirmation of the
     * subscription: sending them later is harmless and still removes notifications that are
     * already on the watch.
     */
    public synchronized void onDisconnected() {
        dropHeldNotifications("Connection lost");
        holdUnconfirmedDeletionsAgain(false);
        stopAwaitingConfirmation();
        resubscribedWhileAwaiting = false;
    }

    /**
     * To be called when the quiet phase after the watch has (re-)subscribed is over
     * ({@link #isInQuietPhase()}): the held back notifications are sent, now alerting as usual.
     * <p>
     * Otherwise, a fallback for watches that do not renew their subscription after reconnecting. To
     * be called when the watch has not (re-)subscribed in time, and again when it has not reset its
     * subscription in time after the held back notifications were sent ({@link #isAwaitingConfirmation()}).
     * <p>
     * If the watch was subscribed on the previous connection and has not reported anything since,
     * it most likely kept its subscription: the held back notifications are sent, but remembered
     * in case the watch resets its subscription after all, e.g. because it was busy syncing.
     * Otherwise held back notifications are dropped, but held back deletions are kept until the
     * watch subscribes again, as the notifications they remove may still be on the watch.
     *
     * @return the held back notification updates to send now
     */
    public synchronized List<NotificationUpdateMessage> onSubscriptionTimeout() {
        if (awaitingConfirmation) {
            LOG.debug("Watch did not reset its notification subscription, it has kept it");
            stopAwaitingConfirmation();
            return Collections.emptyList();
        }
        if (!awaitingSubscription) {
            return Collections.emptyList();
        }
        awaitingSubscription = false;
        if (resubscribedWhileAwaiting) {
            resubscribedWhileAwaiting = false;
            // Notifications sent right away were only not shown if the watch has reset its
            // subscription in the meantime. Otherwise it has kept its subscription and already
            // shows them.
            return releaseHeldUpdates(subscriptionResetWhileAwaiting);
        }
        // the preference may have enabled notifications, but only the watch's own subscription
        // shows that it will display them (watchSubscribed implies enabled)
        if (!watchSubscribed) {
            dropHeldNotifications("Watch did not subscribe to notifications");
            subscriptionResetWhileAwaiting = false;
            return Collections.emptyList();
        }
        LOG.info("Watch did not re-subscribe to notifications in time, sending {} held back notifications and {} deletions anyway",
                heldNotifications.size(), heldDeletions.size());
        // Includes notifications sent right away, which are sent again if the watch resets its
        // subscription after all. Determined before the release, which adds them to the queue.
        for (final NotificationSpec notificationSpec : heldNotifications.values()) {
            final int id = notificationSpec.getId();
            if (possiblyNotShown.contains(id) || findInQueue(id) == null) {
                unconfirmedAdditions.add(id);
            }
        }
        unconfirmedNotifications.putAll(heldNotifications);
        unconfirmedDeletions.putAll(heldDeletions);
        // if the watch has kept its subscription, notifications sent right away are already shown
        final List<NotificationUpdateMessage> updates = releaseHeldUpdates(false);
        awaitingConfirmation = true;
        return updates;
    }

    /**
     * @param subscriptionWasReset whether the watch has reset its subscription while it was
     *                             awaited, so it has not shown anything sent in the meantime. If
     *                             so, notifications sent right away are sent again: as new
     *                             notifications if they were sent as such ({@link #possiblyNotShown}),
     *                             otherwise as modifications. If not, they are skipped.
     */
    private List<NotificationUpdateMessage> releaseHeldUpdates(final boolean subscriptionWasReset) {
        // Only called once notifications are enabled and no longer held back, and not while awaiting
        // confirmation, so the updates are built directly instead of via onDeleteNotification() and
        // onNotification(), which would also modify heldDeletions while it is iterated.
        final List<NotificationUpdateMessage> updates = new ArrayList<>();
        for (final Map.Entry<Integer, NotificationSpec> deletion : heldDeletions.entrySet()) {
            updates.add(buildDeleteUpdate(deletion.getKey(), deletion.getValue()));
        }
        for (final NotificationSpec notificationSpec : heldNotifications.values()) {
            final int id = notificationSpec.getId();
            if (!subscriptionWasReset && sentWhileAwaiting.contains(id)) {
                continue;
            }
            if (subscriptionWasReset && possiblyNotShown.contains(id)) {
                // not shown by the watch, so send it as a new notification rather than a modification
                notificationSpecQueue.removeIf(e -> e.getId() == id);
            }
            updates.add(buildNotificationUpdate(notificationSpec));
        }
        if (!updates.isEmpty()) {
            LOG.info("Releasing {} held back notification updates", updates.size());
        }
        heldDeletions.clear();
        heldNotifications.clear();
        sentWhileAwaiting.clear();
        possiblyNotShown.clear();
        subscriptionResetWhileAwaiting = false;
        return updates;
    }

    public enum NotificationCommand { //was AncsCommand
        GET_NOTIFICATION_ATTRIBUTES(0),
        GET_APP_ATTRIBUTES(1), //unknown/untested
        PERFORM_LEGACY_NOTIFICATION_ACTION(2),
        PERFORM_NOTIFICATION_ACTION(128);

        public final int code;

        NotificationCommand(int code) {
            this.code = code;
        }

        public static NotificationCommand fromCode(int code) {
            for (NotificationCommand value : values()) {
                if (value.code == code)
                    return value;
            }
            throw new IllegalArgumentException("Unknown notification command " + code);
        }
    }

    public enum LegacyNotificationAction { //was AncsAction
        ACCEPT,
        REFUSE

    }

    public enum AppAttribute {
        APP_NAME(0),
        ;

        public final int code;

        AppAttribute(final int code) {
            this.code = code;
        }

        public static AppAttribute getByCode(final int code) {
            for (AppAttribute value : AppAttribute.values()) {
                if (value.code == code)
                    return value;
            }
            return null;
        }
    }

    public enum NotificationAttribute { //was AncsAttribute
        APP_IDENTIFIER(0),
        TITLE(1, true),
        SUBTITLE(2, true),
        MESSAGE(3, true),
        MESSAGE_SIZE(4),
        DATE(5),
        //        POSITIVE_ACTION_LABEL(6), //needed only for legacy notification actions
        NEGATIVE_ACTION_LABEL(7), //needed only for legacy notification actions
        // Garmin extensions
//        PHONE_NUMBER(126, true),
        ACTIONS(127, false, true),
        ATTACHMENTS(128),
        ;
        private static final SparseArray<NotificationAttribute> valueByCode;

        static {
            final NotificationAttribute[] values = values();
            valueByCode = new SparseArray<>(values.length);
            for (NotificationAttribute value : values) {
                valueByCode.append(value.code, value);
            }
        }

        public final int code;
        public final boolean hasLengthParam;
        public final boolean hasAdditionalParams;

        NotificationAttribute(int code) {
            this(code, false, false);
        }

        NotificationAttribute(int code, boolean hasLengthParam) {
            this(code, hasLengthParam, false);
        }

        NotificationAttribute(int code, boolean hasLengthParam, boolean hasAdditionalParams) {
            this.code = code;
            this.hasLengthParam = hasLengthParam;
            this.hasAdditionalParams = hasAdditionalParams;
        }

        public static NotificationAttribute getByCode(int code) {
            return valueByCode.get(code);
        }

        public byte[] getNotificationSpecAttribute(NotificationSpec notificationSpec, int maxLength) {
            String toReturn = "";
            switch (this) {
                case DATE:
                    final long notificationTimestamp = notificationSpec.getWhen() == 0 ? System.currentTimeMillis() : notificationSpec.getWhen();
                    toReturn = NOTIFICATION_DATE_FORMAT.format(new Date(notificationTimestamp));
                    break;
                case TITLE:
                    if (NotificationType.GENERIC_SMS.equals(notificationSpec.getType()))
                        toReturn = StringUtils.firstNonBlank(notificationSpec.getSender(), notificationSpec.getPhoneNumber(), notificationSpec.getTitle(), "-");
                    else
                        toReturn = notificationSpec.getTitle() == null ? "" : notificationSpec.getTitle();
                    break;
                case SUBTITLE:
                    toReturn = notificationSpec.getSubject() == null ? "" : notificationSpec.getSubject();
                    break;
                case APP_IDENTIFIER:
                    toReturn = notificationSpec.getSourceAppId() == null ? "" : notificationSpec.getSourceAppId();
                    break;
                case MESSAGE:
                    toReturn = notificationSpec.getBody() == null ? "" : notificationSpec.getBody();
                    break;
                case MESSAGE_SIZE:
                    toReturn = Integer.toString(notificationSpec.getBody() == null ? "".length() : notificationSpec.getBody().length());
                    break;
                case ACTIONS:
                    toReturn = encodeNotificationActionsString(notificationSpec);
                    break;
                case ATTACHMENTS:
                    LOG.debug("Notification attachments requested for notification id {}", notificationSpec.getId());
                    toReturn = "1"; // the number of attachments
                    break;
            }
            if (maxLength == 0)
                return toReturn.getBytes(StandardCharsets.UTF_8);
            return toReturn.substring(0, Math.min(toReturn.length(), maxLength)).getBytes(StandardCharsets.UTF_8);
        }

        private String encodeNotificationActionsString(NotificationSpec notificationSpec) {

            final List<byte[]> garminActions = new ArrayList<>();
            if (notificationSpec.getType().equals(NotificationType.GENERIC_PHONE)) {
                garminActions.add(encodeNotificationAction(NotificationAction.REPLY_INCOMING_CALL, " ")); //text is not shown on watch
                garminActions.add(encodeNotificationAction(NotificationAction.REJECT_INCOMING_CALL, " ")); //text is not shown on watch
                garminActions.add(encodeNotificationAction(NotificationAction.ACCEPT_INCOMING_CALL, " ")); //text is not shown on watch
            }
            if (null != notificationSpec.getAttachedActions()) {
                int customActionsIdx = 1;

                for (NotificationSpec.Action action : notificationSpec.getAttachedActions()) {
                    switch (action.getType()) {
                        case NotificationSpec.Action.TYPE_WEARABLE_REPLY:
                        case NotificationSpec.Action.TYPE_CUSTOM_REPLY:
                        case NotificationSpec.Action.TYPE_SYNTHETIC_REPLY_PHONENR:
                            garminActions.add(encodeNotificationAction(NotificationAction.REPLY_MESSAGES, action.getTitle()));
                            break;
                        case NotificationSpec.Action.TYPE_SYNTHETIC_DISMISS:
                            garminActions.add(encodeNotificationAction(NotificationAction.DISMISS_NOTIFICATION, action.getTitle()));
                            break;
                        case NotificationSpec.Action.TYPE_SYNTHETIC_MUTE:
                            garminActions.add(encodeNotificationAction(NotificationAction.BLOCK_APPLICATION, action.getTitle()));
                            break;
                        case NotificationSpec.Action.TYPE_WEARABLE_SIMPLE:
                        case NotificationSpec.Action.TYPE_CUSTOM_SIMPLE:
                            if (customActionsIdx <= 5) {
                                garminActions.add(encodeNotificationAction(NotificationAction.valueOf("CUSTOM_ACTION_" + customActionsIdx), action.getTitle()));
                            } else {
                                LOG.error("Too many custom actions!");
                            }
                            customActionsIdx++;
                            break;
                    }
//                    LOG.info("Notification has action {} with title {}", action.type, action.title);
                }
            }

            if (garminActions.isEmpty())
                return new String(new byte[]{0x00, 0x00, 0x00, 0x00});

            try (ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream()) {
                byteArrayOutputStream.write(garminActions.size());
                for (byte[] item : garminActions) {
                    byteArrayOutputStream.write(item);
                }
                return byteArrayOutputStream.toString();
            } catch (IOException e) {
                throw new RuntimeException("this should never happen", e);
            }

        }

        private byte[] encodeNotificationAction(NotificationAction notificationAction, String description) {
            final ByteBuffer action = ByteBuffer.allocate(3 + description.getBytes(StandardCharsets.UTF_8).length);
            action.put((byte) notificationAction.code);
            if (null == notificationAction.notificationActionIconPosition)
                action.put((byte) 0x00);
            else
                action.put((byte) EnumUtils.generateBitVector(NotificationActionIconPosition.class, notificationAction.notificationActionIconPosition));
            action.put((byte) description.getBytes(StandardCharsets.UTF_8).length);
            action.put(description.getBytes());
            return action.array();
        }
    }

    public enum NotificationAction {
        CUSTOM_ACTION_1(1, null),
        CUSTOM_ACTION_2(2, null),
        CUSTOM_ACTION_3(3, null),
        CUSTOM_ACTION_4(4, null),
        CUSTOM_ACTION_5(5, null),
        REPLY_INCOMING_CALL(94, NotificationActionIconPosition.BOTTOM),
        REPLY_MESSAGES(95, NotificationActionIconPosition.BOTTOM),
        ACCEPT_INCOMING_CALL(96, NotificationActionIconPosition.RIGHT),
        REJECT_INCOMING_CALL(97, NotificationActionIconPosition.LEFT),
        DISMISS_NOTIFICATION(98, NotificationActionIconPosition.LEFT),
        BLOCK_APPLICATION(99, null),
        ;

        private final int code;
        private final NotificationActionIconPosition notificationActionIconPosition;

        NotificationAction(int code, NotificationActionIconPosition notificationActionIconPosition) {
            this.code = code;
            this.notificationActionIconPosition = notificationActionIconPosition;
        }

        public static NotificationAction fromCode(final int code) {
            for (final NotificationAction notificationAction : NotificationAction.values()) {
                if (notificationAction.code == code) {
                    return notificationAction;
                }
            }
            throw new IllegalArgumentException("Unknown notification action code " + code);
        }

    }

    enum NotificationActionIconPosition { //educated guesses based on the icons' positions on vívomove style
        BOTTOM, //or is it reply?
        RIGHT, //or is it accept?
        LEFT, //or is it dismiss/refuse?
    }

    public static class Upload {

        private NotificationFragment currentlyUploading;

        public NotificationDataMessage setCurrentlyUploading(NotificationFragment currentlyUploading) {
            this.currentlyUploading = currentlyUploading;
            return currentlyUploading.take();
        }

        private GFDIMessage processUploadProgress(NotificationDataStatusMessage notificationDataStatusMessage) {
            if (null == currentlyUploading) {
                LOG.warn("Received Upload Progress but we are not sending any notification");
                return null;
            }
            if (!currentlyUploading.dataHolder.hasRemaining()) {
                this.currentlyUploading = null;
                LOG.info("SENT ALL");

                return new NotificationDataStatusMessage(GFDIMessage.GarminMessage.NOTIFICATION_DATA, GFDIMessage.Status.ACK, NotificationDataStatusMessage.TransferStatus.OK);
            } else {
                if (notificationDataStatusMessage.canProceed()) {
                    LOG.info("SENDING NEXT CHUNK!!!");
                    return currentlyUploading.take();
                } else {
                    LOG.warn("Cannot proceed with upload"); //TODO: send the correct status message
                    this.currentlyUploading = null;
                }

            }
            return null;
        }

    }

    public static class NotificationFragment {
        private final int dataSize;
        private final ByteBuffer dataHolder;
        private final int maxBlockSize = 300;
        private int runningCrc;

        NotificationFragment(byte[] contents) {
            this.dataHolder = ByteBuffer.wrap(contents);
            this.dataSize = contents.length;
            this.dataHolder.flip();
            this.dataHolder.compact();
            this.setRunningCrc(0);
        }

        public int getDataSize() {
            return dataSize;
        }

        private int getMaxBlockSize() {
            return maxBlockSize;
        }

        private NotificationDataMessage take() {
            final int currentOffset = this.dataHolder.position();
            final byte[] chunk = new byte[Math.min(this.dataHolder.remaining(), getMaxBlockSize())];
            this.dataHolder.get(chunk);
            setRunningCrc(ChecksumCalculator.computeCrc(getRunningCrc(), chunk, 0, chunk.length));
            return new NotificationDataMessage(chunk, getDataSize(), currentOffset, getRunningCrc());
        }

        private int getRunningCrc() {
            return runningCrc;
        }

        private void setRunningCrc(int runningCrc) {
            this.runningCrc = runningCrc;
        }
    }
}
