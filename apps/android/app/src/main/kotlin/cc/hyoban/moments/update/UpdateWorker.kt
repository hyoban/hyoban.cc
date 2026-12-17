package cc.hyoban.moments.update

import android.Manifest
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import cc.hyoban.moments.MainActivity
import cc.hyoban.moments.R
import cc.hyoban.moments.container
import cc.hyoban.moments.plugins.UpdateChannels
import cc.hyoban.moments.res.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 每天检查更新: asks GitHub once a day and, the first time a release is newer, says so in a notification that opens 更新. */
class UpdateWorker : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        val updates = app.container.updates
        if (!updates.auto) return false
        running = app.container.scope.launch {
            try {
                val release = updates.check()
                if (release != null && updates.firstNotice(release)) notify(app, release)
            } finally {
                running = null
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        running = null
        return true
    }

    companion object {
        private const val JOB_ID = 7301
        private const val NOTIFICATION_ID = 7301

        /** Checks once a day on a network while [on], else not. */
        fun schedule(context: Context, on: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (!on) {
                scheduler.cancel(JOB_ID)
                return
            }
            if (scheduler.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, UpdateWorker::class.java))
                .setPeriodic(TimeUnit.DAYS.toMillis(1))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
            scheduler.schedule(job)
        }

        private fun notify(context: Context, release: Release) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return
            }
            UpdateChannels.updates.create(context)
            val open = PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                Intent(Intent.ACTION_VIEW, "moments://updates".toUri(), context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = NotificationCompat.Builder(context, UpdateChannels.updates.id)
                .setSmallIcon(R.drawable.ic_notification_update)
                .setContentTitle(textOf(Res.string.update_notification_title, release.version))
                .setContentText(textOf(Res.string.update_notification_text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
    }
}
