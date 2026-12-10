package nodomain.freeyourgadget.gadgetbridge.externalevents.weatherpush;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;

/** Bound by the UnifiedPush distributor to raise this app's process importance. Does nothing else. */
public class WeatherPushForegroundService extends Service {
    @Override
    public IBinder onBind(Intent intent) {
        return new Binder();
    }
}
