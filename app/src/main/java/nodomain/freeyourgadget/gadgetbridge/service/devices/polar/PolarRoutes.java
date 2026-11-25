/*  Copyright (C) 2024-2026 Gadgetbridge contributors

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.polar;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.google.protobuf.InvalidProtocolBufferException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarPftpProto;
import nodomain.freeyourgadget.gadgetbridge.proto.polar.PolarRouteProto;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.devices.polar.PolarGpxRouteInstallHandler;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.devices.polar.pftp.PftpConstants;
import nodomain.freeyourgadget.gadgetbridge.service.devices.polar.route.PolarFavouriteBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.devices.polar.route.PolarPlannedRouteBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.devices.polar.route.PolarRouteEntry;
import nodomain.freeyourgadget.gadgetbridge.service.devices.polar.sync.PolarSyncArchive;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.preferences.DevicePrefs;

/**
 * GPX route import, and the list of routes on the watch, for {@link PolarPftpDeviceSupport}.
 *
 * <p>The route code of our earlier Grit X2 Pro driver, moved here as it was. It reaches the watch
 * only through the driver methods forwarded at the end of this class.
 */
public class PolarRoutes {
    private static final Logger LOG = LoggerFactory.getLogger(PolarRoutes.class);

    /**
     * Sync error report the watch keeps. Polar Flow reads it as the last step of a sync, and it is
     * the cheapest candidate for what tells the watch the sync is over — a single read, no write,
     * so nothing on the watch can be damaged by trying it.
     */
    private static final String SYNCERR_PATH = "/SYNCERR.TXT";

    private final PolarPftpDeviceSupport support;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    PolarRoutes(final PolarPftpDeviceSupport support) {
        this.support = support;
    }

    // ─── Route import ─────────────────────────────────────────────────────────

    private static final String ROUTES_DIR = "/U/0/ROUTES/";
    private static final String ROUTE_FILE = "PROUTE2.BPB";
    private static final int MAX_ROUTE_SLOTS = 32;
    private static final String FAVOURITES_DIR = "/U/0/FAV/";
    private static final String FAVOURITE_ID_FILE = "ID.BPB";
    private static final String FAVOURITE_TARGET_FILE = "TST.BPB";

    void onInstallApp(final Uri uri, @NonNull final Bundle options) {
        final PolarGpxRouteInstallHandler handler =
                new PolarGpxRouteInstallHandler(uri, getContext());
        if (!handler.isValid()) {
            LOG.warn("Not a GPX route we can install");
            GB.updateInstallNotification(
                    getContext().getString(R.string.installation_failed_), false, 0, getContext());
            return;
        }

        final String trackName = options.getString(
                PolarGpxRouteInstallHandler.EXTRA_TRACK_NAME, handler.getName());

        final String routeUuid = UUID.randomUUID().toString();
        final byte[] routeBytes;
        try {
            routeBytes = PolarPlannedRouteBuilder.build(
                    handler.getGpxFile(), trackName, System.currentTimeMillis(), routeUuid);
        } catch (final Exception e) {
            LOG.error("Failed to convert GPX to a Polar route", e);
            GB.updateInstallNotification(
                    getContext().getString(R.string.installation_failed_), false, 0, getContext());
            finishImportProgress(false);
            return;
        }

        // The card shows a busy label for as long as this runs; it has no percentage to show.
        lastReportedPercent = -1;
        routeImportInProgress = true;
        getDevice().setBusyTask(R.string.task_installing_route, getContext());
        getDevice().sendDeviceUpdateIntent(getContext());
        reportImportProgress(0, getContext().getString(R.string.gpx_route_upload_in_progress));

        startSyncMode();

        findFreeSlot(ROUTES_DIR, routeSlot ->
                findFreeSlot(FAVOURITES_DIR, favouriteSlot ->
                        writeRoute(routeSlot, favouriteSlot, routeBytes, trackName, routeUuid),
                        this::abandonRouteImport),
                this::abandonRouteImport);
    }

