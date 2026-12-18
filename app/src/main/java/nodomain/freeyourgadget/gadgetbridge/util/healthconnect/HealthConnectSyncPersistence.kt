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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.entities.*
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SleepSessionRow
import java.time.Instant

internal interface HealthConnectSyncStateRepository {
    suspend fun loadCursor(gbDevice: GBDevice, dataType: HealthConnectDataType): Instant?
    suspend fun loadSleepRows(gbDevice: GBDevice): List<SleepSessionRow>
    suspend fun resetSyncState(gbDevice: GBDevice, dataType: HealthConnectDataType)
    suspend fun resetSyncStates(dataTypes: Set<HealthConnectDataType>)
    suspend fun clearAll()
    suspend fun commitProgress(
        gbDevice: GBDevice,
        dataType: HealthConnectDataType,
        timestamp: Instant,
        sleepRows: List<SleepSessionRow>? = null
    )
}

/** Owns database reads and transactional writes for Health Connect cursor, sleep identity, and workout failure state. */
internal class DatabaseHealthConnectSyncStateRepository : HealthConnectSyncStateRepository {
    override suspend fun loadCursor(gbDevice: GBDevice, dataType: HealthConnectDataType): Instant? =
        withContext(Dispatchers.IO) {
            GBApplication.acquireDbReadOnly().use { db ->
                val device = DBHelper.findDevice(gbDevice, db.daoSession) ?: return@use null
                db.daoSession.healthConnectSyncStateDao.queryBuilder()
                    .where(
                        HealthConnectSyncStateDao.Properties.DeviceId.eq(device.id),
                        HealthConnectSyncStateDao.Properties.DataType.eq(dataType.name)
                    )
                    .unique()
                    ?.lastSyncTimestamp
                    ?.let(SyncCursorCodec::toEpochMillis)
                    ?.let(Instant::ofEpochMilli)
            }
        }

    override suspend fun clearAll() = withContext(Dispatchers.IO) {
        GBApplication.acquireDB().use { db ->
            db.daoSession.runInTx {
                db.daoSession.healthConnectSyncStateDao.deleteAll()
                db.daoSession.healthConnectSleepSessionDao.deleteAll()
                db.daoSession.healthConnectWorkoutSyncFailureDao.deleteAll()
            }
        }
    }

    override suspend fun resetSyncState(gbDevice: GBDevice, dataType: HealthConnectDataType) =
        withContext(Dispatchers.IO) {
            GBApplication.acquireDB().use { db ->
                val deviceFromDb = DBHelper.findDevice(gbDevice, db.daoSession) ?: return@withContext
                val deviceId = deviceFromDb.id
                db.daoSession.runInTx {
                    db.daoSession.healthConnectSyncStateDao.queryBuilder()
                        .where(
                            HealthConnectSyncStateDao.Properties.DeviceId.eq(deviceId),
                            HealthConnectSyncStateDao.Properties.DataType.eq(dataType.name)
                        )
                        .buildDelete()
                        .executeDeleteWithoutDetachingEntities()

                    if (dataType == HealthConnectDataType.SLEEP) {
                        db.daoSession.healthConnectSleepSessionDao.queryBuilder()
                            .where(HealthConnectSleepSessionDao.Properties.DeviceId.eq(deviceId))
                            .buildDelete()
                            .executeDeleteWithoutDetachingEntities()
                    }
                    if (dataType == HealthConnectDataType.WORKOUTS) {
                        db.daoSession.healthConnectWorkoutSyncFailureDao.queryBuilder()
                            .where(HealthConnectWorkoutSyncFailureDao.Properties.DeviceId.eq(deviceId))
                            .buildDelete()
                            .executeDeleteWithoutDetachingEntities()
                    }
                }
            }
        }

    override suspend fun resetSyncStates(dataTypes: Set<HealthConnectDataType>) = withContext(Dispatchers.IO) {
        if (dataTypes.isEmpty()) return@withContext
        GBApplication.acquireDB().use { db ->
            db.daoSession.runInTx {
                dataTypes.forEach { dataType ->
                    db.daoSession.healthConnectSyncStateDao.queryBuilder()
                        .where(HealthConnectSyncStateDao.Properties.DataType.eq(dataType.name))
                        .buildDelete()
                        .executeDeleteWithoutDetachingEntities()

                    // Keep sleep identity rows: the cursor reset forces re-detection, while the
                    // frozen clientRecordIds prevent a re-segmented night from being duplicated.
                    // Keep workout failure rows: the cursor reset forces a full re-scan, while
                    // these rows preserve retry backoff and are cleared per workout on success.
                }
            }
        }
    }

    override suspend fun commitProgress(
        gbDevice: GBDevice,
        dataType: HealthConnectDataType,
        timestamp: Instant,
        sleepRows: List<SleepSessionRow>?
    ) = withContext(Dispatchers.IO) {
        require(sleepRows == null || dataType == HealthConnectDataType.SLEEP) {
            "Sleep state can only be committed with the sleep cursor"
        }
        GBApplication.acquireDB().use { db ->
            val deviceFromDb = DBHelper.getDevice(gbDevice, db.daoSession)
            val deviceId = requireNotNull(deviceFromDb.id)
            val syncState = HealthConnectSyncState(
                deviceId,
                dataType.name,
                SyncCursorCodec.toStored(timestamp)
            )
            db.daoSession.runInTx {
                db.daoSession.healthConnectSyncStateDao.insertOrReplace(syncState)
                if (sleepRows != null) {
                    saveSleepRows(db.daoSession.healthConnectSleepSessionDao, deviceId, sleepRows)
                }
            }
        }
    }

    override suspend fun loadSleepRows(gbDevice: GBDevice): List<SleepSessionRow> = withContext(Dispatchers.IO) {
        GBApplication.acquireDbReadOnly().use { db ->
            val deviceFromDb = DBHelper.findDevice(gbDevice, db.daoSession) ?: return@use emptyList()
            db.daoSession.healthConnectSleepSessionDao.queryBuilder()
                .where(HealthConnectSleepSessionDao.Properties.DeviceId.eq(deviceFromDb.id))
                .list()
                .map {
                    SleepSessionRow(
                        clientRecordId = it.clientRecordId,
                        startTime = Instant.ofEpochSecond(it.startTime),
                        endTime = Instant.ofEpochSecond(it.endTime)
                    )
                }
        }
    }

    private fun saveSleepRows(
        dao: HealthConnectSleepSessionDao,
        deviceId: Long,
        rows: List<SleepSessionRow>
    ) {
        val entities = rows.map {
            HealthConnectSleepSession(
                null,
                deviceId,
                it.clientRecordId,
                it.startTime.epochSecond,
                it.endTime.epochSecond
            )
        }
        dao.queryBuilder()
            .where(HealthConnectSleepSessionDao.Properties.DeviceId.eq(deviceId))
            .buildDelete()
            .executeDeleteWithoutDetachingEntities()
        dao.insertInTx(entities)
    }
}

internal suspend fun captureSyncPersistenceFailure(operation: suspend () -> Unit): SyncException? = try {
    operation()
    null
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    SyncException(
        kind = SyncFailureKind.PERSISTENCE_FAILED,
        message = "Health Connect sync persistence failed: ${e.localizedMessage ?: e.message.orEmpty()}",
        cause = e
    )
}
