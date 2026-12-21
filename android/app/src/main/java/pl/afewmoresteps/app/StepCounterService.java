package pl.afewmoresteps.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.provider.Settings;

import java.util.concurrent.TimeUnit;

/**
 * Foreground pedometer.
 *
 * The cumulative Android STEP_COUNTER is the source of truth. STEP_DETECTOR is
 * registered in parallel and is used only when the counter stops producing
 * events. Detector fallback deltas are reconciled against the next cumulative
 * counter sample, preventing normal double counting across sensor recovery.
 */
public class StepCounterService extends Service implements SensorEventListener {
    private static final String CHANNEL = "afms_step_counter";
    private static final int NOTIFICATION_ID = 41;
    private static final long MIN_STEP_GAP_MS = 260;
    private static final long MAX_STEP_GAP_MS = 2100;
    private static final long COUNTER_STALE_MS = 2800;
    private static final long MAX_REASONABLE_DELTA = 1_000_000L;

    private SensorManager manager;
    private Sensor stepDetector;
    private Sensor stepCounter;
    private Sensor linearAcceleration;
    private Sensor accelerometer;

    private boolean counterRegistered;
    private boolean detectorRegistered;
    private boolean motionRegistered;
    private String sensorMode = "unavailable";

    private long serviceStartedAt;
    private long lastCounterEventAt;
    private long lastDetectorStepNs;
    private long lastUploadAt;
    private long lastNotificationUpdateAt;

    // Accelerometer-only fallback state.
    private float gravityX, gravityY, gravityZ;
    private boolean gravityReady;
    private float smoothDynamic;
    private float peakValue;
    private long peakTimeMs;
    private long lastFallbackPeakMs;
    private long previousIntervalMs;
    private int consistentIntervals;

