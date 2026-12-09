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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;

/**
 * Notification deletions that arrived while a device was not initialized but about to be, i.e.
 * connecting or waiting to reconnect, held per device until it is initialized.
 * <p>
 * The device may still show such a notification once it is initialized, e.g. one from an earlier
 * connection, so its deletion is delivered then. Each id is held once, in the order of arrival, and
 * at most {@link #MAX_PER_DEVICE} per device.
 * <p>
 * Thread-safe: {@link #add(String, int)} and {@link #take(String)} may be called from any thread.
 */
public class PendingNotificationDeletions {
    private static final Logger LOG = LoggerFactory.getLogger(PendingNotificationDeletions.class);

    /**
     * A device that never finishes connecting must not make this grow without bounds. Deleting a
     * notification that is long gone from the device is pointless anyway, so the oldest ids go.
     */
    static final int MAX_PER_DEVICE = 64;

    /** Guarded by itself, as adding an id and dropping the oldest one must happen at once. */
    @GuardedBy("pending")
    private final Map<String, LinkedHashSet<Integer>> pending = new HashMap<>();

    /**
     * @return whether the deletion of a notification is deferred for a device in the given state:
     * while it is connecting or waiting to reconnect, e.g. when it is out of range, as it may still
     * show the notification once it is initialized again. Not for a device that is not connected,
     * which has been disconnected on purpose, nor for an initialized one, which gets it right away.
     */
    public static boolean isDeferredIn(@NonNull final GBDevice.State state) {
        return state != GBDevice.State.NOT_CONNECTED && !state.equalsOrHigherThan(GBDevice.State.INITIALIZED);
    }

    /**
     * Remembers the deletion of a notification, once per id, in the order they arrive.
     */
    public void add(@NonNull final String deviceAddress, final int notificationId) {
        final String key = key(deviceAddress);
        final Integer oldest;
        synchronized (pending) {
            LinkedHashSet<Integer> ids = pending.get(key);
            if (ids == null) {
                ids = new LinkedHashSet<>();
                pending.put(key, ids);
            }
            if (!ids.add(notificationId) || ids.size() <= MAX_PER_DEVICE) {
                return;
            }
            final Iterator<Integer> it = ids.iterator();
            oldest = it.next();
            it.remove();
        }
        LOG.warn("Too many pending notification deletions for {}, dropping the oldest one ({})", deviceAddress, oldest);
    }

    /**
     * @return the pending deletions of the device in the order they arrived, which are forgotten;
     * an empty list if there are none
     */
    @NonNull
    public List<Integer> take(@NonNull final String deviceAddress) {
        final String key = key(deviceAddress);
        final LinkedHashSet<Integer> ids;
        synchronized (pending) {
            ids = pending.remove(key);
        }
        if (ids == null) {
            return new ArrayList<>();
        }
        return new ArrayList<>(ids);
    }

    /**
     * {@link DeviceCommunicationService} compares device addresses ignoring their case.
     */
    private static String key(final String deviceAddress) {
        return deviceAddress.toUpperCase(Locale.ROOT);
    }
}
