package com.vsscap.baalvault;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Daily automatic encrypted backup to Drive (scheduled by DriveBackup). */
public class DriveBackupJobService extends JobService {
    @Override public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            boolean retry = false;
            try { DriveBackup.backupNow(this); }
            catch (Exception e) {
                retry = DriveBackup.isConnected(this);
                // Failure must be visible, not silent. No vault data in it.
                BaalNotifications.show(this, BaalNotifications.CH_BACKUP,
                    "Backup no Drive falhou",
                    "O baal vault tentará de novo. Abra o app e toque em "
                    + "Salvar e verificar agora se quiser conferir já.", null);
            }
            jobFinished(params, retry);
        }).start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) { return true; }
}
