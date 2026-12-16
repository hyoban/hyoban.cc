package cc.hyoban.moments.ui.ledger

import androidx.compose.foundation.ExperimentalFoundationApi

import cc.hyoban.moments.ui.components.TooltipIconButton
import cc.hyoban.moments.plugins.ledger
import cc.hyoban.moments.res.*
import org.jetbrains.compose.resources.StringResource
import androidx.compose.ui.text.style.TextOverflow
import cc.hyoban.moments.ui.components.TitleMenuButton
import cc.hyoban.moments.ui.components.SIDE_COLUMN
import cc.hyoban.moments.ui.components.SideBySide
import cc.hyoban.moments.ui.components.isPhoneLandscape
import cc.hyoban.moments.ui.components.LocalTopClearance
import cc.hyoban.moments.ui.design.strong
import cc.hyoban.moments.ui.design.TextButton
import cc.hyoban.moments.ui.feed.dayHeaderSpacing
import androidx.compose.foundation.layout.width
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.SegmentedButton
import cc.hyoban.moments.ui.design.SingleChoiceSegmentedButtonRow
import cc.hyoban.moments.ui.theme.tokens
import cc.hyoban.moments.ui.components.SubPage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import cc.hyoban.moments.ui.design.DropdownMenuItem
import cc.hyoban.moments.ui.design.HorizontalDivider
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.IconButton
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.SegmentedListItem
import cc.hyoban.moments.ui.design.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.ledger.AccountKind
import cc.hyoban.moments.ledger.Ledger
import cc.hyoban.moments.ledger.netAssetsByMonth
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.ledger.TxnKind
import cc.hyoban.moments.ledger.assetsOf
import cc.hyoban.moments.ledger.summarize
import cc.hyoban.moments.ui.LocalBottomClearance
import cc.hyoban.moments.ui.components.PageWidth
import cc.hyoban.moments.ui.components.railPadding
import cc.hyoban.moments.ui.components.TitleMenu
import cc.hyoban.moments.ui.components.Tooltip
import cc.hyoban.moments.ui.format.formatMonth
import cc.hyoban.moments.ui.LocalSettings
import cc.hyoban.moments.ui.settings.SegmentedGroup
import cc.hyoban.moments.ui.settings.segmentColors
import cc.hyoban.moments.ui.theme.Space
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.Color
import cc.hyoban.moments.data.spec.FoodVerdict
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.ui.design.ListItem
import cc.hyoban.moments.ui.design.ListItemDefaults
import cc.hyoban.moments.ui.feed.DayHeader
import cc.hyoban.moments.ui.format.costMoney
import cc.hyoban.moments.ui.format.costTitle
import cc.hyoban.moments.ui.format.costVerdictLabel
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.round
import org.jetbrains.compose.resources.pluralStringResource

private enum class LedgerTab(val label: StringResource, val tag: String) {
    BILLS(Res.string.ledger_tab_bills, "ledger_bills"),
    STATS(Res.string.ledger_tab_stats, "ledger_stats"),
    ASSETS(Res.string.ledger_tab_assets, "ledger_assets"),
}

/**
 * The ledger, opened from 我: the book shown, its bills by month and day, its sums by category,
 * and the accounts with what they hold, as tabs under the page's bar, [startTab] chosen first.
 * Bills are written from the timeline's 记录, where they show too, or from 记一笔, the timeline's 记录 floating over the ledger's tab.
 */
