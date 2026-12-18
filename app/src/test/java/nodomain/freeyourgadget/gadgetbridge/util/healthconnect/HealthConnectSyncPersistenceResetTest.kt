package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSleepSession
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncState
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthConnectSyncPersistenceResetTest : TestBase() {
    @Test
    fun `permission-driven reset preserves frozen sleep identities`() = runBlocking {
        val device = createDummyGDevice("00:00:00:00:00:77")
        val deviceId = requireNotNull(DBHelper.getDevice(device, daoSession).id)
        val clientRecordId = "gb2-frozen-sleep-id"
        daoSession.healthConnectSleepSessionDao.insert(
            HealthConnectSleepSession(null, deviceId, clientRecordId, 1_000L, 2_000L)
        )
        daoSession.healthConnectSyncStateDao.insert(
            HealthConnectSyncState(deviceId, HealthConnectDataType.SLEEP.name, 2_000L)
        )
        dbHandler.close()
        dbHandler = null

        DatabaseHealthConnectSyncStateRepository().resetSyncStates(setOf(HealthConnectDataType.SLEEP))

        GBApplication.acquireDbReadOnly().use { db ->
            val sleepRows = db.daoSession.healthConnectSleepSessionDao.loadAll()
            assertEquals(1, sleepRows.size)
            assertEquals(clientRecordId, sleepRows.single().clientRecordId)
            assertTrue(
                db.daoSession.healthConnectSyncStateDao.queryBuilder()
                    .where(
                        nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncStateDao.Properties.DeviceId.eq(
                            deviceId
                        ),
                        nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncStateDao.Properties.DataType.eq(
                            HealthConnectDataType.SLEEP.name
                        )
                    )
                    .list()
                    .isEmpty()
            )
        }
    }
}
