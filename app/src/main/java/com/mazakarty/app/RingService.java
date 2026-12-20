package com.mazakarty.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.io.File;

/** Plays the chosen ringtone (or the system alarm tone) when a timer ends. */
public class RingService extends Service {
    static final String ACTION_STOP = "com.mazakarty.app.STOP_RING";
    static final String EXTRA_TITLE = "title";
    static final String EXTRA_TEXT = "text";
    static final String EXTRA_TEST = "test";
    static final String EXTRA_DISMISS = "dismiss";

    private static final long RING_MS = 60_000;
    private static final long TEST_MS = 5_000;

    static volatile boolean running = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoStop = new Runnable() {
        @Override public void run() { finish(false); }
    };
    private MediaPlayer player;
    private Vibrator vibrator;
    private String title = "";
    private String text = "";
    private boolean test;

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacks(autoStop);
        releaseAll();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            finish(intent.getBooleanExtra(EXTRA_DISMISS, true));
            return START_NOT_STICKY;
        }

        title = intent != null && intent.getStringExtra(EXTRA_TITLE) != null
                ? intent.getStringExtra(EXTRA_TITLE) : "انتهى المؤقت";
        text = intent != null && intent.getStringExtra(EXTRA_TEXT) != null
                ? intent.getStringExtra(EXTRA_TEXT) : "";
        test = intent != null && intent.getBooleanExtra(EXTRA_TEST, false);
        if (test) {
            title = "تجربة النغمة";
            text = "";
        }

        Notification n = Notifs.ringNotification(this, title, text);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(Notifs.ID_RING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(Notifs.ID_RING, n);
            }
        } catch (Exception e) {
            Notifs.postFallback(this, title, text);
            stopSelf();
            return START_NOT_STICKY;
        }

        handler.removeCallbacks(autoStop);
        releaseAll();
        startSound();
        if (!test) startVibration();
        handler.postDelayed(autoStop, test ? TEST_MS : RING_MS);
        return START_NOT_STICKY;
    }

    private void finish(boolean dismiss) {
        handler.removeCallbacks(autoStop);
        releaseAll();
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (dismiss || test) {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(Service.STOP_FOREGROUND_REMOVE);
            else stopForeground(true);
            nm.cancel(Notifs.ID_RING);
        } else {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(Service.STOP_FOREGROUND_DETACH);
            else stopForeground(false);
            nm.notify(Notifs.ID_RING, Notifs.doneNotification(this, title, text));
        }
        stopSelf();
    }

    private void startSound() {
        File f = new File(getFilesDir(), "ringtone.audio");
        if (f.exists() && f.length() > 0 && play(Uri.fromFile(f))) return;
        if (play(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))) return;
        play(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION));
    }

    private boolean play(Uri uri) {
        if (uri == null) return false;
        MediaPlayer mp = new MediaPlayer();
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mp.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            mp.setDataSource(getApplicationContext(), uri);
            mp.setLooping(true);
            mp.prepare();
            mp.start();
            player = mp;
            return true;
        } catch (Exception e) {
            try { mp.release(); } catch (Exception ignored) { }
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private void startVibration() {
        try {
            vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator == null || !vibrator.hasVibrator()) return;
            long[] pattern = {0, 700, 500};
            if (Build.VERSION.SDK_INT >= 26) vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0));
            else vibrator.vibrate(pattern, 0);
        } catch (Exception ignored) { }
    }

    private void releaseAll() {
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) { }
            try { player.release(); } catch (Exception ignored) { }
            player = null;
        }
        if (vibrator != null) {
            try { vibrator.cancel(); } catch (Exception ignored) { }
            vibrator = null;
        }
    }
}
