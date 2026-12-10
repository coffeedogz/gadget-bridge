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
package nodomain.freeyourgadget.gadgetbridge.service;

import androidx.annotation.GuardedBy;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Per device, the notifications handed to it over a live link, and the deletions of those that
 * arrived while it had no live link, e.g. while it was connecting, waiting to reconnect or out of
 * range, held until it is initialized again.
 * <p>
 * Such a notification may still be shown on the device once it is back, so its deletion is
 * delivered then. The deletion of a notification the device never got is not held: the phone
 * gives every notification and every update of one a new id, so while a device has no link, most
 * deletions are about notifications it has never seen, and holding those would push out the ones
 * it does show, and flood it with pointless deletions once it is back.
 * <p>
 * Ids are held in the order they arrive, each once. Both are kept in memory only: after a restart
 * of the app, deletions of notifications handed over before are not deferred anymore. That is
 * acceptable, as {@code NotificationListener} forgets its notifications then, too.
 * <p>
 * Thread-safe: all methods may be called from any thread.
 */
public class PendingNotificationDeletions {
    private static final Logger LOG = LoggerFactory.getLogger(PendingNotificationDeletions.class);

    /**
     * A device keeps a limited number of notifications, and every update of one is handed over
     * with a new id, which replaces the old one on the device. So a notification handed over
     * hundreds of notifications ago is all but certainly gone from it. Generously more than a watch
     * shows at once, for a few KiB per device at most.
     */
    static final int MAX_DELIVERED_PER_DEVICE = 256;

    /**
     * A device that stays out of range for days, or never finishes connecting, must not make this
     * grow without bounds. Deleting a notification that is long gone from the device is pointless
     * anyway, so the oldest ids go.
     */
    static final int MAX_PENDING_PER_DEVICE = 64;

    private final Object lock = new Object();

    /** Ids of the notifications handed to a device, keyed by {@link #key(String)}. */
    @GuardedBy("lock")
    private final Map<String, LinkedHashSet<Integer>> delivered = new HashMap<>();

    /** Ids of the deferred deletions of a device, keyed by {@link #key(String)}. */
    @GuardedBy("lock")
    private final Map<String, LinkedHashSet<Integer>> pending = new HashMap<>();

    /**
     * Remembers that a notification was handed to the device over a live link, so its deletion is
     * deferred while the device has none, see {@link #deferIfDelivered(String, int)}.
     */
    public void onDelivered(@NonNull final String deviceAddress, final int notificationId) {
        final Integer dropped;
        synchronized (lock) {
            final LinkedHashSet<Integer> ids = idsOf(delivered, deviceAddress);
            // Handed over again: it is as recent as that now, and a deletion deferred before must
            // not remove it once the device is back
            ids.remove(notificationId);
            idsOf(pending, deviceAddress).remove(notificationId);
            dropped = addBounded(ids, notificationId, MAX_DELIVERED_PER_DEVICE);
        }
        if (dropped != null) {
            LOG.debug("Too many notifications delivered to {}, forgetting the oldest one ({})", deviceAddress, dropped);
        }
    }

    /**
     * Defers the deletion of a notification for a device without a live link, if the notification
     * was handed to it, see {@link #onDelivered(String, int)}. Otherwise there is nothing to delete
     * on the device.
     *
     * @return whether the deletion was deferred
     */
    public boolean deferIfDelivered(@NonNull final String deviceAddress, final int notificationId) {
        final Integer dropped;
        synchronized (lock) {
            final LinkedHashSet<Integer> deliveredIds = delivered.get(key(deviceAddress));
            if (deliveredIds == null || !deliveredIds.remove(notificationId)) {
                return false;
            }
            dropped = addBounded(idsOf(pending, deviceAddress), notificationId, MAX_PENDING_PER_DEVICE);
        }
        if (dropped != null) {
            LOG.warn("Too many pending notification deletions for {}, dropping the oldest one ({})", deviceAddress, dropped);
        }
        return true;
    }

    /**
     * Forgets a notification whose deletion was handed to the device over a live link, so it is
     * neither deferred nor sent again later.
     */
    public void onDeletedDirectly(@NonNull final String deviceAddress, final int notificationId) {
        synchronized (lock) {
            idsOf(delivered, deviceAddress).remove(notificationId);
            // A deletion of it deferred before has nothing left to do
            idsOf(pending, deviceAddress).remove(notificationId);
        }
    }

    /**
     * @return the deferred deletions of the device in the order they arrived, which are forgotten;
     * an empty list if there are none
     */
    @NonNull
    public List<Integer> take(@NonNull final String deviceAddress) {
        final LinkedHashSet<Integer> ids;
        synchronized (lock) {
            ids = pending.remove(key(deviceAddress));
        }
        if (ids == null) {
            return new ArrayList<>();
        }
        return new ArrayList<>(ids);
    }

    @GuardedBy("lock")
    private static LinkedHashSet<Integer> idsOf(final Map<String, LinkedHashSet<Integer>> map, final String deviceAddress) {
        final String key = key(deviceAddress);
        LinkedHashSet<Integer> ids = map.get(key);
        if (ids == null) {
            ids = new LinkedHashSet<>();
            map.put(key, ids);
        }
        return ids;
    }

    /**
     * Adds the id, unless it is held already, and drops the oldest one beyond the bound.
     *
     * @return the id dropped, if any
     */
    @Nullable
    private static Integer addBounded(final LinkedHashSet<Integer> ids, final int id, final int max) {
        if (!ids.add(id) || ids.size() <= max) {
            return null;
        }
        final Iterator<Integer> it = ids.iterator();
        final Integer oldest = it.next();
        it.remove();
        return oldest;
    }

    /**
     * {@link DeviceCommunicationService} compares device addresses ignoring their case.
     */
    private static String key(final String deviceAddress) {
        return deviceAddress.toUpperCase(Locale.ROOT);
    }
}