    private void abandonRouteImport(final String reason) {
        LOG.warn("Route import abandoned before writing anything: {}", reason);
        finishImportProgress(false);
        GB.toast(getContext(), reason, android.widget.Toast.LENGTH_LONG, GB.ERROR);
        stopSyncMode();
    }

    private volatile boolean routeImportInProgress = false;

    private volatile int lastReportedPercent = -1;

    /**
     * Show how far the import has got, without holding up the transfer.
     *
     * <p>In the three places the user might be looking: the install screen has a real progress bar
     * and listens for these broadcasts; the notification carries the same percentage; and the
     * device card gets a busy label, which is all it can show.
     *
     * <p>Posting a notification and two broadcasts is not free, and this used to run on the BLE queue
     * thread once per air packet. It delayed arming the response callback by 270 ms, the watch
     * answered inside that window, the answer was dropped and the request died on its 30 s timeout.
     * So: only on a changed percentage, and never on the caller's thread.
     */
    private void reportImportProgress(final int percent, final String text) {
        if (percent == lastReportedPercent) {
            return;
        }
        lastReportedPercent = percent;
        mainHandler.post(() -> publishImportProgress(percent, text));
    }

    private void publishImportProgress(final int percent, final String text) {
        GB.updateInstallNotification(text, true, percent, getContext());
        final LocalBroadcastManager broadcasts = LocalBroadcastManager.getInstance(getContext());
        final Intent bar = new Intent(GB.ACTION_SET_PROGRESS_BAR);
        if (percent <= 0) {
            bar.putExtra(GB.PROGRESS_BAR_INDETERMINATE, true);
        } else {
            bar.putExtra(GB.PROGRESS_BAR_PROGRESS, percent);
        }
        broadcasts.sendBroadcast(bar);
        broadcasts.sendBroadcast(new Intent(GB.ACTION_SET_PROGRESS_TEXT)
                .putExtra(GB.DISPLAY_MESSAGE_MESSAGE, text));
    }

    private void finishImportProgress(final boolean successful) {
        routeImportInProgress = false;
        GB.updateInstallNotification(getContext().getString(successful
                        ? R.string.route_upload_completed : R.string.route_upload_failed),
                false, successful ? 100 : 0, getContext());
        final LocalBroadcastManager broadcasts = LocalBroadcastManager.getInstance(getContext());
        broadcasts.sendBroadcast(new Intent(GB.ACTION_SET_PROGRESS_BAR)
                .putExtra(GB.PROGRESS_BAR_PROGRESS, successful ? 100 : 0));
        broadcasts.sendBroadcast(new Intent(GB.ACTION_SET_FINISHED));
        getDevice().unsetBusyTask();
        getDevice().sendDeviceUpdateIntent(getContext());
    }

    // ─── Listing and deleting what is on the watch ────────────────────────────

    public static final String PREF_ROUTES = "polar_routes";
    public static final String CONFIG_LIST_ROUTES = "polar_routes_list";
    public static final String CONFIG_DELETE_ROUTE = "polar_routes_delete_";
    public static final String ACTION_DELETION_FINISHED = "nodomain.freeyourgadget.gadgetbridge.polar.ROUTE_DELETION_FINISHED";
    public static final String ACTION_LISTING_FINISHED = "nodomain.freeyourgadget.gadgetbridge.polar.ROUTE_LISTING_FINISHED";
    public static final String EXTRA_DELETION_ERROR = "error";

    private volatile boolean deletionInProgress = false;
    private volatile boolean deletionAwaitingListing = false;

    boolean onSendConfiguration(final String config) {
        if (CONFIG_LIST_ROUTES.equals(config)) {
            listRoutes();
            return true;
        }
        if (config != null && config.startsWith(CONFIG_DELETE_ROUTE)) {
            final String slot = config.substring(CONFIG_DELETE_ROUTE.length());
            try {
                deleteRoute(Integer.parseInt(slot));
            } catch (final NumberFormatException e) {
                LOG.warn("Not a route slot to delete: {}", slot);
            }
            return true;
        }
        return false;
    }

