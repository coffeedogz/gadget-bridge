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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectWorkoutSyncFailureDao
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.DatabaseHealthConnectWorkoutFailureRepository
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncException
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.SyncFailureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RecordedWorkoutSyncFailurePersistenceTest : TestBase() {
    @Test
    fun `given failure marker insert fails when recording workout failure then reports persistence error`() {
        val triggerName = "fail_health_connect_workout_failure_insert"
        dbHandler?.database?.execSQL(
            "CREATE TRIGGER $triggerName BEFORE INSERT ON ${HealthConnectWorkoutSyncFailureDao.TABLENAME} " +
                "BEGIN SELECT RAISE(ABORT, 'injected failure'); END"
        )
        dbHandler?.close()
        dbHandler = null

        try {
            val exception = assertThrows(SyncException::class.java) {
                runBlocking {
                    DatabaseHealthConnectWorkoutFailureRepository().recordFailure(1, 1, 1, "injected")
                }
            }
            assertEquals(SyncFailureKind.PERSISTENCE_FAILED, exception.kind)
        } finally {
            GBApplication.acquireDB().use { db ->
                db.database.execSQL("DROP TRIGGER IF EXISTS $triggerName")
            }
        }
    }
}