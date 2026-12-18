package pl.afewmoresteps.app;

import android.content.Context;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SyncWorker {
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private SyncWorker() {}
    public static void sync(Context context) {
        String token = StepsStore.token(context);
        if (token.isEmpty()) return;
        long steps = StepsStore.today(context);
        double distance = steps * StepsStore.strideCm(context) / 100.0;
        double calories = steps * StepsStore.weightKg(context) * 0.0005;
        String date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        EXECUTOR.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("steps", steps); body.put("distance_m", distance); body.put("calories_kcal", calories);
                body.put("date", date); body.put("activity_date", date); body.put("active_minutes", Math.max(0, steps / 100));
                Api.request("/activity", "POST", body, token);
            } catch (Exception ignored) { }
        });
    }
}
