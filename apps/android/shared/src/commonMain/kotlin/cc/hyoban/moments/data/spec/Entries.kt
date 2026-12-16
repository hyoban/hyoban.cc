package cc.hyoban.moments.data.spec

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.OffsetDateTime

// The spec's second shape (packages/data-spec/src/entry.ts): every record an entry, a moment
// and an optional point, what it holds parts by plugin (words, photos, a meal, a bill, a
// charge), and a trip a collection. The app reads entries and
// collections (`GET /v2/changes`), keeps its Moments and trips in the first shape, and writes
// them as entries when it publishes (`POST /v2/changes`); these are the same mappings as the
// spec's, kept as JSON so a part or a field this version doesn't know goes through as it came.

/** An entry's parts, by the plugin that gave each; none when it has none. */
val JsonObject.entryParts: JsonObject? get() = this["parts"] as? JsonObject

/** The part [plugin] gave this entry, if it gave one. */
fun JsonObject.entryPart(plugin: String): JsonObject? = entryParts?.get(plugin) as? JsonObject

/** Who sees something. Two for now; written as the spec's `visibility`, to widen to an audience. */
enum class Visibility(val value: String) {
    PUBLIC("public"),
    PRIVATE("private");

    companion object {
        fun of(value: String?): Visibility? = entries.firstOrNull { it.value == value }
    }
}

object Entries {
    // The `topic` the spec no longer has is among the keys, so a record that still carries one drops it.
    private val momentKeys = setOf(
        "uid", "occurredAt", "places", "text", "hidden", "topic", "media", "food", "cost", "trip", "order",
        "published", "createdAt", "updatedAt", PART_VISIBILITY, OTHER_PARTS,
    )

    /**
     * Where a Moment kept on the phone notes who sees each of its parts, by plugin, when one says
     * otherwise than the Moment: the app's own field, written onto the parts as the entry goes.
     */
    const val PART_VISIBILITY = "partVisibility"

    /**
     * Where a Moment kept on the phone holds its entry's parts the first shape has no field for
     * (a check-in), by plugin: the app's own field, put back among the parts as the entry goes.
     * A bill isn't among them, as the ledger sends a Moment's bill itself.
     */
    const val OTHER_PARTS = "otherParts"

    /** The parts a Moment has fields of its own for, and the bill the ledger sends with it. */
    private val momentParts = setOf("text", "media", "food", "cost", "bill")

    // `point`, `end` and `links` stay on the Moment as fields it doesn't know, and go back the same.
    private val entryKeys = setOf(
        "uid", "at", "place", "parts", "visibility", "topic", "order",
        "published", "createdAt", "updatedAt",
    )

    /**
     * A Moment as an entry, as the spec's `momentToEntry`: its words, photos and cost (a meal
     * among them, of the kind food) as parts, and private when hidden; [parts] are added beside them
     * (a public bill of the meal). Fields the Moment kept that the spec doesn't know stay.
     */
    fun fromMoment(moment: MomentRecord, parts: Map<String, JsonObject> = emptyMap()): JsonObject {
        val record = Spec.json.encodeToJsonElement(MomentRecord.serializer(), moment).jsonObject
        val said = (record[PART_VISIBILITY] as? JsonObject).orEmpty()
        // A meal kept the old way was seen by whoever saw the meal, as its cost now is.
        val fromMeal = record["cost"] == null && record["food"] is JsonObject
        val own = if (fromMeal && "food" in said && "cost" !in said) JsonObject(said - "food" + ("cost" to said.getValue("food"))) else said
        val entry = buildJsonObject {
            record.filterKeys { it !in momentKeys }.forEach { (key, value) -> put(key, value) }
            put("uid", moment.uid)
            put("at", moment.occurredAt)
            moment.places.firstOrNull()?.let { put("place", it) }
            put("parts", buildJsonObject {
                put("text", buildJsonObject {
                    put("v", 1)
                    put("text", moment.text)
                })
                if (moment.media.isNotEmpty()) {
                    put("media", buildJsonObject {
                        put("v", 1)
                        put("items", record.getValue("media"))
                    })
                }
                // A meal is a cost of the kind food, as one kept the old way becomes.
                val cost = record["cost"]?.jsonObject ?: (record["food"] as? JsonObject)?.let(::mealAsCost)
                cost?.let { put("cost", JsonObject(mapOf("v" to JsonPrimitive(1)) + it)) }
                (record[OTHER_PARTS] as? JsonObject)?.forEach { (plugin, part) -> put(plugin, part) }
                parts.forEach { (plugin, part) -> put(plugin, part) }
            })
            if (moment.hidden) put("visibility", Visibility.PRIVATE.value)
            moment.order?.let { put("order", it) }
            record["published"]?.let { put("published", it) }
            put("createdAt", moment.createdAt)
            put("updatedAt", moment.updatedAt)
        }
        if (own.isEmpty()) return entry
        val withSay = entry.getValue("parts").jsonObject.mapValues { (plugin, part) ->
            own[plugin]?.let { JsonObject(part.jsonObject + ("visibility" to it)) } ?: part
        }
        return JsonObject(entry + ("parts" to JsonObject(withSay)))
    }

