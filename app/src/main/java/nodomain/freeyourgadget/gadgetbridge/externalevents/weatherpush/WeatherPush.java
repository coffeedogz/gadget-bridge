package nodomain.freeyourgadget.gadgetbridge.externalevents.weatherpush;

import android.app.BroadcastOptions;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.UUID;

public final class WeatherPush {
    public static final String NTFY_PKG = "io.heckel.ntfy";
    static final String ACTION_REGISTER = "org.unifiedpush.android.distributor.REGISTER";
    static final String ACTION_UNREGISTER = "org.unifiedpush.android.distributor.UNREGISTER";
    static final String ACTION_MESSAGE_ACK = "org.unifiedpush.android.distributor.MESSAGE_ACK";
    static final String ACTION_GENERIC_WEATHER =
        "nodomain.freeyourgadget.gadgetbridge.ACTION_GENERIC_WEATHER";
    private static final String DUMMY_APP = "org.unifiedpush.dummy_app";

    private WeatherPush() {}

    static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("weather_push", Context.MODE_PRIVATE);
    }

    /** Current token; creates one on first use. */
    static synchronized String token(Context c) {
        SharedPreferences p = prefs(c);
        String t = p.getString("token", null);
        if (t == null) {
            t = UUID.randomUUID().toString();
            p.edit().putString("token", t).apply();
        }
        return t;
    }

    /** Current token, or null. Never creates one. */
    static String peekToken(Context c) {
        return prefs(c).getString("token", null);
    }

    static synchronized void resetToken(Context c) {
        prefs(c).edit().remove("token").apply();
    }

    public static String endpoint(Context c) {
        return prefs(c).getString("endpoint", null);
    }

    public static String status(Context c) {
        return prefs(c).getString("status", "not registered");
    }

    static void setStatus(Context c, String s) {
        prefs(c).edit().putString("status", s).apply();
    }

    public static void register(Context c) {
        Intent i = new Intent(ACTION_REGISTER);
        i.setPackage(NTFY_PKG);
        i.putExtra("token", token(c));
        send(c, i);
        setStatus(c, "register sent, waiting for endpoint");
    }

    public static void unregister(Context c) {
        String t = peekToken(c);
        if (t != null) {
            Intent i = new Intent(ACTION_UNREGISTER);
            i.setPackage(NTFY_PKG);
            i.putExtra("token", t);
            send(c, i);
        }
        // Spec: drop the token locally even if UNREGISTERED never arrives.
        prefs(c).edit().remove("endpoint").remove("token").apply();
        setStatus(c, "unregistered");
    }

    /** Acknowledge a distributor event that carried an id (MESSAGE, NEW_ENDPOINT). */
    static void ack(Context c, String token, String id) {
        Intent i = new Intent(ACTION_MESSAGE_ACK);
        i.setPackage(NTFY_PKG);
        i.putExtra("token", token);
        i.putExtra("id", id);
        c.sendBroadcast(i);
    }

    /** REGISTER/UNREGISTER: identity via FLAG_SHARE_IDENTITY (SDK>=34) or pi (SDK<34). */
    private static void send(Context c, Intent i) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            BroadcastOptions o = BroadcastOptions.makeBasic();
            o.setShareIdentityEnabled(true);
            c.sendBroadcast(i, null, o.toBundle());
        } else {
            Intent dummy = new Intent().setPackage(DUMMY_APP);
            i.putExtra("pi", PendingIntent.getBroadcast(c, 0, dummy, PendingIntent.FLAG_IMMUTABLE));
            c.sendBroadcast(i);
        }
    }
}
