package cc.hyoban.moments.ui.ledger

import cc.hyoban.moments.plugins.ledger
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.strong
import cc.hyoban.moments.ui.design.AppIcons
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.OutlinedTextField
import cc.hyoban.moments.ui.design.Text
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.ledger.Ledger
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.ledger.TxnKind
import cc.hyoban.moments.ledger.billsUnder
import cc.hyoban.moments.ledger.placeOfTxn
import cc.hyoban.moments.ledger.spendingOf
import cc.hyoban.moments.ledger.spreadEntries
import cc.hyoban.moments.ledger.spreadOf
import cc.hyoban.moments.ledger.txnsOfTrip
import cc.hyoban.moments.ui.theme.tokens
import cc.hyoban.moments.ui.components.SubPage
import cc.hyoban.moments.ui.format.formatDay
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.data.trips.isInTrip
import cc.hyoban.moments.ledger.AutoLinks
import java.time.LocalDate

private val FILTER_WHITESPACE = Regex("\\s+")

/** The bills [filter] picks, and those matching [query] in their note, category or accounts. */
fun filterBills(ledger: Ledger, filter: LedgerFilter, query: String, moments: Map<String, MomentRecord>, trips: List<TripRecord>, today: LocalDate = LocalDate.now()): List<Txn> {
    val stretch = filter.stretch
    val words = query.trim().lowercase().split(FILTER_WHITESPACE).filter { it.isNotEmpty() }
    val special = billsUnder(ledger, filter.category)
    val categories = filter.category?.takeIf { special == null }?.let { id -> setOf(id) + ledger.categories.filter { it.parent == id }.map { it.id } }
        ?: filter.categoryName?.let { name -> ledger.categories.filter { ledger.topCategoryName(it.id) == name }.map { it.id }.toSet() }
    // A trip's are its public expenses and incomes, each refund in its expense, as its page counts them.
    val ofTrip = filter.trip?.let { id -> trips.firstOrNull { it.id == id }?.let { trip -> txnsOfTrip(ledger, trip).mapTo(HashSet()) { it.id } }.orEmpty() }
    val links = filter.place?.let { AutoLinks(moments.values) }
    return ledger.txns.filter { txn ->
        (filter.book == null || txn.book == filter.book) &&
            (filter.account == null || txn.payers.any { it.account == filter.account } || txn.toAccount == filter.account) &&
            (special == null || txn.id in special) &&
            (categories == null || txn.category in categories) &&
            (ofTrip == null || txn.id in ofTrip) &&
            (filter.place == null || (txn.kind != TxnKind.TRANSFER && placeOfTxn(txn, moments, links!!) == filter.place)) &&
            (filter.openSpread || ledger.spreadOf(txn, today)?.open != true) &&
            (stretch == null || (if (filter.spread) ledger.spreadOf(txn, today) else null)?.copy(until = today)?.overlaps(stretch.first, stretch.second)
                ?: (txn.date >= stretch.first && txn.date < stretch.second)) &&
            (words.isEmpty() || words.all { word ->
                txn.note.lowercase().contains(word) ||
                    ledger.categoryPath(txn.category)?.lowercase()?.contains(word) == true ||
                    txn.payers.any { ledger.accountsById[it.account]?.name?.lowercase()?.contains(word) == true } ||
                    ledger.accountsById[txn.toAccount]?.name?.lowercase()?.contains(word) == true ||
                    (parseAmount(word)?.let { it == txn.amount } ?: false)
            })
    }
}

/**
 * Bills picked by [filter]: a trip's, a place's, a day's, a category's, or those found
 * by a search; what they came to over them, and the bills by day.
 */