    /**
     * An entry as a Moment, as the spec's `entryToMoment`, or null for one with no words (a
     * bill alone, a mark): its words, photos and cost, a meal kept the old way read as the cost
     * it now is; hidden when private by its own say.
     */
    fun toMoment(entry: JsonObject): MomentRecord? {
        val parts = entry["parts"]?.jsonObject ?: return null
        val text = parts["text"]?.jsonObject ?: return null
        // A part private by its own say stays with the phone's Moment, noted as such.
        val media = parts["media"]?.jsonObject
        // What it cost: its own part, else a meal kept the old way, as the cost it now is, seen
        // by whoever saw the meal.
        val part = parts["cost"]?.jsonObject ?: parts["food"]?.jsonObject?.let(::foodToCost)
        val cost = part?.filterKeys { it !in setOf("v", "visibility") }
        val own = listOfNotNull(
            parts["text"]?.jsonObject?.get("visibility")?.let { "text" to it },
            media?.get("visibility")?.let { "media" to it },
            part?.get("visibility")?.let { "cost" to it },
        ).toMap()
        val record = buildJsonObject {
            entry.filterKeys { it !in entryKeys }.forEach { (key, value) -> put(key, value) }
            put("uid", entry.string("uid"))
            put("occurredAt", entry.string("at"))
            put("places", JsonArray(listOfNotNull(entry["place"])))
            put("text", text["text"] ?: JsonPrimitive(""))
            // "visibility" on parts is noted below rather than lost.
            put("hidden", entry.visibility() == Visibility.PRIVATE)
            put("media", JsonArray(media?.get("items")?.jsonArray?.map { item -> JsonObject(item.jsonObject - "point") }.orEmpty()))
            cost?.let { put("cost", JsonObject(it)) }
            entry["order"]?.let { put("order", it) }
            entry["published"]?.let { put("published", it) }
            put("createdAt", entry.string("createdAt"))
            put("updatedAt", entry.string("updatedAt"))
            if (own.isNotEmpty()) put(PART_VISIBILITY, JsonObject(own))
            parts.filterKeys { it !in momentParts }.takeIf { it.isNotEmpty() }?.let { put(OTHER_PARTS, JsonObject(it)) }
        }
        return Spec.json.decodeFromJsonElement(MomentRecord.serializer(), record)
    }

    /**
     * A meal kept as a `food` part, as the cost it now is, as the spec's `foodToCost`: its
     * dishes as what it went on, its verdict, cost and people, and who saw it.
     */
    fun foodToCost(food: JsonObject): JsonObject = buildJsonObject {
        put("v", 1)
        put("kind", MomentCost.FOOD)
        put("items", food["dishes"] ?: JsonArray(emptyList()))
        food.filterKeys { it !in setOf("v", "dishes", "cost") }.forEach { (key, value) -> put(key, value) }
        food["cost"]?.let { put("amount", it) }
    }

    /** A meal in the first shape (dishes, verdict and its bill) as the cost it now is. */
    private fun mealAsCost(food: JsonObject): JsonObject = buildJsonObject {
        put("kind", MomentCost.FOOD)
        put("items", food["dishes"] ?: JsonArray(emptyList()))
        food.filterKeys { it !in setOf("dishes", "bill") }.forEach { (key, value) -> put(key, value) }
        (food["bill"] as? JsonObject)?.forEach { (key, value) -> put(key, value) }
    }

