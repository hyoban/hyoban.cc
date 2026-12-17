package cc.hyoban.moments.backup

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import cc.hyoban.moments.container
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** One backup, daily or asked for, as [Backup.run] makes it; a dropped link is tried again a few times. */
class BackupWorker : JobService() {
    private val active = HashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        val backup = app.container.backup
        if (!backup.configured) return false
        val attempt = params.extras.getInt(KEY_ATTEMPT, 0)
        active[params.jobId] = app.container.scope.launch {
            var reschedule = false
            try {
                backup.run()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (Backup.failureOf(error) == BackupFailure.Unreachable && attempt + 1 < TRIES) {
                    if (params.jobId == DAILY_JOB_ID) {
                        reschedule = true
                    } else {
                        scheduleRetry(app, attempt + 1)
                    }
                }
            } finally {
                active.remove(params.jobId)
                jobFinished(params, reschedule)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        active.remove(params.jobId)?.cancel()
        return true
    }

    companion object {
        private const val DAILY_JOB_ID = 7302
        private const val NOW_JOB_ID = 7303
        private const val RETRY_JOB_ID = 7304
        private const val KEY_ATTEMPT = "attempt"
        private const val TRIES = 3

        /** Backs up once a day while there is a directory and 每天自动备份 is on, else not; [replace] when what it is set to changed. */
        fun schedule(context: Context, backup: Backup, replace: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (!backup.configured || !backup.auto) {
                scheduler.cancel(DAILY_JOB_ID)
                return
            }
            if (!replace && scheduler.getPendingJob(DAILY_JOB_ID) != null) return
            val job = JobInfo.Builder(DAILY_JOB_ID, ComponentName(context, BackupWorker::class.java))
                .setPeriodic(TimeUnit.DAYS.toMillis(1))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setRequiresBatteryNotLow(true)
                .setBackoffCriteria(TimeUnit.MINUTES.toMillis(1), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setPersisted(true)
                .build()
            scheduler.schedule(job)
        }

        /** Backs up now, once the network is there. */
        fun enqueueNow(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(NOW_JOB_ID) != null) return
            scheduler.cancel(RETRY_JOB_ID)
            val component = ComponentName(context, BackupWorker::class.java)
            val expedited = runCatching {
                scheduler.schedule(
                    JobInfo.Builder(NOW_JOB_ID, component)
                        .setExpedited(true)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .build(),
                )
            }.getOrDefault(JobScheduler.RESULT_FAILURE)
            if (expedited != JobScheduler.RESULT_SUCCESS) {
                scheduler.schedule(
                    JobInfo.Builder(NOW_JOB_ID, component)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setOverrideDeadline(0L)
                        .build(),
                )
            }
        }

        private fun scheduleRetry(context: Context, attempt: Int) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val delayMs = 30_000L shl (attempt - 1).coerceAtLeast(0)
            val extras = PersistableBundle().apply { putInt(KEY_ATTEMPT, attempt) }
            scheduler.schedule(
                JobInfo.Builder(RETRY_JOB_ID, ComponentName(context, BackupWorker::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency(delayMs)
                    .setExtras(extras)
                    .setPersisted(true)
                    .build(),
            )
        }
    }
}