@Composable
fun LedgerScreen(
    container: AppContainer,
    nav: LedgerNav,
    startTab: Int = 0,
    /** Where a ledger only shown came from, said after the month's sums: the phone's backup and its time. */
    source: String? = null,
) {
    val ledger by container.ledger.ledger.collectAsStateWithLifecycle()
    val loaded by container.ledger.loaded.collectAsStateWithLifecycle()
    val book = ledger.book
    var tab by rememberSaveable { mutableIntStateOf(startTab.coerceIn(0, LedgerTab.entries.lastIndex)) }
    // An empty ledger imports right here, rather than opening 记账 on top of the ledger.
    val importer = LocalLedgerDevice.current?.rememberImport(container)
    val writable = container.ledger.writable

    // The chosen book's bills, or every book's, summed in the chosen book's currency.
    val shown = ledger.shownBooks
    val currency = book?.currency ?: "CNY"
    val bills = remember(ledger) { ledger.txns.filter { it.book in shown } }
    val month = remember(ledger) {
        val today = LocalDate.now().withDayOfMonth(1)
        book?.let { summarize(ledger.entries.filter { it.txn.book in shown }, ledger.rates, currency, today, today.plusMonths(1)) }
    }
    val subtitle = if (month != null) {
        stringResource(Res.string.ledger_this_month, money(month.expense, currency), money(month.income, currency))
    } else {
        null
    }
    val subtitleShown = listOfNotNull(subtitle, source).joinToString("　").ifEmpty { null }

    val title = when {
        book == null -> stringResource(Res.string.tab_ledger)
        ledger.allBooks -> stringResource(Res.string.ledger_all_books)
        else -> book.name
    }
    // Switched from its name, when there are books to switch between, so the bar keeps
    // to its one action.
    val titleMenu = if (ledger.books.count { !it.archived } >= 2) {
        TitleMenu(stringResource(Res.string.ledger_switch_book)) { close -> BookMenuItems(container, ledger, close) }
    } else {
        null
    }
    // Its bills, sums and accounts, one of three in a segmented control: under the bar, the lists
    // passing under it; on a phone on its side, in the bar's middle instead (H17).
    val sideways = isPhoneLandscape()
    val segments: @Composable (Modifier) -> Unit = { segmentsModifier ->
        SingleChoiceSegmentedButtonRow(segmentsModifier) {
            LedgerTab.entries.forEachIndexed { index, entry ->
                SegmentedButton(selected = tab == index, onClick = { tab = index }, modifier = Modifier.testTag(entry.tag)) {
                    Text(stringResource(entry.label))
                }
            }
        }
    }
    val views: @Composable () -> Unit = {
        Column(Modifier.fillMaxSize()) {
            when {
                !loaded -> Unit
                LedgerTab.entries[tab] == LedgerTab.ASSETS -> AssetsView(ledger, currency, nav, writable)
                book == null || bills.isEmpty() -> EmptyLedger(onImport = importer?.pick, readOnly = !writable)
                LedgerTab.entries[tab] == LedgerTab.BILLS -> BillsView(ledger, bills, currency, nav)
                else -> StatsView(ledger, shown, currency, nav, byName = ledger.allBooks)
            }
        }
    }
    SubPage(
        title,
        onBack = nav.back,
        subtitle = subtitleShown.takeUnless { sideways },
        titleMenu = titleMenu.takeUnless { sideways },
        actions = {
            // Its settings live here, beside what they are about, not on 我; where it is only shown, on the phone alone.
            if (writable) TooltipIconButton(stringResource(Res.string.ledger_settings_title), AppIcons.Settings, nav.settings, modifier = Modifier.testTag("ledger_settings"), below = true)
            TooltipIconButton(stringResource(Res.string.action_search), AppIcons.Search, { nav.list(LedgerFilter(book = book?.id.takeIf { !ledger.allBooks }, search = true)) }, modifier = Modifier.testTag("ledger_search"), below = true)
        },
        centre = if (sideways) { { segments(Modifier.width(SIDE_COLUMN)) } } else null,
        accessory = if (sideways) null else { { segments(Modifier.railPadding().fillMaxWidth().padding(horizontal = Space.gutter, vertical = Space.s)) } },
    ) {
        if (sideways) {
            // The book and this month's sums stay at the start, whichever of the three is shown.
            SideBySide(
                Modifier.fillMaxSize(),
                side = {
                    Column(Modifier.padding(top = LocalTopClearance.current + Space.s), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        val heading: @Composable (Modifier) -> Unit = { headingModifier ->
                            Text(title, style = AppTheme.typography.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = headingModifier.semantics { heading() })
                        }
                        if (titleMenu != null) TitleMenuButton(titleMenu) { heading(it) } else heading(Modifier)
                        if (month != null) {
                            Row(Modifier.padding(top = Space.l), verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(Res.string.me_month_expense), style = AppTheme.typography.caption, color = tokens.tx2, modifier = Modifier.weight(1f))
                                DemoButton()
                            }
                            Text(money(month.expense, currency), style = AppTheme.typography.titlePage, modifier = Modifier.testTag("ledger_side_expense"))
                            Text(stringResource(Res.string.ledger_income_short, money(month.income, currency)), style = AppTheme.typography.caption, color = tokens.tx3)
                        }
                    }
                },
            ) { Box(Modifier.weight(1f)) { views() } }
        } else {
            views()
        }
    }
    importer?.Dialog?.invoke()
}

