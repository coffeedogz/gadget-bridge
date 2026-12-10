package nodomain.freeyourgadget.gadgetbridge.externalevents.weatherpush;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;

public class WeatherPushReceiver extends BroadcastReceiver {
    private static final Logger LOG = LoggerFactory.getLogger(WeatherPushReceiver.class);
    private static final int MAX_ID_BYTES = 100;

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (intent == null || intent.getAction() == null) return;

        // Receiver is exported: ignore anything that does not carry our current token.
        final String token = intent.getStringExtra("token");
        final String known = WeatherPush.peekToken(ctx);
        if (token == null || !token.equals(known)) {
            LOG.warn("unknown token, ignoring {}", intent.getAction());
            return;
        }

        switch (intent.getAction()) {
            case "org.unifiedpush.android.connector.NEW_ENDPOINT": {
                String ep = intent.getStringExtra("endpoint");
                if (ep == null) return; // required extra missing: ignore request
                WeatherPush.prefs(ctx).edit().putString("endpoint", ep).apply();
                WeatherPush.setStatus(ctx, "registered");
                ackIfPresent(ctx, intent, token);
                break;
            }
            case "org.unifiedpush.android.connector.REGISTRATION_FAILED":
                // Spec: ignore if an endpoint was already received for this token.
                if (WeatherPush.endpoint(ctx) != null) return;
                WeatherPush.setStatus(ctx, "failed: " + intent.getStringExtra("reason")
                    + " (enable UnifiedPush in Ntfy settings)");
                WeatherPush.resetToken(ctx); // Spec: use a new token for the next registration.
                break;
            case "org.unifiedpush.android.connector.UNREGISTERED":
                WeatherPush.prefs(ctx).edit().remove("endpoint").apply();
                WeatherPush.resetToken(ctx);
                WeatherPush.setStatus(ctx, "unregistered");
                break;
            case "org.unifiedpush.android.connector.MESSAGE": {
                byte[] b = intent.getByteArrayExtra("bytesMessage");
                if (b == null) return;
                ackIfPresent(ctx, intent, token); // acknowledge reception first
                String json = new String(b, StandardCharsets.UTF_8);
                try {
                    new JSONObject(json); // validate only
                } catch (Exception e) {
                    LOG.warn("invalid json: {}", e.getMessage());
                    return;
                }
                Intent w = new Intent(WeatherPush.ACTION_GENERIC_WEATHER);
                w.setPackage(ctx.getPackageName());
                w.putExtra("WeatherJson", json);
                ctx.sendBroadcast(w);
                LOG.info("forwarded weather, {} bytes", b.length);
                break;
            }
            case "org.unifiedpush.android.connector.TEMP_UNAVAILABLE":
                WeatherPush.setStatus(ctx, "push server temporarily unavailable");
                break;
            default:
                break;
        }
    }

    private static void ackIfPresent(Context ctx, Intent intent, String token) {
        String id = intent.getStringExtra("id");
        if (id == null) return;
        if (id.getBytes(StandardCharsets.UTF_8).length > MAX_ID_BYTES) {
            LOG.warn("id is too long {}, ignoring", id.getBytes(StandardCharsets.UTF_8).length);
            return;
        }
        WeatherPush.ack(ctx, token, id);
        LOG.debug("ack sent");
    }
}
