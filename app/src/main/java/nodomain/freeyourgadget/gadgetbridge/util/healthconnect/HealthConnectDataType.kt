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

/** Health Connect domain categories. */
internal enum class HealthConnectDataType {
    ACTIVITY,
    FLOORS_CLIMBED,
    SLEEP,
    VO2MAX,
    HRV,
    WEIGHT,
    HEIGHT,
    BODY_COMPOSITION,
    BODY_FAT,
    BONE_MASS,
    BODY_WATER_MASS,
    LEAN_BODY_MASS,
    SPO2,
    TEMPERATURE,
    RESPIRATORY_RATE,
    RESTING_HEART_RATE,
    BASAL_METABOLIC_RATE,
    BLOOD_GLUCOSE,
    BLOOD_PRESSURE,
    HYDRATION,
    WORKOUTS
}

internal enum class RecordingMethod {
    AUTOMATIC,
    ACTIVELY_RECORDED,
    MANUAL_ENTRY
}