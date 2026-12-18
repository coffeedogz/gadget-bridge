package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HealthConnectSyncCoordinatorTest {
    @Test
    fun `sync runs are serialized`() = runBlocking {
        val events = mutableListOf<Int>()
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val secondEntered = CompletableDeferred<Unit>()

        val first = launch {
            HealthConnectSyncCoordinator.runSerialized {
                events.add(1)
                firstEntered.complete(Unit)
                releaseFirst.await()
                events.add(2)
            }
        }
        firstEntered.await()
        val second = launch {
            HealthConnectSyncCoordinator.runSerialized {
                events.add(3)
                secondEntered.complete(Unit)
            }
        }

        yield()
        assertFalse(secondEntered.isCompleted)
        releaseFirst.complete(Unit)
        first.join()
        second.join()

        assertEquals(listOf(1, 2, 3), events)
    }
}