    /** A bill on its own as an entry: the ledger's, at its time, with nothing but its public part. */
    fun bill(uid: String, at: String, place: String?, bill: JsonObject, createdAt: String, updatedAt: String, end: String? = null): JsonObject = buildJsonObject {
        put("uid", uid)
        put("at", at)
        end?.let { put("end", it) }
        place?.let { put("place", it) }
        put("parts", buildJsonObject { put("bill", bill) })
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
    }

    /**
     * A bill's part as it may leave the phone: what is public of it alone, the amount in the
     * currency's unit, its kind, category and note, what its refunds brought back when they
     * did, and the first and last day it is spread over (no last for up to today); never its
     * account, book or balance.
     */
    fun billPart(
        kind: String, amount: Double, currency: String, category: String?, note: String?, refunded: Double = 0.0,
        spreadFrom: String? = null, spreadTo: String? = null,
    ): JsonObject = buildJsonObject {
        put("v", 1)
        put("visibility", Visibility.PUBLIC.value)
        put("kind", kind)
        put("amount", amount)
        put("currency", currency)
        category?.takeIf { it.isNotBlank() }?.let { put("category", it) }
        note?.takeIf { it.isNotBlank() }?.let { put("note", it) }
        if (refunded > 0) put("refunded", refunded)
        if (spreadFrom != null) {
            put("spreadFrom", spreadFrom)
            spreadTo?.let { put("spreadTo", it) }
        }
    }

    /**
     * A trip as its collection, as the spec's `tripToCollection` makes it (its waypoints, marks
     * of their own, aside): [base] when the API already has it in the second shape.
     */
    fun collectionOf(trip: TripRecord, base: JsonObject? = null): JsonObject = base ?: buildJsonObject {
        put("uid", collectionUid(trip))
        put("slug", trip.id)
        put("kind", "trip")
        put("title", trip.title)
        put("span", buildJsonObject { put("start", trip.startAt ?: trip.start); put("end", trip.endAt ?: trip.end) })
        put("include", JsonArray(emptyList()))
        put("exclude", JsonArray(emptyList()))
        put("covers", JsonArray(trip.covers.map { buildJsonObject { put("entry", it.moment); put("media", it.media) } }))
        if (trip.straightLegs.isNotEmpty() || trip.sameWayBack.isNotEmpty()) {
            val record = Spec.json.encodeToJsonElement(TripRecord.serializer(), trip).jsonObject
            put("route", buildJsonObject {
                put("straightLegs", record.getValue("straightLegs"))
                put("sameWayBack", record.getValue("sameWayBack"))
            })
        }
        if (trip.planned == true) put("planned", true)
        trip.music?.let { put("music", it) }
        trip.note?.let { put("note", it) }
        put("createdAt", trip.createdAt)
        put("updatedAt", trip.updatedAt)
    }

    /**
     * A collection with its name, its days, who sees it, whether it is a plan, the entries taken
     * in from outside its days or left out of them, and its covers (entry uid to media uid, best
     * first) changed, stamped [now].
     */
    fun editCollection(
        collection: JsonObject,
        title: String,
        start: String,
        end: String,
        visibility: Visibility,
        now: String,
        include: List<String> = strings(collection, "include"),
        exclude: List<String> = strings(collection, "exclude"),
        covers: List<Pair<String, String>> = coversOf(collection),
        planned: Boolean = isPlanned(collection),
    ): JsonObject =
        JsonObject(
            collection + mapOf(
                "title" to JsonPrimitive(title),
                "span" to buildJsonObject { put("start", start); put("end", end) },
                "include" to JsonArray(include.map(::JsonPrimitive)),
                "exclude" to JsonArray(exclude.map(::JsonPrimitive)),
                "covers" to JsonArray(covers.map { (entry, media) -> buildJsonObject { put("entry", entry); put("media", media) } }),
                "updatedAt" to JsonPrimitive(now),
            ) - "visibility" - "planned" +
                (if (visibility == Visibility.PRIVATE) mapOf("visibility" to JsonPrimitive("private")) else emptyMap()) +
                (if (planned) mapOf("planned" to JsonPrimitive(true)) else emptyMap()),
        )

