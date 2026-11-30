package nodomain.freeyourgadget.gadgetbridge.devices

import java.io.File
import java.io.IOException
import nodomain.freeyourgadget.gadgetbridge.GBException
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.permissions.DevicePermission

/**
 * What Gadgetbridge does for a device it knows about, apart from talking to it: its files, the permissions its
 * features need, and deleting it.
 */
interface DeviceManagement {
    /**
     * Deletes all information, including all related database content about the
     * given device.
     */
    @Throws(GBException::class)
    fun deleteDevice(device: GBDevice, deleteFiles: Boolean, progress: DeviceDeletionProgress?)

    /**
     * Returns the dedicated writable export directory for this device.
     */
    @Throws(IOException::class)
    fun getWritableExportDirectory(device: GBDevice, createIfRequired: Boolean): File

    /**
     * Returns the dedicated cache directory of this device.
     * This directory will be deleted when the device is deleted.
     */
    fun getDeviceCacheDir(device: GBDevice): File

    /**
     * Returns the permissions that the device needs on this phone, with the section (recommended or optional),
     * and the rationale for each.
     */
    fun getPermissions(device: GBDevice): List<DevicePermission>
}
