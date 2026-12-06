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
    along with this program.  If not, see <http://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.adapter;

import androidx.fragment.app.Fragment;

import nodomain.freeyourgadget.gadgetbridge.activities.charts.arrhythmia.ArrhythmiaDailyFragment;
import nodomain.freeyourgadget.gadgetbridge.activities.charts.arrhythmia.ArrhythmiaPeriodFragment;

public class ArrhythmiaFragmentAdapter extends NestedFragmentAdapter {
    public ArrhythmiaFragmentAdapter(Fragment fragment) {
        super(fragment);
    }

    @Override
    public Fragment createFragment(int position) {
        switch (position) {
            case 1:
                return ArrhythmiaPeriodFragment.newInstance(7);
            case 2:
                return ArrhythmiaPeriodFragment.newInstance(30);
            case 0:
            default:
                return new ArrhythmiaDailyFragment();
        }
    }
}
