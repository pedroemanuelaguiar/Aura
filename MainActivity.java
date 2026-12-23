package com.pedro.farmandoaura;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.Manifest;
import android.content.pm.PackageManager;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    private static final int PICK_FILE = 1;
    static final int RUN_PERMISSION = 3;
    private static final int SAVE_BACKUP = 4;
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    static MainActivity current;
    static boolean visible;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        current = this;
        // Se o app foi reaberto no meio de um treino, já volta por cima da tela de bloqueio.
        if (getSharedPreferences("aura", MODE_PRIVATE).getBoolean("workout", false)) applyWorkoutMode(this, true);
        getWindow().setStatusBarColor(0xFF15171B);
        getWindow().setNavigationBarColor(0xFF15171B);

        web = new WebView(this);
        web.setBackgroundColor(0xFF15171B);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if ("file".equals(u.getScheme())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {}
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try {
                    startActivityForResult(Intent.createChooser(i, "Escolha o backup"), PICK_FILE);
                } catch (ActivityNotFoundException e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });

        web.addJavascriptInterface(new Bridge(this), "AuraAndroid");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        RestService.visibilityChanged();
        if (web != null) web.evaluateJavascript("document.getElementById('float')&&render()", null);
    }

    @Override
    protected void onPause() {
        visible = false;
        RestService.visibilityChanged();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (current == this) current = null;
        super.onDestroy();
    }

    static void applyWorkoutMode(Activity act, boolean on) {
        int keep = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (on) act.getWindow().addFlags(keep); else act.getWindow().clearFlags(keep);
        if (Build.VERSION.SDK_INT >= 27) {
            act.setShowWhenLocked(on);
            act.setTurnScreenOn(on);
        } else {
            int f = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON;
            if (on) act.getWindow().addFlags(f); else act.getWindow().clearFlags(f);
        }
    }

    /** Botão da janela flutuante / notificação. */
    void runPrimary() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (web != null) web.evaluateJavascript("window.auraPrimary&&auraPrimary()", null);
            }
        });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != RUN_PERMISSION || web == null) return;
        boolean ok = RunService.hasPermission(this);
        if (ok) RunService.start(this);
        web.evaluateJavascript("window.auraRunPerm&&auraRunPerm(" + ok + ")", null);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == SAVE_BACKUP) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) return; // cancelou
            String error = null;
            try { BackupProvider.copyTo(this, data.getData()); }
            catch (Exception e) { error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(); }
            // Aviso nativo: aparece mesmo se o Android tiver recriado a tela enquanto a pessoa escolhia a pasta.
            Toast.makeText(this, error == null ? "Backup salvo." : "Não deu para salvar o backup: " + error, Toast.LENGTH_LONG).show();
            if (error == null && web != null) web.evaluateJavascript("window.auraBackupSaved&&auraBackupSaved()", null);
            return;
        }
        if (requestCode != PICK_FILE || fileCallback == null) return;
        Uri[] result = null;
        if (resultCode == RESULT_OK && data != null && data.getData() != null) {
            result = new Uri[]{ data.getData() };
        }
        fileCallback.onReceiveValue(result);
        fileCallback = null;
    }

    static class Bridge {
        private final Context ctx;
        private final Activity act;
        Bridge(Activity a) { act = a; ctx = a.getApplicationContext(); }

        /** Durante o treino: tela sempre acesa e app por cima da tela de bloqueio. */
        @JavascriptInterface
        public void workoutMode(final boolean on) {
            act.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (on && Build.VERSION.SDK_INT >= 33
                            && act.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        act.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
                    }
                    act.getSharedPreferences("aura", MODE_PRIVATE).edit().putBoolean("workout", on).apply();
                    applyWorkoutMode(act, on);
                }
            });
        }

        /** Estado do treino para o timer nativo (notificação, alarme e janela flutuante). */
        @JavascriptInterface
        public void restState(String json) {
            RestService.update(ctx, json);
        }

        /** Corrida com GPS. Devolve "ok" ou "perm" (pediu a permissão de localização; o resultado volta em auraRunPerm). */
        @JavascriptInterface
        public String runStart() {
            if (!RunService.hasPermission(ctx)) {
                act.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        String[] perms = Build.VERSION.SDK_INT >= 33
                                ? new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS}
                                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
                        act.requestPermissions(perms, RUN_PERMISSION);
                    }
                });
                return "perm";
            }
            if (Build.VERSION.SDK_INT >= 33
                    && act.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                act.runOnUiThread(new Runnable() {
                    @Override
                    public void run() { act.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2); }
                });
            }
            RunService.start(ctx);
            return "ok";
        }

        /** Situação do aparelho para a corrida: localização ligada, permissão precisa e economia de bateria. */
        @JavascriptInterface
        public String runInfo() {
            boolean fine = RunService.hasPermission(ctx);
            boolean coarse = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
            boolean batt = true;
            try {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                if (pm != null) batt = pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
            } catch (Exception ignored) {}
            return "{\"gpsOn\":" + RunService.gpsOn(ctx) + ",\"fine\":" + fine + ",\"coarseOnly\":" + (coarse && !fine) + ",\"battOk\":" + batt + "}";
        }

        @JavascriptInterface
        public void openLocationSettings() {
            try { act.startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void openAppSettings() {
            try { act.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.getPackageName()))); } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public void openBatterySettings() {
            try {
                act.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.getPackageName())));
            } catch (Exception e) {
                try { act.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (Exception ignored) {}
            }
        }

        @JavascriptInterface
        public void runPause(boolean pause) { RunService.pause(ctx, pause); }

        @JavascriptInterface
        public String runStop() { return RunService.stop(ctx); }

        @JavascriptInterface
        public String runState() {
            // Se o celular matou o serviço no meio da corrida, religa.
            if (RunService.prefs(ctx).getBoolean("active", false) && !RunService.isRunning() && RunService.hasPermission(ctx)) {
                try { RunService.launch(ctx); } catch (Exception ignored) {}
            }
            return RunService.stateJson(ctx);
        }

        @JavascriptInterface
        public boolean canOverlay() {
            return RestService.canOverlay(ctx);
        }

        @JavascriptInterface
        public void openOverlaySettings() {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.getPackageName()));
                act.startActivity(i);
            } catch (Exception e) {
                try { act.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)); } catch (Exception ignored) {}
            }
        }

        /** Abre a tela do Android para escolher onde salvar. A gravação acontece em onActivityResult. */
        @JavascriptInterface
        public String saveBackup(String name, String json) {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/json");
            i.putExtra(Intent.EXTRA_TITLE, name);
            return openBackup(json, i, SAVE_BACKUP);
        }

        /** Abre o menu de compartilhar com o arquivo de backup (Drive, WhatsApp, e-mail...). */
        @JavascriptInterface
        public String shareBackup(String name, String json) {
            Uri uri = BackupProvider.uri(name);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("application/json");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.putExtra(Intent.EXTRA_SUBJECT, name);
            i.setClipData(ClipData.newRawUri(name, uri));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            return openBackup(json, Intent.createChooser(i, "Enviar backup"), -1);
        }

        /** Prepara o arquivo e abre a tela pedida. Devolve "ok" ou o motivo da falha ao preparar. */
        private String openBackup(String json, final Intent i, final int code) {
            try {
                BackupProvider.store(ctx, json.getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                return String.valueOf(e.getMessage());
            }
            act.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        act.startActivityForResult(i, code);
                    } catch (Exception e) {
                        Toast.makeText(act, "Não deu para abrir: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                }
            });
            return "ok";
        }

        @JavascriptInterface
        public String version() {
            try {
                return String.valueOf(ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionCode);
            } catch (Exception e) {
                return "0";
            }
        }

        @JavascriptInterface
        public String downloadUpdate(String url) {
            try {
                final DownloadManager dm = (DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm == null) return "erro";
                DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
                r.setTitle("Farmando Aura");
                r.setDescription("Baixando a nova versão");
                r.setMimeType("application/vnd.android.package-archive");
                r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "farmando-aura-" + System.currentTimeMillis() + ".apk");
                final long id = dm.enqueue(r);
                BroadcastReceiver done = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context c, Intent i) {
                        if (i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1) != id) return;
                        try { ctx.unregisterReceiver(this); } catch (Exception ignored) {}
                        Uri apk = dm.getUriForDownloadedFile(id);
                        if (apk == null) return;
                        Intent install = new Intent(Intent.ACTION_VIEW);
                        install.setDataAndType(apk, "application/vnd.android.package-archive");
                        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        try { ctx.startActivity(install); } catch (Exception ignored) {}
                    }
                };
                IntentFilter f = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
                if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(done, f, Context.RECEIVER_EXPORTED);
                else ctx.registerReceiver(done, f);
                return "ok";
            } catch (Exception e) {
                return "erro";
            }
        }

        @JavascriptInterface
        public void vibrate(String patternJson) {
            try {
                String[] parts = patternJson.replace("[", "").replace("]", "").split(",");
                long[] p = new long[parts.length + 1];
                p[0] = 0;
                for (int i = 0; i < parts.length; i++) p[i + 1] = Long.parseLong(parts[i].trim());
                Vibrator vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
                if (vib == null) return;
                if (Build.VERSION.SDK_INT >= 26) vib.vibrate(VibrationEffect.createWaveform(p, -1));
                else vib.vibrate(p, -1);
            } catch (Exception ignored) {}
        }
    }
}
