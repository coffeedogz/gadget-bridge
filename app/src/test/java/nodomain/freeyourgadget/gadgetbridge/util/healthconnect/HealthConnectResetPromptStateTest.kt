package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class HealthConnectResetPromptStateTest {
    private lateinit var preferences: SharedPreferences

    @Before
    fun setUp() {
        preferences = RuntimeEnvironment.getApplication()
            .getSharedPreferences("reset_prompt_state_test", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
    }

    @Test
    fun `keep acknowledgement suppresses stale reset while a new revocation reopens the prompt`() {
        HealthConnectResetPromptState.setResetNeeded(preferences, true)
        assertTrue(HealthConnectResetPromptState.isPromptPending(preferences))

        assertTrue(HealthConnectResetPromptState.acknowledgePrompt(preferences, resetRequested = false))
        assertFalse(HealthConnectResetPromptState.isPromptPending(preferences))
        assertTrue(HealthConnectResetPromptState.isResetNeeded(preferences))

        // A queued permission check re-asserting the same state must not reopen the prompt.
        HealthConnectResetPromptState.setResetNeeded(preferences, true)
        assertFalse(HealthConnectResetPromptState.isPromptPending(preferences))

        HealthConnectResetPromptState.setResetNeeded(preferences, false)
        HealthConnectResetPromptState.setResetNeeded(preferences, true)
        assertTrue(HealthConnectResetPromptState.isPromptPending(preferences))
    }

    @Test
    fun `reset acknowledgement is single-use and records a durable pending reset`() {
        HealthConnectResetPromptState.setResetNeeded(preferences, true)

        assertTrue(HealthConnectResetPromptState.acknowledgePrompt(preferences, resetRequested = true))
        assertFalse(HealthConnectResetPromptState.isPromptPending(preferences))
        assertTrue(HealthConnectResetPromptState.hasPendingReset(preferences))

        // A second, conflicting response from a stale dialog is rejected.
        assertFalse(HealthConnectResetPromptState.acknowledgePrompt(preferences, resetRequested = false))
        assertTrue(HealthConnectResetPromptState.hasPendingReset(preferences))

        val requestId = requireNotNull(HealthConnectResetPromptState.pendingResetRequestId(preferences))
        assertTrue(HealthConnectResetPromptState.completePendingReset(preferences, requestId))
        assertFalse(HealthConnectResetPromptState.hasPendingReset(preferences))
        assertFalse(HealthConnectResetPromptState.isResetNeeded(preferences))
    }

    @Test
    fun `clearing reset-needed state atomically cancels a pending reset`() {
        HealthConnectResetPromptState.setResetNeeded(preferences, true)
        assertTrue(HealthConnectResetPromptState.acknowledgePrompt(preferences, resetRequested = true))
        assertTrue(HealthConnectResetPromptState.hasPendingReset(preferences))

        HealthConnectResetPromptState.setResetNeeded(preferences, false)

        assertFalse(HealthConnectResetPromptState.hasPendingReset(preferences))
        assertFalse(HealthConnectResetPromptState.isResetNeeded(preferences))
    }

    @Test
    fun `older reset completion cannot clear a newer pending request`() {
        HealthConnectResetPromptState.setResetNeeded(preferences, true)
        assertTrue(HealthConnectResetPromptState.acknowledgePrompt(preferences, resetRequested = true))
        val olderRequestId = requireNotNull(HealthConnectResetPromptState.pendingResetRequestId(preferences))

        HealthConnectResetPromptState.setResetNeeded(preferences, false)
        HealthConnectResetPromptState.setResetNeeded(preferences, true)
        assertTrue(HealthConnectResetPromptState.acknowledgePrompt(preferences, resetRequested = true))
        val newerRequestId = requireNotNull(HealthConnectResetPromptState.pendingResetRequestId(preferences))

        assertTrue(newerRequestId > olderRequestId)
        assertFalse(HealthConnectResetPromptState.completePendingReset(preferences, olderRequestId))
        assertTrue(HealthConnectResetPromptState.hasPendingReset(preferences))
        assertTrue(HealthConnectResetPromptState.isResetNeeded(preferences))
        assertTrue(HealthConnectResetPromptState.completePendingReset(preferences, newerRequestId))
        assertFalse(HealthConnectResetPromptState.hasPendingReset(preferences))
    }
}
