package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import androidx.health.connect.client.HealthConnectClient
import org.mockito.Mockito
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.SleepSessionRow
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

internal class TestHealthConnectSettings : HealthConnectPermissionStore, HealthConnectUserSettings, HealthConnectSyncStatusStore {
    var selectedDevices: Set<String> = emptySet()
    var grantedPermissions: Set<String> = emptySet()
    var initialSyncStart: Long? = null
    val statusMessages = mutableListOf<Pair<String, Boolean>>()
    override suspend fun selectedDeviceAddresses(): Set<String> = selectedDevices
    override suspend fun isDeviceSelected(address: String): Boolean = selectedDevices.any { it.equals(address, true) }
    override suspend fun lastGrantedPermissions(): Set<String> = grantedPermissions
    override suspend fun storeLastGrantedPermissions(permissions: Set<String>) { grantedPermissions = permissions }
    override suspend fun isResetNeeded(): Boolean = false
    override suspend fun setResetNeeded(needed: Boolean) = Unit
    override suspend fun initialSyncStartEpochSecond(): Long? = initialSyncStart
    override suspend fun detailedWorkoutSyncEnabled(): Boolean = true
    override suspend fun isHealthConnectEnabled(): Boolean = true
    override suspend fun storeSyncStatus(summary: String, inProgress: Boolean): Boolean {
        statusMessages.add(summary to inProgress)
        return true
    }
}

internal val testHealthConnectStringProvider = object : HealthConnectStringProvider {
    override fun getString(resourceId: Int, vararg arguments: Any): String = "$resourceId ${arguments.joinToString()}".trim()
}

internal class TestHealthConnectSyncStateRepository : HealthConnectSyncStateRepository {
    private val cursors = mutableMapOf<Pair<String, HealthConnectDataType>, Instant>()
    private val sleepRows = mutableMapOf<String, List<SleepSessionRow>>()
    val resetDataTypes = mutableSetOf<HealthConnectDataType>()

    fun cursor(gbDevice: GBDevice, dataType: HealthConnectDataType): Instant? =
        cursors[gbDevice.address to dataType]

    override suspend fun loadCursor(gbDevice: GBDevice, dataType: HealthConnectDataType): Instant? =
        cursors[gbDevice.address to dataType]

    override suspend fun loadSleepRows(gbDevice: GBDevice): List<SleepSessionRow> = sleepRows[gbDevice.address].orEmpty()

    override suspend fun resetSyncState(gbDevice: GBDevice, dataType: HealthConnectDataType) {
        cursors.remove(gbDevice.address to dataType)
        if (dataType == HealthConnectDataType.SLEEP) sleepRows.remove(gbDevice.address)
    }

    override suspend fun resetSyncStates(dataTypes: Set<HealthConnectDataType>) {
        resetDataTypes.addAll(dataTypes)
        cursors.keys.removeAll { it.second in dataTypes }
    }

    override suspend fun clearAll() {
        cursors.clear()
        sleepRows.clear()
    }

    override suspend fun commitProgress(
        gbDevice: GBDevice,
        dataType: HealthConnectDataType,
        timestamp: Instant,
        sleepRows: List<SleepSessionRow>?
    ) {
        cursors[gbDevice.address to dataType] = timestamp
        if (sleepRows != null) this.sleepRows[gbDevice.address] = sleepRows
    }
}

internal fun testHealthConnectSyncServices(
    recordWriter: RecordWriter = RecordWriter { _, _ -> 0 },
    sampleReader: HealthConnectSampleReader = Mockito.mock(HealthConnectSampleReader::class.java),
    settings: TestHealthConnectSettings = TestHealthConnectSettings(),
    deviceLookup: HealthConnectDeviceLookup = Mockito.mock(HealthConnectDeviceLookup::class.java)
): HealthConnectSyncServices = HealthConnectSyncServices(
    sampleReader = sampleReader,
    permissionStore = settings,
    userSettings = settings,
    statusStore = settings,
    deviceLookup = deviceLookup,
    stringProvider = testHealthConnectStringProvider,
    workoutRepository = Mockito.mock(HealthConnectWorkoutRepository::class.java),
    workoutFailureRepository = Mockito.mock(HealthConnectWorkoutFailureRepository::class.java),
    recordWriter = recordWriter
)

internal fun testHealthConnectSyncRunner(
    client: HealthConnectClient,
    services: HealthConnectSyncServices = testHealthConnectSyncServices(),
    stateRepository: HealthConnectSyncStateRepository = TestHealthConnectSyncStateRepository(),
    permissionChangeChecker: HealthConnectPermissionChangeChecker = HealthConnectPermissionChangeChecker {}
): HealthConnectSyncRunner = HealthConnectSyncRunner(
    healthConnectClientFactory = HealthConnectClientFactory { client },
    permissionChangeChecker = permissionChangeChecker,
    runConfiguration = testRunConfiguration(),
    services = services,
    stateRepository = stateRepository,
    executionFactory = androidHealthConnectDataTypeExecutionFactory(stateRepository, services)
)

internal fun testHealthConnectSyncRunnerWithoutClient(
    services: HealthConnectSyncServices = testHealthConnectSyncServices(),
    stateRepository: HealthConnectSyncStateRepository = TestHealthConnectSyncStateRepository()
): HealthConnectSyncRunner = HealthConnectSyncRunner(
    healthConnectClientFactory = HealthConnectClientFactory { null },
    permissionChangeChecker = HealthConnectPermissionChangeChecker {},
    runConfiguration = testRunConfiguration(),
    services = services,
    stateRepository = stateRepository,
    executionFactory = androidHealthConnectDataTypeExecutionFactory(stateRepository, services)
)

private fun testRunConfiguration(): SyncRunConfiguration {
    val zoneId = ZoneId.of("UTC")
    return SyncRunConfiguration(Clock.system(zoneId), zoneId)
}