    /**
     * Read what routes the watch holds, and which favourite points at each.
     *
     * <p>The bulk archive would have been the cheaper source, but it carries no {@code ROUTES/} or
     * {@code FAV/} entry at all so the directories have to be walked. Each route file is read for 
     * its name and id, each favourite for the id it refers  to, and the two are matched on that id: 
     * they live in separately numbered directories and nothing else connects them.
     */
    private void listRoutes() {
        startSyncMode();
        readSlots(ROUTES_DIR, routeSlots -> readRouteDetails(routeSlots, routes ->
                readSlots(FAVOURITES_DIR, favouriteSlots ->
                        readFavouriteTargets(favouriteSlots, byRouteId -> {
                            final List<PolarRouteEntry> entries = new ArrayList<>();
                            for (final PolarRouteEntry route : routes) {
                                final Integer favourite = byRouteId.get(route.getRouteId());
                                entries.add(route.withFavouriteSlot(
                                        favourite != null ? favourite : PolarRouteEntry.NO_SLOT));
                            }
                            publishRoutes(entries);
                            stopSyncMode();
                        }))));
    }

    private void publishRoutes(final List<PolarRouteEntry> entries) {
        LOG.info("Watch holds {} route(s)", entries.size());
        for (final PolarRouteEntry entry : entries) {
            LOG.info("  slot {} favourite {} id {} {} m, {} waypoints",
                    entry.getSlot(), entry.getFavouriteSlot(), entry.getRouteId(),
                    Math.round(entry.getDistanceMetres()), entry.getWaypoints());
        }
        getDevicePrefs().getPreferences().edit()
                .putString(PREF_ROUTES, PolarRouteEntry.toJson(entries))
                .apply();
        getDevice().sendDeviceUpdateIntent(getContext());
        LocalBroadcastManager.getInstance(getContext()).sendBroadcast(new Intent(ACTION_LISTING_FINISHED));
        if (deletionAwaitingListing) {
            finishDeletion(null);
        }
    }

    private void finishDeletion(final String error) {
        if (!deletionInProgress) {
            return;
        }
        deletionInProgress = false;
        deletionAwaitingListing = false;
        final Intent intent = new Intent(ACTION_DELETION_FINISHED);
        if (error != null) {
            intent.putExtra(EXTRA_DELETION_ERROR, error);
        }
        LocalBroadcastManager.getInstance(getContext()).sendBroadcast(intent);
    }

    private interface SlotsCallback {
        void onSlots(List<Integer> slots);
    }

    private void readSlots(final String directory, final SlotsCallback callback) {
        pftpGet(directory, new PolarPftpDeviceSupport.PftpResponseCallback() {
            @Override
            public void onResponse(final byte[] data) {
                final List<Integer> slots = new ArrayList<>();
                try {
                    final PolarPftpProto.PbPFtpDirectory dir =
                            PolarPftpProto.PbPFtpDirectory.parseFrom(data);
                    for (final PolarPftpProto.PbPFtpEntry entry : dir.getEntriesList()) {
                        try {
                            slots.add(Integer.parseInt(entry.getName().replace("/", "")));
                        } catch (final NumberFormatException ignored) {
                            // Not a numbered slot, we don't manage.
                        }
                    }
                } catch (final InvalidProtocolBufferException e) {
                    LOG.warn("Could not parse {}", directory, e);
                }
                java.util.Collections.sort(slots);
                callback.onSlots(slots);
            }

            @Override
            public void onError(final int errorCode) {
                // 103 is the ordinary answer for a watch that does not holds route.
                LOG.info("Could not list {}: {}", directory,
                        PolarPftpDeviceSupport.errorName(errorCode));
                callback.onSlots(new ArrayList<>());
            }
        });
    }

    private interface RoutesCallback {
        void onRoutes(List<PolarRouteEntry> routes);
    }

    private void readRouteDetails(final List<Integer> slots, final RoutesCallback callback) {
        final List<PolarRouteEntry> routes = new ArrayList<>();
        readNextRoute(slots, 0, routes, callback);
    }

