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
import androidx.core.content.edit
import androidx.health.connect.client.HealthConnectClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.ZoneId

internal class AndroidHealthConnectSettings(
    private val context: Context, private val prefs: GBPrefs
) : HealthConnectPermissionStore, HealthConnectUserSettings, HealthConnectSyncStatusStore {
    private val preferences by lazy {
        context.getSharedPreferences(
            GBPrefs.HEALTH_CONNECT_SETTINGS,
            Context.MODE_PRIVATE
        )
    }
    override suspend fun selectedDeviceAddresses(): Set<String> = withContext(Dispatchers.IO) {
        prefs.getStringSet(GBPrefs.HEALTH_CONNECT_DEVICE_SELECTION, emptySet())
    }

    override suspend fun isDeviceSelected(address: String): Boolean =
        selectedDeviceAddresses().any { it.equals(address, ignoreCase = true) }

    override suspend fun lastGrantedPermissions(): Set<String> = withContext(Dispatchers.IO) {
        prefs.preferences.getStringSet(
            HealthConnectPermissionManager.PREF_KEY_LAST_GRANTED_HC_PERMISSIONS, emptySet()
        ) ?: emptySet()
    }

    override suspend fun storeLastGrantedPermissions(permissions: Set<String>) = withContext(Dispatchers.IO) {
        prefs.preferences.edit {
            putStringSet(HealthConnectPermissionManager.PREF_KEY_LAST_GRANTED_HC_PERMISSIONS, permissions)
        }
    }

    override suspend fun isResetNeeded(): Boolean = withContext(Dispatchers.IO) {
        HealthConnectResetPromptState.isResetNeeded(prefs.preferences)
    }

    override suspend fun setResetNeeded(needed: Boolean) = withContext(Dispatchers.IO) {
        HealthConnectResetPromptState.setResetNeeded(prefs.preferences, needed)
    }

    override suspend fun initialSyncStartEpochSecond(): Long? = withContext(Dispatchers.IO) {
        preferences.getLong(GBPrefs.HEALTH_CONNECT_INITIAL_SYNC_START_TS, -1L).takeIf { it != -1L }
    }

    override suspend fun detailedWorkoutSyncEnabled(): Boolean = withContext(Dispatchers.IO) {
        prefs.getBoolean(GBPrefs.HEALTH_CONNECT_DETAILED_WORKOUT_SYNC, true)
    }

    override suspend fun isHealthConnectEnabled(): Boolean = withContext(Dispatchers.IO) {
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE && prefs.getBoolean(
            GBPrefs.HEALTH_CONNECT_ENABLED,
            false
        )
    }

    override suspend fun storeSyncStatus(summary: String, inProgress: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (inProgress) {
            prefs.preferences.edit { putString(GBPrefs.HEALTH_CONNECT_SYNC_STATUS, summary) }
            true
        } else {
            prefs.preferences.edit().putString(GBPrefs.HEALTH_CONNECT_SYNC_STATUS, summary).commit()
        }
    }

}

internal class AndroidHealthConnectDeviceLookup(private val deviceManager: DeviceManager) : HealthConnectDeviceLookup {
    private val log = LoggerFactory.getLogger(AndroidHealthConnectDeviceLookup::class.java)

    override suspend fun findByAddress(address: String): GBDevice? = withContext(Dispatchers.IO) {
        deviceManager.getDeviceByAddress(address)
    }

    override suspend fun allDevices(): List<GBDevice> = withContext(Dispatchers.IO) { deviceManager.devices }

