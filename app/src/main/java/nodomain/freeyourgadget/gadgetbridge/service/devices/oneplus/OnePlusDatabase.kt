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
package nodomain.freeyourgadget.gadgetbridge.service.devices.oneplus

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import nodomain.freeyourgadget.gadgetbridge.GBDatabaseManager
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler

/**
 * Gives the driver, which Hilt doesn't create, access to the [GBDatabaseManager].
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface OnePlusDatabase {
    fun databaseManager(): GBDatabaseManager

    companion object {
        /** A database handler with the write lock; close it (`use { }`) when done. */
        fun acquire(context: Context): DBHandler = EntryPointAccessors
            .fromApplication(context.applicationContext, OnePlusDatabase::class.java)
            .databaseManager()
            .acquireWrite()
    }
}