    /** Whether a collection is a plan, a trip not yet taken, as its own flag says. */
    fun isPlanned(collection: JsonObject): Boolean = (collection["planned"] as? JsonPrimitive)?.booleanOrNull == true

    /** A collection's list of uids under [key]. */
    fun strings(collection: JsonObject, key: String): List<String> =
        (collection[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    /** A collection's covers, entry uid to media uid, best first. */
    fun coversOf(collection: JsonObject): List<Pair<String, String>> =
        (collection["covers"] as? JsonArray).orEmpty().mapNotNull { cover ->
            val item = cover as? JsonObject ?: return@mapNotNull null
            val entry = (item["entry"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val media = (item["media"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            entry to media
        }

    /**
     * A collection without the covers whose entry no longer has their photo: [mediaOf] gives the
     * uids of an entry's photos as it now is (none once it is deleted), or null for one not known
     * here, whose covers stay. A photo picked again comes in with a new uid, so a cover of the
     * one it replaced would otherwise point at nothing.
     */
    fun withoutStaleCovers(collection: JsonObject, mediaOf: (String) -> Set<String>?): JsonObject {
        val covers = coversOf(collection)
        val kept = covers.filter { (entry, media) -> mediaOf(entry)?.contains(media) ?: true }
        if (kept.size == covers.size) return collection
        return JsonObject(collection + ("covers" to JsonArray(kept.map { (entry, media) -> buildJsonObject { put("entry", entry); put("media", media) } })))
    }

    /** The uids of an entry's photos and videos. */
    fun mediaUidsOf(entry: JsonObject): Set<String> =
        (entry.entryPart("media")?.get("items") as? JsonArray).orEmpty()
            .mapNotNullTo(HashSet()) { ((it as? JsonObject)?.get("uid") as? JsonPrimitive)?.contentOrNull }

    /**
     * A collection as a trip, as the spec's `collectionToTrip`: its marks with a place, in its
     * span, become the waypoints, one on the day of the waypoint before it following that one.
     */
    fun toTrip(collection: JsonObject, entries: Collection<JsonObject>): TripRecord {
        val placedMarks = ArrayList<JsonObject>()
        val placedCheckins = ArrayList<JsonObject>()
        for (entry in entries) {
            if (entry["place"] !is JsonPrimitive) continue
            if (isMark(entry)) placedMarks.add(entry)
            if (isPublicCheckin(entry) && !isMoment(entry)) placedCheckins.add(entry)
        }
        return toTripFromPlaced(collection, placedMarks, placedCheckins)
    }

    /** Builds trips for all [collections] scanning [entries] once instead of twice per collection. */
    fun toTrips(collections: Collection<JsonObject>, entries: Collection<JsonObject>): List<TripRecord> {
        if (collections.isEmpty()) return emptyList()
        val placedMarks = ArrayList<JsonObject>()
        val placedCheckins = ArrayList<JsonObject>()
        for (entry in entries) {
            if (entry["place"] !is JsonPrimitive) continue
            if (isMark(entry)) placedMarks.add(entry)
            if (isPublicCheckin(entry) && !isMoment(entry)) placedCheckins.add(entry)
        }
        return collections.map { toTripFromPlaced(it, placedMarks, placedCheckins) }
    }

    private fun toTripFromPlaced(
        collection: JsonObject,
        placedMarks: List<JsonObject>,
        placedCheckins: List<JsonObject>,
    ): TripRecord {
        val exclude = strings(collection, "exclude").toHashSet()
        val include = strings(collection, "include").toHashSet()
        val span = collection.getValue("span").jsonObject
        val spanStart = span.string("start")
        val spanEnd = span.string("end")
        val spanStartDay = spanStart.take(10)
        val spanEndDay = spanEnd.take(10)
        val spanStartInstant = if (spanStart.length > 10) instant(spanStart) else null
        val spanEndInstant = if (spanEnd.length > 10) instant(spanEnd) else null
        fun inside(entry: JsonObject): Boolean {
            val uid = entry.string("uid")
            if (uid in exclude) return false
            if (uid in include) return true
            val at = entry.string("at")
            val day = at.take(10)
            if (day < spanStartDay || day > spanEndDay) return false
            if (at.length == 10) return true
            if (day == spanStartDay && spanStartInstant != null && instant(at) < spanStartInstant) return false
            if (day == spanEndDay && spanEndInstant != null && instant(at) > spanEndInstant) return false
            return true
        }
        val marks = placedMarks
            .filter(::inside)
            .sortedWith(compareBy<JsonObject> { (it["order"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0 }.thenBy { it.string("at") })
        // Its public check-ins pass where they were too, each among the marks by its time: a
        // mark with a day alone is at the time of the one before it.
        val checkins = ArrayDeque(placedCheckins.filter(::inside).sortedWith { a, b -> compareTimes(a.string("at"), b.string("at")) })
        val stops = mutableListOf<JsonObject>()
        var reached: String? = null
        for (mark in marks) {
            val markAt = mark.string("at")
            val at = if (markAt.length == 10 && reached != null && reached.take(10) == markAt) reached else markAt
            while (checkins.isNotEmpty() && compareTimes(checkins.first().string("at"), at) < 0) stops += checkins.removeFirst()
            stops += mark
            reached = at
        }
        stops += checkins
        var previous: String? = null
        val waypoints = stops.map { mark ->
            val at = mark.string("at")
            val follows = at.length == 10 && previous != null && previous!!.take(10) == at
            if (!follows) previous = at
            // Each says how it was reached, over the trip's own notes for its leg.
            buildJsonObject {
                if (!follows) put("at", at)
                put("place", mark.string("place"))
                mark["reachedBy"]?.let { put("by", it) }
                rideTimes(mark)?.let { put("ride", it) }
            }
        }
        val route = collection["route"] as? JsonObject
        val record = buildJsonObject {
            collection.filterKeys { it !in collectionKeys }.forEach { (key, value) -> put(key, value) }
            put("id", collectionKey(collection))
            put("title", collection.getValue("title"))
            put("start", spanStartDay)
            put("end", spanEndDay)
            spanStart.takeIf { it.length > 10 }?.let { put("startAt", it) }
            spanEnd.takeIf { it.length > 10 }?.let { put("endAt", it) }
            collection["music"]?.let { put("music", it) }
            collection["note"]?.let { put("note", it) }
            put("waypoints", JsonArray(waypoints))
            put("straightLegs", route?.get("straightLegs") ?: JsonArray(emptyList()))
            put("sameWayBack", route?.get("sameWayBack") ?: JsonArray(emptyList()))
            put("covers", JsonArray(coversOf(collection).map { (entry, media) -> buildJsonObject { put("moment", entry); put("media", media) } }))
            put("createdAt", collection.getValue("createdAt"))
            put("updatedAt", collection.getValue("updatedAt"))
        }
        return Spec.json.decodeFromJsonElement(TripRecord.serializer(), record)
    }

    /** Whether a collection holds an entry, as the spec's `isInCollection`: in its span, or included, and not excluded. */
    fun isInCollection(collection: JsonObject, entry: JsonObject): Boolean {
        val uid = entry.string("uid")
        if (uid in strings(collection, "exclude")) return false
        if (uid in strings(collection, "include")) return true
        val span = collection.getValue("span").jsonObject
        return isWithin(entry.string("at"), span.string("start"), span.string("end"))
    }

    /** Whether a moment falls in a span whose ends are timestamps or whole days, as the spec's `isWithin`. */
    private fun isWithin(at: String, start: String, end: String): Boolean {
        val day = at.take(10)
        if (start.length == 10 || at.length == 10) {
            if (day < start.take(10)) return false
        } else if (instant(at) < instant(start)) {
            return false
        }
        return if (end.length == 10 || at.length == 10) day <= end.take(10) else instant(at) <= instant(end)
    }

    private fun instant(time: String) = OffsetDateTime.parse(time).toInstant()

    /**
     * Whether an entry is a check-in the public sees, as the spec's `isPublicCheckin`: the entry
     * not private, nor its check-in by its own say.
     */
    /**
     * When the ride that reached [entry] left and arrived, as the spec's `getRideTimes`: its public
     * `transit` part's `departs` and `arrives`; null without a departure.
     */
    fun rideTimes(entry: JsonObject): JsonObject? {
        val transit = entry.entryPart("transit")?.takeIf { entry.visibility() != Visibility.PRIVATE && it.visibility() != Visibility.PRIVATE } ?: return null
        val departs = transit["departs"] ?: return null
        return buildJsonObject {
            put("departs", departs)
            transit["arrives"]?.let { put("arrives", it) }
        }
    }

    fun isPublicCheckin(entry: JsonObject): Boolean {
        val checkin = entry.entryPart("checkin") ?: return false
        return entry.visibility() != Visibility.PRIVATE && checkin.visibility() != Visibility.PRIVATE
    }

    /** Days and times in order, as the spec's `compareTimes`: a day before any time on it. */
    private fun compareTimes(a: String, b: String): Int {
        val days = a.take(10).compareTo(b.take(10))
        if (days != 0 || a.length <= 10 || b.length <= 10) return if (days != 0) days else a.length - b.length
        return instant(a).compareTo(instant(b))
    }

    /** Whether an entry is a mark: no parts at all, as the spec's `isMarkEntry`. */
    fun isMark(entry: JsonObject): Boolean = entry.entryParts?.isEmpty() ?: true

    private val collectionKeys = setOf(
        "uid", "slug", "kind", "title", "span", "include", "exclude", "covers", "visibility",
        "route", "music", "note", "createdAt", "updatedAt",
    )

    /**
     * How long a charge part says it took, in minutes: its `durationSeconds`, else the
     * `durationMin` the spec wrote before it.
     */
    fun chargeMinutes(charge: JsonObject): Double? {
        val number = { key: String -> (charge[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() }
        return number("durationSeconds")?.div(60) ?: number("durationMin")
    }

    /**
     * What a check-in part calls its venue: its other name first, as Swarm's export names a
     * venue in the account's language (English) and keeps its local name beside it.
     */
    fun checkinName(checkin: JsonObject): String? =
        listOf("alias", "venue").firstNotNullOfOrNull { (checkin[it] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }

    /** Whether a collection is private by its own say. */
    fun isPrivate(collection: JsonObject): Boolean = collection.visibility() == Visibility.PRIVATE

    /** What a collection is known by: its slug, else its uid in lowercase, as the spec's `getCollectionKey`. */
    fun collectionKey(collection: JsonObject): String =
        (collection["slug"] as? JsonPrimitive)?.contentOrNull ?: collection.string("uid").lowercase()

    /** A trip's collection uid, as the spec's migration named it: stable from its creation and id. */
    fun collectionUid(trip: TripRecord): String = stableUlid(trip.createdAt, "trip:${trip.id}")

    /**
     * The spec's `getStableUlid`: the time's milliseconds, then 80 bits of the seed's FNV-1a
     * hashes, so the same time and seed name the same thing on every side.
     */
    fun stableUlid(time: String, seed: String): String {
        var milliseconds = OffsetDateTime.parse(if (time.length == 10) "${time}T00:00:00Z" else time).toInstant().toEpochMilli()
        val head = StringBuilder()
        repeat(10) {
            head.insert(0, CROCKFORD[(milliseconds % 32).toInt()])
            milliseconds /= 32
        }
        val tail = StringBuilder()
        var round = 0
        while (tail.length < 16) {
            var hash = 0x811c9dc5L
            "$round:$seed".codePoints().forEach { point ->
                hash = hash xor point.toLong()
                hash = (hash * 0x01000193L) and 0xffffffffL
            }
            repeat(6) {
                if (tail.length < 16) {
                    tail.append(CROCKFORD[(hash and 31).toInt()])
                    hash = hash ushr 5
                }
            }
            round++
        }
        return head.toString() + tail
    }

    private const val CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    /** Whether an entry is a Moment, or has none (a bill, a charge, a mark). */
    fun isMoment(entry: JsonObject): Boolean = entry["parts"]?.jsonObject?.containsKey("text") == true

    private fun JsonObject.visibility(): Visibility? = Visibility.of((this["visibility"] as? JsonPrimitive)?.contentOrNull)

    private fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.content
}

/** A record of the second shape, kept as JSON, read as far as the app needs to. */
val JsonElement.entryUid: String get() = jsonObject.getValue("uid").jsonPrimitive.content
