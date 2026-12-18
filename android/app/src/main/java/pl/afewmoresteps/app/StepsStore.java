package pl.afewmoresteps.app;

import android.content.Context;
import android.content.SharedPreferences;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class StepsStore {
    private static final String FILE = "afms_steps";
    private StepsStore() {}
    public static SharedPreferences prefs(Context c) { return c.getSharedPreferences(FILE, Context.MODE_PRIVATE); }
    public static String todayKey() { return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date()); }
    public static long today(Context c) { return prefs(c).getLong("day_" + todayKey(), 0); }
    public static long total(Context c) { return prefs(c).getLong("lifetime", 0); }
    public static long record(Context c) { return prefs(c).getLong("record", 0); }
    public static void add(Context c, long delta) {
        if (delta <= 0) return;
        SharedPreferences p = prefs(c);
        String key = "day_" + todayKey();
        long day = p.getLong(key, 0) + delta;
        long total = p.getLong("lifetime", 0) + delta;
        long oldRecord = p.getLong("record", 0);
        long record = Math.max(oldRecord, day);
        SharedPreferences.Editor edit = p.edit()
                .putLong(key, day).putLong("lifetime", total).putLong("record", record)
                .putString("last_step_at", String.valueOf(System.currentTimeMillis()));
        if (day > oldRecord) {
            edit.putString("record_date", new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()));
        }
        edit.apply();
    }
    public static long stepsForDate(Context c, String key) { return prefs(c).getLong("day_" + key, 0); }
    public static double strideCm(Context c) { return prefs(c).getFloat("stride_cm", 72f); }
    public static double weightKg(Context c) { return prefs(c).getFloat("weight_kg", 70f); }
    public static String token(Context c) { return prefs(c).getString("auth_token", ""); }
    public static String email(Context c) { return prefs(c).getString("auth_email", ""); }
    public static boolean admin(Context c) { return prefs(c).getBoolean("is_admin", false); }
}
