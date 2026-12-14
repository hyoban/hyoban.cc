package cc.hyoban.moments.plugins

import cc.hyoban.moments.steps.StepsNeeds
import android.content.Context
import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.container
import cc.hyoban.moments.steps.HealthSteps
import cc.hyoban.moments.steps.StepsSettingsScreen
import cc.hyoban.moments.steps.StepsStore
import cc.hyoban.moments.ui.LocalSettings
import cc.hyoban.moments.ui.StepsSettings
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import androidx.compose.runtime.Composable
import cc.hyoban.moments.PhoneContainer
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.settings.SettingsRow
import cc.hyoban.moments.ui.PageBuilder

/** The phone's own steps, kept as its steps plugin gives them, on or off. */
private val healthStepsService = Service<HealthSteps>("health-steps")

/** Reading the steps from Health Connect into the phone's store, on or off. */
val PhoneContainer.healthSteps: HealthSteps
    get() = Plugins.registry.own(healthStepsService, this)

/**
 * 步数 on the phone: its store, read from Health Connect as the app comes to the front and as
 * its module is turned on, and its row and page under 我 where the phone has Health Connect.
 */
internal object StepsPhone : Plugin, BackgroundWork, StartWork, MeRowItem, PhonePageSet {
    override val module = Module.STEPS
    override val group = MeGroup.RECORDS
    override val order = 40

    override fun Contributions.contribute() {
        // The steps stay on this phone, private; none of them publish.
        provide(Services.steps) { container ->
            StepsStore((container as PhoneContainer).appContext).also { store -> container.scope.launch(Dispatchers.IO) { store.load() } }
        }
        provide(healthStepsService) { HealthSteps((it as PhoneContainer).appContext, Plugins.registry.own(Services.steps, it) as StepsStore) }
        add(PhonePoints.meRows, this@StepsPhone)
        add(PhonePoints.pages, this@StepsPhone)
        add(PhonePoints.starts, this@StepsPhone)
        add(PhonePoints.background, this@StepsPhone)
        add(PhonePoints.needs, *StepsNeeds.all.toTypedArray())
    }

    /** Today's steps, or that reading them isn't allowed yet. */
    @Composable
    override fun row(container: PhoneContainer, nav: MeNav): SettingsRow? {
        if (!LocalSettings.current.isOn(module)) return null
        val health = container.healthSteps
        val state by health.state.collectAsStateWithLifecycle()
        val days by health.days.collectAsStateWithLifecycle()
        if (!state.available && !state.outdated && days.isEmpty()) return null
        val today = days[LocalDate.now().toString()]
        return SettingsRow.Page(
            StepsPlugin.icon, stringResource(Res.string.steps_title), "settings_steps",
            supporting = when {
                state.available && !state.allowed -> stringResource(Res.string.steps_not_allowed)
                today != null -> stringResource(Res.string.steps_today, "%,d".format(today))
                else -> null
            },
        ) { nav.navigate(StepsSettings) }
    }

    override fun PageBuilder.pages(pages: PhonePages) {
        screen<StepsSettings> { StepsSettingsScreen(pages.container, onBack = pages.back) }
    }

    /** Health Connect answers only while the app is on screen, so the steps are read each time it comes there. */
    override fun started(context: Context, container: PhoneContainer) {
        (context.applicationContext as Application).registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (container.settings.isOn(module)) container.scope.launch(Dispatchers.IO) {
                    container.awaitFirstFrame()
                    container.healthSteps.read()
                }
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /** Turned on, the steps are read at once; off, nothing reads them. */
    override suspend fun applied(context: Context) {
        val container = context.container
        if (container.settings.isOn(module)) container.healthSteps.read(now = true)
    }
}
