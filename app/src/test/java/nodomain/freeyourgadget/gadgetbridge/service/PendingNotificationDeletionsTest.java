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
import static org.junit.Assert.assertFalse;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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

    @Test
    public void concurrentDeletionsWithinTheBoundAreAllKept() throws Exception {
        final int threads = 4;
        final int idsPerThread = PendingNotificationDeletions.MAX_PER_DEVICE / threads;
        // Few ids per round, so repeat to give the threads more chances to interleave
        for (int round = 0; round < 50; round++) {
            pending = new PendingNotificationDeletions();
            addConcurrently(threads, idsPerThread);

            final List<Integer> taken = pending.take(ADDRESS);
            assertEquals(threads * idsPerThread, taken.size());
            for (int thread = 0; thread < threads; thread++) {
                assertEquals(idsOf(thread, idsPerThread, 0), keptIdsOf(taken, thread, idsPerThread));
            }
        }
    }

    @Test
    public void concurrentDeletionsBeyondTheBoundKeepTheBound() throws Exception {
        final int threads = 4;
        final int idsPerThread = 250;
        addConcurrently(threads, idsPerThread);

        final List<Integer> taken = pending.take(ADDRESS);
        assertEquals(PendingNotificationDeletions.MAX_PER_DEVICE, taken.size());
        assertEquals(taken.size(), new HashSet<>(taken).size());
        // Only the oldest are dropped, so each thread keeps its latest ids, in order
        int kept = 0;
        for (int thread = 0; thread < threads; thread++) {
            final List<Integer> keptOfThread = keptIdsOf(taken, thread, idsPerThread);
            assertEquals(idsOf(thread, idsPerThread, idsPerThread - keptOfThread.size()), keptOfThread);
            kept += keptOfThread.size();
        }
        assertEquals(taken.size(), kept);
    }

    /**
     * Each of the {@code threads} threads adds {@code idsPerThread} ids of its own for {@link #ADDRESS},
     * in ascending order, all threads starting at once.
     */
    private void addConcurrently(final int threads, final int idsPerThread) throws InterruptedException {
        final CountDownLatch start = new CountDownLatch(1);
        final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        final List<Thread> workers = new ArrayList<>();
        for (int thread = 0; thread < threads; thread++) {
            final List<Integer> ids = idsOf(thread, idsPerThread, 0);
            final Thread worker = new Thread(() -> {
                try {
                    start.await();
                    for (final int id : ids) {
                        pending.add(ADDRESS, id);
                    }
                } catch (final Throwable t) {
                    failures.add(t);
                }
            });
            worker.start();
            workers.add(worker);
        }
        start.countDown();
        for (final Thread worker : workers) {
            worker.join(TimeUnit.SECONDS.toMillis(30));
            assertFalse("worker did not finish", worker.isAlive());
        }
        assertEquals(Collections.emptyList(), failures);
    }

    /**
     * @return the ids thread {@code thread} adds in {@link #addConcurrently(int, int)}, from the
     * {@code from}th one on
     */
    private static List<Integer> idsOf(final int thread, final int idsPerThread, final int from) {
        final List<Integer> ids = new ArrayList<>();
        for (int i = from; i < idsPerThread; i++) {
            ids.add(thread * idsPerThread + i);
        }
        return ids;
    }

    private static List<Integer> keptIdsOf(final List<Integer> taken, final int thread, final int idsPerThread) {
        final List<Integer> ids = new ArrayList<>();
        for (final int id : taken) {
            if (id / idsPerThread == thread) {
                ids.add(id);
            }
        }
        return ids;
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
