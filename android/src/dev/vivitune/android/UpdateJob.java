package dev.vivitune.android;

import android.app.job.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import io.nekohasekai.engine.Engine;
import java.util.concurrent.*;

public final class UpdateJob extends JobService {
    private static final int ID = 4701;
    private static final long INTERVAL = TimeUnit.HOURS.toMillis(12);
    static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Future<?> running;
    private JobParameters currentJob;

    static String version(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    static void schedule(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler.getPendingJob(ID) == null) {
            scheduler.schedule(new JobInfo.Builder(ID, new ComponentName(context, UpdateJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true).setPeriodic(INTERVAL).build());
        }
        worker.execute(() -> checkIfDue(context, INTERVAL));
    }

    private static void checkIfDue(Context context, long interval) {
        SharedPreferences prefs = context.getSharedPreferences("vpn", 0);
        long age = System.currentTimeMillis() - prefs.getLong("appChecked", 0);
        if (age < 0 || age >= interval || !version(context).equals(prefs.getString("appInstalled", ""))) check(context);
    }

    static void check(Context context) {
        String current = version(context);
        SharedPreferences.Editor edit = context.getSharedPreferences("vpn", 0).edit();
        try {
            String latest = Engine.checkUpdate(current);
            if (Thread.currentThread().isInterrupted()) return;
            edit.putString("appInstalled", current).putString("appLatest", latest)
                    .putLong("appChecked", System.currentTimeMillis()).remove("appError");
        } catch (Exception e) {
            if (Thread.currentThread().isInterrupted()) return;
            edit.putString("appError", e.getMessage());
        }
        edit.commit();
    }

    @Override public boolean onStartJob(JobParameters params) {
        currentJob = params;
        running = worker.submit(() -> {
            // A new periodic job can run immediately alongside the startup check.
            checkIfDue(getApplicationContext(), TimeUnit.MINUTES.toMillis(1));
            new Handler(Looper.getMainLooper()).post(() -> {
                if (currentJob == params) {
                    currentJob = null;
                    running = null;
                    jobFinished(params, false);
                }
            });
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        currentJob = null;
        if (running != null) running.cancel(true);
        running = null;
        return false;
    }
}