    private void readNextRoute(final List<Integer> slots, final int index,
                               final List<PolarRouteEntry> routes, final RoutesCallback callback) {
        if (index >= slots.size()) {
            callback.onRoutes(routes);
            return;
        }
        final int slot = slots.get(index);
        pftpGet(ROUTES_DIR + slot + "/" + ROUTE_FILE, new PolarPftpDeviceSupport.PftpResponseCallback() {
            @Override
            public void onResponse(final byte[] data) {
                try {
                    final PolarRouteProto.PbPlannedRoute route =
                            PolarRouteProto.PbPlannedRoute.parseFrom(data);
                    routes.add(new PolarRouteEntry(slot, PolarRouteEntry.NO_SLOT,
                            route.getRouteId(), route.getRoute().getName(),
                            route.getRoute().getTotalDistance(),
                            route.getRoute().getWaypointsCount()));
                } catch (final InvalidProtocolBufferException e) {
                    LOG.warn("Route in slot {} did not parse", slot, e);
                    routes.add(new PolarRouteEntry(slot, PolarRouteEntry.NO_SLOT, 0, "", 0, 0));
                }
                readNextRoute(slots, index + 1, routes, callback);
            }

            @Override
            public void onError(final int errorCode) {
                LOG.warn("Could not read route in slot {}: {}", slot,
                        PolarPftpDeviceSupport.errorName(errorCode));
                readNextRoute(slots, index + 1, routes, callback);
            }
        });
    }

    private interface FavouritesCallback {
        void onFavourites(Map<Integer, Integer> favouriteSlotByRouteId);
    }

    private void readFavouriteTargets(final List<Integer> slots, final FavouritesCallback callback) {
        readNextFavourite(slots, 0, new HashMap<>(), callback);
    }

    private void readNextFavourite(final List<Integer> slots, final int index,
                                   final Map<Integer, Integer> byRouteId,
                                   final FavouritesCallback callback) {
        if (index >= slots.size()) {
            callback.onFavourites(byRouteId);
            return;
        }
        final int slot = slots.get(index);
        final String path = String.format(Locale.ROOT, "%s%02d/%s",
                FAVOURITES_DIR, slot, FAVOURITE_TARGET_FILE);
        pftpGet(path, new PolarPftpDeviceSupport.PftpResponseCallback() {
            @Override
            public void onResponse(final byte[] data) {
                try {
                    final PolarRouteProto.PbFavouriteTarget target =
                            PolarRouteProto.PbFavouriteTarget.parseFrom(data);
                    final int routeId = (int) target.getContent().getTarget().getValue();
                    if (routeId != 0) {
                        byRouteId.put(routeId, slot);
                    }
                } catch (final InvalidProtocolBufferException e) {
                    LOG.debug("Favourite {} is not a route target", slot);
                }
                readNextFavourite(slots, index + 1, byRouteId, callback);
            }

            @Override
            public void onError(final int errorCode) {
                LOG.debug("Could not read favourite {}: {}", slot,
                        PolarPftpDeviceSupport.errorName(errorCode));
                readNextFavourite(slots, index + 1, byRouteId, callback);
            }
        });
    }

    /**
     * Delete a route and the favourite that points at it.
     */
    private void deleteRoute(final int slot) {
        deletionInProgress = true;
        deletionAwaitingListing = false;
        PolarRouteEntry target = null;
        for (final PolarRouteEntry entry
                : PolarRouteEntry.fromJson(getDevicePrefs().getString(PREF_ROUTES, ""))) {
            if (entry.getSlot() == slot) {
                target = entry;
                break;
            }
        }
        if (target == null) {
            LOG.warn("No cached entry for route slot {} — listing again instead of deleting", slot);
            finishDeletion(getContext().getString(R.string.polar_routes_changed));
            listRoutes();
            return;
        }

        startSyncMode();
        verifyThenDelete(target);
    }

