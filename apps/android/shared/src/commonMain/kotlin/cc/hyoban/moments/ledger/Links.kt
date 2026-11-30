package cc.hyoban.moments.ledger

import cc.hyoban.moments.data.store.isPublic
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.data.things.Checkin
import cc.hyoban.moments.data.trips.isInTrip
import java.time.OffsetDateTime

// How the ledger meets the site's records: a bill goes with the Moment or check-in whose time
// overlaps its own, worked out as it is shown and never kept on the bill; a trip's bills are those
// paid in its span, as the site counts a trip's public ones.

/** The trip a bill was on: the one whose span its time falls in. */
fun tripOfTxn(txn: Txn, trips: List<TripRecord>): String? = trips.firstOrNull { isInTrip(it, txn.at) }?.id

/** The place a bill was at: the one it names, else that of the Moment it goes with ([links], over [moments]). */
fun placeOfTxn(txn: Txn, moments: Map<String, MomentRecord>, links: AutoLinks = AutoLinks(moments.values)): String? =
    txn.place ?: links.of(txn)?.let(moments::get)?.places?.firstOrNull()

/** When a record with a time was, in epoch milliseconds; null for one known by its day alone. */
private fun millisOf(at: String): Long? = at.takeIf { it.length > 10 }?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }

/** [millis] down to its minute, as a bill written by hand is: records are told apart to the minute. */
private fun minuteOf(millis: Long): Long = Math.floorDiv(millis, MINUTE_MS) * MINUTE_MS

private const val MINUTE_MS = 60_000L

/** The minutes a record covers, from its start to its end (its start alone without one); null for one known by its day alone. */
private fun spanOf(at: String, end: String?): LongRange? {
    val start = millisOf(at) ?: return null
    val until = end?.let(::millisOf)?.takeIf { it >= start } ?: start
    return minuteOf(start)..minuteOf(until)
}

/** The minutes a bill covers: from when it was to when it ended, if it did. */
val Txn.span: LongRange get() = minuteOf(time)..minuteOf(maxOf(time, shownTime))

/**
 * What a bill goes with: the one Moment or check-in whose time overlaps the bill's to the minute,
 * ends included; none when several do (a shop's inside a mall's, a Moment inside a stay). Worked
 * out as it is shown, never kept on the bill.
 */
class AutoLinks(moments: Collection<MomentRecord>, checkins: Collection<Checkin> = emptyList()) {
    /** Each record's span and uid. */
    private val spans: List<Pair<LongRange, String>> =
        moments.mapNotNull { moment -> spanOf(moment.occurredAt, moment.end)?.let { it to moment.uid } } +
            checkins.mapNotNull { checkin -> spanOf(checkin.at, checkin.end)?.let { it to checkin.uid } }

    /** The entry [txn] goes with, or null when no record's time overlaps it, or more than one's does. */
    fun of(txn: Txn): String? {
        val bill = txn.span
        return spans.filter { (span, _) -> span.first <= bill.last && bill.first <= span.last }
            .singleOrNull()?.second
    }
}

/** The bills of a Moment: those that go with it among the records [links] knows (it alone, unless given). */
fun txnsOfMoment(ledger: Ledger, moment: MomentRecord, links: AutoLinks = AutoLinks(listOf(moment))): List<Txn> =
    ledger.txns.filter { links.of(it) == moment.uid }

/**
 * The bills on a trip, as the site has them: the public expenses and incomes paid in its span.
 * A refund isn't one of its own: it goes with its expense, in what that cost.
 */
fun txnsOfTrip(ledger: Ledger, trip: TripRecord): List<Txn> =
    ledger.txns.filter { (it.kind == TxnKind.EXPENSE || it.kind == TxnKind.INCOME) && isInTrip(trip, it.at) && ledger.isPublic(it) }

/** The bills at a place, as [placeOfTxn] has them. */
fun txnsOfPlace(ledger: Ledger, place: String, moments: Map<String, MomentRecord>): List<Txn> {
    val links = AutoLinks(moments.values)
    return ledger.txns.filter { it.kind != TxnKind.TRANSFER && placeOfTxn(it, moments, links) == place }
}

/** The bills of a day, `YYYY-MM-DD`. */
fun txnsOfDay(ledger: Ledger, dateKey: String): List<Txn> = ledger.txns.filter { it.kind != TxnKind.TRANSFER && it.dateKey == dateKey }
