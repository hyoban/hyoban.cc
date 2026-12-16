package cc.hyoban.moments.ui.ledger

import java.time.LocalDate

import cc.hyoban.moments.ui.design.ConfirmDialog
import cc.hyoban.moments.ui.components.TooltipIconButton
import cc.hyoban.moments.plugins.ledger
import cc.hyoban.moments.res.*
import androidx.compose.foundation.layout.Box
import cc.hyoban.moments.ui.components.SIDE_COLUMN
import cc.hyoban.moments.ui.components.SideBySide
import cc.hyoban.moments.ui.components.isPhoneLandscape
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.ui.components.LocalTopClearance
import cc.hyoban.moments.ui.design.strong
import cc.hyoban.moments.data.store.isPublic
import cc.hyoban.moments.ui.theme.tokens
import cc.hyoban.moments.ui.design.AppIcons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.IconButton
import cc.hyoban.moments.ui.design.ListItem
import cc.hyoban.moments.ui.design.ListItemDefaults
import cc.hyoban.moments.ui.design.ListItemShapes
import androidx.compose.ui.draw.clip
import cc.hyoban.moments.ui.theme.LocalSurfaceLevel
import cc.hyoban.moments.ui.theme.fill
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.SegmentedListItem
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.ledger.tripOfTxn
import cc.hyoban.moments.ledger.Reimburse
import cc.hyoban.moments.ledger.TxnKind
import cc.hyoban.moments.ui.components.PageWidth
import cc.hyoban.moments.ui.components.SubPage
import cc.hyoban.moments.ui.format.formatDate
import cc.hyoban.moments.ui.format.formatDay
import cc.hyoban.moments.ui.format.formatRange
import cc.hyoban.moments.ui.settings.SegmentedGroup
import cc.hyoban.moments.ui.settings.segmentColors
import cc.hyoban.moments.ui.theme.Space
import kotlinx.coroutines.launch
import cc.hyoban.moments.data.local.Fix
import cc.hyoban.moments.footprints.BillSpot
import cc.hyoban.moments.ledger.AutoLinks
import cc.hyoban.moments.plugins.timeRange
import cc.hyoban.moments.ui.compose.KeepPlace
import cc.hyoban.moments.ui.feed.LocalCheckinNav

