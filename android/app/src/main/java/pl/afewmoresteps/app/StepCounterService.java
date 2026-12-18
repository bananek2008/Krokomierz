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

import java.util.concurrent.TimeUnit;

/**
 * Low-power pedometer service.
 *
 * Priority:
 *  1. Android STEP_DETECTOR (one hardware step event per step)
 *  2. Android STEP_COUNTER (cumulative hardware counter)
 *  3. Filtered accelerometer fallback (cadence + amplitude checks)
 *
 * There is intentionally no "count every strong shake" fallback.
 */
public class StepCounterService extends Service implements SensorEventListener {
    private static final String CHANNEL = "afms_step_counter";
    private static final int NOTIFICATION_ID = 41;
    private static final long MIN_STEP_GAP_MS = 260;
    private static final long MAX_STEP_GAP_MS = 1500;

    private SensorManager manager;
    private Sensor stepDetector;
    private Sensor stepCounter;
    private Sensor linearAcceleration;
    private Sensor accelerometer;

    private String sensorMode = "unavailable";
    private long lastCounterValue = -1;
    private long lastDetectorStepNs = 0;
    private long lastUploadAt = 0;
    private long lastNotificationUpdateAt = 0;

    // Filtered accelerometer fallback state.
    private float gravityX, gravityY, gravityZ;
    private boolean gravityReady = false;
    private float smoothDynamic = 0f;
    private float peakValue = 0f;
    private long peakTimeMs = 0;
    private long lastFallbackPeakMs = 0;
    private long previousIntervalMs = 0;
    private int consistentIntervals = 0;
    private float lastPeakGravityX, lastPeakGravityY, lastPeakGravityZ;
    private boolean lastPeakHadGravity = false;

