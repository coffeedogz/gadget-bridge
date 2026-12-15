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
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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
    public void deletionOfADeliveredNotificationIsDeferredAndTaken() {
        pending.onDelivered(ADDRESS, 1);

        assertTrue(pending.deferIfDelivered(ADDRESS, 1));
        assertEquals(Collections.singletonList(1), pending.take(ADDRESS));
    }

    /**
     * E.g. one posted after the device lost its link: there is nothing to delete on the device.
     */
    @Test
    public void deletionOfANotificationNeverDeliveredIsNotDeferred() {
        pending.onDelivered(ADDRESS, 1);

        assertFalse(pending.deferIfDelivered(ADDRESS, 2));
        assertFalse(pending.deferIfDelivered(OTHER_ADDRESS, 1));
        assertEquals(Collections.emptyList(), pending.take(ADDRESS));
        assertEquals(Collections.emptyList(), pending.take(OTHER_ADDRESS));
    }

    @Test
    public void notificationDeletedDirectlyIsForgotten() {
        pending.onDelivered(ADDRESS, 1);
        pending.onDeletedDirectly(ADDRESS, 1);

        assertFalse(pending.deferIfDelivered(ADDRESS, 1));
        assertEquals(Collections.emptyList(), pending.take(ADDRESS));
    }

    @Test
    public void notificationDeletedDirectlyIsNoLongerPending() {
        pending.onDelivered(ADDRESS, 1);
        pending.onDelivered(ADDRESS, 2);
        pending.deferIfDelivered(ADDRESS, 1);
        pending.deferIfDelivered(ADDRESS, 2);
        pending.onDeletedDirectly(ADDRESS, 1);

        assertEquals(Collections.singletonList(2), pending.take(ADDRESS));
    }

    @Test
    public void deletionIsDeferredOnce() {
        pending.onDelivered(ADDRESS, 1);

        assertTrue(pending.deferIfDelivered(ADDRESS, 1));
        assertFalse(pending.deferIfDelivered(ADDRESS, 1));
        assertEquals(Collections.singletonList(1), pending.take(ADDRESS));
    }

    @Test
    public void deletionsAreTakenInTheOrderTheyArrived() {
        deliver(ADDRESS, 1, 2, 3);
        pending.deferIfDelivered(ADDRESS, 3);
        pending.deferIfDelivered(ADDRESS, 1);
        pending.deferIfDelivered(ADDRESS, 2);

        assertEquals(Arrays.asList(3, 1, 2), pending.take(ADDRESS));
    }

    @Test
    public void takeForgetsTheDeletions() {
        pending.onDelivered(ADDRESS, 1);
        pending.deferIfDelivered(ADDRESS, 1);

        assertEquals(Collections.singletonList(1), pending.take(ADDRESS));
        assertEquals(Collections.emptyList(), pending.take(ADDRESS));
        assertFalse(pending.deferIfDelivered(ADDRESS, 1));
    }

    @Test
    public void devicesAreKeptApart() {
        pending.onDelivered(ADDRESS, 1);
        pending.onDelivered(OTHER_ADDRESS, 2);
        pending.onDelivered(OTHER_ADDRESS, 1);

        assertTrue(pending.deferIfDelivered(ADDRESS, 1));
        assertFalse(pending.deferIfDelivered(ADDRESS, 2));
        assertTrue(pending.deferIfDelivered(OTHER_ADDRESS, 2));
        pending.onDeletedDirectly(ADDRESS, 1);

        assertEquals(Collections.emptyList(), pending.take(ADDRESS));
        assertEquals(Collections.singletonList(2), pending.take(OTHER_ADDRESS));
        assertTrue(pending.deferIfDelivered(OTHER_ADDRESS, 1));
    }

    @Test
    public void addressCaseDoesNotMatter() {
        pending.onDelivered(ADDRESS.toLowerCase(), 1);
        pending.onDelivered(ADDRESS, 2);
        pending.onDelivered(ADDRESS.toLowerCase(), 3);

        assertTrue(pending.deferIfDelivered(ADDRESS, 1));
        assertTrue(pending.deferIfDelivered(ADDRESS.toLowerCase(), 2));
        pending.onDeletedDirectly(ADDRESS, 3);
        assertFalse(pending.deferIfDelivered(ADDRESS.toLowerCase(), 3));

        assertEquals(Arrays.asList(1, 2), pending.take(ADDRESS.toLowerCase()));
        assertEquals(Collections.emptyList(), pending.take(ADDRESS));
    }

    @Test
    public void oldestDeliveredNotificationsAreForgottenBeyondTheBound() {
        final int max = PendingNotificationDeletions.MAX_DELIVERED_PER_DEVICE;
        for (int id = 0; id < max + 2; id++) {
            pending.onDelivered(ADDRESS, id);
        }
        pending.onDelivered(OTHER_ADDRESS, 0);

        assertFalse(pending.deferIfDelivered(ADDRESS, 0));
        assertFalse(pending.deferIfDelivered(ADDRESS, 1));
        for (int id = 2; id < max + 2; id++) {
            assertTrue(String.valueOf(id), pending.deferIfDelivered(ADDRESS, id));
        }
        assertTrue(pending.deferIfDelivered(OTHER_ADDRESS, 0));
    }

    @Test
    public void notificationDeliveredAgainIsKeptAsTheLatest() {
        final int max = PendingNotificationDeletions.MAX_DELIVERED_PER_DEVICE;
        for (int id = 0; id < max; id++) {
            pending.onDelivered(ADDRESS, id);
        }
        pending.onDelivered(ADDRESS, 0);
        pending.onDelivered(ADDRESS, max);

        assertTrue(pending.deferIfDelivered(ADDRESS, 0));
        assertFalse(pending.deferIfDelivered(ADDRESS, 1));
    }

    @Test
    public void deferredDeletionIsDroppedWhenTheNotificationIsDeliveredAgain() {
        pending.onDelivered(ADDRESS, 1);
        assertTrue(pending.deferIfDelivered(ADDRESS, 1));

        pending.onDelivered(ADDRESS, 1);

        // the deletion must not remove the notification delivered again once the device is back
        assertEquals(Collections.emptyList(), pending.take(ADDRESS));
        assertTrue(pending.deferIfDelivered(ADDRESS, 1));
    }

    @Test
    public void oldestDeletionsAreDroppedBeyondTheBound() {
        final int max = PendingNotificationDeletions.MAX_PENDING_PER_DEVICE;
        for (int id = 0; id < max + 2; id++) {
            pending.onDelivered(ADDRESS, id);
            assertTrue(pending.deferIfDelivered(ADDRESS, id));
        }
        pending.onDelivered(OTHER_ADDRESS, 42);
        pending.deferIfDelivered(OTHER_ADDRESS, 42);

        final List<Integer> expected = new ArrayList<>();
        for (int id = 2; id < max + 2; id++) {
            expected.add(id);
        }
        assertEquals(expected, pending.take(ADDRESS));
        assertEquals(Collections.singletonList(42), pending.take(OTHER_ADDRESS));
    }

    @Test
    public void deletionsPutBackAreTakenAgain() {
        deliver(ADDRESS, 1, 2);
        pending.deferIfDelivered(ADDRESS, 1);
        pending.deferIfDelivered(ADDRESS, 2);

        assertEquals(Arrays.asList(1, 2), pending.take(ADDRESS));
        pending.putBack(ADDRESS, Arrays.asList(1, 2));

        assertEquals(Arrays.asList(1, 2), pending.take(ADDRESS));
        assertEquals(Collections.emptyList(), pending.take(ADDRESS));
    }

    @Test
    public void deletionsPutBackGoAheadOfThoseDeferredSince() {
        deliver(ADDRESS, 1, 2);
        pending.deferIfDelivered(ADDRESS, 1);
        final List<Integer> taken = pending.take(ADDRESS);

        // deferred while the taken ones were being sent
        pending.deferIfDelivered(ADDRESS, 2);
        pending.putBack(ADDRESS, taken);

        assertEquals(Arrays.asList(1, 2), pending.take(ADDRESS));
    }

    @Test
    public void deletionPutBackAndDeferredAgainSinceIsTakenOnce() {
        deliver(ADDRESS, 1, 2);
        pending.deferIfDelivered(ADDRESS, 1);
        pending.deferIfDelivered(ADDRESS, 2);
        final List<Integer> taken = pending.take(ADDRESS);

        // sent, delivered and deferred again while the others were being sent
        pending.onDelivered(ADDRESS, 2);
        pending.deferIfDelivered(ADDRESS, 2);
        pending.putBack(ADDRESS, taken);

        assertEquals(Arrays.asList(1, 2), pending.take(ADDRESS));
    }

    /**
     * Like a deferred deletion, see {@link #deferredDeletionIsDroppedWhenTheNotificationIsDeliveredAgain()}.
     */
    @Test
    public void deletionOfANotificationDeliveredAgainSinceIsNotPutBack() {
        deliver(ADDRESS, 1, 2);
        pending.deferIfDelivered(ADDRESS, 1);
        pending.deferIfDelivered(ADDRESS, 2);
        final List<Integer> taken = pending.take(ADDRESS);

        pending.onDelivered(ADDRESS, 1);
        pending.putBack(ADDRESS, taken);

        assertEquals(Collections.singletonList(2), pending.take(ADDRESS));
    }

    @Test
    public void putBackKeepsTheBoundDroppingTheOldest() {
        final int max = PendingNotificationDeletions.MAX_PENDING_PER_DEVICE;
        final List<Integer> putBack = new ArrayList<>();
        for (int id = 0; id < max; id++) {
            putBack.add(id);
        }
        pending.onDelivered(ADDRESS, 1000);
        pending.onDelivered(ADDRESS, 1001);
        pending.deferIfDelivered(ADDRESS, 1000);
        pending.deferIfDelivered(ADDRESS, 1001);

        pending.putBack(ADDRESS, putBack);

        final List<Integer> expected = new ArrayList<>(putBack.subList(2, max));
        expected.add(1000);
        expected.add(1001);
        assertEquals(expected, pending.take(ADDRESS));
    }

    @Test
    public void puttingBackNothingKeepsNothing() {
        pending.putBack(ADDRESS, Collections.emptyList());

        assertEquals(Collections.emptyList(), pending.take(ADDRESS));
    }

    @Test
    public void concurrentDeletionsWithinTheBoundAreAllKept() throws Exception {
        final int threads = 4;
        final int idsPerThread = PendingNotificationDeletions.MAX_PENDING_PER_DEVICE / threads;
        // Few ids per round, so repeat to give the threads more chances to interleave
        for (int round = 0; round < 50; round++) {
            pending = new PendingNotificationDeletions();
            deliverAndDeferConcurrently(threads, idsPerThread);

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
        deliverAndDeferConcurrently(threads, idsPerThread);

        final List<Integer> taken = pending.take(ADDRESS);
        assertEquals(PendingNotificationDeletions.MAX_PENDING_PER_DEVICE, taken.size());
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

    private void deliver(final String deviceAddress, final int... ids) {
        for (final int id : ids) {
            pending.onDelivered(deviceAddress, id);
        }
    }

    /**
     * Each of the {@code threads} threads delivers {@code idsPerThread} notifications of its own to
     * {@link #ADDRESS} and defers their deletion right away, in ascending order of their ids, all
     * threads starting at once.
     */
    private void deliverAndDeferConcurrently(final int threads, final int idsPerThread) throws InterruptedException {
        final CountDownLatch start = new CountDownLatch(1);
        final List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
        final List<Thread> workers = new ArrayList<>();
        for (int thread = 0; thread < threads; thread++) {
            final List<Integer> ids = idsOf(thread, idsPerThread, 0);
            final Thread worker = new Thread(() -> {
                try {
                    start.await();
                    for (final int id : ids) {
                        pending.onDelivered(ADDRESS, id);
                        if (!pending.deferIfDelivered(ADDRESS, id)) {
                            throw new AssertionError("deletion of delivered notification " + id + " not deferred");
                        }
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
     * @return the ids thread {@code thread} uses in {@link #deliverAndDeferConcurrently(int, int)},
     * from the {@code from}th one on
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
}
