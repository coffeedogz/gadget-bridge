/*
    Copyright (C) 2026 JPRG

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
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/
package nodomain.freeyourgadget.gadgetbridge.devices.coospo

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityTrackProvider
import nodomain.freeyourgadget.gadgetbridge.model.FitActivityTrackProvider
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.devices.coospo.CoospoCS500DeviceSupport
import java.util.regex.Pattern

/**
 * Coospo CS500 device support.
 *
 * I suppose that most parts of this class could be in the basis CoospoBikeComputerCoordinator as
 * I assume that other Coospo bike computers probably works similarly. But as I only have access
 * to a CS500 I cannot check it.
 */

class CoospoCS500Coordinator: CoospoBikeComputerCoordinator() {

    override fun isExperimental(): Boolean {
        return true
    }

    override fun getDeviceNameResource(): Int {
        return R.string.devicetype_coospo_cs500
    }

    // Advertising-Name looks like: "CS500-1234567"
    // (Suffix might be a serial number => Wildcard)
    override fun getSupportedDeviceName(): Pattern? {
        return Pattern.compile("^CS500.*")
    }

    override fun getDeviceSupportClass(device: GBDevice): Class<out DeviceSupport> {
        return CoospoCS500DeviceSupport::class.java
    }

    // The CS500 advertises with a static random address (first byte 0xC2), which the
    // Bluetooth stack can't tell apart from a public address without a recent scan result.
    override fun usesRandomBleAddress(): Boolean {
        return true
    }

    override fun supportsDataFetching(device: GBDevice): Boolean {
        return true
    }

    override fun supportsRecordedActivities(device: GBDevice): Boolean {
        return true
    }

    override fun getActivityTrackProvider(device: GBDevice, context: Context): ActivityTrackProvider {
        return FitActivityTrackProvider()
    }
}