    @Override public void onCreate() {
        super.onCreate();
        serviceStartedAt = SystemClock.elapsedRealtime();
        createChannel();
        manager = (SensorManager) getSystemService(SENSOR_SERVICE);
        startAsForeground();

        if (manager == null) {
            saveSensorStatus(false, "unavailable");
            updateNotification();
            return;
        }

        stepCounter = manager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
        stepDetector = manager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR);
        linearAcceleration = manager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
        accelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);

        // Register both hardware sensors. The cumulative counter stays authoritative.
        if (stepCounter != null) {
            counterRegistered = safeRegister(stepCounter, SensorManager.SENSOR_DELAY_NORMAL);
        }
        if (stepDetector != null) {
            detectorRegistered = safeRegister(stepDetector, SensorManager.SENSOR_DELAY_NORMAL);
        }

        if (counterRegistered) {
            sensorMode = detectorRegistered ? "step_counter+step_detector_fallback" : "step_counter";
        } else if (detectorRegistered) {
            sensorMode = "step_detector";
        } else {
            Sensor motion = linearAcceleration != null ? linearAcceleration : accelerometer;
            if (motion != null) motionRegistered = safeRegister(motion, SensorManager.SENSOR_DELAY_GAME);
            if (motionRegistered) sensorMode = linearAcceleration != null ? "linear_accel_filtered" : "accel_filtered";
        }

        saveSensorStatus(counterRegistered || detectorRegistered || motionRegistered, sensorMode);
        updateNotification();
    }

    private boolean safeRegister(Sensor sensor, int delay) {
        try {
            return manager != null && manager.registerListener(this, sensor, delay);
        } catch (SecurityException | IllegalArgumentException error) {
            return false;
        }
    }

    private void saveSensorStatus(boolean ready, String mode) {
        StepsStore.prefs(this).edit()
                .putBoolean("sensor_ready", ready)
                .putString("sensor_mode", mode)
                .putLong("sensor_last_health_at", System.currentTimeMillis())
                .apply();
    }

    private void startAsForeground() {
        Notification notification = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                startForeground(NOTIFICATION_ID, notification,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH);
                return;
            } catch (Exception ignored) { }
        }
        startForeground(NOTIFICATION_ID, notification);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        updateNotification();
        maybeSync(true);
        return START_STICKY;
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (event == null || event.sensor == null || event.values == null || event.values.length == 0) return;
        int type = event.sensor.getType();

        if (type == Sensor.TYPE_STEP_COUNTER && counterRegistered) {
            handleHardwareCounter(event.values[0]);
            return;
        }
        if (type == Sensor.TYPE_STEP_DETECTOR && detectorRegistered) {
            handleDetectorStep(event.timestamp);
            return;
        }
        if ((type == Sensor.TYPE_LINEAR_ACCELERATION || type == Sensor.TYPE_ACCELEROMETER) && motionRegistered) {
            handleFilteredMotion(event);
        }
    }

    private void handleHardwareCounter(float rawValue) {
        if (Float.isNaN(rawValue) || Float.isInfinite(rawValue) || rawValue < 0f) return;
        long current = Math.round(rawValue);
        long now = SystemClock.elapsedRealtime();
        long bootCount = currentBootCount();

        android.content.SharedPreferences prefs = StepsStore.prefs(this);
        boolean initialized = prefs.getBoolean("sensor_initialized", false);
        long previous = prefs.getLong("sensor_last", -1L);
        long storedBoot = prefs.getLong("sensor_boot_count", -1L);
        long pendingFallback = prefs.getLong("sensor_fallback_pending", 0L);
        long pendingBoot = prefs.getLong("sensor_fallback_boot", -1L);

        long delta = 0L;
        boolean sameBoot = bootCount < 0L || storedBoot < 0L || bootCount == storedBoot;
        long fallbackForThisBoot = (bootCount < 0L || pendingBoot < 0L || pendingBoot == bootCount)
                ? pendingFallback : 0L;

        if (!initialized || previous < 0L) {
            // First installation: establish a baseline, never import historical steps.
            // Any detector steps counted before the first sample are already included in this baseline.
            delta = 0L;
        } else if (!sameBoot || current < previous) {
            // A reboot or hardware-counter reset starts a new cumulative epoch.
            delta = Math.max(0L, current - fallbackForThisBoot);
        } else {
            delta = Math.max(0L, current - previous - fallbackForThisBoot);
        }

        // There is no 250-step batch rejection: Android legitimately batches sensor events.
        // This extreme ceiling protects local storage from corrupt sensor firmware data.
        if (delta > MAX_REASONABLE_DELTA) {
            StepsStore.prefs(this).edit()
                    .putLong("sensor_last", current)
                    .putBoolean("sensor_initialized", true)
                    .putLong("sensor_fallback_pending", 0L)
                    .putLong("sensor_boot_count", bootCount)
                    .putLong("sensor_fallback_boot", bootCount)
                    .apply();
            lastCounterEventAt = now;
            android.util.Log.w("AFMS-Pedometer", "Ignored implausible counter delta: " + delta);
            return;
        }

        StepsStore.prefs(this).edit()
                .putLong("sensor_last", current)
                .putBoolean("sensor_initialized", true)
                .putLong("sensor_fallback_pending", 0L)
                .putLong("sensor_boot_count", bootCount)
                .putLong("sensor_fallback_boot", bootCount)
                .putLong("sensor_last_event_at", System.currentTimeMillis())
                .apply();

        lastCounterEventAt = now;
        SensorCheckpointWorker.maybeStore(this, current, bootCount);
        if (delta > 0L) acceptSteps(delta);
        updateSensorHealth();
    }

    private long currentBootCount() {
        try {
            return Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        } catch (Exception ignored) {
            return -1L;
        }
    }

    private void handleDetectorStep(long timestampNs) {
        if (timestampNs <= 0L) return;
        if (lastDetectorStepNs != 0L && timestampNs - lastDetectorStepNs < MIN_STEP_GAP_MS * 1_000_000L) return;
        lastDetectorStepNs = timestampNs;

        if (!counterRegistered) {
            acceptSteps(1L);
            return;
        }

        long now = SystemClock.elapsedRealtime();
        long lastCounter = lastCounterEventAt == 0L ? serviceStartedAt : lastCounterEventAt;
        if (now - lastCounter < COUNTER_STALE_MS) return;

        // The hardware counter has stopped updating. Count detector events provisionally.
        acceptSteps(1L);
        android.content.SharedPreferences prefs = StepsStore.prefs(this);
        long oldPending = prefs.getLong("sensor_fallback_pending", 0L);
        long pendingBoot = prefs.getLong("sensor_fallback_boot", -1L);
        long boot = currentBootCount();
        if (pendingBoot >= 0L && boot >= 0L && pendingBoot != boot) oldPending = 0L;
        prefs.edit()
                .putLong("sensor_fallback_pending", oldPending + 1L)
                .putLong("sensor_fallback_boot", boot)
                .apply();
    }

    private void acceptSteps(long count) {
        if (count <= 0L) return;
        StepsStore.add(this, count);
        publishStepUpdate();
        updateNotificationThrottled();
        maybeSync(false);
    }

    private void handleFilteredMotion(SensorEvent event) {
        float dynamic;
        if (event.sensor.getType() == Sensor.TYPE_LINEAR_ACCELERATION) {
            float x = event.values[0], y = event.values[1], z = event.values[2];
            dynamic = (float) Math.sqrt(x * x + y * y + z * z);
        } else {
            float x = event.values[0], y = event.values[1], z = event.values[2];
            if (!gravityReady) {
                gravityX = x; gravityY = y; gravityZ = z;
                gravityReady = true;
                return;
            }
            gravityX = 0.88f * gravityX + 0.12f * x;
            gravityY = 0.88f * gravityY + 0.12f * y;
            gravityZ = 0.88f * gravityZ + 0.12f * z;
            float dx = x - gravityX, dy = y - gravityY, dz = z - gravityZ;
            dynamic = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        }

        smoothDynamic = 0.72f * smoothDynamic + 0.28f * dynamic;
        long now = event.timestamp / 1_000_000L;

        if (smoothDynamic > peakValue) {
            peakValue = smoothDynamic;
            peakTimeMs = now;
        } else if (peakValue > 0.85f && now - peakTimeMs >= 65L && smoothDynamic < peakValue * 0.72f) {
            float amplitude = peakValue;
            long time = peakTimeMs;
            peakValue = 0f;
            if (amplitude >= 0.95f) acceptFallbackPeak(time);
        } else if (peakValue > 0f && now - peakTimeMs > 320L) {
            peakValue = 0f;
        }
    }

    private void acceptFallbackPeak(long peakAt) {
        if (lastFallbackPeakMs == 0L) {
            lastFallbackPeakMs = peakAt;
            previousIntervalMs = 0L;
            consistentIntervals = 0;
            return;
        }

        long interval = peakAt - lastFallbackPeakMs;
        if (interval < MIN_STEP_GAP_MS || interval > MAX_STEP_GAP_MS) {
            lastFallbackPeakMs = peakAt;
            previousIntervalMs = 0L;
            consistentIntervals = 0;
            return;
        }

        boolean stable = previousIntervalMs == 0L ||
                Math.abs(interval - previousIntervalMs) <= Math.max(300L, previousIntervalMs * 0.45f);
        if (stable) {
            consistentIntervals++;
            // Start counting after the first walking-like interval; reject isolated impacts.
            if (consistentIntervals >= 1) acceptSteps(1L);
        } else {
            consistentIntervals = 0;
        }
        previousIntervalMs = interval;
        lastFallbackPeakMs = peakAt;
    }

    private void updateSensorHealth() {
        StepsStore.prefs(this).edit()
                .putLong("sensor_last_health_at", System.currentTimeMillis())
                .putString("sensor_mode", sensorMode)
                .putBoolean("sensor_ready", counterRegistered || detectorRegistered || motionRegistered)
                .apply();
    }

    private void publishStepUpdate() {
        Intent update = new Intent(MainActivity.ACTION_STEPS_UPDATED);
        update.setPackage(getPackageName());
        sendBroadcast(update);
    }

    private void maybeSync(boolean force) {
        long now = System.currentTimeMillis();
        if (!StepsStore.token(this).isEmpty() &&
                (force || now - lastUploadAt > TimeUnit.MINUTES.toMillis(3))) {
            lastUploadAt = now;
            SyncWorker.sync(this);
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL, "Licznik kroków", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Automatyczne zliczanie kroków przez czujnik telefonu");
            channel.setShowBadge(false);
            NotificationManager notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (notificationManager != null) notificationManager.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        long today = StepsStore.today(this);
        return builder
                .setContentTitle("A Few More Steps")
                .setContentText("Krokomierz działa w tle · " + today + " kroków dzisiaj")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setShowWhen(false)
                .build();
    }

    private void updateNotificationThrottled() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastNotificationUpdateAt >= 3000L) {
            lastNotificationUpdateAt = now;
            updateNotification();
        }
    }

    private void updateNotification() {
        lastNotificationUpdateAt = SystemClock.elapsedRealtime();
        NotificationManager notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (notificationManager != null) notificationManager.notify(NOTIFICATION_ID, buildNotification());
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        if (manager != null) {
            try { manager.unregisterListener(this); } catch (Exception ignored) { }
        }
        maybeSync(true);
        super.onDestroy();
    }
}
