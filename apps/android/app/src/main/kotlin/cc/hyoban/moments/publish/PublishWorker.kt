package cc.hyoban.moments.publish

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PersistableBundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import cc.hyoban.moments.MainActivity
import cc.hyoban.moments.R
import cc.hyoban.moments.container
import cc.hyoban.moments.core.runSuspendCatching
import cc.hyoban.moments.data.HttpException
import cc.hyoban.moments.data.api.NoTokenException
import cc.hyoban.moments.data.store.PublishProgress
import cc.hyoban.moments.plugins.HostChannels
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.format.failureReason
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

// Publishing runs in a foreground service (or a network-triggered JobService retry) rather than in
// a page's scope, so leaving the app, or the system stopping it, doesn't stop it: its notification
// says how far it has got, and a link that drops waits for the network and goes on, the originals
// already sent not sent again. Cancelling it drops the try still to come and stops uploads under way.

/**Foreground service started when the user triggers 全部发布. */
class PublishService : Service() {
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        job?.cancel()
        val app = applicationContext
        runCatching {
            ServiceCompat.startForeground(
                this,
                PublishWorker.PROGRESS_ID,
                PublishWorker.progressNotification(app, null),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        }
        job = app.container.scope.launch {
            try {
                PublishWorker.executePublish(app, attempt = 0) { progress ->
                    runCatching {
                        ServiceCompat.startForeground(
                            this@PublishService,
                            PublishWorker.PROGRESS_ID,
                            PublishWorker.progressNotification(app, progress),
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                        )
                    }
                }
            } finally {
                PublishWorker.onActiveJobEnded(job)
                ServiceCompat.stopForeground(this@PublishService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }.also(PublishWorker::registerActiveJob)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        PublishWorker.onActiveJobEnded(job)
        super.onDestroy()
    }
}

/** Handles the 取消发布 action button in the progress and waiting notifications. */
class PublishCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        PublishWorker.cancel(context.applicationContext)
    }
}

