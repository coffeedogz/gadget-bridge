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

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice

internal data class StandardHandlerDependencies(val sampleReader: HealthConnectSampleReader)

internal data class ActivityHandlerDependencies(
    val sampleReader: HealthConnectSampleReader,
    val workoutRepository: HealthConnectWorkoutRepository,
    val userSettings: HealthConnectUserSettings
)

internal data class SleepHandlerDependencies(
    val sampleReader: HealthConnectSampleReader,
    val stringProvider: HealthConnectStringProvider
)

internal data class TemperatureHandlerDependencies(
    val sampleReader: HealthConnectSampleReader
)

internal data class WorkoutHandlerDependencies(
    val workoutRepository: HealthConnectWorkoutRepository,
    val userSettings: HealthConnectUserSettings,
    val sampleReader: HealthConnectSampleReader,
    val workoutFailureRepository: HealthConnectWorkoutFailureRepository,
    val stringProvider: HealthConnectStringProvider
)

internal class HealthConnectDataTypeHandlerSessionFactory(
    private val services: HealthConnectSyncServices
) : HealthConnectDataTypeSessionProvider {
    override suspend fun start(
        dataType: HealthConnectDataType,
        device: GBDevice,
        repository: HealthConnectSyncStateRepository
    ): StartedDataTypeSession {
        val handler = HealthConnectDataTypeRegistry.definition(dataType).handler
        val session = when (handler) {
            is HealthConnectDataTypeHandler.Standard -> handler.startSession(
                device,
                StandardHandlerDependencies(services.sampleReader)
            )

            HealthConnectDataTypeHandler.Activity -> HealthConnectDataTypeHandler.Activity.startSession(
                device,
                ActivityHandlerDependencies(
                    sampleReader = services.sampleReader,
                    workoutRepository = services.workoutRepository,
                    userSettings = services.userSettings
                )
            )

            HealthConnectDataTypeHandler.Hydration -> HealthConnectDataTypeHandler.Hydration.startSession(
                device,
                StandardHandlerDependencies(services.sampleReader)
            )

            HealthConnectDataTypeHandler.Sleep -> HealthConnectDataTypeHandler.Sleep.startSession(
                device,
                repository,
                SleepHandlerDependencies(services.sampleReader, services.stringProvider)
            )

            HealthConnectDataTypeHandler.Temperature -> HealthConnectDataTypeHandler.Temperature.startSession(
                device,
                TemperatureHandlerDependencies(
                    sampleReader = services.sampleReader
                )
            )

            HealthConnectDataTypeHandler.Workouts -> HealthConnectDataTypeHandler.Workouts.startSession(
                device,
                WorkoutHandlerDependencies(
                    workoutRepository = services.workoutRepository,
                    userSettings = services.userSettings,
                    sampleReader = services.sampleReader,
                    workoutFailureRepository = services.workoutFailureRepository,
                    stringProvider = services.stringProvider
                )
            )
        }
        return StartedDataTypeSession(handler, session)
    }
}