    /**
     * Check the watch still holds what the cached listing says, then delete it.
     *
     * <p>The listing can be hours old. If the watch changed since (a route deleted or imported on
     * the watch itself, in Polar Flow, or on another phone) the cached slots point at something
     * else, and deleting them by number would remove the wrong route or an unrelated favourite. So
     * the route file and the favourite are read back first and must still carry the route's id.
     */
    private void verifyThenDelete(final PolarRouteEntry target) {
        if (target.getSlot() == PolarRouteEntry.NO_SLOT) {
            verifyFavouriteThenDelete(target);
            return;
        }
        pftpGet(ROUTES_DIR + target.getSlot() + "/" + ROUTE_FILE,
                new PolarPftpDeviceSupport.PftpResponseCallback() {
                    @Override
                    public void onResponse(final byte[] data) {
                        int routeId = 0;
                        try {
                            routeId = PolarRouteProto.PbPlannedRoute.parseFrom(data).getRouteId();
                        } catch (final InvalidProtocolBufferException e) {
                            LOG.warn("Route in slot {} did not parse", target.getSlot(), e);
                        }
                        if (routeId != target.getRouteId()) {
                            routesChangedOnWatch(target.getSlot());
                            return;
                        }
                        verifyFavouriteThenDelete(target);
                    }

                    @Override
                    public void onError(final int errorCode) {
                        LOG.warn("Could not re-read route slot {}: {}", target.getSlot(),
                                PolarPftpDeviceSupport.errorName(errorCode));
                        routesChangedOnWatch(target.getSlot());
                    }
                });
    }

    private void verifyFavouriteThenDelete(final PolarRouteEntry target) {
        if (target.getFavouriteSlot() == PolarRouteEntry.NO_SLOT) {
            sendRouteDeletion(target);
            return;
        }
        final String path = String.format(Locale.ROOT, "%s%02d/%s",
                FAVOURITES_DIR, target.getFavouriteSlot(), FAVOURITE_TARGET_FILE);
        pftpGet(path, new PolarPftpDeviceSupport.PftpResponseCallback() {
            @Override
            public void onResponse(final byte[] data) {
                long pointsAt = 0;
                try {
                    pointsAt = PolarRouteProto.PbFavouriteTarget.parseFrom(data)
                            .getContent().getTarget().getValue();
                } catch (final InvalidProtocolBufferException e) {
                    LOG.warn("Favourite {} did not parse", target.getFavouriteSlot(), e);
                }
                if ((int) pointsAt != target.getRouteId()) {
                    routesChangedOnWatch(target.getSlot());
                    return;
                }
                sendRouteDeletion(target);
            }

            @Override
            public void onError(final int errorCode) {
                LOG.warn("Could not re-read favourite {}: {}", target.getFavouriteSlot(),
                        PolarPftpDeviceSupport.errorName(errorCode));
                routesChangedOnWatch(target.getSlot());
            }
        });
    }

    private void routesChangedOnWatch(final int slot) {
        LOG.warn("Route slot {} no longer matches the cached listing — not deleting, listing again",
                slot);
        finishDeletion(getContext().getString(R.string.polar_routes_changed));
        listRoutes();
    }

    private void sendRouteDeletion(final PolarRouteEntry target) {
        final int slot = target.getSlot();
        final List<String> paths = target.pathsToDelete();
        LOG.info("Deleting route slot {}: {}", slot, paths);

        final byte[] payload;
        try {
            payload = new PolarSyncArchive()
                    .mtime(System.currentTimeMillis() / 1000L)
                    .add(PolarSyncArchive.DELETE_MANIFEST, PolarSyncArchive.deleteManifest(paths))
                    .build();
        } catch (final Exception e) {
            LOG.error("Could not build the deletion archive", e);
            finishDeletion(getContext().getString(R.string.polar_routes_delete_failed, e.getMessage()));
            stopSyncMode();
            return;
        }

        final String path = "/SYNCPART.TGZ?CID=" + UUID.randomUUID().toString();
        pftpPut(path, payload, new PolarPftpDeviceSupport.PftpResponseCallback() {
            @Override
            public void onResponse(final byte[] data) {
                LOG.info("Deletion accepted, re-reading the route list");
                deletionAwaitingListing = true;
                listRoutes();
            }

            @Override
            public void onError(final int errorCode) {
                LOG.error("Deletion refused: {}", PolarPftpDeviceSupport.errorName(errorCode));
                finishDeletion(getContext().getString(R.string.polar_routes_delete_failed,
                        PolarPftpDeviceSupport.errorName(errorCode)));
                stopSyncMode();
            }
        });
    }