/** Network-triggered retry job for [PublishService], and the host entry points [cc.hyoban.moments.PhoneContainer] calls. */
class PublishWorker : JobService() {
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        markWaiting(app, false)
        val attempt = params.extras.getInt(KEY_ATTEMPT, 1)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                setNotification(
                    params,
                    PROGRESS_ID,
                    progressNotification(app, null),
                    JOB_END_NOTIFICATION_POLICY_REMOVE,
                )
            }
        }
        job = app.container.scope.launch {
            try {
                executePublish(app, attempt) { progress ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        runCatching {
                            setNotification(
                                params,
                                PROGRESS_ID,
                                progressNotification(app, progress),
                                JOB_END_NOTIFICATION_POLICY_REMOVE,
                            )
                        }
                    }
                }
            } finally {
                onActiveJobEnded(job)
                job = null
                jobFinished(params, false)
            }
        }.also(::registerActiveJob)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        onActiveJobEnded(job)
        job = null
        return true
    }

    companion object {
        internal const val PROGRESS_ID = 1
        private const val RESULT_ID = 2
        private const val RETRY_JOB_ID = 7305
        private const val CANCEL_REQUEST_CODE = 7306
        private const val KEY_ATTEMPT = "attempt"
        private const val NOTIFICATION_EVERY_MS = 1_000L
        private const val PROGRESS_MAX = 1000
        /** How many times a publish is tried over a link that keeps dropping before it gives up. */
        private const val TRIES = 5

        @Volatile private var activeJob: Job? = null
        @Volatile private var waitingState: MutableStateFlow<Boolean>? = null

        internal fun registerActiveJob(job: Job) {
            activeJob = job
        }

        internal fun onActiveJobEnded(job: Job?) {
            if (job != null && activeJob === job) activeJob = null
        }

        private fun waitingFlow(context: Context): MutableStateFlow<Boolean> =
            waitingState ?: synchronized(this) {
                waitingState ?: MutableStateFlow(
                    context.getSystemService(JobScheduler::class.java)?.getPendingJob(RETRY_JOB_ID) != null,
                ).also { waitingState = it }
            }

        internal fun markWaiting(context: Context, waiting: Boolean) {
            waitingFlow(context).value = waiting
        }

        /**
         * Publishes the changes now, past the app being left or stopped; asked again while one
         * waits for the network, it starts at once.
         */
        fun enqueue(context: Context) {
            val app = context.applicationContext
            app.getSystemService(JobScheduler::class.java)?.cancel(RETRY_JOB_ID)
            markWaiting(app, false)
            activeJob?.cancel()
            val started = runCatching {
                ContextCompat.startForegroundService(app, Intent(app, PublishService::class.java))
            }.isSuccess
            if (!started) {
                scheduleRetry(app, attempt = 0, delayMs = 0L)
            }
        }

        /**
         * Stops the publish running or waiting: what was uploaded stays uploaded, and the change
         * set, once it is on its way, still goes through.
         */
        fun cancel(context: Context) {
            val app = context.applicationContext
            app.getSystemService(JobScheduler::class.java)?.cancel(RETRY_JOB_ID)
            markWaiting(app, false)
            activeJob?.cancel()
            activeJob = null
            runCatching { app.stopService(Intent(app, PublishService::class.java)) }
            NotificationManagerCompat.from(app).cancel(PROGRESS_ID)
            NotificationManagerCompat.from(app).cancel(RESULT_ID)
        }

        /** Whether the publish waits to run again, as after a dropped link, even once the app was stopped meanwhile. */
        fun waiting(context: Context): Flow<Boolean> = waitingFlow(context.applicationContext).asStateFlow()

        @OptIn(FlowPreview::class)
        internal suspend fun executePublish(
            context: Context,
            attempt: Int,
            onProgress: (PublishProgress) -> Unit,
        ) = coroutineScope {
            val container = context.container
            NotificationManagerCompat.from(context).cancel(RESULT_ID)
            val shown = launch {
                container.publishing.filterNotNull().sample(NOTIFICATION_EVERY_MS).collect {
                    runSuspendCatching { onProgress(it) }
                }
            }
            val retried = { error: Exception -> isNetwork(error) && attempt + 1 < TRIES }
            try {
                container.runPublish(retried)
                container.reportPublished()
                notifyResult(context, textOf(Res.string.notification_published), null)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (retried(error)) {
                    val delayMs = 30_000L shl attempt.coerceAtLeast(0)
                    scheduleRetry(context, attempt + 1, delayMs)
                    notifyResult(context, textOf(Res.string.notification_publish_waiting), null, cancelIntent(context))
                } else {
                    container.reportPublishFailed(error)
                    notifyResult(context, textOf(Res.string.notification_publish_failed), failureReason(error))
                }
            } finally {
                shown.cancel()
            }
        }

        private fun scheduleRetry(context: Context, attempt: Int, delayMs: Long) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val extras = PersistableBundle().apply { putInt(KEY_ATTEMPT, attempt) }
            val builder = JobInfo.Builder(RETRY_JOB_ID, ComponentName(context, PublishWorker::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setExtras(extras)
                .setPersisted(true)
            if (delayMs > 0L) builder.setMinimumLatency(delayMs)
            if (scheduler.schedule(builder.build()) == JobScheduler.RESULT_SUCCESS) {
                markWaiting(context, true)
            }
        }

        private fun cancelIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context,
            CANCEL_REQUEST_CODE,
            Intent(context, PublishCancelReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** A dropped or stalled link, which the next try may get through, not what the API said. */
        private fun isNetwork(error: Exception) = error is IOException && error !is HttpException && error !is NoTokenException

        private fun channel(context: Context): String {
            HostChannels.publishing.create(context)
            return HostChannels.publishing.id
        }

        /** Opens the app, on whatever page it was left. */
        private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        internal fun progressNotification(context: Context, progress: PublishProgress?): Notification =
            NotificationCompat.Builder(context, channel(context))
                .setSmallIcon(R.drawable.ic_notification_upload)
                .setContentTitle(textOf(Res.string.notification_publishing))
                .setContentText(progress?.let { publishingText(it) })
                .setProgress(PROGRESS_MAX, ((progress?.fraction ?: 0f) * PROGRESS_MAX).toInt(), progress == null)
                .setContentIntent(openApp(context))
                .addAction(0, textOf(Res.string.action_cancel_publish), cancelIntent(context))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .build()

        /** How it went, left in the shade, when the app may post there. */
        private fun notifyResult(context: Context, title: String, text: String?, cancel: PendingIntent? = null) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                return
            }
            val notification = NotificationCompat.Builder(context, channel(context))
                .setSmallIcon(R.drawable.ic_notification_upload)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openApp(context))
                .apply { if (cancel != null) addAction(0, textOf(Res.string.action_cancel_publish), cancel) }
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(RESULT_ID, notification)
        }
    }
}
