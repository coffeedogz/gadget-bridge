/*  Copyright (C) 2024-2025 Gadgetbridge contributors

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.polar.route;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * One route as it exists on the watch: the file, and the favourite that points at it.
 *
 * <p>Both have to be known to delete a route cleanly. Removing the route file alone leaves a
 * favourite referring to nothing; removing the favourite alone leaves an unreachable file taking up
 * space. The two live in separately numbered directories and are tied together only by
 * {@link #routeId}, so the pairing has to be worked out by reading both.
 *
 * <p>Serialized to JSON because the list is read by the UI and produced by the device service, which
 * do not share memory.
 */
public class PolarRouteEntry {

    public static final int NO_SLOT = -1;

    private final int slot;
    private final int favouriteSlot;
    private final int routeId;
    private final String name;
    private final double distanceMetres;
    private final int waypoints;

    public PolarRouteEntry(final int slot, final int favouriteSlot, final int routeId,
                           final String name, final double distanceMetres, final int waypoints) {
        this.slot = slot;
        this.favouriteSlot = favouriteSlot;
        this.routeId = routeId;
        this.name = name != null ? name : "";
        this.distanceMetres = distanceMetres;
        this.waypoints = waypoints;
    }

    public int getSlot() {
        return slot;
    }

    public int getFavouriteSlot() {
        return favouriteSlot;
    }

    public int getRouteId() {
        return routeId;
    }

    public String getName() {
        return name;
    }

    public double getDistanceMetres() {
        return distanceMetres;
    }

    public int getWaypoints() {
        return waypoints;
    }

    public PolarRouteEntry withFavouriteSlot(final int favourite) {
        return new PolarRouteEntry(slot, favourite, routeId, name, distanceMetres, waypoints);
    }

    public List<String> pathsToDelete() {
        final List<String> paths = new ArrayList<>(2);
        if (slot != NO_SLOT) {
            paths.add(String.format(java.util.Locale.ROOT, "/U/0/ROUTES/%d/", slot));
        }
        if (favouriteSlot != NO_SLOT) {
            paths.add(String.format(java.util.Locale.ROOT, "/U/0/FAV/%02d/", favouriteSlot));
        }
        return paths;
    }

    public JSONObject toJson() throws JSONException {
        return new JSONObject()
                .put("slot", slot)
                .put("favouriteSlot", favouriteSlot)
                .put("routeId", routeId)
                .put("name", name)
                .put("distance", distanceMetres)
                .put("waypoints", waypoints);
    }

    private static PolarRouteEntry fromJsonObject(final JSONObject json) {
        return new PolarRouteEntry(
                json.optInt("slot", NO_SLOT),
                json.optInt("favouriteSlot", NO_SLOT),
                json.optInt("routeId", 0),
                json.optString("name", ""),
                json.optDouble("distance", 0),
                json.optInt("waypoints", 0));
    }

    public static String toJson(final List<PolarRouteEntry> entries) {
        final JSONArray array = new JSONArray();
        for (final PolarRouteEntry entry : entries) {
            try {
                array.put(entry.toJson());
            } catch (final JSONException e) {
                continue;
            }
        }
        return array.toString();
    }

    public static List<PolarRouteEntry> fromJson(final String json) {
        final List<PolarRouteEntry> entries = new ArrayList<>();
        if (json == null || json.isEmpty()) {
            return entries;
        }
        try {
            final JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                final JSONObject object = array.optJSONObject(i);
                if (object != null) {
                    entries.add(fromJsonObject(object));
                }
            }
        } catch (final JSONException e) {
            return new ArrayList<>();
        }
        return entries;
    }
}