    private interface RouteSlotCallback {
        void onSlot(int slot);
    }

    private interface RouteSlotFailure {
        void onFailure(String reason);
    }

    /**
     * Find where a new route or favourite can go without overwriting anything.
     */
    private void findFreeSlot(final String directory, final RouteSlotCallback callback,
                              final RouteSlotFailure failure) {
        pftpGet(directory, new PolarPftpDeviceSupport.PftpResponseCallback() {
            @Override
            public void onResponse(final byte[] data) {
                final Set<Integer> used = new HashSet<>();
                try {
                    final PolarPftpProto.PbPFtpDirectory dir =
                            PolarPftpProto.PbPFtpDirectory.parseFrom(data);
                    for (final PolarPftpProto.PbPFtpEntry entry : dir.getEntriesList()) {
                        // Entries are directories, e.g. "0/", "1/".
                        final String name = entry.getName().replace("/", "");
                        try {
                            used.add(Integer.parseInt(name));
                        } catch (final NumberFormatException ignored) {
                            // Not a numbered route slot — ignore it.
                        }
                    }
                } catch (final InvalidProtocolBufferException e) {
                    LOG.warn("Could not parse {}", directory, e);
                    failure.onFailure(getContext().getString(R.string.polar_routes_slot_unknown,
                            "unreadable listing"));
                    return;
                }
                final int slot = firstFreeSlot(used);
                if (slot < 0) {
                    failure.onFailure(getContext().getString(R.string.polar_routes_no_free_slot));
                    return;
                }
                callback.onSlot(slot);
            }

            @Override
            public void onError(final int errorCode) {
                if (errorCode == PftpConstants.ERROR_NO_SUCH_FILE_OR_DIRECTORY) {
                    // Nothing has ever been written there: every slot is free.
                    LOG.info("{} does not exist yet, using slot 0", directory);
                    callback.onSlot(0);
                    return;
                }
                LOG.warn("Could not list {}: {}", directory, PolarPftpDeviceSupport.errorName(errorCode));
                failure.onFailure(getContext().getString(R.string.polar_routes_slot_unknown,
                        PolarPftpDeviceSupport.errorName(errorCode)));
            }
        });
    }

    static int firstFreeSlot(final Set<Integer> used) {
        for (int i = 0; i < MAX_ROUTE_SLOTS; i++) {
            if (!used.contains(i)) {
                return i;
            }
        }
        return -1;
    }

    private void writeRoute(final int slot, final int favouriteSlot, final byte[] routeBytes,
                            final String routeName, final String routeUuid) {
        // Routes go in through the bulk archive, not as a file of their own. In the capture the
        // path U/0/ROUTES/0/PROUTE2.BPB appears only inside Polar Flow's SYNCPART.TGZ — there is no
        // individual PUT of it anywhere — and writing it directly earns error 200,
        // UNIDENTIFIED_DEVICE_ERROR. Inside the archive the paths carry no leading slash, unlike
        // the absolute ones a DELETE manifest lists.
        final String routeDir = "U/0/ROUTES/" + slot + "/";
        // Two digits, as the watch and Polar Flow both write favourite slots: U/0/FAV/00/.
        final String favouriteDir = String.format(Locale.ROOT, "U/0/FAV/%02d/", favouriteSlot);
        final String cid = UUID.randomUUID().toString();
        final String path = "/SYNCPART.TGZ?CID=" + cid;
        final long now = System.currentTimeMillis();

        final byte[] payload;
        try {
            payload = new PolarSyncArchive()
                    .mtime(now / 1000L)
                    .add(PolarSyncArchive.DELETE_MANIFEST, new byte[0])
                    .addDirectory(favouriteDir)
                    .add(favouriteDir + FAVOURITE_ID_FILE, PolarFavouriteBuilder.buildId(
                            PolarFavouriteBuilder.favouriteIdFor(routeUuid), now))
                    .add(favouriteDir + FAVOURITE_TARGET_FILE, PolarFavouriteBuilder.buildTarget(
                            routeName, PolarPlannedRouteBuilder.routeIdFor(routeUuid)))
                    .addDirectory(routeDir)
                    .add(routeDir + ROUTE_FILE, routeBytes)
                    .build();
        } catch (final Exception e) {
            LOG.error("Could not build the route archive", e);
            finishImportProgress(false);
            stopSyncMode();
            return;
        }
        LOG.info("Writing route as {}{} with favourite {} inside {} ({} bytes route, {} bytes archive)",
                routeDir, ROUTE_FILE, favouriteDir, path, routeBytes.length, payload.length);
        final String uploading = getContext().getString(R.string.gpx_route_upload_in_progress);
        pftpPut(path, payload, new PolarPftpDeviceSupport.PftpResponseCallback() {
            @Override
            public void onResponse(final byte[] data) {
                LOG.info("Route archive accepted by the watch");
                finishRouteImport(true, 0);
            }

            @Override
            public void onError(final int errorCode) {
                LOG.error("Failed to write route to {}: {}", path,
                        PolarPftpDeviceSupport.errorName(errorCode));
                finishRouteImport(false, errorCode);
            }
        }, (written, total) -> {
            final int percent = Math.min(95, (int) (written * 95L / Math.max(1, total)));
            reportImportProgress(percent, uploading);
        });
    }

