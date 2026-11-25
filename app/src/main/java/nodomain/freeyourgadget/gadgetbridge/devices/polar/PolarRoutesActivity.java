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
package nodomain.freeyourgadget.gadgetbridge.devices.polar;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.SimpleAdapter;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.inject.Inject;

import dagger.hilt.android.AndroidEntryPoint;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity;
import nodomain.freeyourgadget.gadgetbridge.activities.OpenFwAppInstallerActivity;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService;
import nodomain.freeyourgadget.gadgetbridge.service.devices.polar.PolarRoutes;
import nodomain.freeyourgadget.gadgetbridge.service.devices.polar.route.PolarRouteEntry;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.preferences.ScopedPrefsProvider;

/**
 * Lists the routes a Polar watch holds, and deletes them.
 *
 * <p>The watch offers no way to remove a route by itself.
 *
 * <p>The listing is read by the device service and left in the device's
 * preferences, and this reads it back whenever the service says the device changed. That keeps the
 * displayed list to what the watch actually answered. It can be refreshed manually.
 */
@AndroidEntryPoint
public class PolarRoutesActivity extends AbstractGBActivity {

    @Inject
    DeviceService deviceService;
    @Inject
    ScopedPrefsProvider scopedPrefs;

    private GBDevice device;
    private ListView list;
    private TextView empty;
    private final List<PolarRouteEntry> routes = new ArrayList<>();

    private static final long WAIT_TIMEOUT_MILLIS = 90_000;
    private enum Pending { NONE, REFRESH, DELETE }

    private AlertDialog waitDialog;
    private Pending pending = Pending.NONE;
    private String deletingName;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable waitTimeout = () -> endWaiting(getString(pending == Pending.DELETE
            ? R.string.polar_routes_delete_no_answer : R.string.polar_routes_read_no_answer));

    private final BroadcastReceiver deviceChanged = new BroadcastReceiver() {
        @Override
        public void onReceive(final Context context, final Intent intent) {
            final GBDevice changed = intent.getParcelableExtra(GBDevice.EXTRA_DEVICE);
            if (changed != null && device != null && changed.equals(device)) {
                device = changed;
                showStoredRoutes();
                if (!device.isInitialized() && pending != Pending.NONE) {
                    endWaiting(getString(pending == Pending.DELETE
                            ? R.string.polar_routes_delete_interrupted : R.string.polar_routes_read_interrupted));
                }
            }
        }
    };

