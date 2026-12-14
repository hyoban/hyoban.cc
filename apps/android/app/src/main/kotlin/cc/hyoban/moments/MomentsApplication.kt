package cc.hyoban.moments

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.util.Log
import androidx.work.Configuration as WorkConfiguration
import cc.hyoban.moments.backup.BackupArchive
import cc.hyoban.moments.core.AndroidApp
import cc.hyoban.moments.data.Http
import cc.hyoban.moments.plugins.PhonePlugins
import cc.hyoban.moments.plugins.Plugins
import cc.hyoban.moments.plugins.nas
import cc.hyoban.moments.ui.picker.trimGalleryThumbs
import cc.hyoban.moments.ui.picker.trimPublishedStills
import cc.hyoban.moments.widget.Widgets
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.bitmapConfig
import coil3.video.VideoFrameDecoder
import kotlinx.coroutines.launch

class MomentsApplication : Application(), SingletonImageLoader.Factory, WorkConfiguration.Provider {
    lateinit var container: PhoneContainer
        private set

    override val workManagerConfiguration: WorkConfiguration
        get() = WorkConfiguration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        AndroidApp.context = this
        // The phone's own plugins beside every device's, before anything asks for them.
        Plugins.install(PhonePlugins.all)
        // A backup fetched to restore goes in place before anything opens the databases.
        runCatching { BackupArchive.restoreStaged(this) }
            .onFailure { Log.e("Backup", "Restore failed", it) }
        container = PhoneContainer(this)
        // Defer background plugin startup (WorkManager scheduling, side key, paired camera, steps)
        // until after the first timeline frame is released so cold-start I/O stays uncontended.
        container.scope.launch {
            container.awaitFirstFrame()
            PhonePlugins.started(this@MomentsApplication, container)
        }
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

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            trimGalleryThumbs(clear = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
            trimPublishedStills()
            if (::container.isInitialized) {
                runCatching { container.nas.clearThumbCache() }
            }
            if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
                runCatching { SingletonImageLoader.get(this).memoryCache?.clear() }
            }
        }
    }

    private var lastLocales: String? = null

    /**
     * Coil fetches the photos through the app's one HTTP client, beside the records and the
     * videos, and draws a frame of a video picked for a Moment, before it is saved with a poster.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizeBytes(48L * 1024L * 1024L)
                    .weakReferencesEnabled(false)
                    .build()
            }
            .bitmapConfig(Bitmap.Config.RGB_565)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { Http.client }))
                add(VideoFrameDecoder.Factory())
            }
            .build()
}

/** The phone's container, which the Application builds once. */
val Context.container: PhoneContainer get() = (applicationContext as MomentsApplication).container
