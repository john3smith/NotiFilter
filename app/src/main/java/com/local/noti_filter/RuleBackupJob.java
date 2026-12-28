package com.local.noti_filter;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** A single persistent job per install. No provider or scheduler calls on the UI thread. */
public final class RuleBackupJob extends JobService {
    static final String URI = "backup.uri", DUE = "backup.due", LAST = "backup.last",
            ERROR = "backup.error", TARGET = "backup.target";
    static final long QUIET = 300_000L;
    static final int ID = 4101;
    static final String CHANNEL = "rule_backup";
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final ScheduledThreadPoolExecutor TIMER = new ScheduledThreadPoolExecutor(1);
    private static ScheduledFuture<?> pending;
    static { TIMER.setRemoveOnCancelPolicy(true); }
    private static volatile JobParameters running;

    static SharedPreferences prefs(Context app) {
        return app.getSharedPreferences("filter_rules", MODE_PRIVATE);
    }

    static void mark(SharedPreferences.Editor edit, long now) {
        edit.putLong(DUE, now + QUIET).remove(ERROR);
    }

    static void recover(Context app) {
        if (!active()) {
            if (prefs(app).contains("backup.running")) {
                prefs(app).edit().remove("backup.running").apply();
                TIMER.execute(() -> {
                    if (!active()) app.getSystemService(NotificationManager.class).cancel(ID);
                });
            }
            if (prefs(app).contains(DUE)) schedule(app);
        }
    }

    static synchronized void schedule(Context app) {
        // Collapse bursts before crossing into JobScheduler; the due time is already persisted.
        if (pending != null) pending.cancel(false);
        pending = TIMER.schedule(() -> {
            SharedPreferences p = prefs(app);
            if (running != null) return; // Completion checks for newer changes.
            JobScheduler scheduler = app.getSystemService(JobScheduler.class);
            try {
                long due = p.getLong(DUE, 0);
                if (due == 0 || !p.contains(URI)) {
                    scheduler.cancel(ID);
                    return;
                }
                long delay = Math.max(0, due - System.currentTimeMillis());
                JobInfo.Builder job = new JobInfo.Builder(ID, new ComponentName(app, RuleBackupJob.class))
                        .setMinimumLatency(delay).setPersisted(true)
                        .setBackoffCriteria(60_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL);
                if (delay > 0) job.setOverrideDeadline(delay + 1000);
                if (scheduler.schedule(job.build()) == JobScheduler.RESULT_SUCCESS) return;
            } catch (RuntimeException ignored) { }
            p.edit().putString(ERROR, "예약 실패 · 앱을 다시 열어 주세요.").apply();
        }, 200, TimeUnit.MILLISECONDS);
    }

    static boolean active() { return running != null; }

    @Override public boolean onStartJob(JobParameters params) {
        SharedPreferences p = prefs(this);
        String target = p.getString(URI, null);
        long due = p.getLong(DUE, 0);
        if (target == null || due == 0) return false;
        if (due > System.currentTimeMillis()) {
            schedule(getApplicationContext());
            return false;
        }
        running = params;
        p.edit().putBoolean("backup.running", true).apply();
        IO.execute(() -> {
            String error = null;
            boolean retry = false;
            try {
                if (running != params || !current(p, target, due)) return;
                // Notification restrictions must not turn a valid backup into a failure.
                try { showProgress(); } catch (SecurityException ignored) { }
                RuleStore store = new RuleStore(this);
                List<Rule> snapshot = store.load();
                if (store.hasUnreadableRules()) throw new IllegalStateException();
                byte[] data = RuleBackupFile.create(snapshot, store.protections());
                try { RuleBackupFile.parse(data); }
                catch (Exception invalid) { throw new IllegalStateException(invalid); }
                if (running != params || !current(p, target, due)) return;
                // Save the last valid version locally before truncating the remote document.
                byte[] old = RuleBackupFile.read(this, Uri.parse(target));
                retainPrevious(p, old, data);
                if (running != params || !current(p, target, due)) return;
                RuleBackupFile.write(this, Uri.parse(target), data);
            } catch (SecurityException denied) {
                error = "파일 접근 권한이 없습니다. 백업 파일을 다시 연결해 주세요.";
            } catch (IOException unavailable) {
                error = "저장 확인 실패 · 자동 재시도 예정입니다. 계속 실패하면 저장 위치를 확인해 주세요.";
                retry = true;
            } catch (Exception invalid) {
                error = "백업 실패 · 규칙 또는 저장 위치를 확인해 주세요.";
            } finally {
                final String result = error;
                final boolean again = retry;
                postToMain(() -> finish(params, target, due, result, again));
            }
        });
        return true;
    }

    static void retainPrevious(SharedPreferences prefs, byte[] old, byte[] data) throws Exception {
        if (old.length == 0) return;
        String previous = RuleStore.encode(RuleBackupFile.parse(old));
        String protection = RuleBackupFile.protection(old);
        if (previous.equals(RuleStore.encode(RuleBackupFile.parse(data)))
                && java.util.Objects.equals(protection, RuleBackupFile.protection(data))) return;
        if (!prefs.edit().putString(RuleStore.BACKUP, previous)
                .putString(RuleStore.BACKUP + ".protect", protection)
                .putLong("backup.previous.time", System.currentTimeMillis()).commit())
            throw new IOException();
    }

    private void postToMain(Runnable action) {
        new android.os.Handler(getMainLooper()).post(action);
    }

    private static boolean current(SharedPreferences p, String target, long due) {
        return target.equals(p.getString(URI, null)) && due == p.getLong(DUE, 0);
    }

    private void finish(JobParameters params, String target, long due, String error, boolean retry) {
        if (running != params) return;
        running = null;
        hideProgress();
        SharedPreferences p = prefs(this);
        p.edit().remove("backup.running").apply();
        boolean stale = !current(p, target, due);
        if (!stale) {
            SharedPreferences.Editor edit = p.edit();
            if (error == null) edit.putLong(LAST, System.currentTimeMillis()).remove(ERROR);
            else edit.putString(ERROR, error);
            if (!retry) edit.remove(DUE);
            edit.apply();
        }
        jobFinished(params, !stale && retry);
        if (stale) schedule(getApplicationContext());
    }

    @Override public boolean onStopJob(JobParameters params) {
        if (running == params) {
            running = null;
            prefs(this).edit().remove("backup.running").apply();
            hideProgress();
        }
        return prefs(this).contains(DUE);
    }

    private void showProgress() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "규칙 백업",
                NotificationManager.IMPORTANCE_LOW));
        if (!manager.areNotificationsEnabled()) return;
        manager.notify(ID, new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_backup).setContentTitle("규칙 백업 중")
                .setContentText("백업 파일을 저장하고 있습니다.")
                .setOngoing(true).setOnlyAlertOnce(true).setTimeoutAfter(600_000L)
                .setProgress(0, 0, true).build());
        if (running == null) hideProgress();
    }

    private void hideProgress() {
        getSystemService(NotificationManager.class).cancel(ID);
    }
}
