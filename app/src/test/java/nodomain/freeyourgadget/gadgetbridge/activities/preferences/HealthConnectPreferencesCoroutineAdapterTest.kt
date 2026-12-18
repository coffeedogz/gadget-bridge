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
package nodomain.freeyourgadget.gadgetbridge.activities.preferences

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test
import java.util.function.Consumer

class HealthConnectPreferencesCoroutineAdapterTest {
    @Test
    fun `given permission query fails when fetching granted permissions then propagates the failure`() = runBlocking {
        val failure = IllegalStateException("Permission query failed")
        val permissionController = mockk<PermissionController>()
        val client = mockk<HealthConnectClient>()
        every { client.permissionController } returns permissionController
        coEvery { permissionController.getGrantedPermissions() } throws failure

        try {
            getGrantedHealthConnectPermissions(client)
            fail("Expected permission query failure to propagate")
        } catch (e: IllegalStateException) {
            assertSame(failure, e)
        }
    }

    @Test
    fun `given permission reconciliation fails when running operation then calls error callback`() = runBlocking {
        val failure = IllegalStateException("Permission reconciliation failed")
        var resultCallbackCalled = false
        var reportedFailure: Exception? = null

        HealthConnectPreferencesCoroutineAdapter.runHealthConnectOperation<String>(
            operation = { throw failure },
            onResult = Consumer { resultCallbackCalled = true },
            onError = Consumer { reportedFailure = it }
        )

        assertFalse(resultCallbackCalled)
        assertSame(failure, reportedFailure)
    }

    @Test
    fun `given operation is cancelled when running operation then rethrows cancellation`() = runBlocking {
        val cancellation = CancellationException("Permission check cancelled")

        try {
            HealthConnectPreferencesCoroutineAdapter.runHealthConnectOperation<String>(
                operation = { throw cancellation },
                onResult = Consumer {},
                onError = Consumer {}
            )
            fail("Expected cancellation to propagate")
        } catch (e: CancellationException) {
            assertSame(cancellation, e)
        }
    }
}