@Composable
fun LedgerListScreen(container: AppContainer, filter: LedgerFilter, nav: LedgerNav) {
    val ledger by container.ledger.ledger.collectAsStateWithLifecycle()
    val moments by container.livedMoments.collectAsStateWithLifecycle()
    val trips by container.shownTrips.collectAsStateWithLifecycle()
    val places by container.repository.places.collectAsStateWithLifecycle()
    val query = rememberTextFieldState()
    val queryText = query.text.toString()
    val byUid = remember(moments) { moments.associateBy { it.uid } }
    val bills by produceState(
        initialValue = if (queryText.isBlank()) filterBills(ledger, filter, "", byUid, trips) else emptyList(),
        key1 = ledger,
        key2 = filter,
        key3 = Triple(queryText, byUid, trips),
    ) {
        if (queryText.isNotBlank()) delay(120L)
        value = withContext(Dispatchers.Default) { filterBills(ledger, filter, queryText, byUid, trips) }
    }
    val currency = filter.book?.let { id -> ledger.books.firstOrNull { it.id == id }?.currency } ?: ledger.book?.currency ?: "CNY"
    val today = LocalDate.now()
    // From the statistics, spread expenses count for what falls on the days it is of, as the sums there did.
    val counted = remember(ledger, filter.spread, today) { if (filter.spread) spreadEntries(ledger, today) else ledger.entries }
    val sums = remember(ledger, counted, bills, currency) {
        if (filter.spread) spendingOf(ledger, bills, currency, counted, filter.stretch?.first, filter.stretch?.second) else spendingOf(ledger, bills, currency)
    }
    val shares = remember(counted, filter) {
        val out = HashMap<String, Long>()
        for (entry in counted) entry.spread?.let { out.merge(entry.expenseId, it.share(entry.amount, filter.stretch?.first, filter.stretch?.second), Long::plus) }
        out
    }.mapValues { (id, cents) ->
        stringResource(if (filter.stretch == null) Res.string.ledger_spread_so_far else Res.string.ledger_spread_share, money(cents, ledger.txnsById[id]?.currency ?: currency))
    }
    // A trip's Moments with a cost, among its bills by their time, and what they came to apart from them.
    val costs = remember(moments, trips, filter) {
        filter.trip?.let { id -> trips.firstOrNull { it.id == id } }?.let { trip ->
            moments.filter { it.cost?.amount != null && isInTrip(trip, it.occurredAt) }
        }.orEmpty()
    }
    val costsSpent = remember(costs, ledger, currency) { costsSpent(costs, ledger, currency) }
    val title = filter.title
        ?: filter.trip?.let { id -> trips.firstOrNull { it.id == id }?.title }
        ?: filter.place?.let { places[it]?.name }
        ?: filter.day?.let { formatDay(it) }
        ?: stringResource(Res.string.action_search)

    SubPage(title, nav.back, subtitle = pluralStringResource(Res.plurals.ledger_count_bills, bills.size, bills.size)) {
        BillList(ledger, bills, currency, nav, refundsWithExpense = filter.trip != null, costs = costs, shares = shares, header = {
            Column(Modifier.padding(horizontal = Space.gutter, vertical = Space.s)) {
                if (filter.search) {
                    OutlinedTextField(
                        query,
                        placeholder = stringResource(Res.string.ledger_search_hint),
                        leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        modifier = Modifier.fillMaxWidth().testTag("ledger_query"),
                    )
                }
                Text(
                    listOf(
                        stringResource(Res.string.ledger_expense_short, money(sums.expense, currency)),
                        stringResource(Res.string.ledger_income_short, money(sums.income, currency)),
                    ).joinToString(" "),
                    style = AppTheme.typography.body.strong,
                    modifier = Modifier.padding(start = Space.l, top = Space.s),
                )
                // The Moments' costs, each one's own share, kept apart from the bills.
                if (costs.isNotEmpty()) {
                    Text(
                        stringResource(Res.string.ledger_costs_short, money(costsSpent, currency)),
                        style = AppTheme.typography.body,
                        color = tokens.tx2,
                        modifier = Modifier.padding(start = Space.l),
                    )
                }
            }
        })
    }
}
