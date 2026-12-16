package cc.hyoban.moments.plugins

import cc.hyoban.moments.ui.things.thingsTabKind
import cc.hyoban.moments.ui.things.ThingKind
import cc.hyoban.moments.ui.NewSubscription
import cc.hyoban.moments.ui.NewDevice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import cc.hyoban.moments.PhoneContainer
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.Things

/** The things' page in the tab bar's menu, which the car's page shares. */
internal object ThingsPhone : Plugin, MenuTabItem {
    override val module = Module.THINGS
    override val key = module.key
    override val route: Any = Things()
    override val type = Things::class
    override val label = Res.string.me_things
    override val icon = ThingsPlugin.icon

    override fun Contributions.contribute() {
        add(PhonePoints.menuTabs, this@ThingsPhone)
    }

    /** While the things are on, or the car has its data, which comes only from an import into the API. */
    @Composable override fun shown(container: PhoneContainer): Boolean {
        val settings = container.settings
        return settings.isOn(Module.THINGS) || (settings.connected && settings.isOn(Module.CAR))
    }

    // 添加设备 or 添加订阅, in its sheet, by the kind the page shows; the car adds nothing.
    @Composable override fun create(container: PhoneContainer) = when (thingsTabKind) {
        ThingKind.DEVICES -> TabCreate(NewDevice, Res.string.device_add)
        ThingKind.SUBSCRIPTIONS -> TabCreate(NewSubscription, Res.string.subscription_add)
        else -> null
    }

}
