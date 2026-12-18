package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.Assert.fail

class HealthConnectSyncPersistenceTest {
    @Test
    fun `cursor persistence failure is returned to the orchestrator`() = runBlocking {
        val failure = IllegalStateException("cursor write failed")

        val captured = requireNotNull(captureSyncPersistenceFailure { throw failure })

        assertEquals(SyncFailureKind.PERSISTENCE_FAILED, captured.kind)
        assertSame(failure, captured.cause)
    }

    @Test
    fun `sleep row persistence failure is returned to the orchestrator`() = runBlocking {
        val failure = IllegalStateException("sleep rows write failed")

        val captured = requireNotNull(captureSyncPersistenceFailure { throw failure })

        assertEquals(SyncFailureKind.PERSISTENCE_FAILED, captured.kind)
        assertSame(failure, captured.cause)
    }

    @Test
    fun `persistence cancellation propagates`() = runBlocking {
        val cancellation = CancellationException("cancelled")

        try {
            captureSyncPersistenceFailure { throw cancellation }
            fail("Expected cancellation to propagate")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
    }
}