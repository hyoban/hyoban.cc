package cc.hyoban.moments.plugins

import cc.hyoban.moments.container
import androidx.compose.runtime.Composable
import cc.hyoban.moments.PhoneContainer
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.Rides
import cc.hyoban.moments.ui.trips.RideEditScreen
import cc.hyoban.moments.ui.RideEdit
import cc.hyoban.moments.ui.RideImport
import cc.hyoban.moments.ui.trips.RideImportScreen
import cc.hyoban.moments.ui.trips.RidesScreen
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.PageBuilder

/** 出行's page in the tab bar's menu, after 纪念日. */
internal object TransitPhone : Plugin, PhonePageSet, MenuTabItem {
    override val module = Module.TRANSIT
    override val key = module.key
    override val route: Any = Rides
    override val type = Rides::class
    override val label = Res.string.module_transit
    override val icon = AppIcons.Train

    @Composable override fun shown(container: PhoneContainer) = container.settings.isOn(module)

    // 新出行, in the ride's editor, or 从截图识别.
    @Composable override fun create(container: PhoneContainer) =
        TabCreate(RideEdit(), Res.string.ride_new, AppIcons.Plus, more = listOf(TabCreate(RideImport, Res.string.ride_import, AppIcons.Image)))

    override fun Contributions.contribute() {
        add(PhonePoints.pages, this@TransitPhone)
        add(PhonePoints.menuTabs, this@TransitPhone)
    }

    override fun PageBuilder.pages(pages: PhonePages) {
        screen<Rides> { RidesScreen(pages.container, onBack = pages.back, onDay = pages.openDay, onRide = { from, to -> pages.navigate(RideEdit(from, to)) }, onImport = { pages.navigate(RideImport) }) }
        screen<RideEdit> { RideEditScreen(pages.container, it.from, it.to, onBack = pages.back) }
        screen<RideImport> { RideImportScreen(pages.container, onBack = pages.back) }
    }
}
