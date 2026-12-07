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

import static org.junit.Assert.assertEquals;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;

public class PendingNotificationDeletionsTest extends TestBase {

    private static final String ADDRESS = "00:11:22:33:AA:BB";
    private static final String OTHER_ADDRESS = "CC:DD:EE:FF:00:11";

    private PendingNotificationDeletions pending;

    @Before
    @Override
    public void setUp() throws Exception {
        super.setUp();
        pending = new PendingNotificationDeletions();
    }

    @Test
    public void nothingPending() {
        assertEquals(Collections.emptyList(), pending.take(ADDRESS));
    }

    @Test
    public void deletionsAreTakenInOrder() {
        pending.add(ADDRESS, 3);
        pending.add(ADDRESS, 1);
        pending.add(ADDRESS, 2);

        assertEquals(Arrays.asList(3, 1, 2), pending.take(ADDRESS));
    }

    @Test
    public void takeForgetsTheDeletions() {
        pending.add(ADDRESS, 1);

        assertEquals(Collections.singletonList(1), pending.take(ADDRESS));
        assertEquals(Collections.emptyList(), pending.take(ADDRESS));
    }

    @Test
    public void repeatedDeletionIsKeptOnceInItsFirstPlace() {
        pending.add(ADDRESS, 1);
        pending.add(ADDRESS, 2);
        pending.add(ADDRESS, 1);

        assertEquals(Arrays.asList(1, 2), pending.take(ADDRESS));
    }

    @Test
    public void devicesAreKeptApart() {
        pending.add(ADDRESS, 1);
        pending.add(OTHER_ADDRESS, 2);

        assertEquals(Collections.singletonList(1), pending.take(ADDRESS));
        assertEquals(Collections.singletonList(2), pending.take(OTHER_ADDRESS));
    }

    @Test
    public void addressCaseDoesNotMatter() {
        pending.add(ADDRESS.toLowerCase(), 1);
        pending.add(ADDRESS, 2);

        assertEquals(Arrays.asList(1, 2), pending.take(ADDRESS.toLowerCase()));
        assertEquals(Collections.emptyList(), pending.take(ADDRESS));
    }

    @Test
    public void oldestDeletionsAreDroppedBeyondTheBound() {
        final int max = PendingNotificationDeletions.MAX_PER_DEVICE;
        for (int id = 0; id < max + 2; id++) {
            pending.add(ADDRESS, id);
        }
        pending.add(OTHER_ADDRESS, 42);

        final List<Integer> expected = new ArrayList<>();
        for (int id = 2; id < max + 2; id++) {
            expected.add(id);
        }
        assertEquals(expected, pending.take(ADDRESS));
        assertEquals(Collections.singletonList(42), pending.take(OTHER_ADDRESS));
    }

    /**
     * Deferred while the device is about to be initialized, e.g. connecting or waiting to
     * reconnect. Not for a device that was disconnected on purpose, nor for an initialized one.
     */
    @Test
    public void deletionsAreDeferredInEveryStateExceptNotConnectedAndInitialized() {
        for (final GBDevice.State state : GBDevice.State.values()) {
            final boolean expected = state != GBDevice.State.NOT_CONNECTED && state != GBDevice.State.INITIALIZED;
            assertEquals(state.name(), expected, PendingNotificationDeletions.isDeferredIn(state));
        }
    }
}
