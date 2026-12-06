package cc.hyoban.moments.plugins

import cc.hyoban.moments.footprints.FootprintNeeds
import android.content.Context
import cc.hyoban.moments.container
import android.util.Log
import androidx.compose.runtime.Composable
import cc.hyoban.moments.PhoneContainer
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.footprints.ConnectionReminderService
import cc.hyoban.moments.footprints.RecordingService
import cc.hyoban.moments.res.*
import kotlinx.coroutines.CancellationException
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.footprints.FootprintSettingsScreen
import cc.hyoban.moments.footprints.FootprintStore
import cc.hyoban.moments.footprints.PhoneFootprintRecording
import cc.hyoban.moments.ui.FootprintSettings
import cc.hyoban.moments.ui.PageBuilder
import cc.hyoban.moments.ui.onboarding.PhoneOnboardingFootprints

/** The phone's own footprints, which it records, as its footprints plugin gives them, on or off. */
val PhoneContainer.footprints: FootprintStore
    get() = Plugins.registry.own(Services.footprints, this) as FootprintStore

internal object FootprintsPhone : Plugin, BackgroundWork, PhonePageSet, OnboardingStep {
    override val module = Module.FOOTPRINTS

    override fun Contributions.contribute() {
        // GPS tracks stay on this phone, private; none of them publish.
        provide(Services.footprints) { FootprintStore((it as PhoneContainer).appContext) }
        // Recording them, and exporting or deleting what the store keeps, from their panel on the map.
        provide(Services.footprintRecording) { PhoneFootprintRecording((it as PhoneContainer).appContext, it.footprints) }
        // Its diagnostics stay on the phone, out of the backup.
        add(Points.kept, KeptFiles(left = listOf("footprint-diagnostics")))
        add(PhonePoints.heat, FootprintsHeat)
        add(PhonePoints.pages, this@FootprintsPhone)
        add(Points.onboardingSteps, this@FootprintsPhone)
        add(PhonePoints.background, this@FootprintsPhone)
        add(PhonePoints.needs, *FootprintNeeds.all.toTypedArray())
        add(PhonePoints.channels, *FootprintChannels.all.toTypedArray())
    }

    override fun PageBuilder.pages(pages: PhonePages) {
        screen<FootprintSettings> { FootprintSettingsScreen(pages.container, onBack = pages.back) }
    }

    /** Recording them, asked for in 初次打开 with what it asks of the system. */
    @Composable override fun Step(container: AppContainer, onBack: () -> Unit, onDone: () -> Unit) =
        PhoneOnboardingFootprints(container as PhoneContainer, onBack, onDone)

    /**
     * The footprints' recording and connection reminders stop while their module is off and come
     * back as they were set when it is on again.
     */
    override suspend fun applied(context: Context) {
        try {
            RecordingService.control(context)
            ConnectionReminderService.sync(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Footprints", "Could not apply the footprints module", e)
        }
    }
}
