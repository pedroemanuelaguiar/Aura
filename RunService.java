package com.pedro.farmandoaura;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.util.Locale;

/**
 * Corrida com GPS: serviço em primeiro plano que continua contando os km com a tela apagada.
 * O estado fica salvo em SharedPreferences, então a página lê a qualquer momento por runState().
 */
public class RunService extends Service implements LocationListener {
    static final String CHANNEL = "aura_run";
    static final int NOTIF_ID = 43;
    static final String PREFS = "aura_run";
    static final float MAX_ACCURACY = 30f;   // ignora pontos com erro maior que 30 m
    static final float MIN_STEP = 5f;         // só soma trechos de pelo menos 5 m (evita somar o "tremido" do GPS parado)
    static final float MAX_SPEED = 10f;       // m/s; acima disso é salto do GPS, não corrida

    private static RunService instance;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LocationManager lm;
    private PowerManager.WakeLock wake;
    private Location last;
    private float lastAccuracy = -1;
    private long lastFixAt = 0;
    private int fixes = 0, used = 0;

    // ---------- estado (persistido) ----------

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    static boolean hasPermission(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** Tempo correndo em ms, sem contar as pausas. */
    static long elapsed(SharedPreferences p) {
        long acc = p.getLong("acc", 0);
        if (p.getBoolean("active", false) && !p.getBoolean("paused", false)) {
            acc += System.currentTimeMillis() - p.getLong("seg", System.currentTimeMillis());
        }
        return Math.max(0, acc);
    }

    static String stateJson(Context c) {
        SharedPreferences p = prefs(c);
        RunService s = instance;
        return String.format(Locale.US,
                "{\"active\":%b,\"paused\":%b,\"started\":%d,\"ms\":%d,\"m\":%.1f,\"acc\":%.0f,\"fixAgo\":%d,\"tracking\":%b,\"fixes\":%d,\"used\":%d,\"gpsOn\":%b}",
                p.getBoolean("active", false), p.getBoolean("paused", false), p.getLong("started", 0),
                elapsed(p), p.getFloat("m", 0f),
                s == null ? -1f : s.lastAccuracy,
                s == null || s.lastFixAt == 0 ? -1 : System.currentTimeMillis() - s.lastFixAt,
                s != null, s == null ? 0 : s.fixes, s == null ? 0 : s.used, gpsOn(c));
    }

    static void start(Context c) {
        long now = System.currentTimeMillis();
        SharedPreferences p = prefs(c);
        if (!p.getBoolean("active", false)) {
            p.edit().putBoolean("active", true).putBoolean("paused", false).putLong("started", now)
                    .putLong("seg", now).putLong("acc", 0).putFloat("m", 0f).apply();
        }
        launch(c);
    }

    static boolean gpsOn(Context c) {
        try {
            LocationManager m = (LocationManager) c.getSystemService(LOCATION_SERVICE);
            return m != null && m.isProviderEnabled(LocationManager.GPS_PROVIDER);
        } catch (Exception e) { return true; }
    }

    static boolean isRunning() { return instance != null; }

    static void launch(Context c) {
        Intent i = new Intent(c, RunService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    static void pause(Context c, boolean pause) {
        SharedPreferences p = prefs(c);
        if (!p.getBoolean("active", false) || p.getBoolean("paused", false) == pause) return;
        long now = System.currentTimeMillis();
        SharedPreferences.Editor e = p.edit().putBoolean("paused", pause);
        if (pause) e.putLong("acc", elapsed(p));
        else e.putLong("seg", now);
        e.apply();
        RunService s = instance;
        if (s != null) {
            s.last = null; // ao voltar, não liga o ponto da pausa ao ponto novo
            final RunService svc = s;
            s.handler.post(new Runnable() {
                @Override
                public void run() { svc.notifyNow(); }
            });
        }
    }

    /** Finaliza: devolve o estado final e limpa tudo. */
    static String stop(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getBoolean("active", false) && !p.getBoolean("paused", false)) p.edit().putLong("acc", elapsed(p)).putBoolean("paused", true).commit();
        String json = stateJson(c);
        p.edit().clear().commit();
        c.stopService(new Intent(c, RunService.class));
        return json;
    }

    // ---------- serviço ----------

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Corrida em andamento", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = build();
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            else startForeground(NOTIF_ID, n);
        } catch (Exception e) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!prefs(this).getBoolean("active", false) || !hasPermission(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (wake == null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aura:run");
                wake.setReferenceCounted(false);
                wake.acquire(6 * 60 * 60 * 1000L);
            }
        }
        try {
            lm.removeUpdates(this);
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this, Looper.getMainLooper());
        } catch (SecurityException | IllegalArgumentException ignored) {}
        handler.removeCallbacks(ticker);
        handler.post(ticker);
        return START_STICKY;
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            notifyNow();
            handler.postDelayed(this, 5000);
        }
    };

    @Override
    public void onLocationChanged(Location loc) {
        lastFixAt = System.currentTimeMillis();
        fixes++;
        lastAccuracy = loc.hasAccuracy() ? loc.getAccuracy() : 99;
        SharedPreferences p = prefs(this);
        if (!p.getBoolean("active", false) || p.getBoolean("paused", false)) return;
        if (lastAccuracy > MAX_ACCURACY) return;
        if (last == null) { last = loc; return; }
        float d = last.distanceTo(loc);
        double dt = (loc.getTime() - last.getTime()) / 1000.0;
        if (dt <= 0) return;
        if (d < MIN_STEP) return;            // ainda perto do último ponto: espera andar mais
        if (d / dt > MAX_SPEED) { last = loc; return; }
        p.edit().putFloat("m", p.getFloat("m", 0f) + d).apply();
        used++;
        last = loc;
    }

    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}

    private void notifyNow() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, build());
    }

    private PendingIntent openIntent() {
        Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (i == null) i = new Intent(this, MainActivity.class);
        return PendingIntent.getActivity(this, 3, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @SuppressWarnings("deprecation")
    private Notification build() {
        SharedPreferences p = prefs(this);
        long ms = elapsed(p);
        float km = p.getFloat("m", 0f) / 1000f;
        boolean paused = p.getBoolean("paused", false);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(openIntent())
                .setColor(0xFFFF5A36)
                .setContentTitle(paused ? "Corrida pausada" : "Correndo")
                .setContentText(String.format(Locale.forLanguageTag("pt-BR"), "%.2f km", km));
        if (!paused) b.setUsesChronometer(true).setShowWhen(true).setWhen(System.currentTimeMillis() - ms);
        return b.build();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(ticker);
        try { lm.removeUpdates(this); } catch (Exception ignored) {}
        if (wake != null && wake.isHeld()) wake.release();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
