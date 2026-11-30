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

import android.content.Context;
import android.content.Intent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceApp;

/**
 * Intent API for companion apps that list, switch and delete watchfaces (Zepp OS).
 * Commands are handled in {@link IntentApiReceiver}; the state goes back as {@link #ACTION_WATCHFACES}.
 */
public final class WatchfaceIntents {
    public static final String ACTION_WATCHFACES = "nodomain.freeyourgadget.gadgetbridge.action.WATCHFACES";
    public static final String EXTRA_IDS = "ids";
    public static final String EXTRA_CURRENT = "current";
    public static final String EXTRA_VERSIONS = "versions";
    public static final String EXTRA_NAMES = "names";
    public static final String EXTRA_ID = "id";

    /** device address to the companion packages that asked for its watchfaces */
    private static final Map<String, Set<String>> INTERESTED = new ConcurrentHashMap<>();

    /** device address to the watchface ids of its last known watchface list */
    private static final Map<String, Set<Integer>> KNOWN = new ConcurrentHashMap<>();

    private WatchfaceIntents() {
    }

    public static boolean bind(@Nullable final String deviceAddress, @Nullable final String packageName) {
        if (deviceAddress == null || deviceAddress.isEmpty() || !WatchAppMessageIntents.isCompanionPackage(packageName)) {
            return false;
        }
        INTERESTED.computeIfAbsent(deviceAddress, k -> ConcurrentHashMap.newKeySet()).add(packageName);
        return true;
    }

    @NonNull
    public static Set<String> packagesFor(@Nullable final String deviceAddress) {
        final Set<String> packages = deviceAddress == null ? null : INTERESTED.get(deviceAddress);
        return packages == null ? Set.of() : Set.copyOf(packages);
    }

    public static void remember(@Nullable final String deviceAddress, @NonNull final List<GBDeviceApp> watchfaces) {
        if (deviceAddress == null) {
            return;
        }
        final Set<Integer> ids = new java.util.HashSet<>();
        for (final int id : ids(watchfaces)) {
            ids.add(id);
        }
        KNOWN.put(deviceAddress, ids);
    }

    /** Whether the id is in the last watchface list received from the device. */
    public static boolean isKnownWatchface(@Nullable final String deviceAddress, final int id) {
        final Set<Integer> ids = deviceAddress == null ? null : KNOWN.get(deviceAddress);
        return ids != null && ids.contains(id);
    }

    public static void clear() {
        KNOWN.clear();
        INTERESTED.clear();
    }

    /** The 32-bit watchface / app id in the first group of a Zepp OS app UUID. */
    public static int idOf(@NonNull final UUID uuid) {
        return (int) Long.parseLong(uuid.toString().split("-")[0], 16);
    }

    public static UUID uuidOf(final int id) {
        return UUID.fromString(String.format("%08x-0000-0000-0000-000000000000", id));
    }

    public static int[] ids(@NonNull final List<GBDeviceApp> watchfaces) {
        final int[] ids = new int[watchfaces.size()];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = idOf(watchfaces.get(i).getUUID());
        }
        return ids;
    }

    /** Versions parallel to the watchfaces, from the app list; "" when the face is not in it. */
    public static String[] versions(@NonNull final List<GBDeviceApp> watchfaces, @NonNull final List<GBDeviceApp> apps) {
        final Map<UUID, String> byUuid = new HashMap<>();
        for (final GBDeviceApp app : apps) {
            byUuid.put(app.getUUID(), app.getVersion());
        }
        final String[] versions = new String[watchfaces.size()];
        for (int i = 0; i < versions.length; i++) {
            final String version = byUuid.get(watchfaces.get(i).getUUID());
            versions[i] = version == null ? "" : version;
        }
        return versions;
    }

    /** Names parallel to the watchfaces: GB's known name, or "". */
    public static String[] names(@NonNull final List<GBDeviceApp> watchfaces) {
        final String[] names = new String[watchfaces.size()];
        for (int i = 0; i < names.length; i++) {
            final String name = watchfaces.get(i).getName();
            names[i] = name == null ? "" : name;
        }
        return names;
    }

    public static Intent state(@NonNull final String device, @NonNull final String packageName,
                               @NonNull final List<GBDeviceApp> watchfaces, final int current,
                               @NonNull final List<GBDeviceApp> apps) {
        return new Intent(ACTION_WATCHFACES)
                .setPackage(packageName)
                .putExtra(IntentApiReceiver.EXTRA_DEVICE, device)
                .putExtra(EXTRA_IDS, ids(watchfaces))
                .putExtra(EXTRA_CURRENT, current)
                .putExtra(EXTRA_VERSIONS, versions(watchfaces, apps))
                .putExtra(EXTRA_NAMES, names(watchfaces));
    }

    /** Send the state to every package that asked for this device; no-op when none did. */
    public static void broadcast(@NonNull final Context context, @Nullable final String device,
                                 @NonNull final List<GBDeviceApp> watchfaces, final int current,
                                 @NonNull final List<GBDeviceApp> apps) {
        if (device == null) {
            return;
        }
        for (final String packageName : packagesFor(device)) {
            context.sendBroadcast(state(device, packageName, watchfaces, current, apps));
        }
    }
}
