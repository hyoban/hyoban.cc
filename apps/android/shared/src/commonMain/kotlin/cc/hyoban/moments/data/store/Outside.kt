package cc.hyoban.moments.data.store

import cc.hyoban.moments.data.spec.Entries
import cc.hyoban.moments.ledger.Ledger
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.ledger.TxnKind
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.OffsetDateTime
import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

// What publishing sends beside the Moments, from the store that is the phone's own: the
// ledger's public bills. Each is private until said public; what is public of it is worked out
// here, and only that leaves the phone. Each remembers what last went, so 发布更改 lists what
// changed and a bill made private again is taken off. The footprints never leave the phone.

/** A bill whose public part isn't what the site has: [part] to send, or null to take it off. */
data class BillChange(
    val txn: Txn,
    val part: JsonObject?,
    val label: String,
    val deleted: Boolean = false,
    /** Where and when the site has it, when the bill here has moved from there: another time or place. */
    val site: SiteSpot? = null,
) {
    /** Its entry's uid: the bill's own, a ULID. */
    val uid: String get() = txn.id
}

/** What waits to publish beside the Moments. */
data class Outside(val bills: List<BillChange> = emptyList()) {
    val size get() = bills.size
}

/**
 * What the site kept of [bills] after a publish: each bill as [kept] holds the part its entry
 * went out with ([sent], by uid), where the API kept less of it, as an API older than the app
 * drops a field it doesn't know. Noted as published so, such a bill stays waiting to publish
 * rather than being taken for the site's.
 */
fun Outside.asKept(sent: Map<String, JsonObject>, kept: Map<String, JsonObject>): Outside = Outside(
    bills.map { change ->
        val part = change.part ?: return@map change
        val stored = kept[change.uid]
        if (stored == null || sent[change.uid] != part || samePart(stored, part)) change else change.copy(part = stored)
    },
)

