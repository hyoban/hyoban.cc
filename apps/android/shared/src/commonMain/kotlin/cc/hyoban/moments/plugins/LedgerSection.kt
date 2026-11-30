package cc.hyoban.moments.plugins

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.ledger.AutoLinks
import cc.hyoban.moments.ui.design.ListItemShapes
import cc.hyoban.moments.ui.ledger.momentBillRows
import cc.hyoban.moments.ui.moment.MomentPageScope
import cc.hyoban.moments.ui.moment.MomentSection

/**
 * A Moment's bills in the ledger, kept on the phone, as rows after what it cost: those whose time
 * overlaps it and no shorter record's. Each publishes as an entry of its own, never with the Moment.
 */
internal object LedgerSection : MomentSection {
    @Composable override fun rows(scope: MomentPageScope): List<@Composable (ListItemShapes) -> Unit> {
        val ledger by scope.container.ledger.ledger.collectAsStateWithLifecycle()
        val moments by scope.container.shownMoments.collectAsStateWithLifecycle()
        val checkins by scope.container.shownCheckins.collectAsStateWithLifecycle()
        val links = remember(moments, checkins) { AutoLinks(moments, checkins.all) }
        return momentBillRows(ledger, scope.moment, links, scope.onBill, scope.onNewBill)
    }
}
