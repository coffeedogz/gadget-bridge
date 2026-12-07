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
import nodomain.freeyourgadget.gadgetbridge.entities.HuaweiArrhythmiaPpgSampleDao;

public class GadgetbridgeUpdate_166 implements DBUpdateScript {
    @Override
    public void upgradeSchema(final SQLiteDatabase db) {
        if (DBHelper.existsColumn(HuaweiArrhythmiaPpgSampleDao.TABLENAME,
                HuaweiArrhythmiaPpgSampleDao.Properties.FirstValley.columnName, db)) {
            return;
        }
        db.execSQL("CREATE TABLE IF NOT EXISTS \"" + HuaweiArrhythmiaPpgSampleDao.TABLENAME + "\" (" +
                "\"" + HuaweiArrhythmiaPpgSampleDao.Properties.Timestamp.columnName + "\" INTEGER NOT NULL ," +
                "\"" + HuaweiArrhythmiaPpgSampleDao.Properties.DeviceId.columnName + "\" INTEGER NOT NULL ," +
                "\"" + HuaweiArrhythmiaPpgSampleDao.Properties.UserId.columnName + "\" INTEGER NOT NULL ," +
                "\"" + HuaweiArrhythmiaPpgSampleDao.Properties.LastTimestamp.columnName + "\" INTEGER NOT NULL ," +
                "\"" + HuaweiArrhythmiaPpgSampleDao.Properties.RriArray.columnName + "\" BLOB NOT NULL ," +
                "\"" + HuaweiArrhythmiaPpgSampleDao.Properties.WaveClass.columnName + "\" BLOB NOT NULL ," +
                "\"" + HuaweiArrhythmiaPpgSampleDao.Properties.RriArrayLen.columnName + "\" INTEGER NOT NULL ," +
                "\"" + HuaweiArrhythmiaPpgSampleDao.Properties.FirstValley.columnName + "\" INTEGER NOT NULL ," +
                "\"" + HuaweiArrhythmiaPpgSampleDao.Properties.AccStatus.columnName + "\" TEXT ," +
                "PRIMARY KEY (\"" + HuaweiArrhythmiaPpgSampleDao.Properties.Timestamp.columnName + "\" ,\"" +
                HuaweiArrhythmiaPpgSampleDao.Properties.DeviceId.columnName + "\") ON CONFLICT REPLACE) WITHOUT ROWID;");
        db.execSQL("CREATE INDEX IF NOT EXISTS IDX_HUAWEI_ARRHYTHMIA_PPG_SAMPLE_LAST_TIMESTAMP ON " +
                HuaweiArrhythmiaPpgSampleDao.TABLENAME + " (\"" +
                HuaweiArrhythmiaPpgSampleDao.Properties.LastTimestamp.columnName + "\");");
    }

    @Override
    public void downgradeSchema(final SQLiteDatabase db) {
    }
}