/** The books to switch between, from the title; they are managed in 记账, from the bar's settings. */
@Composable
private fun ColumnScope.BookMenuItems(container: AppContainer, ledger: Ledger, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    DropdownMenuItem(
        text = { Text(stringResource(Res.string.ledger_all_books)) },
        trailingIcon = if (ledger.allBooks) { { Icon(AppIcons.Check, contentDescription = null) } } else null,
        onClick = {
            close()
            scope.launch { container.ledger.showAllBooks() }
        },
        modifier = Modifier.testTag("all_books"),
    )
    HorizontalDivider()
    ledger.books.filter { !it.archived }.forEach { book ->
        DropdownMenuItem(
            text = { Text(book.name) },
            trailingIcon = if (!ledger.allBooks && book.id == ledger.book?.id) { { Icon(AppIcons.Check, contentDescription = null) } } else null,
            onClick = {
                close()
                scope.launch { container.ledger.setCurrentBook(book.id) }
            },
        )
    }
}

/**
 * Turns demo mode on or off, hiding amounts, accounts and private Moments and trips: an eye at
 * the top of 我 and beside the ledger's month.
 */
@Composable
fun DemoButton() {
    val settings = LocalSettings.current
    val label = stringResource(if (settings.demo) Res.string.demo_off else Res.string.demo_on)
    Tooltip(label, below = true) {
        IconButton(onClick = { settings.changeDemo(!settings.demo) }, modifier = Modifier.testTag("demo")) {
            Icon(
                if (settings.demo) AppIcons.EyeOff else AppIcons.Eye,
                contentDescription = label,
                tint = tokens.tx2,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** A ledger with no bills yet: where they come from. */
@Composable
private fun EmptyLedger(onImport: (() -> Unit)?, readOnly: Boolean) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = LocalTopClearance.current).padding(horizontal = Space.gutter, vertical = Space.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.l),
    ) {
        // Shown from the phone's backup, an empty ledger is one not read yet.
        Text(stringResource(if (readOnly) Res.string.desktop_no_backup else Res.string.ledger_empty_title), style = AppTheme.typography.title, textAlign = TextAlign.Center)
        Text(
            stringResource(if (readOnly) Res.string.desktop_backup_hint else Res.string.ledger_empty_body),
            style = AppTheme.typography.body,
            color = tokens.tx2,
            textAlign = TextAlign.Center,
        )
        if (onImport != null && !readOnly) TextButton(onClick = onImport, modifier = Modifier.testTag("ledger_import_empty")) {
            Icon(AppIcons.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(Space.s))
            Text(stringResource(Res.string.ledger_import_icost))
        }
    }
}

/** A row of a long list of bills: a month's header, a day's, or a bill. */
private sealed interface BillLine {
    val key: String

    data class Month(val month: String, val expense: Long, val income: Long) : BillLine {
        override val key get() = "m$month"
    }

    data class Day(val date: String, val expense: Long, val income: Long) : BillLine {
        override val key get() = "d$date"
    }

    /** A bill, under its day's header. */
    data class Bill(val txn: Txn) : BillLine {
        override val key get() = txn.id
    }

    /** A Moment's cost, by its time among the bills; the day's sums leave it out. */
    data class Cost(val moment: MomentRecord) : BillLine {
        override val key get() = "c${moment.uid}"
    }
}

/**
 * [bills] newest first, under their months and days, each with what it spent and earned in
 * [currency]. With [refundsWithExpense], a list that leaves refunds out (a trip's) counts each
 * refund of a bill in it on that bill's day, as what the bill cost after it.
 */
private fun linesOf(
    ledger: Ledger,
    bills: List<Txn>,
    currency: String,
    refundsWithExpense: Boolean = false,
    costs: List<MomentRecord> = emptyList(),
): List<BillLine> {
    val ids = bills.map { it.id }.toSet()
    val entries = ledger.entries.mapNotNull { entry ->
        val expense = entry.txn.related?.takeIf { refundsWithExpense && entry.txn.kind == TxnKind.REFUND && entry.txn.id !in ids }?.let(ledger.txnsById::get)
        when {
            entry.txn.id in ids -> entry
            expense != null && expense.id in ids -> entry.copy(txn = expense)
            else -> null
        }
    }
    val sums = summarize(entries, ledger.rates, currency, null, null)
    // Pre-aggregate month totals in O(Days) instead of O(Months * Days) string prefix scans.
    val expenseByMonth = HashMap<String, Long>()
    for ((d, v) in sums.expenseByDay) {
        val m = d.toString().substring(0, 7)
        expenseByMonth[m] = (expenseByMonth[m] ?: 0L) + v
    }
    val incomeByMonth = HashMap<String, Long>()
    for ((d, v) in sums.incomeByDay) {
        val m = d.toString().substring(0, 7)
        incomeByMonth[m] = (incomeByMonth[m] ?: 0L) + v
    }
    val out = ArrayList<BillLine>(bills.size + costs.size + 32)
    var month: String? = null
    var day: String? = null
    // The costs among the bills by their local time, newest first; one with a day alone ends its day.
    val timed: List<Pair<String, Any>> = (bills.map { it.at to it } + costs.map { it.occurredAt to it }).sortedByDescending { it.first }
    for ((at, item) in timed) {
        val key = at.take(10)
        val ym = key.take(7)
        if (ym != month) {
            month = ym
            out += BillLine.Month(ym, expenseByMonth[ym] ?: 0L, incomeByMonth[ym] ?: 0L)
        }
        if (key != day) {
            day = key
            val date = LocalDate.parse(key)
            out += BillLine.Day(key, sums.expenseByDay[date] ?: 0, sums.incomeByDay[date] ?: 0)
        }
        out += if (item is Txn) BillLine.Bill(item) else BillLine.Cost(item as MomentRecord)
    }
    return out
}

/** What a day came to, signed: earned less spent, or nothing when it had neither. */
@Composable
private fun dayTotal(expense: Long, income: Long, currency: String): String? =
    if (expense == 0L && income == 0L) null else (income - expense).let { signedMoney(abs(it), currency, it > 0) }

/** Bills newest first, under months and days with their sums. */
@Composable
fun BillList(
    ledger: Ledger,
    bills: List<Txn>,
    currency: String,
    nav: LedgerNav,
    state: LazyListState = rememberLazyListState(),
    header: (@Composable () -> Unit)? = null,
    /** Count each refund with its bill in the list, the refunds themselves not in it. */
    refundsWithExpense: Boolean = false,
    /** Moments whose costs go among the bills by their time, opening the Moment. */
    costs: List<MomentRecord> = emptyList(),
    /** What each spread expense says it counts for here, by its id, in place of until when it is spread. */
    shares: Map<String, String> = emptyMap(),
) {
    val lines = remember(ledger, bills, currency, refundsWithExpense, costs) { linesOf(ledger, bills, currency, refundsWithExpense, costs) }
    // Bills of more than one book say which each is in.
    val showBook = remember(bills) { bills.distinctBy { it.book }.size > 1 }
    @OptIn(ExperimentalFoundationApi::class)
    val billCache = remember { LazyLayoutCacheWindow(aheadFraction = 0.8f, behindFraction = 0.4f) }
    @OptIn(ExperimentalFoundationApi::class)
    PageWidth(maxColumns = 1) { columns ->
        LazyColumn(
            Modifier.fillMaxSize(),
            state = state,
            cacheWindow = billCache,
            contentPadding = PaddingValues(start = columns.margin, top = LocalTopClearance.current, end = columns.margin, bottom = LocalBottomClearance.current + Space.xl),
        ) {
            if (header != null) item(key = "header") { header() }
            items(lines, key = { it.key }, contentType = { it::class }) { line ->
                when (line) {
                    is BillLine.Month -> MonthTotals(line.month, line.expense, line.income, currency)
                    // Days set apart by space alone under their header rows, the day's total at
                    // the end: a list of rows alone, so the section gap rather than the day's.
                    is BillLine.Day -> DayHeader(
                        line.date,
                        "",
                        onClick = { nav.day(line.date) },
                        modifier = Modifier.padding(horizontal = Space.gutter).dayHeaderSpacing(Space.xl, below = 0.dp),
                        note = dayTotal(line.expense, line.income, currency),
                        noteFigures = true,
                    )
                    // A row pads itself 16dp each side; the rest of the margin goes outside it, so its
                    // icon and amount sit on the margin, the header's figures above the icon.
                    is BillLine.Bill -> TxnRow(line.txn, ledger, onClick = { nav.bill(line.txn.id) }, modifier = Modifier.padding(horizontal = Space.gutter - 16.dp), showBook = showBook, spreadShare = shares[line.txn.id])
                    is BillLine.Cost -> CostRow(line.moment, onClick = { nav.moment(line.moment.uid) }, modifier = Modifier.padding(horizontal = Space.gutter - 16.dp))
                }
            }
        }
    }
}

/**
 * A Moment's cost among bills, drawn as a bill is: a meal's or a cost's icon, what it went on,
 * how it was and how many it was for, and at the end what it came to and when.
 */
@Composable
private fun CostRow(moment: MomentRecord, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val cost = moment.cost ?: return
    val amount = cost.amount ?: return
    ListItem(
        headlineContent = {
            Text(
                cost.items.takeIf { it.isNotEmpty() }?.joinToString(stringResource(Res.string.separator_list))
                    ?: stringResource(costTitle(cost)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            Text(
                listOfNotNull(
                    FoodVerdict.of(cost.verdict)?.let { stringResource(costVerdictLabel(cost, it)) },
                    cost.people?.takeIf { it > 1 }?.let { pluralStringResource(Res.plurals.count_food_people, it, it) },
                    cost.people?.takeIf { it > 1 }?.let { stringResource(Res.string.cost_share, costMoney(amount / it, cost.currency)) },
                ).joinToString(" "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = { LeadingIcon(if (cost.meal) AppIcons.Food else AppIcons.Cash) },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End) {
                Text(costMoney(amount, cost.currency), style = AppTheme.typography.body.strong)
                moment.occurredAt.takeIf { it.length > 10 }?.let {
                    Text(it.substring(11, 16), style = AppTheme.typography.caption, color = tokens.tx2, maxLines = 1)
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.clickableRow(onClick).testTag("cost_${moment.uid}"),
    )
}

/** What [moments]' costs came to in [currency], each one's own share where it was for several. */
fun costsSpent(moments: List<MomentRecord>, ledger: Ledger, currency: String): Long = moments.sumOf { moment ->
    val cost = moment.cost ?: return@sumOf 0L
    val share = (cost.amount ?: return@sumOf 0L) / maxOf(cost.people ?: 1, 1)
    val cents = round(share * 100).toLong()
    ledger.rates.convert(cents, cost.currency ?: "CNY", currency, LocalDate.parse(moment.occurredAt.take(10))) ?: cents
}

@Composable
private fun BillsView(ledger: Ledger, bills: List<Txn>, currency: String, nav: LedgerNav) {
    val state = rememberLazyListState()
    BillList(ledger, bills, currency, nav, state)
}

/** A month's start in the bills: the month large, its year, and what it spent and earned. */
@Composable
private fun MonthTotals(month: String, expense: Long, income: Long, currency: String) {
    val (name, year) = formatMonth("$month-01")
    Column(Modifier.fillMaxWidth().padding(start = Space.l + Space.xs, end = Space.l + Space.xs, top = Space.xl).semantics(mergeDescendants = true) { heading() }) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            Text(name, style = AppTheme.typography.titlePage)
            Text(year, style = AppTheme.typography.body.strong, color = tokens.tx2, modifier = Modifier.padding(bottom = Space.xs))
        }
        Text(
            listOf(
                stringResource(Res.string.ledger_expense_short, money(expense, currency)),
                stringResource(Res.string.ledger_income_short, money(income, currency)),
                stringResource(Res.string.ledger_balance_short, money(income - expense, currency)),
            ).joinToString(" "),
            style = AppTheme.typography.body,
            color = tokens.tx2,
        )
    }
}

/**
 * The accounts: the net assets over what is held and what is owed, in [currency], then the
 * accounts by kind as segmented lists, each with its balance in its own currency.
 */
@Composable
private fun AssetsView(ledger: Ledger, currency: String, nav: LedgerNav, writable: Boolean) {
    val assets = remember(ledger, currency) { assetsOf(ledger, currency) }
    PageWidth(maxColumns = 1) { columns ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(start = columns.margin, top = LocalTopClearance.current, end = columns.margin, bottom = LocalBottomClearance.current + Space.xl),
        ) {
            Column(Modifier.padding(start = Space.gutter + Space.l, end = Space.gutter, top = Space.xl).semantics(mergeDescendants = true) {}) {
                Text(stringResource(Res.string.ledger_net_assets), style = AppTheme.typography.label, color = tokens.tx2)
                Text(money(assets.net, currency), style = AppTheme.typography.titlePage, modifier = Modifier.testTag("net_assets"))
                Text(
                    stringResource(Res.string.ledger_assets_line, money(assets.held, currency), money(assets.owed, currency)),
                    style = AppTheme.typography.body,
                    color = tokens.tx2,
                )
            }
            NetAssetsTrend(ledger, currency)
            val open = ledger.accounts.filter { !it.archived }
            AccountKind.entries.forEach { kind ->
                val accounts = open.filter { it.kind == kind }
                if (accounts.isEmpty()) return@forEach
                SegmentedGroup(
                    accountKindLabel(kind),
                    null,
                    accounts.map { account ->
                        { shapes ->
                            val balance = ledger.balances[account.id] ?: 0
                            SegmentedListItem(
                                onClick = { nav.account(account.id) },
                                shapes = shapes,
                                colors = segmentColors(),
                                leadingContent = { Icon(accountIcon(account), contentDescription = null) },
                                supportingContent = if (!account.counted || account.note.isNotBlank()) {
                                    { Text(listOfNotNull(stringResource(Res.string.ledger_not_counted).takeIf { !account.counted }, account.note.takeIf { it.isNotBlank() }).joinToString(" "), maxLines = 2) }
                                } else null,
                                trailingContent = { Text(money(balance, account.currency), style = AppTheme.typography.body.strong) },
                                modifier = Modifier.testTag("account_${account.id}"),
                            ) { Text(accountName(account), maxLines = 1) }
                        }
                    },
                )
            }
            val archived = ledger.accounts.filter { it.archived }
            if (archived.isNotEmpty()) {
                SegmentedGroup(
                    stringResource(Res.string.ledger_archived),
                    null,
                    archived.map { account ->
                        { shapes ->
                            SegmentedListItem(
                                onClick = { nav.account(account.id) },
                                shapes = shapes,
                                colors = segmentColors(),
                                leadingContent = { Icon(accountIcon(account), contentDescription = null) },
                                trailingContent = { Icon(AppIcons.ChevronRight, contentDescription = null) },
                            ) { Text(accountName(account), maxLines = 1) }
                        }
                    },
                )
            }
            Spacer(Modifier.height(Space.l))
            if (writable) TextButton(onClick = { nav.editAccount(null) }, modifier = Modifier.padding(horizontal = Space.gutter).fillMaxWidth().testTag("add_account")) {
                Icon(AppIcons.Plus, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(Space.s))
                Text(stringResource(Res.string.ledger_add_account))
            }
        }
    }
}

/** The net assets at the end of each of the last twelve months, a tap reading one out. */
@Composable
private fun NetAssetsTrend(ledger: Ledger, currency: String) {
    val months = remember(ledger, currency) { netAssetsByMonth(ledger, currency, 12) }
    if (ledger.txns.isEmpty()) return
    var picked by remember(months) { mutableStateOf<Int?>(null) }
    val name = { i: Int -> formatMonth(months[i].first.atDay(1).toString()).first }
    val change = months.last().second - months.first().second
    val readout = picked?.let { stringResource(Res.string.ledger_month_end, name(it), money(months[it].second, currency)) }
        ?: stringResource(
            Res.string.ledger_net_assets_change,
            // A year ago, so with its year.
            formatMonth(months[0].first.atDay(1).toString()).let { (month, year) -> if (month.endsWith("月")) "${year}年$month" else "$month $year" },
            (if (change >= 0) "+" else "") + money(change, currency),
        )
    Spacer(Modifier.height(Space.l))
    ChartCard(stringResource(Res.string.ledger_chart_net_assets), readout, modifier = Modifier.testTag("chart_net_assets")) {
        LineChart(
            listOf(months.map { it.second }),
            listOf(tokens.accent),
            months.size,
            listOf(name(0), name(months.lastIndex)),
            picked,
            { picked = it },
            readout,
            area = true,
            zeroBased = false,
        )
    }
}
