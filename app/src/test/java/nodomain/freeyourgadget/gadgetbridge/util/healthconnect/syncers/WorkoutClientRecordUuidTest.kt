/*  Copyright (C) 2026 Gadgetbridge contributors

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details. */
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class WorkoutClientRecordUuidTest : TestBase() {
    @Test
    fun `given no stored UUID when generating workout ID then persist and reuse the UUID`() {
        val preferences = app.defaultSharedPreferences
        val preferenceKey = WorkoutSyncerUtils.WORKOUT_CLIENT_RECORD_UUID_PREFERENCE
        assertTrue(preferences.edit().remove(preferenceKey).commit())

        val deviceNamespace = "5b8f29f6-4d82-4c87-87c7-241ca645f42a"
        val recordKind = WorkoutSyncerUtils.RECORD_TYPE_SESSION
        val recordId = WorkoutSyncerUtils.workoutClientRecordId(deviceNamespace, recordKind, 1234L)
        val applicationUuid = preferences.getString(preferenceKey, null)

        assertNotNull(applicationUuid)
        val persistedUuid = requireNotNull(applicationUuid)
        assertEquals(persistedUuid, UUID.fromString(persistedUuid).toString())
        assertEquals(
            recordId,
            WorkoutSyncerUtils.workoutClientRecordId(deviceNamespace, recordKind, 1234L)
        )
        assertEquals(
            recordId,
            WorkoutSyncerUtils.workoutClientRecordId(deviceNamespace, recordKind, 1234L, persistedUuid)
        )
    }
}