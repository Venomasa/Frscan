package com.frscan.app.data.backup

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import com.frscan.app.FrscanApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Lightweight zero-dependency periodic background backup job powered by Android's built-in
 * [JobScheduler]. Runs only when battery is not low and the user has configured a save folder
 * and automatic backup interval in Settings.
 */
class AutoBackupJobService : JobService() {

    private var scope: CoroutineScope? = null
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as? FrscanApp ?: return false
        val jobScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = jobScope
        runningJob = jobScope.launch {
            var needsReschedule = false
            try {
                val res = app.container.autoBackup.runIfDue(force = false)
                needsReschedule = res == AutoBackupRunner.Result.FAILED
            } catch (_: Throwable) {
                needsReschedule = true
            } finally {
                jobFinished(params, needsReschedule)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        runningJob?.cancel()
        scope?.cancel()
        scope = null
        return true
    }

    companion object {
        private const val JOB_ID = 7401
        private const val DAY_MS = 24L * 60L * 60L * 1000L

        /** Syncs the periodic backup schedule with current preferences (cancels when disabled). */
        fun syncSchedule(context: Context, intervalDays: Int, hasSaveFolder: Boolean) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            if (intervalDays <= 0 || !hasSaveFolder) {
                scheduler.cancel(JOB_ID)
                return
            }
            val periodMs = (intervalDays.coerceAtLeast(1) * DAY_MS)
            val component = ComponentName(context, AutoBackupJobService::class.java)
            val builder = JobInfo.Builder(JOB_ID, component)
                .setPeriodic(periodMs)
                .setRequiresDeviceIdle(false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setRequiresBatteryNotLow(true)
                builder.setRequiresStorageNotLow(true)
            }
            runCatching { scheduler.schedule(builder.build()) }
        }
    }
}
