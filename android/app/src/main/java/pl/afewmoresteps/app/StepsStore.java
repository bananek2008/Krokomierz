package pl.afewmoresteps.app;

import android.content.Context;
import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

public final class StepsStore {
    private static final String FILE = "afms_steps";
    private StepsStore() {}

    public static SharedPreferences prefs(Context c) { return c.getSharedPreferences(FILE, Context.MODE_PRIVATE); }
    public static String todayKey() { return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date()); }
    public static long today(Context c) { return prefs(c).getLong("day_" + todayKey(), 0); }
    public static long total(Context c) { return prefs(c).getLong("lifetime", 0); }
    public static long record(Context c) { return prefs(c).getLong("record", 0); }

    public static void add(Context c, long delta) {
        addInternal(c, delta, -1L, false);
    }

    /** Adds a detector fallback step and its reconciliation offset atomically. */
    public static void addFallbackStep(Context c, long bootCount) {
        addInternal(c, 1L, bootCount, true);
    }

    private static void addInternal(Context c, long delta, long bootCount, boolean fallback) {
        if (delta <= 0) return;
        SharedPreferences p = prefs(c);
        String key = "day_" + todayKey();
        long day = p.getLong(key, 0) + delta;
        long total = p.getLong("lifetime", 0) + delta;
        long oldRecord = p.getLong("record", 0);
        long record = Math.max(oldRecord, day);
        SharedPreferences.Editor edit = p.edit()
                .putLong(key, day)
                .putLong("lifetime", total)
                .putLong("record", record)
                .putString("last_step_at", String.valueOf(System.currentTimeMillis()));
        if (day > oldRecord) {
            edit.putString("record_date", new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()));
        }
        if (fallback) {
            long pending = p.getLong("sensor_fallback_pending", 0L);
            long previousBoot = p.getLong("sensor_fallback_boot", -1L);
            if (bootCount >= 0L && previousBoot >= 0L && previousBoot != bootCount) pending = 0L;
            edit.putLong("sensor_fallback_pending", pending + delta)
                    .putLong("sensor_fallback_boot", bootCount);
        }
        edit.apply();
    }

    /**
     * Atomically advances the hardware sensor baseline and applies the reconciled
     * delta. A process death cannot persist the new baseline while losing its steps.
     */
    public static void applySensorCounterSample(Context c, long sensorTotal, long bootCount, long delta) {
        SharedPreferences p = prefs(c);
        SharedPreferences.Editor edit = p.edit()
                .putLong("sensor_last", Math.max(0L, sensorTotal))
                .putBoolean("sensor_initialized", true)
                .putLong("sensor_boot_count", bootCount)
                .putLong("sensor_fallback_pending", 0L)
                .putLong("sensor_fallback_boot", bootCount)
                .putLong("sensor_last_event_at", System.currentTimeMillis());
        if (delta > 0L) {
            String key = "day_" + todayKey();
            long day = p.getLong(key, 0L) + delta;
            long total = p.getLong("lifetime", 0L) + delta;
            long oldRecord = p.getLong("record", 0L);
            edit.putLong(key, day)
                    .putLong("lifetime", total)
                    .putLong("record", Math.max(oldRecord, day))
                    .putString("last_step_at", String.valueOf(System.currentTimeMillis()));
            if (day > oldRecord) {
                edit.putString("record_date", new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()));
            }
        }
        edit.apply();
    }

    public static void resetToday(Context c) {
        SharedPreferences p = prefs(c);
        String key = "day_" + todayKey();
        long previousToday = p.getLong(key, 0);
        long newTotal = Math.max(0, p.getLong("lifetime", 0) - previousToday);
        long best = 0;
        String bestDate = null;
        for (Map.Entry<String, ?> entry : p.getAll().entrySet()) {
            if (!entry.getKey().startsWith("day_") || entry.getKey().equals(key) || !(entry.getValue() instanceof Long)) continue;
            long value = (Long) entry.getValue();
            if (value > best) {
                best = value;
                bestDate = entry.getKey().substring(4);
            }
        }
        SharedPreferences.Editor edit = p.edit()
                .remove(key)
                .putLong("lifetime", newTotal)
                .putLong("record", best);
        if (bestDate != null) {
            try {
                String iso = bestDate.substring(0,4) + "-" + bestDate.substring(4,6) + "-" + bestDate.substring(6,8);
                edit.putString("record_date", iso);
            } catch (Exception ignored) { edit.remove("record_date"); }
        } else {
            edit.remove("record_date");
        }
        edit.apply();
    }

    public static void resetAllSteps(Context c) {
        SharedPreferences p = prefs(c);
        SharedPreferences.Editor edit = p.edit();
        for (String key : p.getAll().keySet()) {
            if (key.startsWith("day_")) edit.remove(key);
        }
        edit.putLong("lifetime", 0)
                .putLong("record", 0)
                .remove("record_date")
                .apply();
    }

    public static void resetAccountData(Context c) {
        resetAllSteps(c);
        prefs(c).edit()
                .remove("cached_activity")
                .remove("cached_cities")
                .remove("cached_diary")
                .remove("cached_places")
                .remove("cached_routes")
                .remove("cached_achievements")
                .remove("cached_settings")
                .putFloat("stride_cm", 72f)
                .putFloat("weight_kg", 70f)
                .remove("active_route_id")
                .remove("active_route_distance_m")
                .remove("active_route_steps")
                .putBoolean("sensor_ready", false)
                .putString("sensor_mode", "unavailable")
                .apply();
    }

    public static long stepsForDate(Context c, String key) { return prefs(c).getLong("day_" + key, 0); }
    public static double strideCm(Context c) { return prefs(c).getFloat("stride_cm", 72f); }
    public static double weightKg(Context c) { return prefs(c).getFloat("weight_kg", 70f); }
    public static String token(Context c) { return prefs(c).getString("auth_token", ""); }
    public static String email(Context c) { return prefs(c).getString("auth_email", ""); }
    public static boolean admin(Context c) { return prefs(c).getBoolean("is_admin", false); }
}
