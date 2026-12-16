package cc.hyoban.moments.plugins

import cc.hyoban.moments.ui.NewMoment
import cc.hyoban.moments.container
import androidx.compose.runtime.Composable
import cc.hyoban.moments.PhoneContainer
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.LedgerHome
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.ledger.LedgerStore
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.ledger.TxnKind
import cc.hyoban.moments.ui.LedgerAccount
import cc.hyoban.moments.ui.LedgerAccountEdit
import cc.hyoban.moments.ui.LedgerBill
import cc.hyoban.moments.ui.LedgerEntry
import cc.hyoban.moments.ui.LedgerList
import cc.hyoban.moments.ui.LedgerSettings
import cc.hyoban.moments.ui.PageBuilder
import cc.hyoban.moments.ui.ledger.AccountEditScreen
import cc.hyoban.moments.ui.ledger.AccountScreen
import cc.hyoban.moments.ui.ledger.BillScreen
import cc.hyoban.moments.ui.ledger.EntryScreen
import cc.hyoban.moments.ui.ledger.LedgerDevice
import cc.hyoban.moments.ui.ledger.LedgerEntryArgs
import cc.hyoban.moments.ui.ledger.LedgerFilter
import cc.hyoban.moments.ui.ledger.LedgerImport
import cc.hyoban.moments.ui.ledger.LedgerListScreen
import cc.hyoban.moments.ui.ledger.LedgerScreen
import cc.hyoban.moments.ui.ledger.LedgerSettingsScreen
import cc.hyoban.moments.ui.ledger.rememberICostImport

/** The phone's own ledger, which it writes, as its ledger plugin gives it, on or off. */
val PhoneContainer.ledger: LedgerStore
    get() = Plugins.registry.own(Services.ledger, this) as LedgerStore

internal object LedgerPhone : Plugin, PhonePageSet, MenuTabItem {
    override val module = Module.LEDGER
    override val key = module.key
    override val route: Any = LedgerHome(0)
    override val type = LedgerHome::class
    override val label = Res.string.me_ledger
    override val icon = LedgerPlugin.icon

    @Composable override fun shown(container: PhoneContainer) = container.settings.isOn(module)

    // 记一笔, a bill of its own in the composer, where the ledger is kept to write.
    @Composable override fun create(container: PhoneContainer) =
        TabCreate(NewMoment(alone = LedgerPlugin.BILL_PART), Res.string.ledger_new_bill).takeIf { container.ledger.writable }

    override fun Contributions.contribute() {
        // The ledger stays on this phone, outside API sync and Android's backup; only its public bills publish.
        provide(Services.ledger) { LedgerStore((it as PhoneContainer).appContext) }
        add(PhonePoints.pages, this@LedgerPhone)
        add(PhonePoints.heat, SpendingHeat)
        add(PhonePoints.menuTabs, this@LedgerPhone)
    }

    override fun PageBuilder.pages(pages: PhonePages) {
        val container = pages.container
        val ledgerNav = pages.ledgerNav
        screen<LedgerHome> { route ->
            LedgerScreen(container, ledgerNav, startTab = route.tab)
        }
        // A payment's from 自动记账's notification opening the app, with what it read.
        screen<LedgerEntry> { route ->
            EntryScreen(
                container,
                LedgerEntryArgs(
                    route.edit, route.kind?.let(TxnKind::of), route.related, route.moment, route.date, route.account,
                    route.amount?.toLongOrNull(), route.time?.toLongOrNull(), route.note, route.category, route.end?.toLongOrNull(),
                ),
                ledgerNav,
            )
        }
        screen<LedgerBill> { route ->
            BillScreen(container, route.id, ledgerNav)
        }
        screen<LedgerAccount> { route ->
            AccountScreen(container, route.id, ledgerNav)
        }
        screen<LedgerAccountEdit> { route ->
            AccountEditScreen(container, route.id, ledgerNav)
        }
        screen<LedgerSettings> { route ->
            LedgerSettingsScreen(container, ledgerNav, startImport = route.import)
        }
        screen<LedgerList> { route ->
            LedgerListScreen(
                container,
                LedgerFilter(route.title, route.book, route.account, route.category, route.categoryName, route.trip, route.place, route.day, route.period, route.search, route.spread, route.openSpread),
                ledgerNav,
            )
        }
    }
}

/** The ledger's pages on the phone, which keeps the ledger to write: iCost's import, and where a bill was. */
object PhoneLedgerDevice : LedgerDevice {
    @Composable
    override fun rememberImport(container: AppContainer): LedgerImport =
        rememberICostImport(container as PhoneContainer).let { LedgerImport(it.pick, it.Dialog) }

    @Composable
    override fun billSpot(txn: Txn) = cc.hyoban.moments.footprints.billSpot(txn)
}