    @Override public void onCreate() {
        super.onCreate();
        createChannel();
        manager = (SensorManager) getSystemService(SENSOR_SERVICE);
        startAsForeground();

        stepDetector = manager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR);
        stepCounter = manager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
        linearAcceleration = manager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
        accelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);

        boolean registered = false;

        // Step detector gives a discrete event for each actual walking step.
        if (stepDetector != null) {
            registered = manager.registerListener(this, stepDetector, SensorManager.SENSOR_DELAY_NORMAL, 0);
            if (registered) sensorMode = "step_detector";
        }

        // If a detector isn't available, use Android's cumulative pedometer sensor.
        if (!registered && stepCounter != null) {
            registered = manager.registerListener(this, stepCounter, SensorManager.SENSOR_DELAY_NORMAL, 0);
            if (registered) {
                sensorMode = "step_counter";
                lastCounterValue = StepsStore.prefs(this).getLong("sensor_last", -1);
            }
        }

        // Last resort: filtered motion pattern detection, never raw impact counting.
        if (!registered) {
            Sensor motionSensor = linearAcceleration != null ? linearAcceleration : accelerometer;
            if (motionSensor != null) {
                registered = manager.registerListener(this, motionSensor, SensorManager.SENSOR_DELAY_GAME);
                if (registered) sensorMode = linearAcceleration != null ? "linear_accel_filtered" : "accel_filtered";
            }
        }

        StepsStore.prefs(this).edit()
                .putBoolean("sensor_ready", registered)
                .putString("sensor_mode", sensorMode)
                .apply();

        updateNotification();
        maybeSync(true);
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
        int type = event.sensor.getType();

        if (type == Sensor.TYPE_STEP_DETECTOR && "step_detector".equals(sensorMode)) {
            long timestamp = event.timestamp;
            if (lastDetectorStepNs == 0 || timestamp - lastDetectorStepNs >= MIN_STEP_GAP_MS * 1_000_000L) {
                lastDetectorStepNs = timestamp;
                StepsStore.add(this, 1);
                publishStepUpdate();
                updateNotificationThrottled();
                maybeSync(false);
            }
            return;
        }

        if (type == Sensor.TYPE_STEP_COUNTER && "step_counter".equals(sensorMode)) {
            handleHardwareCounter(event.values[0]);
            return;
        }

        if (type == Sensor.TYPE_LINEAR_ACCELERATION || type == Sensor.TYPE_ACCELEROMETER) {
            if ("linear_accel_filtered".equals(sensorMode) || "accel_filtered".equals(sensorMode)) {
                handleFilteredMotion(event);
            }
        }
    }

    private void handleHardwareCounter(float rawValue) {
        long current = Math.round(rawValue);
        if (lastCounterValue < 0 || current < lastCounterValue) {
            // First sample, or the phone rebooted and the hardware counter reset.
            lastCounterValue = current;
            StepsStore.prefs(this).edit().putLong("sensor_last", current).apply();
            return;
        }

        long delta = current - lastCounterValue;
        lastCounterValue = current;
        StepsStore.prefs(this).edit().putLong("sensor_last", current).apply();

        // Counter events may be batched. Reject impossible jumps rather than inflating totals.
        if (delta > 0 && delta <= 250) {
            StepsStore.add(this, delta);
            publishStepUpdate();
            updateNotificationThrottled();
            maybeSync(false);
        }
    }

    private void handleFilteredMotion(SensorEvent event) {
        float dynamic;
        if (event.sensor.getType() == Sensor.TYPE_LINEAR_ACCELERATION) {
            float x = event.values[0], y = event.values[1], z = event.values[2];
            dynamic = (float) Math.sqrt(x*x + y*y + z*z);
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
            dynamic = (float) Math.sqrt(dx*dx + dy*dy + dz*dz);
        }

        smoothDynamic = 0.68f * smoothDynamic + 0.32f * dynamic;
        long now = event.timestamp / 1_000_000L;

        if (smoothDynamic > peakValue) {
            peakValue = smoothDynamic;
            peakTimeMs = now;
            return;
        }

        // A peak is accepted only after it has clearly fallen, and only if it was large enough.
        if (peakValue > 0f && now - peakTimeMs >= 70 && smoothDynamic < peakValue * 0.68f) {
            float amplitude = peakValue;
            long time = peakTimeMs;
            peakValue = 0f;
            if (amplitude >= 1.45f) acceptFallbackPeak(time);
        }
    }

    private void acceptFallbackPeak(long peakAt) {
        if (lastFallbackPeakMs == 0) {
            lastFallbackPeakMs = peakAt;
            if (gravityReady) {
                lastPeakGravityX = gravityX; lastPeakGravityY = gravityY; lastPeakGravityZ = gravityZ;
                lastPeakHadGravity = true;
            }
            return;
        }

        long interval = peakAt - lastFallbackPeakMs;
        if (interval < MIN_STEP_GAP_MS || interval > MAX_STEP_GAP_MS) {
            lastFallbackPeakMs = peakAt;
            previousIntervalMs = 0;
            consistentIntervals = 0;
            return;
        }

        // A pocket/waistband phone keeps a fairly stable gravity direction.
        // Large orientation swings are a strong sign of hand shaking, not walking.
        if (gravityReady && lastPeakHadGravity) {
            double a = Math.sqrt(lastPeakGravityX*lastPeakGravityX + lastPeakGravityY*lastPeakGravityY + lastPeakGravityZ*lastPeakGravityZ);
            double b = Math.sqrt(gravityX*gravityX + gravityY*gravityY + gravityZ*gravityZ);
            if (a > 1 && b > 1) {
                double dot = (lastPeakGravityX*gravityX + lastPeakGravityY*gravityY + lastPeakGravityZ*gravityZ) / (a*b);
                if (dot < 0.48) {
                    lastFallbackPeakMs = peakAt;
                    previousIntervalMs = 0;
                    consistentIntervals = 0;
                    lastPeakGravityX = gravityX; lastPeakGravityY = gravityY; lastPeakGravityZ = gravityZ;
                    return;
                }
            }
        }

        boolean cadenceStable = previousIntervalMs == 0 ||
                Math.abs(interval - previousIntervalMs) <= Math.max(240, previousIntervalMs * 0.38);

        if (cadenceStable) {
            consistentIntervals++;
            // Require at least two consecutive, walking-like cycles before counting.
            if (consistentIntervals >= 2) {
                StepsStore.add(this, 1);
                publishStepUpdate();
                updateNotificationThrottled();
                maybeSync(false);
            }
        } else {
            consistentIntervals = 0;
        }

        previousIntervalMs = interval;
        lastFallbackPeakMs = peakAt;
        if (gravityReady) {
            lastPeakGravityX = gravityX; lastPeakGravityY = gravityY; lastPeakGravityZ = gravityZ;
            lastPeakHadGravity = true;
        }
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
            ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return builder
                .setContentTitle("A Few More Steps")
                .setContentText("Krokomierz działa w tle · " + StepsStore.today(this) + " kroków dzisiaj")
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
        if (now - lastNotificationUpdateAt >= 5000) {
            lastNotificationUpdateAt = now;
            updateNotification();
        }
    }

    private void updateNotification() {
        lastNotificationUpdateAt = SystemClock.elapsedRealtime();
        NotificationManager manager = (NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification());
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }
    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        if (manager != null) manager.unregisterListener(this);
        maybeSync(true);
        super.onDestroy();
    }
}
