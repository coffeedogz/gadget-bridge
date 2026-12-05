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
package nodomain.freeyourgadget.gadgetbridge.database.schema;

import android.database.sqlite.SQLiteDatabase;

import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.database.DBUpdateScript;
import nodomain.freeyourgadget.gadgetbridge.entities.PolarPftpActivitySampleDao;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample;

/**
 * Development builds created the Polar sample table without the kind column. Add it, and mark the
 * minutes with data as activity, as those builds showed them.
 */
public class GadgetbridgeUpdate_165 implements DBUpdateScript {
    @Override
    public void upgradeSchema(final SQLiteDatabase db) {
        final String rawKind = PolarPftpActivitySampleDao.Properties.RawKind.columnName;
        if (DBHelper.addColumnIfNotExist(PolarPftpActivitySampleDao.TABLENAME, rawKind,
                "INTEGER NOT NULL DEFAULT " + ActivitySample.NOT_MEASURED, db)) {
            db.execSQL("UPDATE " + PolarPftpActivitySampleDao.TABLENAME
                    + " SET " + rawKind + " = " + ActivityKind.ACTIVITY.getCode()
                    + " WHERE " + PolarPftpActivitySampleDao.Properties.Steps.columnName + " >= 0"
                    + " OR " + PolarPftpActivitySampleDao.Properties.HeartRate.columnName + " > 0");
        }
    }

    @Override
    public void downgradeSchema(final SQLiteDatabase db) {
    }
}
