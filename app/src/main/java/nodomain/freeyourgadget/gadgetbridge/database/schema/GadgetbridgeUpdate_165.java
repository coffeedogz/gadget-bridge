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
import nodomain.freeyourgadget.gadgetbridge.entities.HuaweiArrhythmiaSampleDao;

public class GadgetbridgeUpdate_165 implements DBUpdateScript {
    @Override
    public void upgradeSchema(final SQLiteDatabase db) {
        if (DBHelper.existsColumn(HuaweiArrhythmiaSampleDao.TABLENAME,
                HuaweiArrhythmiaSampleDao.Properties.IrregularHeartbeat.columnName, db)) {
            return;
        }
        db.execSQL("CREATE TABLE IF NOT EXISTS \"" + HuaweiArrhythmiaSampleDao.TABLENAME + "\" (" +
                "\"" + HuaweiArrhythmiaSampleDao.Properties.Timestamp.columnName + "\" INTEGER NOT NULL ," +
                "\"" + HuaweiArrhythmiaSampleDao.Properties.DeviceId.columnName + "\" INTEGER NOT NULL ," +
                "\"" + HuaweiArrhythmiaSampleDao.Properties.UserId.columnName + "\" INTEGER NOT NULL ," +
                "\"" + HuaweiArrhythmiaSampleDao.Properties.LastTimestamp.columnName + "\" INTEGER NOT NULL ," +
                "\"" + HuaweiArrhythmiaSampleDao.Properties.MeasureType.columnName + "\" INTEGER NOT NULL ," +
                "\"" + HuaweiArrhythmiaSampleDao.Properties.IrregularHeartbeat.columnName + "\" INTEGER NOT NULL ," +
                "PRIMARY KEY (\"" + HuaweiArrhythmiaSampleDao.Properties.Timestamp.columnName + "\" ,\"" +
                HuaweiArrhythmiaSampleDao.Properties.DeviceId.columnName + "\") ON CONFLICT REPLACE) WITHOUT ROWID;");
        db.execSQL("CREATE INDEX IF NOT EXISTS IDX_HUAWEI_ARRHYTHMIA_SAMPLE_LAST_TIMESTAMP ON " +
                HuaweiArrhythmiaSampleDao.TABLENAME + " (\"" +
                HuaweiArrhythmiaSampleDao.Properties.LastTimestamp.columnName + "\");");
    }

    @Override
    public void downgradeSchema(final SQLiteDatabase db) {
    }
}