    private void finishRouteImport(final boolean written, final int errorCode) {
        pftpGet(SYNCERR_PATH, new PolarPftpDeviceSupport.PftpResponseCallback() {
            @Override
            public void onResponse(final byte[] data) {
                final String report =
                        new String(data, java.nio.charset.StandardCharsets.UTF_8).trim();
                if (report.isEmpty()) {
                    LOG.info("{} is empty — the watch reports no complaint about the import",
                            SYNCERR_PATH);
                } else {
                    LOG.warn("{} after the import: {}", SYNCERR_PATH, report);
                }
                report(written, errorCode, report);
            }

            @Override
            public void onError(final int readError) {
                // 103 means the watch kept no error file, which is the good case.
                LOG.info("Could not read {} after the import: {}", SYNCERR_PATH,
                        PolarPftpDeviceSupport.errorName(readError));
                report(written, errorCode, "");
            }

            private void report(final boolean ok, final int code, final String watchReport) {
                if (ok && watchReport.isEmpty()) {
                    finishImportProgress(true);
                } else {
                    // Say what went wrong rather than just "failed": the code names the cause, and
                    // 202 in particular means the watch was not in a state to accept anything.
                    final String reason = watchReport.isEmpty()
                            ? PolarPftpDeviceSupport.errorName(code) : watchReport;
                    LOG.error("Route import failed: {}", reason);
                    finishImportProgress(false);
                    GB.toast(getContext(), getContext().getString(R.string.route_upload_failed)
                            + ": " + reason, android.widget.Toast.LENGTH_LONG, GB.ERROR);
                }
                stopSyncMode();
            }
        });
    }

    void onConnectionReset() {
        if (routeImportInProgress) {
            finishImportProgress(false);
        }
        finishDeletion(getContext().getString(R.string.polar_routes_delete_interrupted));
    }

    // ─── Driver ───────────────────────────────────────────────────────────────

    private Context getContext() {
        return support.getContext();
    }

    private GBDevice getDevice() {
        return support.getDevice();
    }

    private DevicePrefs getDevicePrefs() {
        return support.getDevicePrefs();
    }

    private void startSyncMode() {
        support.startSyncMode();
    }

    private void stopSyncMode() {
        support.stopSyncMode();
    }

    private void pftpGet(final String path,
                         final PolarPftpDeviceSupport.PftpResponseCallback callback) {
        support.pftpGet(path, callback);
    }

    private void pftpPut(final String path, final byte[] data,
                         final PolarPftpDeviceSupport.PftpResponseCallback callback) {
        support.pftpPut(path, data, callback, null);
    }

    private void pftpPut(final String path, final byte[] data,
                         final PolarPftpDeviceSupport.PftpResponseCallback callback,
                         final PolarPftpDeviceSupport.PftpProgressListener progressListener) {
        support.pftpPut(path, data, callback, progressListener);
    }
}
