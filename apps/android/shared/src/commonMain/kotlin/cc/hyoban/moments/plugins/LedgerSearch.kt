package cc.hyoban.moments.plugins

import cc.hyoban.moments.ui.ledger.timeText
import androidx.compose.runtime.Composable
import cc.hyoban.moments.data.store.categoryLabel
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.feed.SearchFound
import cc.hyoban.moments.ui.feed.SearchKind
import cc.hyoban.moments.ui.feed.SearchRow
import cc.hyoban.moments.ui.feed.SearchScope
import cc.hyoban.moments.ui.feed.ownYear
import cc.hyoban.moments.ui.theme.tokens
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.footprints.footprintPlace
import cc.hyoban.moments.ledger.Ledger
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.ui.format.formatDay
import cc.hyoban.moments.ui.ledger.amountColor
import cc.hyoban.moments.ui.ledger.billAmount
import cc.hyoban.moments.ui.ledger.txnIcon
import cc.hyoban.moments.ui.ledger.txnSupporting
import cc.hyoban.moments.ui.ledger.txnTitle

/** The bills the search lists: by their category and note. */
internal object BillsSearch : SearchKind {
    override val key = "bills"
    override val label = Res.string.section_bill

    override fun matches(scope: SearchScope): List<SearchFound> {
        val joined = scope.records.of<LedgerJoined>(Module.LEDGER) ?: return emptyList()
        val ledger = joined.ledger
        return (joined.linked.values.flatten() + joined.loose.values.flatten()).filter { txn ->
            scope.text.isEmpty() || txn.note.contains(scope.text, ignoreCase = true) ||
                ledger.categoryLabel(txn)?.contains(scope.text, ignoreCase = true) == true
        }.map { BillFound(it, ledger) }
    }
}

private class BillFound(val txn: Txn, val ledger: Ledger) : SearchFound {
    override val key get() = "bill-${txn.id}"
    override val at get() = txn.local.toString()

    @Composable override fun Row(scope: SearchScope, modifier: Modifier) = SearchBill(txn, ledger, modifier, openBill(txn.id))
}

/** A bill found, as the timeline lists one, its category's icon in a photo's room and its day in the line under it, since the list spans days. */
@Composable
private fun SearchBill(txn: Txn, ledger: Ledger, modifier: Modifier, onClick: () -> Unit) {
    SearchRow(
        lead = { Icon(txnIcon(txn, ledger), contentDescription = null, tint = tokens.tx2) },
        onClick = onClick,
        modifier = modifier.testTag("bill_${txn.id}"),
        trailing = {
            Text(billAmount(txn, ledger), style = AppTheme.typography.body, color = amountColor(txn))
            Text(txn.timeText(), style = AppTheme.typography.caption, color = tokens.tx3)
        },
    ) {
        Text(txnTitle(txn, ledger), style = AppTheme.typography.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            listOf(
                formatDay(txn.dateKey, ownYear(txn.dateKey)),
                txnSupporting(txn, ledger, withTime = false, place = footprintPlace(txn)),
            ).filter { it.isNotEmpty() }.joinToString(" "),
            style = AppTheme.typography.caption,
            color = tokens.tx2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
