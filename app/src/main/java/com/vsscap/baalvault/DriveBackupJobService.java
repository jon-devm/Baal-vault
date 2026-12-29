package com.vsscap.baalvault;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Daily automatic encrypted backup to Drive (scheduled by DriveBackup). */
public class DriveBackupJobService extends JobService {
    @Override public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            boolean retry = false;
            try { DriveBackup.backupNow(this); }
            catch (Exception e) { retry = DriveBackup.isConnected(this); }
            jobFinished(params, retry);
        }).start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) { return true; }
}
