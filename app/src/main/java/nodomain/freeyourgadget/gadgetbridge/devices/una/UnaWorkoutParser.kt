/*  Copyright (C) 2026 Toby Murray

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
package nodomain.freeyourgadget.gadgetbridge.devices.una

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.devices.garmin.GarminWorkoutParser
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice

/** Session summaries and record fallbacks from the same UNA FIT file, for sync and details. */
class UnaWorkoutParser(context: Context, device: GBDevice) :
    GarminWorkoutParser(context, device, UnaWorkoutSummaryResolver)
