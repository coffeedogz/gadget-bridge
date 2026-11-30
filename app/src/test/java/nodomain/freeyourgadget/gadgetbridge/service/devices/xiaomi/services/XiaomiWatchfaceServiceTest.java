/*  Copyright (C) 2026 jordanmontt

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.services;

import org.junit.Assert;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.Collections;

import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventAppInfo;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.Watchface;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.WatchfaceInfo;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.WatchfaceList;
import nodomain.freeyourgadget.gadgetbridge.proto.xiaomi.XiaomiProto;
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.XiaomiSupport;

public class XiaomiWatchfaceServiceTest {
    /**
     * Watchface list of a Redmi Smart Band 2 (firmware 2.1.78) right after an upload: the face being
     * installed has a text in place of its id.
     */
    @Test
    public void faceBeingInstalledIsLeftOutOfTheList() {
        final XiaomiSupport support = Mockito.mock(XiaomiSupport.class);
        final XiaomiRpkService apps = Mockito.mock(XiaomiRpkService.class);
        Mockito.doReturn(Collections.emptyList()).when(apps).getInstalledAppsCache();
        Mockito.when(support.getRpkService()).thenReturn(apps);
        final XiaomiWatchfaceService service = new XiaomiWatchfaceService(support);

        service.handleCommand(XiaomiProto.Command.newBuilder()
                .setType(XiaomiWatchfaceService.COMMAND_TYPE)
                .setSubtype(XiaomiWatchfaceService.CMD_WATCHFACE_LIST)
                .setWatchface(Watchface.newBuilder().setWatchfaceList(WatchfaceList.newBuilder()
                        .addWatchface(WatchfaceInfo.newBuilder().setId("269110001").setName("Digital show").setActive(true))
                        .addWatchface(WatchfaceInfo.newBuilder().setId("Dial install...").setName("Retro LCD").setCanDelete(true))))
                .build());

        final ArgumentCaptor<GBDeviceEventAppInfo> listed = ArgumentCaptor.forClass(GBDeviceEventAppInfo.class);
        Mockito.verify(support).evaluateGBDeviceEvent(listed.capture());
        Assert.assertEquals(1, listed.getValue().apps.length);
        Assert.assertEquals(XiaomiWatchfaceService.toWatchfaceUUID("269110001"), listed.getValue().apps[0].getUUID());
    }
}
