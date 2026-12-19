/*  Copyright (C) 2026 Sam Jeffery, José Rebelo, Dany Mestas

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
package nodomain.freeyourgadget.gadgetbridge.externalservices.dreeve

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.externalservices.ApiTokenStore

class DreeveTokenManager(context: Context) : ApiTokenStore(context, "dreeve_tokens", R.string.service_name_dreeve) {
    /** Dreeve issues its API tokens under a fixed prefix, so anything else is a typo. */
    override fun isLoggedIn(): Boolean = getApiToken()?.startsWith(TOKEN_PREFIX) == true

    companion object {
        const val TOKEN_PREFIX = "drv_"
    }
}