    override suspend fun databaseId(device: GBDevice): Long? = withContext(Dispatchers.IO) {
        try {
            GBApplication.app().databaseManager.acquireReadOnly().use { db ->
                DBHelper.findDevice(device, db.daoSession)?.id
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Failed to look up database id for device '{}'.", device.address, e)
            null
        }
    }

    override suspend fun deviceAddressByDatabaseId(databaseId: Long): String? =
        withContext(Dispatchers.IO) {
            try {
                GBApplication.app().databaseManager.acquireReadOnly().use { db ->
                    db.daoSession.deviceDao.load(databaseId)?.identifier
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Failed to resolve device address for database id {}.", databaseId, e)
                null
            }
        }
}

internal class AndroidHealthConnectStringProvider(private val context: Context) : HealthConnectStringProvider {
    override fun getString(resourceId: Int, vararg arguments: Any): String = context.getString(resourceId, *arguments)
}

internal fun androidHealthConnectSyncServices(
    context: Context,
    settings: AndroidHealthConnectSettings = androidHealthConnectSettings(context),
    deviceManager: DeviceManager = GBApplication.app().deviceManager
): HealthConnectSyncServices {
    val applicationContext = context.applicationContext
    val stringProvider = AndroidHealthConnectStringProvider(applicationContext)
    return HealthConnectSyncServices(
        sampleReader = HealthConnectDatabaseSampleReader(),
        permissionStore = settings,
        userSettings = settings,
        statusStore = settings,
        deviceLookup = AndroidHealthConnectDeviceLookup(deviceManager),
        stringProvider = stringProvider,
        workoutRepository = DatabaseHealthConnectWorkoutRepository(applicationContext),
        workoutFailureRepository = GBApplication.app().healthConnectApplicationState.workoutFailureRepository,
        recordWriter = HealthConnectRecordWriter(stringProvider)
    )
}

internal fun androidHealthConnectSettings(
    context: Context, prefs: GBPrefs = GBApplication.getPrefs()
): AndroidHealthConnectSettings = AndroidHealthConnectSettings(context.applicationContext, prefs)

internal fun androidHealthConnectClientFactory(context: Context): HealthConnectClientFactory {
    val applicationContext = context.applicationContext
    return HealthConnectClientFactory { HealthConnectClientProvider.healthConnectInit(applicationContext) }
}

internal fun androidHealthConnectWorkoutDeletionUseCase(
    context: Context, settings: AndroidHealthConnectSettings = androidHealthConnectSettings(context)
): WorkoutDeletionUseCase {
    val permissionMaintenance = androidHealthConnectPermissionComponents(context, settings).maintenance
    return WorkoutDeletionUseCase(
        clientFactory = androidHealthConnectClientFactory(context),
        userSettings = settings,
        permissionStore = settings,
        deviceLookup = AndroidHealthConnectDeviceLookup(GBApplication.app().deviceManager),
        permissionRefresher = { permissionMaintenance.checkPermissionChangeLocked() }
    )
}

internal data class AndroidHealthConnectPermissionComponents(
    val settings: AndroidHealthConnectSettings,
    val service: HealthConnectPermissionService,
    val maintenance: HealthConnectPermissionMaintenance
)

internal fun androidHealthConnectPermissionComponents(
    context: Context,
    settings: AndroidHealthConnectSettings = androidHealthConnectSettings(context),
    syncStateRepository: HealthConnectSyncStateRepository = DatabaseHealthConnectSyncStateRepository(),
    clientFactory: HealthConnectClientFactory = androidHealthConnectClientFactory(context)
): AndroidHealthConnectPermissionComponents {
    val service = HealthConnectPermissionService(settings)
    val maintenance = HealthConnectPermissionMaintenance(
        permissionRepository = settings,
        userSettings = settings,
        permissionService = service,
        syncStateRepository = syncStateRepository,
        clientFactory = clientFactory
    )
    return AndroidHealthConnectPermissionComponents(settings, service, maintenance)
}

internal data class AndroidHealthConnectRuntime(
    val settings: AndroidHealthConnectSettings, val runner: HealthConnectSyncRunner
)

internal fun androidHealthConnectDataTypeExecutionFactory(
    stateRepository: HealthConnectSyncStateRepository, syncServices: HealthConnectSyncServices
): HealthConnectDataTypeExecutionFactory = HealthConnectDataTypeExecutionFactory(
    stateRepository = stateRepository, rangeResolver = HealthConnectSyncRangeResolver { device, dataType, runContext ->
        try {
            HealthConnectSyncRange.getSyncTimestampRange(
                gbDevice = device,
                deviceCoordinator = device.deviceCoordinator,
                dataType = dataType,
                sampleReader = syncServices.sampleReader,
                stateRepository = stateRepository,
                settings = syncServices.userSettings,
                now = runContext.clock.instant()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SyncRangeResolution.Failed(e)
        }
    }, sessionProvider = HealthConnectDataTypeHandlerSessionFactory(syncServices)
)

internal fun androidHealthConnectRuntime(context: Context): AndroidHealthConnectRuntime {
    val applicationContext = context.applicationContext
    val settings = androidHealthConnectSettings(applicationContext)
    val services = androidHealthConnectSyncServices(applicationContext, settings)
    val stateRepository = DatabaseHealthConnectSyncStateRepository()
    val clientFactory = androidHealthConnectClientFactory(applicationContext)
    val permissionMaintenance = androidHealthConnectPermissionComponents(
        context = applicationContext,
        settings = settings,
        syncStateRepository = stateRepository,
        clientFactory = clientFactory
    ).maintenance
    val zoneId = ZoneId.systemDefault()
    val runner = HealthConnectSyncRunner(
        healthConnectClientFactory = clientFactory,
        permissionChangeChecker = HealthConnectPermissionChangeChecker {
            permissionMaintenance.checkPermissionChangeLocked()
        },
        runConfiguration = SyncRunConfiguration(
            clock = Clock.system(zoneId), zoneId = zoneId
        ),
        services = services,
        stateRepository = stateRepository,
        executionFactory = androidHealthConnectDataTypeExecutionFactory(stateRepository, services)
    )
    return AndroidHealthConnectRuntime(settings, runner)
}