    private final BroadcastReceiver routesChanged = new BroadcastReceiver() {
        @Override
        public void onReceive(final Context context, final Intent intent) {
            if (PolarRoutes.ACTION_LISTING_FINISHED.equals(intent.getAction())) {
                if (pending == Pending.REFRESH) {
                    endWaiting(null);
                }
            } else if (pending == Pending.DELETE) {
                endWaiting(intent.getStringExtra(PolarRoutes.EXTRA_DELETION_ERROR));
            }
        }
    };

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_polar_routes);
        setTitle(R.string.polar_routes_title);

        device = getIntent().getParcelableExtra(GBDevice.EXTRA_DEVICE);
        if (device == null) {
            finish();
            return;
        }

        list = findViewById(R.id.polar_routes_list);
        empty = findViewById(R.id.polar_routes_empty);
        final Button refresh = findViewById(R.id.polar_routes_refresh);
        final Button importRoute = findViewById(R.id.polar_routes_import);

        list.setOnItemClickListener((parent, view, position, id) -> confirmDelete(position));
        refresh.setOnClickListener(v -> refresh());
        importRoute.setOnClickListener(v -> importRoute());

        LocalBroadcastManager.getInstance(this).registerReceiver(
                deviceChanged, new IntentFilter(GBDevice.ACTION_DEVICE_CHANGED));
        final IntentFilter routeEvents = new IntentFilter(PolarRoutes.ACTION_DELETION_FINISHED);
        routeEvents.addAction(PolarRoutes.ACTION_LISTING_FINISHED);
        LocalBroadcastManager.getInstance(this).registerReceiver(routesChanged, routeEvents);
    }

    @Override
    protected void onResume() {
        super.onResume();
        showStoredRoutes();
        requestListing();
    }

    @Override
    protected void onDestroy() {
        LocalBroadcastManager.getInstance(this).unregisterReceiver(deviceChanged);
        LocalBroadcastManager.getInstance(this).unregisterReceiver(routesChanged);
        handler.removeCallbacks(waitTimeout);
        if (waitDialog != null) {
            waitDialog.dismiss();
        }
        super.onDestroy();
    }

    private void importRoute() {
        if (!device.isInitialized()) {
            GB.toast(getString(R.string.polar_routes_not_connected), Toast.LENGTH_SHORT, GB.INFO);
            return;
        }
        final Intent intent = new Intent(this, OpenFwAppInstallerActivity.class);
        intent.putExtra(GBDevice.EXTRA_DEVICE, device);
        startActivity(intent);
    }

    private void requestListing() {
        if (device.isInitialized()) {
            deviceService.forDevice(device)
                    .onSendConfiguration(PolarRoutes.CONFIG_LIST_ROUTES);
        }
    }

    private void showStoredRoutes() {
        routes.clear();
        routes.addAll(PolarRouteEntry.fromJson(scopedPrefs.getDevicePrefs(device)
                .getString(PolarRoutes.PREF_ROUTES, "")));

        final List<Map<String, String>> rows = new ArrayList<>();
        for (final PolarRouteEntry route : routes) {
            final Map<String, String> row = new HashMap<>();
            row.put("name", route.getName().isEmpty()
                    ? getString(R.string.polar_routes_unnamed) : route.getName());
            String summary = getString(R.string.polar_routes_summary,
                    route.getDistanceMetres() / 1000.0, route.getWaypoints(), route.getSlot());
            if (route.getFavouriteSlot() == PolarRouteEntry.NO_SLOT) {
                summary = getString(R.string.polar_routes_orphan, summary);
            }
            row.put("summary", summary);
            rows.add(row);
        }

        list.setAdapter(new SimpleAdapter(this, rows, android.R.layout.simple_list_item_2,
                new String[]{"name", "summary"},
                new int[]{android.R.id.text1, android.R.id.text2}));
        empty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void confirmDelete(final int position) {
        if (position < 0 || position >= routes.size()) {
            return;
        }
        final PolarRouteEntry route = routes.get(position);
        final String name = route.getName().isEmpty()
                ? getString(R.string.polar_routes_unnamed) : route.getName();

        new AlertDialog.Builder(this)
                .setTitle(R.string.appmananger_app_delete)
                .setMessage(getString(R.string.polar_routes_delete_confirm, name))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (dialog, which) -> startDeletion(route, name))
                .show();
    }

    private void startDeletion(final PolarRouteEntry route, final String name) {
        if (!device.isInitialized()) {
            showError(R.string.appmananger_app_delete, getString(R.string.polar_routes_delete_not_connected));
            return;
        }
        deletingName = name;
        showWaiting(Pending.DELETE, getString(R.string.polar_routes_deleting, name));
        deviceService.forDevice(device).onSendConfiguration(
                PolarRoutes.CONFIG_DELETE_ROUTE + String.format(Locale.ROOT, "%d", route.getSlot()));
    }

    private void refresh() {
        if (!device.isInitialized()) {
            showError(R.string.polar_routes_title, getString(R.string.polar_routes_read_not_connected));
            return;
        }
        showWaiting(Pending.REFRESH, getString(R.string.polar_routes_reading));
        requestListing();
    }

    private void showWaiting(final Pending what, final String message) {
        if (waitDialog != null) {
            return;
        }
        pending = what;
        final ProgressBar spinner = new ProgressBar(this);
        spinner.setIndeterminate(true);
        spinner.setPadding(0, 32, 0, 32);
        waitDialog = new AlertDialog.Builder(this)
                .setMessage(message)
                .setView(spinner)
                .setCancelable(false)
                .show();
        handler.postDelayed(waitTimeout, WAIT_TIMEOUT_MILLIS);
    }

    private void endWaiting(final String error) {
        if (waitDialog == null) {
            return;
        }
        final Pending finished = pending;
        pending = Pending.NONE;
        handler.removeCallbacks(waitTimeout);
        waitDialog.dismiss();
        waitDialog = null;
        if (error != null) {
            showError(finished == Pending.DELETE ? R.string.appmananger_app_delete : R.string.polar_routes_title, error);
        } else if (finished == Pending.DELETE) {
            GB.toast(getString(R.string.polar_routes_deleted, deletingName), Toast.LENGTH_SHORT, GB.INFO);
        }
    }

    private void showError(final int title, final String message) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(R.string.ok, null)
                .show();
    }
}
