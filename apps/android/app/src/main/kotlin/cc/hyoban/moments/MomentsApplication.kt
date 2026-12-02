package cc.hyoban.moments

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import cc.hyoban.moments.core.AndroidApp
import cc.hyoban.moments.data.Http
import cc.hyoban.moments.widget.Widgets
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.video.VideoFrameDecoder
import kotlinx.coroutines.launch
import android.util.Log
import cc.hyoban.moments.backup.BackupArchive
import cc.hyoban.moments.plugins.PhonePlugins
import cc.hyoban.moments.plugins.Plugins

class MomentsApplication : Application(), SingletonImageLoader.Factory {
    lateinit var container: PhoneContainer
        private set

    override fun onCreate() {
        super.onCreate()
        AndroidApp.context = this
        // The phone's own plugins beside every device's, before anything asks for them.
        Plugins.install(PhonePlugins.all)
        // A backup fetched to restore goes in place before anything opens the databases.
        runCatching { BackupArchive.restoreStaged(this) }
            .onFailure { Log.e("Backup", "Restore failed", it) }
        container = PhoneContainer(this)
        // What the plugins start with the app: the backups' and updates' daily work, the side key, the paired camera.
        PhonePlugins.started(this, container)
        lastLocales = resources.configuration.locales.toLanguageTags()
    }

    /** The widgets drawn again in the system's language once it changes. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val locales = newConfig.locales.toLanguageTags()
        if (locales != lastLocales) {
            lastLocales = locales
            container.scope.launch { Widgets.update(this@MomentsApplication) }
        }
    }

    private var lastLocales: String? = null

    /**
     * Coil fetches the photos through the app's one HTTP client, beside the records and the
     * videos, and draws a frame of a video picked for a Moment, before it is saved with a poster.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { Http.client }))
                add(VideoFrameDecoder.Factory())
            }
            .build()
}

/** The phone's container, which the Application builds once. */
val Context.container: PhoneContainer get() = (applicationContext as MomentsApplication).container
