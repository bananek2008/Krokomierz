package pl.afewmoresteps.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class RouteTrackingService extends Service implements LocationListener {
    public static final String ACTION_START = "pl.afewmoresteps.app.route.START";
    public static final String ACTION_STOP = "pl.afewmoresteps.app.route.STOP";
    private static final String CHANNEL = "afms_route_tracking";
    private static final int NOTIFICATION_ID = 52;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private LocationManager locationManager;
    private String routeId = "";
    private long stepsStart = 0;
    private boolean finished = false;

    @Override public void onCreate() {
        super.onCreate();
        locationManager = (LocationManager)getSystemService(LOCATION_SERVICE);
        createChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        startAsForeground();

        if (ACTION_STOP.equals(action)) {
            finishRoute();
            return START_NOT_STICKY;
        }

        if (intent != null) {
            routeId = intent.getStringExtra("route_id");
            stepsStart = intent.getLongExtra("steps_start", 0);
        }
        if (routeId == null || routeId.isEmpty()) {
            routeId = StepsStore.prefs(this).getString("active_route_id", "");
        }
        if (stepsStart <= 0) stepsStart = StepsStore.prefs(this).getLong("active_route_start_steps", 0);
        if (routeId.isEmpty()) {
            stopSelf();
            return START_NOT_STICKY;
        }

        StepsStore.prefs(this).edit()
                .putString("active_route_id", routeId)
                .putLong("active_route_start_steps", stepsStart)
                .apply();
        startTracking();
        return START_STICKY;
    }

    private void startTracking() {
        if (Build.VERSION.SDK_INT >= 23 &&
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
                checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            updateNotification("Brak dostępu do lokalizacji");
            return;
        }
        boolean active = false;
        try {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED &&
                    locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 5000, 3f, this);
                active = true;
            }
        } catch (Exception ignored) { }
        try {
            if ((checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                 checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) &&
                    locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 10000, 8f, this);
                active = true;
            }
        } catch (Exception ignored) { }
        if (!active) updateNotification("Oczekiwanie na zgodę lub sygnał GPS");
    }

    @Override public void onLocationChanged(Location location) {
        if (location == null || finished || routeId.isEmpty()) return;
        if (location.hasAccuracy() && location.getAccuracy() > 45f) return;

        android.content.SharedPreferences prefs = StepsStore.prefs(this);
        boolean hasPrevious = prefs.contains("route_last_lat") && prefs.contains("route_last_lon");
        double lastLat = Double.longBitsToDouble(prefs.getLong("route_last_lat", Double.doubleToLongBits(location.getLatitude())));
        double lastLon = Double.longBitsToDouble(prefs.getLong("route_last_lon", Double.doubleToLongBits(location.getLongitude())));
        double delta = 0;
        if (hasPrevious) {
            float[] results = new float[1];
            Location.distanceBetween(lastLat, lastLon, location.getLatitude(), location.getLongitude(), results);
            delta = results[0];
            if (delta < 3 || delta > 160) return;
        }

        prefs.edit()
                .putLong("route_last_lat", Double.doubleToLongBits(location.getLatitude()))
                .putLong("route_last_lon", Double.doubleToLongBits(location.getLongitude()))
                .apply();

        if (hasPrevious && delta > 0) {
            double total = prefs.getLong("active_route_distance_m", 0) + delta;
            prefs.edit().putLong("active_route_distance_m", Math.round(total)).apply();
        }

        final JSONObject point = new JSONObject();
        try {
            point.put("latitude", location.getLatitude());
            point.put("longitude", location.getLongitude());
            point.put("accuracy_m", location.hasAccuracy() ? location.getAccuracy() : JSONObject.NULL);
        } catch (Exception ignored) { }

        final String id = routeId;
        io.execute(() -> {
            try { NativeApi.request("/v1/routes/" + id + "/points", "POST", point, StepsStore.token(this)); }
            catch (Exception ignored) { }
        });

        long steps = Math.max(0, StepsStore.total(this) - stepsStart);
        long distance = prefs.getLong("active_route_distance_m", 0);
        updateNotification(String.format(java.util.Locale.forLanguageTag("pl-PL"),
                "%.2f km · %s kroków", distance / 1000.0, NumberFormatUtil.format(steps)));
    }

    private void finishRoute() {
        if (finished) return;
        finished = true;
        try { if (locationManager != null) locationManager.removeUpdates(this); } catch (Exception ignored) { }
        final String id = routeId == null || routeId.isEmpty()
                ? StepsStore.prefs(this).getString("active_route_id","") : routeId;
        final long distance = StepsStore.prefs(this).getLong("active_route_distance_m", 0);
        final long start = StepsStore.prefs(this).getLong("active_route_start_steps", stepsStart);
        final long steps = Math.max(0, StepsStore.total(this) - start);

        if (!id.isEmpty()) {
            io.execute(() -> {
                try {
                    JSONObject body = new JSONObject();
                    body.put("distance_m", distance);
                    body.put("steps", steps);
                    NativeApi.request("/v1/routes/" + id + "/finish", "POST", body, StepsStore.token(this));
                } catch (Exception ignored) { }
                clearRouteState();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            });
        } else {
            clearRouteState();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    private void clearRouteState() {
        StepsStore.prefs(this).edit()
                .remove("active_route_id")
                .remove("active_route_start_steps")
                .remove("active_route_distance_m")
                .remove("route_last_lat")
                .remove("route_last_lon")
                .apply();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "Rejestrowanie trasy",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Rejestruje trasę spaceru w tle.");
            channel.setShowBadge(false);
            ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(channel);
        }
    }

    private void startAsForeground() {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                startForeground(NOTIFICATION_ID, buildNotification("Uruchamianie GPS"),
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
                return;
            } catch (Exception ignored) { }
        }
        startForeground(NOTIFICATION_ID, buildNotification("Uruchamianie GPS"));
    }

    private Notification buildNotification(String status) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        return builder.setContentTitle("A Few More Steps · spacer")
                .setContentText(status)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setShowWhen(false)
                .build();
    }

    private void updateNotification(String text) {
        NotificationManager manager = (NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification(text));
    }

    @Override public void onProviderEnabled(String provider) { }
    @Override public void onProviderDisabled(String provider) { }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }

    @Override public void onDestroy() {
        try { if (locationManager != null) locationManager.removeUpdates(this); } catch (Exception ignored) { }
        io.shutdown();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private static final class NumberFormatUtil {
        static String format(long n) {
            return java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("pl-PL")).format(n);
        }
    }
}