/**
 * One bill: its amount, what it is and where it moved money, what it saved or cost besides,
 * its note, where the footprints put it, the Moment, place, trip and day it belongs to, and its refunds and
 * reimbursements, with ways to add them, change it and delete it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BillScreen(container: AppContainer, id: String, nav: LedgerNav) {
    val ledger by container.ledger.ledger.collectAsStateWithLifecycle()
    val moments by container.livedMoments.collectAsStateWithLifecycle()
    val places by container.repository.places.collectAsStateWithLifecycle()
    val trips by container.shownTrips.collectAsStateWithLifecycle()
    val txn = ledger.txnsById[id] ?: return
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf(false) }
    val returns = ledger.returns[txn.id].orEmpty()
    val checkins by container.repository.checkins.collectAsStateWithLifecycle()
    // The Moment or check-in its time overlaps (pre-filtered to +-1 day to avoid parsing all history).
    val link = remember(txn, moments, checkins) {
        val day = LocalDate.parse(txn.dateKey)
        val lo = day.minusDays(1).toString()
        val hi = day.plusDays(1).toString()
        val nearMoments = moments.filter { it.dateKey >= lo && it.dateKey <= hi }
        val nearCheckins = checkins.all.filter { val d = it.at.take(10); d >= lo && d <= hi }
        AutoLinks(nearMoments, nearCheckins).of(txn)
    }
    val moment = link?.let { uid -> moments.firstOrNull { it.uid == uid } }
    val checkin = link?.takeIf { moment == null }?.let { uid -> checkins.all.firstOrNull { it.uid == uid } }
    val openCheckin = LocalCheckinNav.current
    val placeId = txn.place ?: moment?.places?.firstOrNull() ?: checkin?.place
    val tripId = tripOfTxn(txn, trips).takeIf { txn.kind != TxnKind.TRANSFER }
    val writable = container.ledger.writable
    val spot = if (writable) LocalLedgerDevice.current?.billSpot(txn) else null
    // The footprints' spot and its name, while it is being kept as a place in the place picker.
    var keeping by remember { mutableStateOf<Pair<Fix, String>?>(null) }
    keeping?.let { (point, name) ->
        KeepPlace(container, point, name, onDismiss = { keeping = null }) { place ->
            container.ledger.editor?.saveTxn(txn.copy(place = place))
        }
    }

    SubPage(
        txnTitle(txn, ledger),
        nav.back,
        subtitle = ledger.books.firstOrNull { it.id == txn.book }?.name,
        actions = {
            if (writable) TooltipIconButton(stringResource(Res.string.action_edit), AppIcons.Pen, { nav.entry(LedgerEntryArgs(edit = txn.id)) }, modifier = Modifier.testTag("edit_bill"), below = true)
            if (writable) TooltipIconButton(stringResource(Res.string.action_delete), AppIcons.Trash, { deleting = true }, modifier = Modifier.testTag("delete_bill"), below = true)
        },
    ) {
        // On a phone on its side what it was and how much stand in a column at the start, the rest
        // beside them (H20).
        val sideways = isPhoneLandscape()
        val header: @Composable () -> Unit = {
                Column(Modifier.padding(start = Space.gutter + Space.l, end = Space.gutter, top = Space.s).semantics(mergeDescendants = true) {}) {
                    Text(
                        if (txn.kind == TxnKind.TRANSFER) transferLabel(txn.transfer) else kindLabel(txn.kind),
                        style = AppTheme.typography.label,
                        color = tokens.tx2,
                    )
                    Text(
                        if (txn.kind == TxnKind.TRANSFER) money(txn.amount, txn.currency) else signedMoney(txn.amount, txn.currency, txn.incoming),
                        style = AppTheme.typography.titlePage,
                        color = amountColor(txn),
                        modifier = Modifier.testTag("bill_amount"),
                    )
                    // Who sees it, said as a property while it stays off the site; 编辑 changes it.
                    if ((txn.kind == TxnKind.EXPENSE || txn.kind == TxnKind.INCOME) && !ledger.isPublic(txn)) {
                        Row(Modifier.padding(top = Space.xs).testTag("bill_private"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                            Icon(AppIcons.EyeOff, contentDescription = null, tint = tokens.tx2, modifier = Modifier.size(14.dp))
                            Text(stringResource(Res.string.visibility_private), style = AppTheme.typography.caption, color = tokens.tx2)
                        }
                    }
                    if (txn.discount > 0 && txn.kind == TxnKind.EXPENSE) {
                        Text(
                            stringResource(Res.string.ledger_saved, money(txn.discount, txn.currency), money(txn.amount + txn.discount, txn.currency)),
                            style = AppTheme.typography.body,
                            color = tokens.tx2,
                        )
                    }
                }
        }
        val page: @Composable () -> Unit = { PageWidth(maxColumns = 1) { columns ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = LocalTopClearance.current).navigationBarsPadding()
                    .padding(start = columns.margin, end = columns.margin, bottom = Space.xl),
            ) {
                if (!sideways) header()

                val details = buildList<@Composable (ListItemShapes) -> Unit> {
                    add { shapes -> InfoRow(shapes, AppIcons.Calendar, stringResource(Res.string.ledger_time), formatDay(txn.at.take(10)) + " " + timeRange(txn.at, txn.endAt)) }
                    // Where it was, for a bill with no place of its own: its check-in's place, else the
                    // footprints' spot; its day's page shows them. Taken, a known place is the bill's at
                    // once, and a spot only named is kept as a new place first.
                    spot?.let { spot ->
                        val fromCheckin = spot.from == BillSpot.From.CHECKIN
                        add { shapes ->
                            SegmentedListItem(
                                onClick = { nav.day(txn.dateKey) },
                                shapes = shapes,
                                colors = segmentColors(),
                                leadingContent = { Icon(if (fromCheckin) AppIcons.Flag else AppIcons.Pin, contentDescription = null) },
                                overlineContent = { Text(stringResource(if (fromCheckin) Res.string.ledger_checkin_place else Res.string.ledger_footprint_place)) },
                                trailingContent = {
                                    val known = spot.place
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                if (known != null) container.ledger.editor?.saveTxn(txn.copy(place = known))
                                                else spot.point?.let { keeping = it to spot.name }
                                            }
                                        },
                                        modifier = Modifier.testTag("bill_save_place"),
                                    ) {
                                        Icon(AppIcons.Plus, contentDescription = stringResource(if (known != null) Res.string.ledger_use_place else Res.string.share_save_place))
                                    }
                                },
                            ) { Text(spot.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                    if (txn.kind == TxnKind.TRANSFER) {
                        txn.account?.let(ledger.accountsById::get)?.let { from ->
                            add { shapes ->
                                InfoRow(shapes, accountIcon(from), stringResource(Res.string.ledger_from_account), accountName(from),
                                    trailing = txn.accountAmount?.let { money(it, from.currency) }) { nav.account(from.id) }
                            }
                        }
                        txn.toAccount?.let(ledger.accountsById::get)?.let { to ->
                            add { shapes ->
                                InfoRow(shapes, accountIcon(to), stringResource(Res.string.ledger_to_account), accountName(to),
                                    trailing = txn.toAmount?.let { money(it, to.currency) }) { nav.account(to.id) }
                            }
                        }
                        if (txn.fee > 0) add { shapes -> InfoRow(shapes, AppIcons.Bill, stringResource(Res.string.ledger_fee), money(txn.fee, txn.currency)) }
                        if (txn.discount > 0) add { shapes -> InfoRow(shapes, AppIcons.Discount, stringResource(Res.string.ledger_discount), money(txn.discount, txn.currency)) }
                    } else {
                        txn.payers.forEach { split ->
                            val account = ledger.accountsById[split.account] ?: return@forEach
                            add { shapes ->
                                InfoRow(shapes, accountIcon(account), stringResource(Res.string.ledger_account), accountName(account),
                                    trailing = if (txn.splits.isNotEmpty()) money(split.amount, txn.currency)
                                    else txn.accountAmount?.let { money(it, account.currency) }) { nav.account(account.id) }
                            }
                        }
                    }
                    txn.spreadOn()?.let { spread ->
                        add { shapes ->
                            InfoRow(shapes, AppIcons.Calendar, stringResource(Res.string.ledger_spread), if (txn.spreadTo == null) formatDate(spread.from.toString()) + " – " + stringResource(Res.string.ledger_spread_now) else formatRange(spread.from.toString(), spread.to.toString()),
                                trailing = spread.monthly(txn.amount - ledger.refunded(txn))?.let { stringResource(Res.string.ledger_spread_monthly, money(it, txn.currency)) })
                        }
                    }
                    if (txn.note.isNotBlank()) add { shapes -> InfoRow(shapes, AppIcons.Notes, stringResource(Res.string.ledger_note), txn.note, lines = 6) }
                    when (txn.reimburse) {
                        Reimburse.PENDING -> add { shapes -> InfoRow(shapes, AppIcons.Bill, stringResource(Res.string.ledger_reimbursable), stringResource(Res.string.ledger_reimburse_pending)) }
                        Reimburse.DONE -> add { shapes -> InfoRow(shapes, AppIcons.Bill, stringResource(Res.string.ledger_reimbursable), stringResource(Res.string.ledger_reimburse_done)) }
                        Reimburse.NONE -> Unit
                    }
                    if (txn.excluded) add { shapes -> InfoRow(shapes, AppIcons.Block, stringResource(Res.string.ledger_excluded), stringResource(Res.string.ledger_excluded_note)) }
                }
                SegmentedGroup(null, null, details)

                // Where it leads among the Moments' pages.
                val links = buildList<@Composable (ListItemShapes) -> Unit> {
                    if (moment != null) {
                        add { shapes ->
                            InfoRow(shapes, AppIcons.Photos, stringResource(Res.string.ledger_link_moment), moment.text.lines().firstOrNull()?.ifBlank { null } ?: formatDay(moment.dateKey)) { nav.moment(moment.uid) }
                        }
                    }
                    if (checkin != null) {
                        add { shapes ->
                            InfoRow(shapes, AppIcons.Flag, stringResource(Res.string.ledger_link_checkin), checkin.venue, onClick = openCheckin?.let { { it(checkin.uid) } })
                        }
                    }
                    placeId?.let { place ->
                        add { shapes -> InfoRow(shapes, AppIcons.Pin, stringResource(Res.string.ledger_link_place), places[place]?.name ?: place) { nav.place(place) } }
                    }
                    tripId?.let { trip ->
                        trips.firstOrNull { it.id == trip }?.let { record ->
                            add { shapes -> InfoRow(shapes, AppIcons.Luggage, stringResource(Res.string.ledger_link_trip), record.title) { nav.trip(record.id) } }
                        }
                    }
                    add { shapes -> InfoRow(shapes, AppIcons.Calendar, stringResource(Res.string.label_whole_day), formatDay(txn.dateKey)) { nav.day(txn.dateKey) } }
                }
                SegmentedGroup(stringResource(Res.string.ledger_links), null, links)

                // The expense it pays back, or what has paid this one back.
                txn.related?.let(ledger.txnsById::get)?.let { expense ->
                    SegmentedGroup(stringResource(Res.string.ledger_original_bill), null, listOf { shapes ->
                        InfoRow(shapes, txnIcon(expense, ledger), txnTitle(expense, ledger), formatDay(expense.dateKey), trailing = money(expense.amount, expense.currency)) { nav.bill(expense.id) }
                    })
                }
                if (txn.kind == TxnKind.EXPENSE) {
                    if (returns.isNotEmpty()) {
                        SegmentedGroup(
                            stringResource(Res.string.ledger_returns),
                            null,
                            returns.sortedBy { it.shownTime }.map { back ->
                                { shapes ->
                                    InfoRow(shapes, txnIcon(back, ledger), kindLabel(back.kind), formatDay(back.dateKey) + " " + (back.account?.let(ledger.accountsById::get)?.name ?: ""),
                                        trailing = signedMoney(back.amount, back.currency, true)) { nav.bill(back.id) }
                                }
                            },
                        )
                    }
                    if (writable) Row(Modifier.padding(horizontal = Space.gutter, vertical = Space.l), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        TextButton(onClick = { nav.entry(LedgerEntryArgs(kind = TxnKind.REFUND, related = txn.id)) }, modifier = Modifier.testTag("refund")) {
                            Icon(AppIcons.Undo, contentDescription = null)
                            Text(stringResource(Res.string.ledger_action_refund), modifier = Modifier.padding(start = Space.s))
                        }
                        if (txn.reimburse != Reimburse.NONE) {
                            TextButton(onClick = { nav.entry(LedgerEntryArgs(kind = TxnKind.REIMBURSEMENT, related = txn.id)) }, modifier = Modifier.testTag("reimburse")) {
                                Icon(AppIcons.Bill, contentDescription = null)
                                Text(stringResource(Res.string.ledger_record_reimbursement), modifier = Modifier.padding(start = Space.s))
                            }
                        }
                    }
                }
            }
        } }
        if (sideways) {
            SideBySide(
                Modifier.fillMaxSize(),
                sideWidth = SIDE_COLUMN + Space.gutter,
                sideInset = 0.dp,
                side = { Column(Modifier.padding(top = LocalTopClearance.current)) { header() } },
            ) { Box(Modifier.weight(1f)) { page() } }
        } else {
            page()
        }
    }

    if (deleting) {
        val dependents = returns.size
        ConfirmDialog(
            title = stringResource(Res.string.ledger_delete_bill),
            text = if (dependents > 0) pluralStringResource(Res.plurals.ledger_delete_with_returns, dependents, dependents) else null,
            confirm = stringResource(Res.string.action_delete),
            onConfirm = {
                deleting = false
                scope.launch {
                    container.ledger.editor?.deleteTxns(listOf(txn.id))
                    nav.back()
                }
            },
            onDismiss = { deleting = false },
            confirmTag = "confirm_delete",
        )
    }
}

/** A detail of a bill or an account as a row of a segmented list: what it is above, its value, and where it leads. */
@Composable
fun InfoRow(
    shapes: ListItemShapes,
    icon: ImageVector,
    label: String,
    value: String,
    trailing: String? = null,
    lines: Int = 2,
    onClick: (() -> Unit)? = null,
) {
    val trailingContent: (@Composable () -> Unit)? = when {
        trailing != null -> { { Text(trailing, style = AppTheme.typography.body.strong) } }
        onClick != null -> { { Icon(AppIcons.ChevronRight, contentDescription = null) } }
        else -> null
    }
    if (onClick == null) {
        // Leading nowhere, a plain row on the group's fill rather than one that answers a tap.
        ListItem(
            headlineContent = { Text(value, maxLines = lines, overflow = TextOverflow.Ellipsis) },
            overlineContent = { Text(label) },
            leadingContent = { Icon(icon, contentDescription = null) },
            trailingContent = trailingContent,
            colors = ListItemDefaults.colors(containerColor = LocalSurfaceLevel.current.raised.fill(), leadingIconColor = tokens.tx2),
            modifier = Modifier.clip(shapes.shape),
        )
        return
    }
    SegmentedListItem(
        onClick = onClick,
        shapes = shapes,
        colors = segmentColors(),
        leadingContent = { Icon(icon, contentDescription = null) },
        overlineContent = { Text(label) },
        trailingContent = trailingContent,
    ) { Text(value, maxLines = lines, overflow = TextOverflow.Ellipsis) }
}