/** Whether two bill parts say the same, a figure the same whether written `88` or `88.0`. */
fun samePart(a: JsonObject, b: JsonObject): Boolean = a.keys == b.keys && a.all { (key, value) ->
    val other = b.getValue(key)
    val x = (value as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()
    val y = (other as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toDoubleOrNull()
    if (x != null && y != null) x == y else value == other
}

/** When and where the site has a bill on its own: its entry's time, place and end. */
data class SiteSpot(val at: String, val place: String?, val end: String? = null)

/** Where [Outside] comes from, and where what went is noted; the tests stand in with their own. */
interface OutsideChanges {
    /** What waits to publish, a bill's time and place told against [site], what the site has of each bill alone by uid. */
    fun pending(site: Map<String, SiteSpot> = emptyMap()): Outside

    /** After a publish went through: [sent] is the site's now. */
    suspend fun published(sent: Outside)
}

/** Whether a bill is public: its own say, else its book's, else private. */
fun Ledger.isPublic(txn: Txn): Boolean =
    txn.visibility?.let { it == "public" } ?: (booksById[txn.book]?.publicOn(txn.date) ?: false)

/**
 * What of a bill the site may have: an expense's or an income's amount, kind, category and note,
 * when it is public, and for an expense what its refunds brought back of it and the days it is
 * spread over. A refund goes out only so, with
 * its expense: public as that is, unless it says private itself.
 */
fun Ledger.publicPart(txn: Txn): JsonObject? {
    if (!isPublic(txn) || (txn.kind != TxnKind.EXPENSE && txn.kind != TxnKind.INCOME)) return null
    val refunded = if (txn.kind != TxnKind.EXPENSE) 0 else returns[txn.id].orEmpty()
        .filter { it.kind == TxnKind.REFUND && it.visibility != "private" }
        .sumOf { it.amount }
        // What comes back beyond what was spent is earned, as the books count it, and stays here.
        .coerceAtMost(txn.amount)
    return Entries.billPart(
        txn.kind.value, txn.amount / 100.0, txn.currency, categoryLabel(txn), txn.note, refunded / 100.0,
        txn.spreadFrom.takeIf { txn.kind == TxnKind.EXPENSE }, txn.spreadTo,
    )
}

/** A bill's category as it is shown, its parent before it: `餐饮 › 零食`. */
fun Ledger.categoryLabel(txn: Txn): String? = categoriesById[txn.category]?.let { category ->
    listOfNotNull(category.parent?.let { categoriesById[it]?.name }, category.name).joinToString(" › ")
}

/**
 * Every bill whose public part isn't what was last published, or that the site has on its own
 * ([site], by uid) at another time or place than it is here, or still as a part of a Moment or a
 * check-in ([Txn.carrier]), to go out of it into its own entry; and every one deleted that the
 * site still has.
 */
fun Ledger.pendingBills(site: Map<String, SiteSpot> = emptyMap()): List<BillChange> = txns.mapNotNull { txn ->
    val part = publicPart(txn)
    val spot = site[txn.id]?.takeIf { part != null && txn.published != null && txn.carrier == null && it.movedFrom(txn) }
    if (part.isPublished(txn.published) && spot == null && txn.carrier == null) null else BillChange(txn, part, categoryLabel(txn).orEmpty(), site = spot)
} + gone.map { txn -> BillChange(txn, null, categoryLabel(txn) ?: txn.note, deleted = true) }

/**
 * Whether [this] change only takes a bill out of the Moment or check-in the site has it in, into
 * an entry of its own, saying the same: nothing to take back.
 */
val BillChange.onlyMoves: Boolean
    get() = txn.carrier != null && !deleted && site == null && part.isPublished(txn.published)

/**
 * Whether this part, or none, is what [published] says the site has: the same by what it says,
 * not by how it is written, as a part read back from the site writes `30` where the ledger's has `30.0`.
 */
private fun JsonObject?.isPublished(published: String?): Boolean {
    if (this == null || published == null) return this == null && published == null
    if (toString() == published) return true
    val site = runCatching { Json.parseToJsonElement(published) as? JsonObject }.getOrNull() ?: return false
    return samePart(this, site)
}

/**
 * Whether the bill here is at another time, place or end than the site has it: its times to the
 * second, as an entry's `at` and `end` keep them, so a bill made at 18:01:58.4 is still where the
 * site has it.
 */
private fun SiteSpot.movedFrom(txn: Txn): Boolean {
    val at = runCatching { OffsetDateTime.parse(at).toEpochSecond() }.getOrNull() ?: return false
    val ended = end?.let { runCatching { OffsetDateTime.parse(it).toEpochSecond() }.getOrNull() }
    return at != Math.floorDiv(txn.time, 1000L) || place != txn.place || ended != txn.end?.let { Math.floorDiv(it, 1000L) }
}

/**
 * The visibility that takes this change back, saying again what the site has: private for a
 * bill going public, public for one going private; null for a public bill that changed or one
 * deleted, which [reverted] takes back otherwise.
 */
fun BillChange.undo(): String? = when {
    deleted -> null
    part == null -> "public"
    txn.published == null -> "private"
    else -> null
}

/**
 * The bill that takes [change] back, as the site has it, or null when nothing can: a deleted one
 * as it was kept, one going public or private as [undo] says, and a public one changed here with
 * what the site has of it again (kind, amount, currency, category, note and spread) and, moved, its
 * time, end and place there. What its refunds returned, and what the site never had (its account, a
 * split), stay as they are.
 */
fun Ledger.reverted(change: BillChange, now: Long = System.currentTimeMillis()): Txn? {
    if (change.deleted) return change.txn.copy(updatedAt = now)
    if (writtenSincePublished(change)) return null
    change.undo()?.let { return change.txn.copy(visibility = it, updatedAt = now) }
    val txn = txnsById[change.txn.id] ?: change.txn
    val site = runCatching { Json.parseToJsonElement(txn.published ?: return null) as? JsonObject }.getOrNull() ?: return null
    fun text(key: String) = site.text(key)?.takeIf(String::isNotBlank)
    val kind = text("kind")?.let { k -> TxnKind.entries.firstOrNull { it.value == k } } ?: txn.kind
    val amount = text("amount")?.toDoubleOrNull()?.let { Math.round(it * 100) } ?: txn.amount
    val currency = text("currency") ?: txn.currency
    // The category of its book shown as the site shows it, else the one it has, none when the site has none.
    val label = text("category")
    val category = if (label == null) null else categories.firstOrNull { it.book == txn.book && categoryLabel(txn.copy(category = it.id)) == label }?.id ?: txn.category
    val payer = txn.account?.let(accountsById::get)?.currency
    val back = txn.copy(
        kind = kind,
        amount = amount,
        currency = currency,
        category = category,
        note = text("note").orEmpty(),
        spreadFrom = text("spreadFrom"),
        spreadTo = text("spreadTo"),
        // Paid in another currency, what it took of the account follows the amount at the day's rate.
        accountAmount = if (amount == txn.amount && currency == txn.currency) txn.accountAmount
            else payer?.takeIf { it != currency }?.let { rates.convert(amount, currency, it, txn.date) },
        updatedAt = now,
    )
    val moved = change.site?.let { spot ->
        runCatching { OffsetDateTime.parse(spot.at) }.getOrNull()?.let { at ->
            back.copy(
                time = at.toInstant().toEpochMilli(), offsetMinutes = at.offset.totalSeconds / 60, place = spot.place,
                end = spot.end?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() },
            )
        }
    }
    return moved ?: back
}

/**
 * Whether [change] is a public bill the site never had that was written after the last publish:
 * taken back, it is deleted, as a Moment written on the phone is, rather than made private as a
 * bill only made public is. Unknown until a publish has noted its time, no bill is.
 */
fun Ledger.writtenSincePublished(change: BillChange): Boolean {
    val since = publishedAt ?: return false
    return !change.deleted && change.part != null && change.txn.published == null && change.txn.createdAt > since
}

/** A bill the site has: its entry's uid and time, its bill part, and whether that entry is a Moment or a check-in carrying it. */
data class SiteBill(val uid: String, val at: String, val part: JsonObject, val moment: Boolean)

/**
 * The bills here that are bills the site has though they don't say so, as an import in place of
 * the ledger once left them, under new ids and with nothing published: by the id here, the site's.
 * Each is a bill of the site's the ledger has no bill for (alone, or a part of a Moment or a
 * check-in, as bills were published before), of the same kind, amount and currency, the nearest
 * within ten minutes (a bill written here before iCost had it), each taken once.
 */
fun Ledger.readoptions(site: List<SiteBill>): Map<String, SiteBill> {
    if (site.isEmpty()) return emptyMap()
    val taken = HashSet<String>(txns.size * 2 + gone.size).apply {
        txns.forEach { add(it.id); it.carrier?.let(::add) }
        gone.forEach { add(it.id) }
    }
    data class Key(val kind: String, val currency: String, val cents: Long)
    val open = HashMap<Key, MutableList<Pair<Long, SiteBill>>>()
    for (bill in site) {
        if (bill.uid in taken) continue
        val time = runCatching { OffsetDateTime.parse(bill.at).toInstant().toEpochMilli() }.getOrNull() ?: continue
        val kind = bill.part.text("kind") ?: continue
        val currency = bill.part.text("currency") ?: continue
        val cents = bill.part.text("amount")?.toDoubleOrNull()?.let { Math.round(it * 100) } ?: continue
        open.getOrPut(Key(kind, currency, cents)) { ArrayList() }.add(time to bill)
    }
    if (open.isEmpty()) return emptyMap()
    val out = mutableMapOf<String, SiteBill>()
    val siteUids = site.mapTo(HashSet()) { it.uid }
    for (txn in txns.sortedBy { it.time }) {
        // One the site has under its own id is its already.
        if (txn.published != null || txn.id in siteUids || (txn.kind != TxnKind.EXPENSE && txn.kind != TxnKind.INCOME)) continue
        val bucket = open[Key(txn.kind.value, txn.currency, txn.amount)] ?: continue
        var bestIdx = -1
        var bestDiff = Long.MAX_VALUE
        for (i in bucket.indices) {
            val diff = abs(bucket[i].first - txn.time)
            if (diff <= SAME_BILL_MS && diff < bestDiff) {
                bestDiff = diff
                bestIdx = i
            }
        }
        if (bestIdx >= 0) {
            out[txn.id] = bucket.removeAt(bestIdx).second
        }
    }
    return out
}

/** How far apart a bill here and the site's can be and still be the same, as an import finds them. */
private const val SAME_BILL_MS = 10 * 60_000L

private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.content

/** A bill alone as an entry, at its local time. */
fun BillChange.entry(): JsonObject = Entries.bill(
    uid = uid,
    at = txn.at,
    end = txn.endAt,
    place = txn.place,
    bill = part!!,
    createdAt = Instant.ofEpochMilli(txn.createdAt).atOffset(ZoneOffset.UTC).format(ISO),
    updatedAt = Instant.ofEpochMilli(txn.updatedAt).atOffset(ZoneOffset.UTC).format(ISO),
)

private val ISO: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")
