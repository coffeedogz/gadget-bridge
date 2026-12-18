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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import android.content.Context
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito

class HealthConnectPermissionServiceTest {
    @Test
    fun `adding a permission to a non-empty grant set requests a backfill sync`() {
        val context = Mockito.mock(Context::class.java)
        Mockito.`when`(context.getString(Mockito.anyInt())).thenReturn("Permissions changed")
        val service = HealthConnectPermissionService(TestHealthConnectSettings())
        val oldPermissions = setOf("permission.one")
        val newPermissions = oldPermissions + "permission.two"

        val result = service.analyzePermissionChange(context, newPermissions, oldPermissions)

        assertTrue(result.shouldStartSync)
    }
}