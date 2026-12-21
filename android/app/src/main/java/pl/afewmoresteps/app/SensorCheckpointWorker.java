package pl.afewmoresteps.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.provider.Settings;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Uploads an infrequent server-side sensor checkpoint without blocking sensor callbacks. */
public final class SensorCheckpointWorker {
    private static final String PREF_ATTEMPT = "sensor_checkpoint_attempt_at";
    private static final long MIN_INTERVAL_MS = TimeUnit.MINUTES.toMillis(15);
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static volatile boolean inFlight;

    private SensorCheckpointWorker() { }

    public static void maybeStore(Context context, long sensorTotal, long bootCount) {
        if (context == null || sensorTotal < 0L) return;
        String token = StepsStore.token(context);
        if (token == null || token.isEmpty()) return;
        if (inFlight) return;

        SharedPreferences prefs = StepsStore.prefs(context);
        long now = System.currentTimeMillis();
        long lastAttempt = prefs.getLong(PREF_ATTEMPT, 0L);
        if (now - lastAttempt < MIN_INTERVAL_MS) return;

        String deviceId;
        try {
            deviceId = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
        } catch (Exception error) {
            deviceId = null;
        }
        if (deviceId == null || deviceId.trim().isEmpty()) return;

        String bootSessionId;
        if (bootCount >= 0L) {
            bootSessionId = "boot-" + bootCount;
        } else {
            long bootEpochMinute = (System.currentTimeMillis() - SystemClock.elapsedRealtime()) / 60000L;
            bootSessionId = "boot-" + bootEpochMinute;
        }
        long lifetimeTotal = StepsStore.total(context);
        String finalDeviceId = deviceId;
        prefs.edit().putLong(PREF_ATTEMPT, now).apply();
        inFlight = true;

        EXECUTOR.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("deviceId", finalDeviceId);
                body.put("bootSessionId", bootSessionId);
                body.put("sensorTotal", sensorTotal);
                body.put("lifetimeTotal", lifetimeTotal);
                NativeApi.requestAt(NativeApi.UI_EDITOR_URL, "/v1/sensor/checkpoint", "POST", body, token);
            } catch (Exception error) {
                android.util.Log.w("AFMS-Pedometer", "Sensor checkpoint upload failed", error);
                prefs.edit().putLong(PREF_ATTEMPT, Math.max(0L, now - MIN_INTERVAL_MS + TimeUnit.MINUTES.toMillis(2))).apply();
            } finally {
                inFlight = false;
            }
        });
    }
}
