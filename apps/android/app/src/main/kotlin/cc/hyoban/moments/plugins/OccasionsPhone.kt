package cc.hyoban.moments.plugins

import cc.hyoban.moments.ui.occasions.NewOccasionSheet
import cc.hyoban.moments.ui.NewOccasion
import cc.hyoban.moments.container
import androidx.compose.runtime.Composable
import cc.hyoban.moments.PhoneContainer
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.Occasions
import cc.hyoban.moments.ui.PageBuilder
import cc.hyoban.moments.ui.occasions.OccasionsScreen

internal object OccasionsPhone : Plugin, PhonePageSet, MenuTabItem {
    override val module = Module.OCCASIONS
    override val key = module.key
    override val route: Any = Occasions()
    override val type = Occasions::class
    override val label = Res.string.occasions_title
    override val icon = OccasionsPlugin.icon

    @Composable override fun shown(container: PhoneContainer) = container.settings.isOn(module)

    // 添加纪念日, in its sheet.
    @Composable override fun create(container: PhoneContainer) = TabCreate(NewOccasion, Res.string.occasion_add)

    override fun Contributions.contribute() {
        add(PhonePoints.pages, this@OccasionsPhone)
        add(PhonePoints.menuTabs, this@OccasionsPhone)
    }

    override fun PageBuilder.pages(pages: PhonePages) {
        screen<Occasions> { route ->
            OccasionsScreen(pages.container, onBack = pages.back, open = route.open)
        }
        sheet<NewOccasion> { NewOccasionSheet(pages.container, onDismiss = pages.back) }
    }
}
