/*  Copyright (C) 2015-2024 abettenburg, Andreas Böhler, Andreas Shimokawa,
    AndrewBedscastle, Arjan Schrijver, Carsten Pfeiffer, Daniel Dakhno, Daniele
    Gobbetti, Davis Mosenkovs, Dmitriy Bogdanov, Dmitry Markin, Frank Slezak,
    gnufella, Gordon Williams, Hasan Ammar, José Rebelo, Julien Pivotto,
    Kevin Richter, mamucho, Matthieu Baerts, mvn23, Normano64, Petr Kadlec,
    Petr Vaněk, Steffen Liebergeld, Taavi Eomäe, theghostofheathledger, t-m-w,
    veecue, Zhong Jianxin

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

import android.annotation.SuppressLint;
import android.app.ActivityOptions;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.os.Process;
import android.os.UserHandle;
import android.provider.MediaStore;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.core.app.NotificationCompat;
import androidx.core.app.RemoteInput;
import androidx.core.content.ContextCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.GoogleMapsNotificationHandler;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.NotificationTracker;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.CompiledNotificationAppConfig;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppConfig;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppRepository;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppRules;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppSendState;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationSettings;
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationText;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.AppNotificationType;
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec;
import nodomain.freeyourgadget.gadgetbridge.model.MusicSpec;
import nodomain.freeyourgadget.gadgetbridge.model.MusicStateSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationType;
import nodomain.freeyourgadget.gadgetbridge.service.DeviceCommunicationService;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;
import nodomain.freeyourgadget.gadgetbridge.util.LimitedQueue;
import nodomain.freeyourgadget.gadgetbridge.util.MediaManager;
import nodomain.freeyourgadget.gadgetbridge.util.NotificationUtils;
import nodomain.freeyourgadget.gadgetbridge.util.Prefs;

public class NotificationListener extends NotificationListenerService {

    private static final Logger LOG = LoggerFactory.getLogger(NotificationListener.class);

    public static final String ACTION_DISMISS
            = "nodomain.freeyourgadget.gadgetbridge.notificationlistener.action.dismiss";
    public static final String ACTION_DISMISS_ALL
            = "nodomain.freeyourgadget.gadgetbridge.notificationlistener.action.dismiss_all";
    public static final String ACTION_OPEN
            = "nodomain.freeyourgadget.gadgetbridge.notificationlistener.action.open";
    public static final String ACTION_MUTE
            = "nodomain.freeyourgadget.gadgetbridge.notificationlistener.action.mute";
    public static final String ACTION_REPLY
            = "nodomain.freeyourgadget.gadgetbridge.notificationlistener.action.reply";

    /// Which notification was forwarded under which id, see {@link NotificationTracker}
    private static final NotificationTracker tracker = NotificationTracker.INSTANCE;

    private final LimitedQueue<Integer, NotificationAction> mActionLookup = new LimitedQueue<>(128);
    private long lastPictureNotificationTime = 0;

    private final HashMap<String, Long> notificationBurstPrevention = new HashMap<>();
    private final HashMap<String, Long> notificationOldRepeatPrevention = new HashMap<>();

    private static final Set<String> GROUP_SUMMARY_WHITELIST = new HashSet<>() {{
        add("com.microsoft.office.lync15");
        add("com.skype.raider");
        add("mikado.bizcalpro");
    }};

    private static final Set<String> PHONE_CALL_APPS = new HashSet<>() {{
        add("com.android.dialer");
        add("com.android.incallui");
        add("com.asus.asusincallui");
        add("com.google.android.dialer");
        add("com.samsung.android.incallui");
        add("org.fossify.phone");
    }};

    public static final Set<String> SMS_APPS = new HashSet<>() {{
        add("com.android.messaging");
        add("com.android.mms");
        add("com.goodwy.smsmessenger");
        add("com.google.android.apps.messaging");
        add("com.moez.QKSMS");
        add("com.simplemobiletools.smsmessenger");
        add("com.sonyericsson.conversations");
        add("dev.octoshrimpy.quik");
        add("org.fossify.messages");
        add("org.smssecure.smssecure");
    }};

    private static final Set<String> NOTI_USE_TITLE_APPS = new HashSet<>() {{
        add("com.whatsapp");
        add("org.thoughtcrime.securesms");
    }};

    public static final ArrayList<String> notificationStack = new ArrayList<>();

    private static final Set<String> supportedPictureMimeTypes = new HashSet<>() {{
        add("image/"); //for im.vector.app
        add("image/jpeg");
        add("image/png");
        add("image/gif");
        add("image/bmp");
        add("image/webp");
    }};

    private File notificationPictureCacheDirectory;

    private long activeCallPostTime;
    private int mLastCallCommand = CallSpec.CALL_UNDEFINED;

    private final Handler mHandler = new Handler();
    private Runnable mSetMusicInfoRunnable = null;
    private Runnable mSetMusicStateRunnable = null;

    private boolean isDreaming = false;

    private final GoogleMapsNotificationHandler googleMapsNotificationHandler = new GoogleMapsNotificationHandler();

    private final BroadcastReceiver mExportedReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(final Context context, final Intent intent) {
            final String action = intent.getAction();
            if (action == null) {
                LOG.warn("Got intent without action");
                return;
            }

            LOG.debug("Got action: {}", action);

            switch (action) {
                case Intent.ACTION_DREAMING_STARTED -> isDreaming = true;
                case Intent.ACTION_DREAMING_STOPPED -> isDreaming = false;
                default -> LOG.warn("Unknown action: {}", action);
            }
        }
    };

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {

        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (action == null) {
                LOG.warn("no action");
                return;
            }

            int handle = (int) intent.getLongExtra("handle", -1);
            switch (action) {
                case GBApplication.ACTION_QUIT:
                    stopSelf();
                    break;

                case ACTION_OPEN: {
                    final String key = tracker.keyFor(handle);
                    if (key == null) {
                        LOG.info("could not look up handle for open action");
                        break;
                    }

                    final StatusBarNotification[] sbns = NotificationListener.this.getActiveNotifications();
                    if (sbns == null) {
                        LOG.warn("Could not get the active notifications for open action");
                        break;
                    }
                    for (StatusBarNotification sbn : sbns) {
                        if (key.equals(sbn.getKey())) {
                            try {
                                PendingIntent pi = sbn.getNotification().contentIntent;
                                if (pi != null) {
                                    sendAllowingBackgroundActivityStart(pi);
                                }
                            } catch (final PendingIntent.CanceledException e) {
                                LOG.error("Failed to open notification {}", sbn.getId());
                            }
                        }
                    }
                    break;
                }
                case ACTION_MUTE:
                    String packageName = tracker.packageFor(handle);
                    if (packageName == null) {
                        LOG.info("could not look up handle for mute action");
                        break;
                    }
                    LOG.info("going to mute {}", packageName);
                    new Thread(() -> muteApp(packageName), "gb-notification-mute").start();
                    break;
                case ACTION_DISMISS: {
                    final String key = tracker.keyFor(handle);
                    if (key == null) {
                        LOG.info("could not look up handle for dismiss action");
                        break;
                    }
                    NotificationListener.this.cancelNotification(key);
                    break;
                }
                case ACTION_DISMISS_ALL:
                    NotificationListener.this.cancelAllNotifications();
                    break;
                case ACTION_REPLY:
                    NotificationAction wearableAction = mActionLookup.lookup(handle);
                    String reply = intent.getStringExtra("reply");
                    if (wearableAction != null) {
                        PendingIntent actionIntent = wearableAction.getIntent();
                        if (actionIntent == null) {
                            LOG.warn("Action intent is null");
                            break;
                        }

                        final RemoteInput remoteInput = wearableAction.getRemoteInput();

                        try {
                            LOG.info("Will send exec intent to remote application");

                            if (remoteInput != null) {
                                final Intent localIntent = new Intent();
                                localIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                final Bundle extras = new Bundle();
                                extras.putCharSequence(remoteInput.getResultKey(), reply);
                                RemoteInput.addResultsToIntent(new RemoteInput[]{remoteInput}, localIntent, extras);
                                actionIntent.send(context, 0, localIntent);
                            } else {
                                sendAllowingBackgroundActivityStart(actionIntent);
                            }
                            mActionLookup.remove(handle);
                        } catch (final PendingIntent.CanceledException e) {
                            LOG.warn("replyToLastNotification error", e);
                        }
                    } else {
                        LOG.warn("Received ACTION_REPLY for handle {}, but cannot find the corresponding wearableAction", handle);
                    }
                    break;
            }
        }
    };

    /// Send a PendingIntent, granting it our background activity start privileges, which
    /// Android 14 and later require to start an activity from the background
    private static void sendAllowingBackgroundActivityStart(final PendingIntent pendingIntent)
            throws PendingIntent.CanceledException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            final ActivityOptions activityOptions = ActivityOptions.makeBasic();
            final Bundle bundle = activityOptions.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    .toBundle();
            pendingIntent.send(bundle);
        } else {
            pendingIntent.send();
        }
    }

    private static void muteApp(final String packageName) {
        NotificationAppRepository.INSTANCE.update(packageName, (final NotificationAppConfig config) -> config.copy(
                config.getPackageName(),
                NotificationAppSendState.NEVER,
                config.getPebbleState(),
                config.getFilter(),
                config.getReplacements(),
                config.getOverrides(),
                config.getForwardLocalOnly()
        ));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        IntentFilter filterLocal = new IntentFilter();
        filterLocal.addAction(GBApplication.ACTION_QUIT);
        filterLocal.addAction(ACTION_OPEN);
        filterLocal.addAction(ACTION_DISMISS);
        filterLocal.addAction(ACTION_DISMISS_ALL);
        filterLocal.addAction(ACTION_MUTE);
        filterLocal.addAction(ACTION_REPLY);
        //noinspection deprecation
        LocalBroadcastManager.getInstance(this).registerReceiver(mReceiver, filterLocal);

        final IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_DREAMING_STARTED);
        filter.addAction(Intent.ACTION_DREAMING_STOPPED);
        ContextCompat.registerReceiver(this, mExportedReceiver, filter, ContextCompat.RECEIVER_EXPORTED);

        createNotificationPictureCacheDirectory();
        cleanUpNotificationPictureProvider();
    }

    @Override
    public void onDestroy() {
        //noinspection deprecation
        LocalBroadcastManager.getInstance(this).unregisterReceiver(mReceiver);
        unregisterReceiver(mExportedReceiver);
        notificationStack.clear();
        cleanUpNotificationPictureProvider();
        super.onDestroy();
    }

    /// Catches up on the removals missed while the listener was not connected, and remembers the
    /// notifications that are active already, so a re-post of one is not forwarded as a new one
    @Override
    public void onListenerConnected() {
        super.onListenerConnected();

        final StatusBarNotification[] activeNotifications;
        try {
            activeNotifications = getActiveNotifications();
        } catch (final RuntimeException e) {
            LOG.warn("Failed to get the active notifications", e);
            return;
        }
        if (activeNotifications == null) {
            LOG.warn("Could not get the active notifications");
            return;
        }

        final Set<String> activeKeys = new HashSet<>();
        for (final StatusBarNotification sbn : activeNotifications) {
            activeKeys.add(sbn.getKey());
        }
        final List<Integer> removedIds = tracker.reconcile(activeKeys);
        if (!removedIds.isEmpty()) {
            LOG.info("Notifications {} were removed while the listener was not connected", removedIds);
            onForwardedNotificationsRemoved(removedIds);
        }

        for (final StatusBarNotification sbn : activeNotifications) {
            try {
                final Notification notification = sbn.getNotification();
                tracker.markKnown(sbn.getKey(), fingerprintOf(notification, notificationHasPicture(notification)));
            } catch (final RuntimeException e) {
                // e.g. extras another app put in that cannot be unparcelled; forwarded when re-posted
                LOG.warn("Failed to remember notification {}", sbn.getKey(), e);
            }
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        onNotificationPosted(sbn, null);
    }

    @SuppressLint("ThreadConstraint")
    @Override
    public void onNotificationPosted(StatusBarNotification sbn, RankingMap rankingMap) {
        logNotification(sbn, true);

        notificationStack.remove(sbn.getPackageName());
        notificationStack.add(sbn.getPackageName());

        if (isServiceNotRunningAndShouldIgnoreNotifications()) return;

        final GBPrefs prefs = GBApplication.getPrefs();
        final CompiledNotificationAppConfig appConfig = NotificationAppRepository.INSTANCE.get(sbn.getPackageName());
        final NotificationSettings settings = NotificationAppRules.INSTANCE.resolveSettings(
            appConfig,
            NotificationSettings.Companion.fromPrefs(prefs)
        );

        if (isOutsideNotificationTimes(prefs, settings)) {
            return;
        }

        final boolean ignoreWorkProfile = prefs.getBoolean("notifications_ignore_work_profile", false);
        if (ignoreWorkProfile && isWorkProfile(sbn)) {
            LOG.debug("Ignoring notification from work profile");
            return;
        }

        final boolean mediaIgnoresAppList = prefs.getBoolean("notification_media_ignores_application_list", false);

        // If media notifications ignore app list, check them before
        if (mediaIgnoresAppList && handleMediaSessionNotification(sbn)) return;

        if (shouldIgnoreSource(sbn, appConfig)) return;

        /* Check for navigation notifications and ignore if we're handling them */
        if (googleMapsNotificationHandler.handle(getApplicationContext(), sbn)) return;

        // If media notifications do NOT ignore app list, check them after
        if (!mediaIgnoresAppList && handleMediaSessionNotification(sbn)) return;

        int dndSuppressed = 0;
        if (rankingMap != null) {
            // Handle priority notifications for Do Not Disturb
            Ranking ranking = new Ranking();
            if (rankingMap.getRanking(sbn.getKey(), ranking)) {
                if (!ranking.matchesInterruptionFilter()) dndSuppressed = 1;
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                // Digital Wellbeing app pause and similar restrictions can suppress notifications
                // changing the interruption filter, but the app will be marked as suspended
                if (ranking.isSuspended()) {
                    LOG.debug("Ignoring notification - app is suspended");
                    return;
                }

                // If importance is none, it should also not even show up
                if (ranking.getImportance() == NotificationManager.IMPORTANCE_NONE) {
                    LOG.debug("Ignoring notification - importance is NONE");
                    return;
                }
            }
        }

        if (prefs.getBoolean("notification_filter", false) && dndSuppressed == 1) {
            LOG.debug("Ignoring notification because of do not disturb");
            return;
        }

        if (isVoipCallNotification(sbn, prefs)) {
            handleCallNotification(sbn);
            return;
        }

        final boolean hasPicture = notificationHasPicture(sbn.getNotification());

        if (shouldIgnoreNotification(sbn, hasPicture, settings, appConfig)) {
            if (!"com.sec.android.app.clockpackage".equals(sbn.getPackageName())) {  // workaround to allow phone alarm notification
                LOG.info("Ignoring notification: {}", sbn.getPackageName());          // need to fix
                return;
            }
        }

        String source = sbn.getPackageName();
        Notification notification = sbn.getNotification();

        Long notificationOldRepeatPreventionValue = notificationOldRepeatPrevention.get(source);
        if (notificationOldRepeatPreventionValue != null
                && notification.when <= notificationOldRepeatPreventionValue
                && !shouldIgnoreRepeatPrevention(sbn)
        ) {
            if (!hasPicture || notification.when <= lastPictureNotificationTime) {
                LOG.info("NOT processing notification, already sent newer notifications from this source.");
                return;
            } else {
                LOG.info("Allowing repeat notification, it has a picture now");
            }
        }

        // Ignore too frequent notifications, according to user preference
        final int notificationsTimeoutSeconds = prefs.getInt("notifications_timeout", 0);
        long curTime = System.nanoTime();
        Long notificationBurstPreventionValue = notificationBurstPrevention.get(source);

        // If this notification contains a picture, and we did not yet send a picture inside the timeout interval,
        // we should still send it (eg. notification updates)
        final boolean newPicture = hasPicture &&
                notification.when - lastPictureNotificationTime > TimeUnit.SECONDS.toMillis(notificationsTimeoutSeconds);

        if (notificationBurstPreventionValue != null) {
            long diff = curTime - notificationBurstPreventionValue;
            if (diff < TimeUnit.SECONDS.toNanos(notificationsTimeoutSeconds)) {
                if (!newPicture) {
                    LOG.info("Ignoring frequent notification, last one was {} ms ago", TimeUnit.NANOSECONDS.toMillis(diff));
                    return;
                } else {
                    LOG.info("Allowing frequent notification, last one was {} ms ago", TimeUnit.NANOSECONDS.toMillis(diff));
                }
            }
        }

        final String key = sbn.getKey();
        final int fingerprint = fingerprintOf(notification, hasPicture);
        if (tracker.isUnchanged(key, fingerprint)) {
            LOG.info("Not forwarding notification from {}, its content did not change", source);
            return;
        }

        // An update of a forwarded notification keeps its id, so devices can update it in place
        final Integer forwardedId = tracker.idFor(key);
        NotificationSpec notificationSpec = new NotificationSpec(forwardedId != null ? forwardedId : -1, notification.when);
        notificationSpec.setKey(key);

        // determinate Source App Name ("Label")
        String name = NotificationUtils.getApplicationLabel(this, source);
        if (name != null) {
            notificationSpec.setSourceName(name);
        }

        // Get the app ID that generated this notification. For now only used by pebble color, but may be more useful later.
        notificationSpec.setSourceAppId(source);

        populateNotificationIcon(notification, source, notificationSpec);

        notificationSpec.setType(AppNotificationType.getInstance().get(source));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationSpec.setChannelId(notification.getChannelId());
        }

        notificationSpec.setCategory(notification.category);

        //FIXME: some quirks lookup table would be the minor evil here
        if (source.startsWith("com.fsck.k9") || source.startsWith("net.thunderbird.android")) {
            if (NotificationCompat.isGroupSummary(notification)) {
                LOG.info("ignore K9/Thunderbird group summary");
                return;
            }
        }

        if (notificationSpec.getType() == null) {
            notificationSpec.setType(NotificationType.UNKNOWN);
        }

        LOG.info(
                "Processing notification {}{}, age: {}, source: {}, flags: {}",
                notificationSpec.getId(),
                forwardedId != null ? " (update)" : "",
                (System.currentTimeMillis() - notification.when),
                source,
                notification.flags
        );

        dissectNotificationTo(notification, notificationSpec, settings.getPreferLongText());

        final CompiledNotificationAppConfig allAppsConfig = NotificationAppRepository.INSTANCE.get(NotificationAppConfig.ALL_APPS);
        if (!NotificationAppRules.INSTANCE.passesFilters(allAppsConfig, appConfig, notificationSpec.getTitle(), notificationSpec.getBody())) {
            discardNotificationPicture(notificationSpec);
            return;
        }

        // ignore Gadgetbridge's very own notifications, except for those from the debug screen
        if (getApplicationContext().getPackageName().equals(source)) {
            if (!getApplicationContext().getString(R.string.test_notification).equals(notificationSpec.getTitle())) {
                discardNotificationPicture(notificationSpec);
                return;
            }
        }

        final NotificationText replacedText = NotificationAppRules.INSTANCE.applyReplacements(
                allAppsConfig,
                appConfig,
                notificationSpec.getTitle(),
                notificationSpec.getBody()
        );
        notificationSpec.setTitle(replacedText.getTitle());
        notificationSpec.setBody(replacedText.getBody());

        NotificationCompat.WearableExtender wearableExtender = new NotificationCompat.WearableExtender(notification);
        List<NotificationCompat.Action> wearableActions = wearableExtender.getActions();

        // Some apps such as Telegram send both a group + normal notifications, which would get sent in duplicate to the devices
        // Others only send the group summary, so they need to be whitelisted
        if (wearableActions.isEmpty() && NotificationCompat.isGroupSummary(notification)
                && !GROUP_SUMMARY_WHITELIST.contains(source)) { //this could cause #395 to come back
            LOG.info("Not forwarding notification, FLAG_GROUP_SUMMARY is set and no wearable action present. Notification flags: {}", notification.flags);
            discardNotificationPicture(notificationSpec);
            return;
        }

        // From here on, the notification is forwarded
        commitNotificationPicture(notificationSpec);

        notificationSpec.setAttachedActions(new ArrayList<>());
        notificationSpec.setDndSuppressed(dndSuppressed);

        // DISMISS action
        NotificationSpec.Action dismissAction = new NotificationSpec.Action();
        dismissAction.setTitle(getString(R.string.dismiss));
        dismissAction.setType(NotificationSpec.Action.TYPE_SYNTHETIC_DISMISS);
        notificationSpec.getAttachedActions().add(dismissAction);

        boolean hasWearableActions = false;
        for (NotificationCompat.Action act : wearableActions) {
            if (act != null) {
                NotificationSpec.Action wearableAction = new NotificationSpec.Action();
                wearableAction.setTitle(String.valueOf(act.getTitle()));
                final RemoteInput remoteInput;
                if (act.getRemoteInputs() != null && act.getRemoteInputs().length > 0) {
                    wearableAction.setType(NotificationSpec.Action.TYPE_WEARABLE_REPLY);
                    remoteInput = act.getRemoteInputs()[0];
                } else {
                    wearableAction.setType(NotificationSpec.Action.TYPE_WEARABLE_SIMPLE);
                    remoteInput = null;
                }
                notificationSpec.getAttachedActions().add(wearableAction);
                wearableAction.setHandle(((long) notificationSpec.getId() << 4) + notificationSpec.getAttachedActions().size());
                mActionLookup.put((int) wearableAction.getHandle(), new NotificationAction(act.getActionIntent(), remoteInput));
                LOG.debug("Found wearable action {}: {} - {}  {}", notificationSpec.getAttachedActions().size(), (int) wearableAction.getHandle(), act.getTitle(), sbn.getTag());
                hasWearableActions = true;
            }
        }

        if (!hasWearableActions && notification.actions != null) {
            // If no wearable actions are sent, fallback to normal custom actions
            for (final Notification.Action act : notification.actions) {
                final NotificationSpec.Action customAction = new NotificationSpec.Action();
                customAction.setTitle(String.valueOf(act.title));
                final RemoteInput remoteInput;
                if (act.getRemoteInputs() != null && act.getRemoteInputs().length > 0) {
                    customAction.setType(NotificationSpec.Action.TYPE_CUSTOM_REPLY);
                    android.app.RemoteInput ri = act.getRemoteInputs()[0];
                    // FIXME this is not very clean
                    remoteInput = new RemoteInput.Builder(ri.getResultKey())
                            .setLabel(ri.getLabel())
                            .setChoices(ri.getChoices())
                            .setAllowFreeFormInput(ri.getAllowFreeFormInput())
                            .addExtras(ri.getExtras())
                            .build();
                } else {
                    customAction.setType(NotificationSpec.Action.TYPE_CUSTOM_SIMPLE);
                    remoteInput = null;
                }
                notificationSpec.getAttachedActions().add(customAction);
                customAction.setHandle(((long) notificationSpec.getId() << 4) + notificationSpec.getAttachedActions().size());
                mActionLookup.put((int) customAction.getHandle(), new NotificationAction(act.actionIntent, remoteInput));
                LOG.info("Found custom action {}: {} - {}", notificationSpec.getAttachedActions().size(), (int) customAction.getHandle(), act.title);
            }
        }

        // OPEN action
        NotificationSpec.Action openAction = new NotificationSpec.Action();
        openAction.setTitle(getString(R.string._pebble_watch_open_on_phone));
        openAction.setType(NotificationSpec.Action.TYPE_SYNTHETIC_OPEN);
        notificationSpec.getAttachedActions().add(openAction);

        // MUTE action
        NotificationSpec.Action muteAction = new NotificationSpec.Action();
        muteAction.setTitle(getString(R.string._pebble_watch_mute));
        muteAction.setType(NotificationSpec.Action.TYPE_SYNTHETIC_MUTE);
        notificationSpec.getAttachedActions().add(muteAction);

        if (notificationSpec.getPicturePath() != null) {
            lastPictureNotificationTime = notificationSpec.getWhen();
        }

        notificationBurstPrevention.put(source, curTime);
        if (notification.when == 0) {
            LOG.info("This app might show old/duplicate notifications. notification.when is 0 for {}", source);
        } else if ((notification.when - System.currentTimeMillis()) > 30_000L) {
            // #4327 - Some apps such as outlook send reminder notifications in the future
            // If we add them to the oldRepeatPrevention, they never show up again
            LOG.info("This app might show old/duplicate notifications. notification.when is in the future for {}", source);
        } else {
            notificationOldRepeatPrevention.put(source, notification.when);
        }
        // for its removal, and for the DISMISS, OPEN and MUTE actions
        tracker.onForwarded(key, notificationSpec.getId(), source, fingerprint);
        // NOTE for future developers: this call goes to implementations of DeviceService.onNotification(NotificationSpec), like in GBDeviceService
        // this does NOT directly go to implementations of DeviceSupport.onNotification(NotificationSpec)!
        GBApplication.deviceService().onNotification(notificationSpec);
    }

    static boolean isOutsideNotificationTimes(final LocalTime now, final LocalTime start, final LocalTime end) {
        if (start.isBefore(end)) {
            // eg. 06:00 -> 22:00
            return now.isBefore(start) || now.isAfter(end);
        } else {
            // goes past midnight, eg. 22:00 -> 06:00
            return now.isBefore(start) && now.isAfter(end);
        }
    }

    private static boolean isOutsideNotificationTimes(final GBPrefs prefs, final NotificationSettings settings) {
        if (!settings.getBlockIfOutOfNotificationTimes()) {
            return false;
        }

        final LocalTime now = LocalTime.now();
        final LocalTime start = prefs.getNotificationTimesStart();
        final LocalTime end = prefs.getNotificationTimesEnd();
        final boolean shouldIgnore = isOutsideNotificationTimes(now, start, end);

        if (shouldIgnore) {
            LOG.debug("Ignoring notification outside of notification times {}/{}", start, end);
        }

        return shouldIgnore;
    }

    private void handleCallNotification(StatusBarNotification sbn) {
        String app = sbn.getPackageName();
        LOG.debug("got call from: {}", app);
        if (PHONE_CALL_APPS.contains(app)) {
            LOG.debug("Ignoring non-voip call");
            return;
        }

        // #5113 - Firefox incorrectly categorizes recording notifications as calls - ignore them
        if (app.equals("org.mozilla.firefox") ||
                app.equals("org.mozilla.firefox_beta") ||
                app.equals("org.mozilla.fenix") ||
                app.equals("org.mozilla.fennec_aurora") ||
                app.equals("org.mozilla.focus") ||
                app.equals("org.mozilla.fennec_fdroid")) {
            LOG.debug("Ignoring firefox call");
            return;
        }

        Notification noti = sbn.getNotification();
        dumpExtras(noti.extras);
        boolean callStarted = false;
        if (noti.actions != null && noti.actions.length > 0) {
            for (Notification.Action action : noti.actions) {
                LOG.info("Found call action: {}", action.title);
            }
            if (noti.actions.length == 1) {
                if (mLastCallCommand == CallSpec.CALL_INCOMING) {
                    LOG.info("There is only one call action and previous state was CALL_INCOMING, assuming call started");
                    callStarted = true;
                } else {
                    LOG.info("There is only one call action and previous state was not CALL_INCOMING, assuming outgoing call / duplicate notification and ignoring");
                    // FIXME: is there a way to detect transition CALL_OUTGOING -> CALL_START for more complete VoIP call state tracking?
                    return;
                }
            }
            /*try {
                LOG.info("Executing first action");
                noti.actions[0].actionIntent.send();
            } catch (PendingIntent.CanceledException e) {
                e.printStackTrace();
            }*/
        }

        if (app.equals("com.microsoft.teams")) {
            // #5525 - Microsoft Teams spams notifications with slightly increasing timestamps
            // we use a different key for the burst prevention to prevent suppressing notifications
            final String burstPreventionKey = "call:" + app;
            final Long notificationBurstPreventionValue = notificationBurstPrevention.get(burstPreventionKey);
            long curTime = System.nanoTime();
            if (notificationBurstPreventionValue != null) {
                long diff = curTime - notificationBurstPreventionValue;
                if (diff < TimeUnit.SECONDS.toNanos(1)) {
                    LOG.info("Ignoring burst call notification from Microsoft Teams, last one was {} ms ago", TimeUnit.NANOSECONDS.toMillis(diff));
                    return;
                }
            }
            notificationBurstPrevention.put(burstPreventionKey, curTime);
        }

        // figure out sender
        String number = null;
        String notiTitle = null;
        String notiText = null;
        String appName = NotificationUtils.getApplicationLabel(this, app);
        if (noti.extras.containsKey(Notification.EXTRA_PEOPLE)) {
            String[] people = noti.extras.getStringArray(Notification.EXTRA_PEOPLE);
            if (people != null && people.length > 0 && people[0] != null) {
                number = people[0];
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && noti.extras.containsKey(Notification.EXTRA_PEOPLE_LIST)) {
            List<Person> people = noti.extras.getParcelableArrayList(Notification.EXTRA_PEOPLE_LIST);
            if (people != null && !people.isEmpty()) {
                Person firstPerson = people.get(0);
                if (firstPerson != null && firstPerson.getName() != null) {
                    number = firstPerson.getName().toString();
                }
            }
        }
        if (noti.extras.containsKey(Notification.EXTRA_TEXT)) {
            notiText = noti.extras.getString(Notification.EXTRA_TEXT);
        }
        if (noti.extras.containsKey(Notification.EXTRA_TITLE)) {
            notiTitle = noti.extras.getString(Notification.EXTRA_TITLE);
        }
        if (number == null) {
            number = NOTI_USE_TITLE_APPS.contains(app) ? notiTitle : notiText;
        }
        if (number == null) {
            number = appName != null ? appName : app;
        }
        activeCallPostTime = sbn.getPostTime();
        CallSpec callSpec = new CallSpec();
        callSpec.setNumber(number);
        callSpec.setSourceAppId(app);
        if (appName != null) {
            callSpec.setSourceName(appName);
        }

        callSpec.setVoip(true);

        callSpec.setKey(sbn.getKey());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            callSpec.setChannelId(noti.getChannelId());
        }
        callSpec.setCategory(noti.category);

        callSpec.setCommand(callStarted ? CallSpec.CALL_START : CallSpec.CALL_INCOMING);
        mLastCallCommand = callSpec.getCommand();
        GBApplication.deviceService().onSetCallState(callSpec);
    }

    // Strip Unicode control sequences: some apps like Telegram add a lot of them for unknown reasons.
    // Keep newline and whitespace characters
    private String sanitizeUnicode(String orig) {
        return orig.replaceAll("[\\p{C}&&\\S]", "");
    }

    /// Helper method to quickly check whether a notification has a picture, without
    /// dissecting the full thing
    private boolean notificationHasPicture(final Notification notification) {
        final NotificationCompat.MessagingStyle messagingStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification);
        if (messagingStyle != null) {
            final List<NotificationCompat.MessagingStyle.Message> messages = messagingStyle.getMessages();
            if (!messages.isEmpty()) {
                final NotificationCompat.MessagingStyle.Message lastMessage = messages.get(messages.size() - 1);

                if (supportedPictureMimeTypes.contains(lastMessage.getDataMimeType()) && lastMessage.getDataUri() != null) {
                    return true;
                }
            }
        }

        final Bundle extras = NotificationCompat.getExtras(notification);
        return extras != null && extras.containsKey(NotificationCompat.EXTRA_PICTURE);
    }

    /// A fingerprint of the content a device may show of a notification, to tell an update with
    /// new content from a re-post of the same content. Does not dissect the notification, which
    /// would write its picture to the cache, so it is cheap enough for all active notifications.
    static int fingerprintOf(final Notification notification, final boolean hasPicture) {
        final List<Object> parts = new ArrayList<>();

        // tells a new alert with the same text, e.g. "Motion detected", from a re-post of the old
        // one, which keeps its time
        parts.add(notification.when);

        final Bundle extras = NotificationCompat.getExtras(notification);
        if (extras != null) {
            parts.add(asString(extras.getCharSequence(NotificationCompat.EXTRA_TITLE)));
            parts.add(asString(extras.getCharSequence(NotificationCompat.EXTRA_TEXT)));
            parts.add(asString(extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT)));
        }

        final NotificationCompat.MessagingStyle messagingStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification);
        if (messagingStyle != null) {
            parts.add(asString(messagingStyle.getConversationTitle()));
            final List<NotificationCompat.MessagingStyle.Message> messages = messagingStyle.getMessages();
            // the count and the timestamp tell a second message with the same text from the first
            parts.add(messages.size());
            if (!messages.isEmpty()) {
                final NotificationCompat.MessagingStyle.Message lastMessage = messages.get(messages.size() - 1);
                final androidx.core.app.Person sender = lastMessage.getPerson();
                parts.add(sender != null ? asString(sender.getName()) : null);
                parts.add(asString(lastMessage.getText()));
                parts.add(lastMessage.getTimestamp());
            }
        }

        parts.add(hasPicture);

        for (final NotificationCompat.Action action : new NotificationCompat.WearableExtender(notification).getActions()) {
            if (action != null) {
                parts.add(asString(action.getTitle()));
            }
        }
        if (notification.actions != null) {
            for (final Notification.Action action : notification.actions) {
                parts.add(asString(action.title));
            }
        }

        return parts.hashCode();
    }

    @Nullable
    private static String asString(@Nullable final CharSequence charSequence) {
        return charSequence != null ? charSequence.toString() : null;
    }

    private void dissectNotificationTo(Notification notification, NotificationSpec notificationSpec,
                                       boolean preferBigText) {

        Bundle extras = NotificationCompat.getExtras(notification);

        //dumpExtras(extras);
        if (extras == null) {
            return;
        }

        CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
        if (title != null) {
            notificationSpec.setTitle(sanitizeUnicode(title.toString()));
        }

        CharSequence contentCS = null;
        final CharSequence bigText = extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT);
        if (preferBigText && !StringUtils.isBlank(bigText)) {
            contentCS = bigText;
        } else if (extras.containsKey(Notification.EXTRA_TEXT)) {
            contentCS = extras.getCharSequence(NotificationCompat.EXTRA_TEXT);
        }
        if (contentCS != null) {
            notificationSpec.setBody(sanitizeUnicode(contentCS.toString()));
        }

        NotificationCompat.MessagingStyle messagingStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification);
        if (messagingStyle != null) {
            final CharSequence conversationTitle = messagingStyle.getConversationTitle();
            if (conversationTitle != null) {
                final String sanitizedConversationTitle = sanitizeUnicode(conversationTitle.toString());
                if (!StringUtils.isBlank(sanitizedConversationTitle)) {
                    notificationSpec.setConversationTitle(sanitizedConversationTitle);
                }
            }
            List<NotificationCompat.MessagingStyle.Message> messages = messagingStyle.getMessages();
            if (!messages.isEmpty()) {
                // Get the last message (assumed to be the most recent)
                NotificationCompat.MessagingStyle.Message lastMessage = messages.get(messages.size() - 1);

                final androidx.core.app.Person senderPerson = lastMessage.getPerson();
                if (senderPerson != null && !StringUtils.isBlank(senderPerson.getName())) {
                    final String senderName = sanitizeUnicode(senderPerson.getName().toString());
                    notificationSpec.setConversationSender(senderName);
                }

                final CharSequence messageText = lastMessage.getText();
                if (!StringUtils.isBlank(messageText)) {
                    notificationSpec.setConversationBody(sanitizeUnicode(messageText.toString()));
                }
                if (supportedPictureMimeTypes.contains(lastMessage.getDataMimeType()) && lastMessage.getDataUri() != null) {
                    ContentResolver contentResolver = getContentResolver();

                    // Attempt to get the direct path
                    try (Cursor cursor = contentResolver.query(lastMessage.getDataUri(), null, null, null, null)) {
                        if (cursor != null && cursor.moveToFirst()) {
                            int dataIndex = cursor.getColumnIndex(MediaStore.Images.Media.DATA);
                            if (dataIndex >= 0) {
                                notificationSpec.setPicturePath(cursor.getString(dataIndex));
                            }
                        }
                    } catch (Exception e) {
                        LOG.error("Failed to get notification picture path", e);
                    }

                    // Fallback - attempt to open the URI and copy it to cache
                    if (notificationSpec.getPicturePath() == null) {
                        Bitmap bmp = null;
                        try (InputStream inputStream = contentResolver.openInputStream(lastMessage.getDataUri())) {
                            bmp = BitmapFactory.decodeStream(inputStream);
                            if (bmp != null) {
                                final File pictureFile = pendingNotificationPicture(notificationSpec.getId());
                                try (FileOutputStream fos = new FileOutputStream(pictureFile)) {
                                    bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                                    notificationSpec.setPicturePath(pictureFile.getAbsolutePath());
                                }
                            }
                        } catch (Exception e) {
                            LOG.error("Failed to load picture from data uri to cache: ", e);
                        } finally {
                            if (bmp != null) {
                                bmp.recycle();
                            }
                        }
                    }
                }
            }
        }

        if (notificationSpec.getPicturePath() == null && extras.containsKey(NotificationCompat.EXTRA_PICTURE)) {
            final Bitmap bmp = (Bitmap) extras.get(NotificationCompat.EXTRA_PICTURE);
            if (bmp != null) {
                File pictureFile = pendingNotificationPicture(notificationSpec.getId());

                try (FileOutputStream fos = new FileOutputStream(pictureFile)) {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                    notificationSpec.setPicturePath(pictureFile.getAbsolutePath());
                } catch (Exception e) {
                    LOG.error("Failed to save picture to notification cache: {}", e.getMessage());
                } finally {
                    bmp.recycle();
                }
            }
        }

        if (notificationSpec.getType() == NotificationType.COL_REMINDER
                && notificationSpec.getBody() == null
                && notificationSpec.getTitle() != null) {
            notificationSpec.setBody(notificationSpec.getTitle());
            notificationSpec.setTitle(null);
        }
    }

    static void populateNotificationIcon(final Notification notification,
                                         final String sourcePackage,
                                         final NotificationSpec notificationSpec) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            final Icon smallIcon = notification.getSmallIcon();
            if (smallIcon != null) {
                try {
                    final int resourceId = smallIcon.getResId();
                    if (resourceId != 0) {
                        notificationSpec.setIconId(resourceId);
                        final String resourcePackage = smallIcon.getResPackage();
                        notificationSpec.setIconPackageId(StringUtils.isBlank(resourcePackage)
                                ? sourcePackage
                                : resourcePackage);
                        return;
                    }
                } catch (final IllegalStateException e) {
                    LOG.debug("Notification small icon is not a resource icon");
                }
            }
        }

        //noinspection deprecation
        notificationSpec.setIconId(notification.icon);
        if (notificationSpec.getIconId() != 0) {
            notificationSpec.setIconPackageId(sourcePackage);
        }
    }

    private boolean handleMediaSessionNotification(final StatusBarNotification sbn) {
        final MediaSession.Token token = sbn.getNotification().extras.getParcelable(Notification.EXTRA_MEDIA_SESSION);
        return token != null && handleMediaSessionNotification(token);
    }

    /**
     * Try to handle media session notifications that tell info about the current play state.
     *
     * @param mediaSession The mediasession to handle.
     * @return true if notification was handled, false otherwise
     */
    public boolean handleMediaSessionNotification(MediaSession.Token mediaSession) {
        try {
            final MediaController c = new MediaController(getApplicationContext(), mediaSession);
            final PlaybackState playbackState = c.getPlaybackState();
            final MediaMetadata metadata = c.getMetadata();
            if (metadata == null) {
                return false;
            }

            final MusicStateSpec stateSpec = MediaManager.extractMusicStateSpec(playbackState);
            final MusicSpec musicSpec = MediaManager.extractMusicSpec(metadata);

            scheduleMusicUpdate(musicSpec, stateSpec);

            return true;
        } catch (final NullPointerException | SecurityException e) {
            LOG.error("Failed to handle media session notification", e);
            return false;
        }
    }

    void scheduleMusicUpdate(final MusicSpec musicSpec, final MusicStateSpec stateSpec) {
        if (mSetMusicInfoRunnable != null) {
            mHandler.removeCallbacks(mSetMusicInfoRunnable);
        }
        mSetMusicInfoRunnable = () -> GBApplication.deviceService().onSetMusicInfo(musicSpec);
        mHandler.postDelayed(mSetMusicInfoRunnable, 100);

        if (mSetMusicStateRunnable != null) {
            mHandler.removeCallbacks(mSetMusicStateRunnable);
            mSetMusicStateRunnable = null;
        }
        if (stateSpec != null) {
            mSetMusicStateRunnable = () -> GBApplication.deviceService().onSetMusicState(stateSpec);
            mHandler.postDelayed(mSetMusicStateRunnable, 100);
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        logNotification(sbn, false);

        notificationStack.remove(sbn.getPackageName());

        // Before any filter: a forwarded notification is deleted from the devices even if the
        // filters would not forward it anymore, e.g. as the user changed them since
        final Integer forwardedId = tracker.onRemoved(sbn.getKey());
        if (forwardedId != null) {
            onForwardedNotificationsRemoved(Collections.singletonList(forwardedId));
        }

        if (isServiceNotRunningAndShouldIgnoreNotifications()) return;

        final GBPrefs prefs = GBApplication.getPrefs();
        final CompiledNotificationAppConfig appConfig = NotificationAppRepository.INSTANCE.get(sbn.getPackageName());
        final NotificationSettings settings = NotificationAppRules.INSTANCE.resolveSettings(
            appConfig,
            NotificationSettings.Companion.fromPrefs(prefs)
        );

        if (isOutsideNotificationTimes(prefs, settings)) {
            return;
        }

        final boolean ignoreWorkProfile = prefs.getBoolean("notifications_ignore_work_profile", false);
        if (ignoreWorkProfile && isWorkProfile(sbn)) {
            LOG.debug("Ignoring notification removal from work profile");
            return;
        }

        final boolean mediaIgnoresAppList = prefs.getBoolean("notification_media_ignores_application_list", false);

        // If media notifications ignore app list, check them before
        if (mediaIgnoresAppList && handleMediaSessionNotification(sbn)) return;

        if (shouldIgnoreSource(sbn, appConfig)) return;

        googleMapsNotificationHandler.handleRemove(sbn);

        // If media notifications do NOT ignore app list, check them after
        if (!mediaIgnoresAppList && handleMediaSessionNotification(sbn)) return;

        if (Notification.CATEGORY_CALL.equals(sbn.getNotification().category)
                && activeCallPostTime == sbn.getPostTime()) {
            activeCallPostTime = 0;
            CallSpec callSpec = new CallSpec();
            callSpec.setCommand(CallSpec.CALL_END);
            mLastCallCommand = callSpec.getCommand();
            GBApplication.deviceService().onSetCallState(callSpec);
        }
    }

    /// Deletes forwarded notifications that were removed on the phone from the devices, and drops
    /// their pictures
    private void onForwardedNotificationsRemoved(final List<Integer> ids) {
        for (final int id : ids) {
            deleteNotificationPicture(id);
        }

        // Without the service running, the devices are not connected, and a deletion would only
        // start it. The devices keep showing the notifications then, as they do after a restart.
        if (isServiceNotRunningAndShouldIgnoreNotifications()) {
            return;
        }

        // Send notification remove request to device
        List<GBDevice> devices = GBApplication.app().getDeviceManager().getSelectedDevices();
        for (GBDevice device : devices) {
            if (!device.isInitialized()) {
                continue;
            }

            Prefs devicePrefs = new Prefs(GBApplication.getDeviceSpecificSharedPrefs(device.getAddress()));
            if (devicePrefs.getBoolean("autoremove_notifications", true)) {
                for (int id : ids) {
                    LOG.info("Notification {} removed, deleting from {}", id, device.getAliasOrName());
                    GBApplication.deviceService(device).onDeleteNotification(id);
                }
            }
        }
    }

    private File notificationPicture(final int notificationId) {
        return new File(this.notificationPictureCacheDirectory, String.valueOf(notificationId));
    }

    /// Where a picture is written while a notification is dissected, so a version of the
    /// notification that is not forwarded does not replace the picture of the version that was
    private File pendingNotificationPicture(final int notificationId) {
        return new File(this.notificationPictureCacheDirectory, notificationId + ".pending");
    }

    /// Makes the picture written while dissecting the forwarded notification its picture, which
    /// replaces the picture of the version it updates, if any
    private void commitNotificationPicture(final NotificationSpec notificationSpec) {
        final File pending = pendingNotificationPicture(notificationSpec.getId());
        final File picture = notificationPicture(notificationSpec.getId());
        if (pending.getAbsolutePath().equals(notificationSpec.getPicturePath())) {
            if (pending.renameTo(picture)) {
                notificationSpec.setPicturePath(picture.getAbsolutePath());
            } else {
                LOG.warn("Failed to keep the picture of notification {}", notificationSpec.getId());
                pending.delete();
                notificationSpec.setPicturePath(null);
            }
        } else {
            // left behind when writing the picture failed
            if (pending.exists()) {
                pending.delete();
            }
            if (picture.exists()) {
                // no picture in the cache, so not the one of the version this one updates either
                picture.delete();
            }
        }
    }

    /// Drops the picture written while dissecting a notification that is not forwarded
    private void discardNotificationPicture(final NotificationSpec notificationSpec) {
        final File pending = pendingNotificationPicture(notificationSpec.getId());
        if (pending.exists()) {
            pending.delete();
        }
    }

    private void deleteNotificationPicture(int notificationId) {
        File pictureFile = notificationPicture(notificationId);
        if (pictureFile.exists())
            pictureFile.delete();
    }

    /// Deletes the notification pictures, except for those of the forwarded notifications that may
    /// still be shown: the tracker outlives the listener being rebound
    private void cleanUpNotificationPictureProvider() {
        File[] pictureFiles = this.notificationPictureCacheDirectory.listFiles();
        if (pictureFiles == null)
            return;

        final Set<String> keep = new HashSet<>();
        for (final int id : tracker.forwardedIds()) {
            keep.add(notificationPicture(id).getName());
        }
        for (File pictureFile : pictureFiles) {
            if (!keep.contains(pictureFile.getName())) {
                pictureFile.delete();
            }
        }
    }

    private void createNotificationPictureCacheDirectory() {
        final File cacheDir = getApplicationContext().getExternalCacheDir();
        this.notificationPictureCacheDirectory = new File(cacheDir, "notification-pictures");
        this.notificationPictureCacheDirectory.mkdir();
    }

    private void logNotification(StatusBarNotification sbn, boolean posted) {
        LOG.debug(
                "Notification {} {}: packageName={}, channelId={} when={}, priority={}, category={}, flags={}",
                sbn.getId(),
                posted ? "posted" : "removed",
                sbn.getPackageName(),
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O ? sbn.getNotification().getChannelId() : "N/A",
                sbn.getNotification().when,
                sbn.getNotification().priority,
                sbn.getNotification().category,
                sbn.getNotification().flags
        );
    }

    private void dumpExtras(Bundle bundle) {
        // reading an extra deserializes it, which for a bitmap or a remote view is far from free
        if (!LOG.isDebugEnabled()) {
            return;
        }
        for (String key : bundle.keySet()) {
            Object value = bundle.get(key);
            if (value == null) {
                continue;
            }
            LOG.debug("Notification extra: {} {} ({})", key, value, value.getClass().getName());
        }
    }

    private boolean isServiceNotRunningAndShouldIgnoreNotifications() {
        /*
         * return early if DeviceCommunicationService is not running,
         * else the service would get started every time we get a notification.
         * unfortunately we cannot enable/disable NotificationListener at runtime like we do with
         * broadcast receivers because it seems to invalidate the permissions that are
         * necessary for NotificationListenerService
         */
        if (!DeviceCommunicationService.isRunning(this)) {
            LOG.trace("Service is not running, ignoring notification");
            return true;
        }
        return false;
    }

    private boolean isOtherUser(StatusBarNotification sbn) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (sbn.getPackageName().equals("android")) {
                return "OTHER_USERS".equals(sbn.getNotification().getChannelId());
            }
        }

        return false;
    }

    private boolean shouldIgnoreSource(StatusBarNotification sbn, @Nullable final CompiledNotificationAppConfig appConfig) {
        String source = sbn.getPackageName();

        Prefs prefs = GBApplication.getPrefs();

        /* do not display messages from "android"
         * This includes keyboard selection message, usb connection messages, etc
         * Hope it does not filter out too much, we will see...
         */

        if (source.equals("android") ||
                source.equals("com.android.systemui") ||
                source.equals("com.android.dialer") ||
                source.equals("com.google.android.dialer") ||
                source.equals("com.cyanogenmod.eleven")) {
            if (isOtherUser(sbn)) {
                final boolean ignoreOtherUsers = prefs.getBoolean("notifications_ignore_other_users", false);
                if (ignoreOtherUsers) {
                    LOG.info("Ignoring notification, is from another user");
                } else {
                    LOG.debug("Allowing notification from another user");
                    return false;
                }
            }
            LOG.info("Ignoring notification, is a system event");
            return true;
        }

        if (prefs.getBoolean(GBPrefs.DEPRECATED_SMS_RECEIVER, false) && SMS_APPS.contains(source)) {
            if (!"never".equals(prefs.getString("notification_mode_sms", "when_screen_off"))) {
                LOG.info("Ignoring notification, it's a sms notification");
                return true;
            }
        }

        if (!NotificationAppRules.INSTANCE.shouldSend(appConfig, NotificationAppRepository.INSTANCE.getDefaultAction())) {
            if (prefs.getBoolean("notification_calls_ignore_application_list", true) && isVoipCallNotification(sbn, prefs)) {
                LOG.debug("Allowing VoIP call notification from {}, calls ignore the application list", source);
                return false;
            }
            LOG.info("Ignoring notification, application is not allowed to send notifications");
            return true;
        }

        return false;
    }

    private boolean shouldIgnoreRepeatPrevention(StatusBarNotification sbn) {
        if (isFitnessApp(sbn)) {
            return true;
        }
        return false;
    }

    private boolean shouldSendOngoing(StatusBarNotification sbn, NotificationType type) {
        if (isFitnessApp(sbn)) {
            return true;
        }
        if (type == NotificationType.COL_REMINDER) {
            return true;
        }
        return false;
    }

    private boolean isFitnessApp(StatusBarNotification sbn) {
        final String source = sbn.getPackageName();
        return source.equals("de.dennisguse.opentracks")
                || source.equals("de.dennisguse.opentracks.debug")
                || source.equals("de.dennisguse.opentracks.nightly")
                || source.equals("de.dennisguse.opentracks.playstore")
                || source.equals("de.tadris.fitness")
                || source.equals("de.tadris.fitness.debug");
    }

    private boolean isWorkProfile(StatusBarNotification sbn) {
        final UserHandle currentUser = Process.myUserHandle();
        return !sbn.getUser().equals(currentUser);
    }

    private boolean isVoipCallNotification(final StatusBarNotification sbn, final Prefs prefs) {
        return NotificationCompat.CATEGORY_CALL.equals(sbn.getNotification().category)
                && prefs.getBoolean("notification_support_voip_calls", false)
                && (sbn.isOngoing() || shouldDisplayNonOngoingCallNotification(sbn));
    }

    private boolean shouldDisplayNonOngoingCallNotification(StatusBarNotification sbn) {
        String source = sbn.getPackageName();
        NotificationType type = AppNotificationType.getInstance().get(source);

        if (type == NotificationType.TELEGRAM) {
            return true;
        }

        return false;
    }

    private boolean shouldIgnoreNotification(StatusBarNotification sbn,
                                             boolean hasPicture,
                                             final NotificationSettings settings,
                                             @Nullable final CompiledNotificationAppConfig appConfig) {
        Notification notification = sbn.getNotification();
        String source = sbn.getPackageName();

        NotificationType type = AppNotificationType.getInstance().get(source);
        //ignore notifications marked as LocalOnly https://developer.android.com/reference/android/app/Notification.html#FLAG_LOCAL_ONLY
        //some Apps always mark their notifications as read-only
        if (NotificationCompat.getLocalOnly(notification) &&
                (appConfig == null || !appConfig.getConfig().getForwardLocalOnly()) &&
                type != NotificationType.WECHAT &&
                type != NotificationType.TELEGRAM &&
                type != NotificationType.OUTLOOK &&
                type != NotificationType.COL_REMINDER &&
                type != NotificationType.SKYPE) { //see https://github.com/Freeyourgadget/Gadgetbridge/issues/1109
            LOG.info("Ignoring notification, local only");
            return true;
        }

        Prefs prefs = GBApplication.getPrefs();

        if (!settings.getWhenScreenOn()) {
            final PowerManager powermanager = (PowerManager) getSystemService(POWER_SERVICE);
            if (powermanager != null && powermanager.isScreenOn()) {
                if (!isDreaming) {
                    LOG.info("Not forwarding notification, screen seems to be on and settings do not allow this");
                    return true;
                } else if (!prefs.getBoolean("notifications_generic_when_screen_saver", true)) {
                    LOG.info("Not forwarding notification, screen saver seems to be on and settings do not allow this");
                    return true;
                }
            }
        }

        if (settings.getIgnoreLowPriority()) {
            Boolean isImportant = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && notification.getChannelId() != null) {
                String channel_id = notification.getChannelId();
                try {
                    List<NotificationChannel> channels = getNotificationChannels(sbn.getPackageName(), Process.myUserHandle());
                    NotificationChannel channel = null;
                    for (NotificationChannel c : channels) {
                        if (channel_id.equals(c.getId())) {
                            channel = c;
                            break;
                        }
                    }
                    if (channel != null) {
                        isImportant = channel.getImportance() >= NotificationManager.IMPORTANCE_DEFAULT;
                    }
                } catch (SecurityException ignored) {
                    LOG.warn("Can't call getNotificationChannels, Gadgetbridge needs to be registered as a companion app");
                }
            }
            if (isImportant == null) {
                isImportant = notification.priority >= Notification.PRIORITY_DEFAULT;
            }
            if (!isImportant) {
                // notification updates with a picture are low priority
                if (!hasPicture) {
                    LOG.debug("Ignoring notification, low priority");
                    return true;
                } else {
                    LOG.debug("Allowing low priority notification - has picture");
                }
            }
        }

        if (NotificationCompat.CATEGORY_PROGRESS.equals(sbn.getNotification().category)
                && (sbn.getPackageName().equals("com.whatsapp") || sbn.getPackageName().equals("com.whatsapp.w4b"))) {
            // #5554 - WhatsApp progress notifications are not marked as ongoing and will spam the watch
            LOG.debug("Ignoring WhatsApp progress notification");
            return true;
        }

        if (shouldSendOngoing(sbn, type)) {
            LOG.trace("Not ignoring ongoing notification");
            return false;
        }

        return (notification.flags & (Notification.FLAG_ONGOING_EVENT | Notification.FLAG_FOREGROUND_SERVICE)) != 0;
    }

    private static class NotificationAction {
        private final PendingIntent intent;
        @Nullable
        private final RemoteInput remoteInput;

        private NotificationAction(final PendingIntent pendingIntent, @Nullable final RemoteInput remoteInput) {
            this.intent = pendingIntent;
            this.remoteInput = remoteInput;
        }

        public PendingIntent getIntent() {
            return intent;
        }

        @Nullable
        public RemoteInput getRemoteInput() {
            return remoteInput;
        }
    }

    @Override
    @RequiresApi(api = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    public void onTimeout(int startId) {
        LOG.info("onTimeout startId={}", startId);
        super.onTimeout(startId);
    }

    @Override
    @RequiresApi(api = Build.VERSION_CODES.VANILLA_ICE_CREAM)
    public void onTimeout(int startId, int fgsType) {
        LOG.info("onTimeout startId={} fgsType={}", startId, fgsType);
        super.onTimeout(startId, fgsType);
    }
}
