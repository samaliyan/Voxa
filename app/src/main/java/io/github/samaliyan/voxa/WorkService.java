package io.github.samaliyan.voxa;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/**
 * Keeps the app working while the screen is off or another app is open: runs the transcription
 * queue on its own thread and keeps model downloads alive, with a progress notification.
 */
public final class WorkService extends Service {
    static final String CH_WORK = "work", CH_DONE = "done";
    private static final int ID_WORK = 1;
    private static final String ACTION_STOP = "io.github.samaliyan.voxa.STOP";

    private static volatile WorkService instance;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Thread worker;
    private PowerManager.WakeLock lock;
    private final Runnable onChange = this::refresh;
    private long lastNotif;

    /** Starts the service when there is work, or lets a running one stop when there is none. */
    static void ensure(Context c) {
        Context app = c.getApplicationContext();
        WorkService s = instance;
        if (s != null) {
            // already in the foreground: it picks up the new work (or stops when there is none)
            s.main.post(s::refresh);
            return;
        }
        if (!Jobs.hasWork() && !Downloads.anyRunning()) return;
        try {
            app.startForegroundService(new Intent(app, WorkService.class));
        } catch (RuntimeException e) {
            // Android 12+ refuses to start it from the background; it is started the next time the app is open
            android.util.Log.w("Voxa", "cannot start work service", e);
        }
    }

    static void channels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel work = new NotificationChannel(CH_WORK, "در حال کار", NotificationManager.IMPORTANCE_LOW);
        work.setDescription("پیشرفت تبدیل و دانلود مدل");
        work.setShowBadge(false);
        nm.createNotificationChannel(work);
        NotificationChannel done = new NotificationChannel(CH_DONE, "متن آماده", NotificationManager.IMPORTANCE_DEFAULT);
        done.setDescription("وقتی متن یک فایل آماده شد");
        nm.createNotificationChannel(done);
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        channels(this);
        Jobs.addListener(onChange);
        Downloads.addListener(onChange);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        instance = this;
        goForeground();
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            Job j = Jobs.current();
            if (j != null) Jobs.cancel(j.id);
            for (Job q : Jobs.all()) Jobs.cancel(q.id);
        }
        startWorker();
        refresh();
        return START_NOT_STICKY;
    }

    private void goForeground() {
        Notification n = progressNotification();
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID_WORK, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(ID_WORK, n);
    }

    private synchronized void startWorker() {
        if (worker != null && worker.isAlive()) return;
        if (!Jobs.hasWork()) return;
        acquireLock();
        worker = new Thread(() -> {
            try {
                Job j;
                while ((j = Jobs.next()) != null) {
                    Transcript t = null;
                    try {
                        t = Pipeline.run(this, j);
                    } catch (Throwable e) {
                        android.util.Log.e("Voxa", "job failed", e);
                        Pipeline.markCancelledInQueue(j);
                    } finally {
                        Jobs.finished(j);
                    }
                    final Transcript done = t;
                    if (!j.cancel && done != null) main.post(() -> notifyDone(done));
                }
            } finally {
                main.post(this::refresh);
            }
        }, "transcribe");
        worker.setPriority(Thread.NORM_PRIORITY);
        worker.start();
    }

    private void acquireLock() {
        if (lock != null && lock.isHeld()) return;
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm == null) return;
        lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Voxa:work");
        lock.setReferenceCounted(false);
        lock.acquire(6 * 60 * 60 * 1000L);
    }

    private void refresh() {
        if (instance != this) return;              // stopping
        boolean jobs = Jobs.hasWork(), downloads = Downloads.anyRunning();
        if (jobs) startWorker();
        if (!jobs && !downloads && (worker == null || !worker.isAlive())) {
            if (lock != null && lock.isHeld()) lock.release();
            Pipeline.releaseModel();
            if (instance == this) instance = null;     // new work from now on starts a new service
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastNotif < 1000) return;
        lastNotif = now;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(ID_WORK, progressNotification());
    }

    private Notification progressNotification() {
        Job j = Jobs.current();
        String title, text;
        int pct = -1;
        if (j != null) {
            title = j.title;
            text = j.statusLine();
            pct = Math.round(j.progress * 100);
            int waiting = Jobs.all().size() - 1;
            if (waiting > 0) text += " · " + Formats.fa(String.valueOf(waiting)) + " فایل در صف";
        } else if (Downloads.anyRunning()) {
            title = "دانلود مدل آفلاین";
            text = Downloads.runningSummary();
        } else {
            title = "Voxa";
            text = "آماده‌سازی…";
        }
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CH_WORK)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi)
                .setColor(0xFF0E7C74);
        if (pct >= 0) b.setProgress(100, pct, false);
        else if (Downloads.anyRunning()) b.setProgress(0, 0, true);
        if (j != null) {
            Intent stop = new Intent(this, WorkService.class).setAction(ACTION_STOP);
            PendingIntent sp = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            b.addAction(new Notification.Action.Builder(null, "توقف", sp).build());
        }
        return b.build();
    }

    private void notifyDone(Transcript t) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null || t == null) return;
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        boolean ok = Transcript.DONE.equals(t.status) && !t.segments.isEmpty();
        Intent open = new Intent(this, TranscriptActivity.class).putExtra(TranscriptActivity.EXTRA_ID, t.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(this, (int) (t.id % 100000), open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String text = ok ? t.preview(120) : (t.error.isEmpty() ? "تبدیل کامل نشد." : t.error);
        Notification n = new Notification.Builder(this, CH_DONE)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(ok ? "متن آماده است: " + t.title : "تبدیل انجام نشد: " + t.title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setColor(0xFF0E7C74)
                .build();
        nm.notify((int) (t.id % 100000) + 10, n);
    }

    @Override public void onDestroy() {
        Jobs.removeListener(onChange);
        Downloads.removeListener(onChange);
        if (lock != null && lock.isHeld()) lock.release();
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
