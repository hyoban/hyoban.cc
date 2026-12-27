package cc.hyoban.moments

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import cc.hyoban.moments.data.api.AppliedChanges
import cc.hyoban.moments.data.api.ChangeSet
import cc.hyoban.moments.data.api.MomentsSource
import cc.hyoban.moments.data.api.MomentsWriter
import cc.hyoban.moments.data.api.RowsPage
import cc.hyoban.moments.data.api.RowsPageRow
import cc.hyoban.moments.data.api.UploadPart
import cc.hyoban.moments.data.copy.CopyRow
import cc.hyoban.moments.data.copy.CopyStore
import cc.hyoban.moments.data.copy.CopyTables
import cc.hyoban.moments.data.media.MediaUrls
import cc.hyoban.moments.data.media.Outgoing
import cc.hyoban.moments.data.spec.Entries
import cc.hyoban.moments.data.spec.LocalMedia
import cc.hyoban.moments.data.spec.MediaType
import cc.hyoban.moments.data.spec.MomentMedia
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.PublishedMedia
import cc.hyoban.moments.data.spec.PublishedMoment
import cc.hyoban.moments.data.spec.Spec
import cc.hyoban.moments.data.store.DataStore
import cc.hyoban.moments.data.store.MomentsRepository
import cc.hyoban.moments.data.store.PublishProgress
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import cc.hyoban.moments.data.spec.Visibility
import cc.hyoban.moments.data.store.BillChange
import cc.hyoban.moments.data.store.Outside
import cc.hyoban.moments.data.store.OutsideChanges
import cc.hyoban.moments.data.store.SiteSpot
import cc.hyoban.moments.data.trips.momentsOf
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.ledger.TxnKind
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** The copy on the phone follows the API's rows, page by page, and survives a restart. */
class MomentsRepositoryTest {
    /** The API's feed, as a list of changes each at its own revision, the places' among them. */
    internal class FakeApi : MomentsSource {
        /** Every row, by table and key, as D1 keeps it. */
        val rows = mutableMapOf<Pair<String, String>, CopyRow>()
        var revision = 0L
        /** Which database the rows are of. */
        var database: Long? = 1
        var calls = 0
        /** How many places the rows handed out, all told. */
        var placesSent = 0

        init {
            rows["places" to "nanjing"] = CopyRow("places", "nanjing", 0, null, Spec.json.encodeToString(Place.serializer(), Place("南京", 32.06, 118.79)))
        }

        fun put(moment: MomentRecord) {
            rows["entries" to moment.uid] = CopyRow("entries", moment.uid, ++revision, null, Entries.fromMoment(moment).toString())
        }

        fun delete(uid: String) {
            val row = rows.getValue("entries" to uid)
            rows["entries" to uid] = row.copy(rev = ++revision, deletedAt = "2026-10-20T00:00:00Z")
        }

        /** Any row, its record as JSON text, as D1 keeps it. */
        fun putRow(table: String, key: String, record: String) {
            rows[table to key] = CopyRow(table, key, ++revision, null, record)
        }

        fun putPlace(id: String, place: Place) {
            rows["places" to id] = CopyRow("places", id, ++revision, null, Spec.json.encodeToString(Place.serializer(), place))
        }

        /** Two rows a page, table by table as D1 hands them out. */
        override suspend fun rows(since: Long, cursor: String?): RowsPage {
            calls++
            val changed = rows.values.filter { it.rev > since || since == 0L }
                .sortedWith(compareBy({ CopyTables.names.indexOf(it.table) }, { it.rev }, { it.key }))
            val start = cursor?.toInt() ?: 0
            val page = changed.drop(start).take(2)
            placesSent += page.count { it.table == "places" }
            return RowsPage(
                revision,
                page.map { RowsPageRow(it.table, it.key, it.rev, it.deletedAt, Spec.json.parseToJsonElement(it.record)) },
                next = if (changed.size > start + 2) "${start + 2}" else null,
                database = database,
            )
        }
    }

    /** The API's writes, as the Worker answers them: photos kept, places named, drafts published, all of a change set at once. */
    internal class FakeWriter(
        /** The API whose rows take what is written, when the test reads them back. */
        private val api: FakeApi? = null,
    ) : MomentsWriter {
        val calls = mutableListOf<String>()
        val uploads = mutableMapOf<String, String>()
        /** How many uploads to drop, as a proxy closes a connection, before they go through. */
        var drops = 0
        /** The revision the next write says it took. */
        var revision: Long? = null
        /** The trips the last change set sent, as collections. */
        var collections: List<JsonObject> = emptyList()
        /** The entries beside the Moments the last change set sent. */
        var entries: List<JsonObject> = emptyList()
        /** Runs as a change set is sent, before the API answers. */
        var sending: (suspend () -> Unit)? = null

        /** A photo's original by its uid, a live photo's motion as `<uid>/video`. */
        private fun key(mediaUid: String, part: UploadPart) = if (part == UploadPart.IMAGE) mediaUid else "$mediaUid/${part.path}"

        override suspend fun uploaded(momentUid: String, mediaUid: String, part: UploadPart): String? =
            uploads[key(mediaUid, part)]?.let { text ->
                MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
            }

        override suspend fun upload(momentUid: String, mediaUid: String, part: UploadPart, file: File, contentType: String, onSent: (Long) -> Unit) {
            calls += "upload ${key(mediaUid, part)} $contentType"
            if (drops > 0) {
                drops--
                onSent(2)
                throw IOException("connection closed")
            }
            uploads[key(mediaUid, part)] = file.readText()
            onSent(file.length())
        }

        override suspend fun applyChanges(changes: ChangeSet): AppliedChanges {
            sending?.invoke()
            calls += "changes places=${changes.places.keys} moments=${changes.moments.map { "${it.uid} ${it.places}" }} deleted=${changes.deleted}"
            collections = changes.collections
            entries = changes.entries
            val places = changes.places.keys.associateWith { if (it.startsWith("p-")) "hu-bian" else it }
            val moments = changes.moments.map { moment ->
                moment.copy(
                    places = moment.places.map { places[it] ?: it },
                    published = moment.published ?: PublishedMoment("2026-10-02T00:00:00Z"),
                    media = moment.media.map { it.copy(local = null, published = it.published ?: PublishedMedia("moments/x/${it.uid}.jpg", "image/jpeg", 5, "etag")) },
                )
            }
            val deleted = changes.deleted.filter { it != "GONE" }
            if (api != null) {
                changes.places.forEach { (given, place) -> api.putPlace(places.getValue(given), place) }
                moments.forEach(api::put)
                deleted.forEach(api::delete)
            }
            return AppliedChanges(places, moments, deleted, revision)
        }
    }

    private val directory: File = Files.createTempDirectory("moments-cache").toFile()
    private val api = FakeApi()

    private val localDirectory: File = Files.createTempDirectory("moments-local").toFile()

    /** The copy as the app keeps it, opened again for each repository as after a restart. */
    private fun copy() = CopyStore(File(directory, "copy.db"), BundledSQLiteDriver())

    private fun repository() = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory))

    @Test
    fun `the first refresh reads every page, later ones only what changed`() = runTest {
        listOf("A", "B", "C", "D", "E").forEach { api.put(moment(it, "2026-10-0${it[0] - 'A' + 1}")) }
        val repository = repository()

        repository.load()
        assertTrue(repository.refresh().isSuccess)
        assertEquals(listOf("E", "D", "C", "B", "A"), repository.moments.value.map { it.uid })

        api.calls = 0
        api.delete("B")
        api.put(moment("C", "2026-11-20", text = "moved to another month"))
        api.put(moment("F", "2026-10-09", hidden = true))
        api.put(moment("G", "2026-10-10", published = false))
        repository.refresh()

        // F is private: the phone's to see, marked so.
        assertEquals(listOf("C", "F", "E", "D", "A"), repository.moments.value.map { it.uid })
        assertEquals("moved to another month", repository.moment("C")?.text)
        assertEquals(2, api.calls, "four changes come in two pages")
        assertEquals(
            api.rows.values.filter { it.table == "entries" }.sortedBy { it.key },
            copy().rows("entries"),
            "the copy keeps the rows as the API does, the removed one deleted",
        )

        val restarted = repository()
        restarted.load()
        assertEquals(listOf("C", "F", "E", "D", "A"), restarted.moments.value.map { it.uid })
        assertEquals("南京", restarted.places.value["nanjing"]?.name)
    }

    @Test
    fun `a sync takes only the rows it brought, and ends where reading the whole copy would`() = runTest {
        listOf("A", "B", "C").forEach { api.put(moment(it, "2026-10-0${it[0] - 'A' + 1}")) }
        val repository = repository()
        repository.load()
        repository.refresh()

        // A trip of the 2nd and 3rd that takes in A from outside its days, with a mark on the 2nd.
        fun trip(title: String) =
            """{"uid":"01KTRIP0000000000000000000","slug":"2026-test","kind":"trip","title":"$title","span":{"start":"2026-10-02","end":"2026-10-03"},"include":["A"],"exclude":[],"covers":[],"createdAt":"2026-10-01T00:00:00Z","updatedAt":"2026-10-01T00:00:00Z"}"""
        api.putRow("collections", "2026-test", trip("测试"))
        api.putRow("entries", "MARK", """{"uid":"MARK","at":"2026-10-02","place":"nanjing","parts":{},"createdAt":"2026-10-01T00:00:00Z","updatedAt":"2026-10-01T00:00:00Z"}""")
        repository.refresh()
        assertEquals("2026-test", repository.moment("A")?.trip, "a trip names the Moment it takes in")
        assertEquals(listOf("nanjing"), repository.trips.value.single().waypoints.map { it.place })

        api.put(moment("B", "2026-10-02", text = "changed"))
        api.delete("C")
        api.put(moment("D", "2026-10-04"))
        repository.refresh()
        api.putRow("collections", "2026-test", trip("改过的"))
        repository.refresh()

        // A table the copy doesn't keep, as the API's routes, is left out rather than failing the sync.
        api.putRow("routes", "a;b", """{"coordinates":[[1,2],[3,4]]}""")
        assertTrue(repository.refresh().isSuccess)

        val whole = repository()
        whole.load()
        assertEquals(whole.moments.value, repository.moments.value)
        assertEquals(whole.trips.value, repository.trips.value)
        assertEquals(whole.places.value, repository.places.value)
        assertEquals(whole.records.value, repository.records.value)
        assertEquals(listOf("D", "B", "A"), repository.moments.value.map { it.uid })
        assertEquals("改过的", repository.trips.value.single().title)
    }

    @Test
    fun `every published Moment is shown, private ones to the phone alone`() = runTest {
        api.put(moment("A", "2026-10-01"))
        api.put(moment("B", "2026-10-02", hidden = true))
        api.put(moment("C", "2026-10-03", published = false))
        val repository = repository()
        repository.load()
        repository.refresh()
        assertEquals(listOf("B", "A"), repository.moments.value.map { it.uid })
        assertEquals(null, repository.moment("C"))
    }

    @Test
    fun `the places come whole with the first refresh, then only those that changed`() = runTest {
        api.put(moment("A", "2026-10-01"))
        val repository = repository()
        repository.load()

        assertEquals(1L, repository.refresh().getOrNull())
        assertEquals(1, api.placesSent)
        assertEquals(1, api.calls, "one request for the Moments, the places and the trips")

        api.put(moment("B", "2026-10-02"))
        assertEquals(2L, repository.refresh().getOrNull())
        assertEquals(1, api.placesSent, "no place changed, so none comes again")
        assertEquals("南京", repository.places.value["nanjing"]?.name)

        api.putPlace("hu-bian", Place("湖边", 31.0, 120.0))
        assertEquals(3L, repository.refresh().getOrNull())
        assertEquals(2, api.placesSent)
        assertEquals(setOf("nanjing", "hu-bian"), repository.places.value.keys)

        val restarted = repository()
        restarted.load()
        assertEquals(setOf("nanjing", "hu-bian"), restarted.places.value.keys)
    }

    @Test
    fun `a database restored to an earlier revision is read again from the start`() = runTest {
        listOf("A", "B", "C").forEach { api.put(moment(it, "2026-10-01")) }
        val repository = repository()
        repository.load()
        repository.refresh()

        api.rows.clear()
        api.revision = 0
        api.put(moment("Z", "2026-10-05"))
        repository.refresh()

        assertEquals(listOf("Z"), repository.moments.value.map { it.uid })
    }

    @Test
    fun `another database is read again from the start, even past the copy's revision`() = runTest {
        listOf("A", "B").forEach { api.put(moment(it, "2026-10-01")) }
        val repository = repository()
        repository.load()
        repository.refresh()

        // Put back to before B, then written past where the copy was.
        api.rows.remove("entries" to "B")
        api.database = 2
        listOf("C", "D").forEach { api.put(moment(it, "2026-10-02")) }
        repository.refresh()

        assertEquals(listOf("A", "C", "D"), repository.moments.value.map { it.uid }.sorted())
        assertEquals(2, copy().database())
    }

    @Test
    fun `a copy from before the API said which database it is keeps the one it says`() = runTest {
        api.database = null
        api.put(moment("A", "2026-10-01"))
        val repository = repository()
        repository.load()
        repository.refresh()
        assertEquals(null, copy().database())

        api.database = 1
        repository.refresh()

        assertEquals(1, copy().database())
        assertEquals(listOf("A"), repository.moments.value.map { it.uid })
    }

    @Test
    fun `a failed refresh keeps the copy and says why`() = runTest {
        api.put(moment("A", "2026-10-01"))
        val repository = repository()
        repository.load()
        repository.refresh()

        val failing = MomentsRepository(copy(), object : MomentsSource by api {
            override suspend fun rows(since: Long, cursor: String?): RowsPage = error("offline")
        }, Dispatchers.Unconfined)
        failing.load()

        assertTrue(failing.refresh().isFailure)
        assertEquals("offline", failing.error.value?.message)
        assertEquals(listOf("A"), failing.moments.value.map { it.uid })
    }

    @Test
    fun `the phone's own Moments sit among the API's and outlast a sync, a restart and another API`() = runTest {
        api.put(moment("A", "2026-10-01"))
        val repository = repository()
        repository.load()
        repository.refresh()

        val photo = File(localDirectory, "media/P.jpg").apply { parentFile.mkdirs(); writeText("jpeg") }
        val mine = moment("L", "2026-10-02", text = "written here", published = false).copy(
            places = listOf("p-new", "p-kept"),
            media = listOf(MomentMedia("P", MediaType.IMAGE, local = LocalMedia(photo.toURI().toString(), copied = true))),
        )
        repository.addLocal(mine, "p-new" to Place("湖边", 32.0, 118.8, createdAt = mine.createdAt))
        repository.addLocalPlace("p-kept", Place("书店", 32.1, 118.9, createdAt = "2026-10-01T09:00:00+08:00"))

        assertEquals(listOf("L", "A"), repository.moments.value.map { it.uid })
        assertTrue(repository.isLocal("L"))
        assertEquals("湖边", repository.places.value["p-new"]?.name)

        api.put(moment("B", "2026-10-03"))
        repository.refresh()
        assertEquals(listOf("B", "L", "A"), repository.moments.value.map { it.uid })
        assertEquals("湖边", repository.places.value["p-new"]?.name, "a sync keeps the phone's places")

        val restarted = repository()
        restarted.load()
        assertEquals(listOf("B", "L", "A"), restarted.moments.value.map { it.uid })

        restarted.clear()
        assertEquals(listOf("L"), restarted.moments.value.map { it.uid }, "another API drops only its own copy")

        restarted.delete("L")
        assertEquals(emptyList(), restarted.moments.value.map { it.uid })
        assertEquals(null, restarted.places.value["p-new"], "a place no other of the phone's Moments is at goes with it")
        assertEquals("书店", restarted.places.value["p-kept"]?.name, "a place kept on its own stays")
        assertTrue(!photo.exists(), "and so does the photo copied for it")
    }

    @Test
    fun `a Moment of the phone's changed keeps its photos and places in step`() = runTest {
        val repository = repository()
        repository.load()
        val kept = File(localDirectory, "media/K.jpg").apply { parentFile.mkdirs(); writeText("kept") }
        val dropped = File(localDirectory, "media/D.jpg").apply { writeText("dropped") }
        fun photo(uid: String, file: File) = MomentMedia(uid, MediaType.IMAGE, local = LocalMedia(file.toURI().toString(), copied = true))
        val mine = moment("L", "2026-10-02", text = "before", published = false).copy(
            places = listOf("p-made"),
            media = listOf(photo("K", kept), photo("D", dropped)),
        )
        repository.addLocal(mine, "p-made" to Place("湖边", 32.0, 118.8))
        repository.addLocalPlace("p-saved", Place("书店", 32.1, 118.9))

        repository.updateLocal(mine.copy(occurredAt = "2026-11-03", text = "after", places = listOf("p-saved"), media = listOf(photo("K", kept))))

        assertEquals("after", repository.moment("L")?.text)
        assertEquals("2026-11-03", repository.moment("L")?.occurredAt)
        assertTrue(kept.exists())
        assertTrue(!dropped.exists(), "a photo taken out goes")
        assertEquals(null, repository.places.value["p-made"], "the place it made, now unused, goes")

        repository.updateLocal(repository.moment("L")!!.copy(places = emptyList()))
        assertEquals("书店", repository.places.value["p-saved"]?.name, "a place kept on its own stays when unused")
        val restarted = repository()
        restarted.load()
        assertEquals("after", restarted.moment("L")?.text)
        assertEquals("书店", restarted.places.value["p-saved"]?.name)
    }

    @Test
    fun `the Moments and deletions an older app kept as files of their own come in as entries`() = runTest {
        api.put(moment("S", "2026-10-01"))
        repository().apply { load(); refresh() }
        val old = moment("L", "2026-10-02", text = "written before", published = false)
        File(localDirectory, "moments/2026/10/L.json").apply { parentFile.mkdirs() }
            .writeText(Spec.json.encodeToString(MomentRecord.serializer(), old))
        File(localDirectory, "removed.json").writeText("""{"uids":["S"]}""")

        val repository = repository()
        repository.load()

        assertEquals(listOf("L"), repository.moments.value.map { it.uid })
        assertEquals("written before", repository.moment("L")?.text)
        assertTrue(repository.isLocal("L"))
        assertEquals(listOf("S"), repository.pending.value.removed.map { it.uid })
        assertFalse(File(localDirectory, "moments").exists(), "the old files go once kept as entries")
        assertFalse(File(localDirectory, "removed.json").exists())
        val restarted = repository()
        restarted.load()
        assertEquals(listOf("L"), restarted.moments.value.map { it.uid }, "and stay entries after a restart")
    }

    @Test
    fun `a Moment cleared of its words is a check-in, and one given words again a Moment`() = runTest {
        val repository = repository()
        repository.load()
        val mine = moment("L", "2026-10-02", text = "湖边", published = false).copy(places = listOf("p-made"))
        repository.addLocal(mine, "p-made" to Place("湖边", 32.0, 118.8))
        val checkin = JsonObject(
            Entries.fromMoment(mine) + ("parts" to buildJsonObject {
                put("checkin", buildJsonObject {
                    put("v", JsonPrimitive(1))
                    put("venue", JsonPrimitive("湖边"))
                    put("source", buildJsonObject { put("app", JsonPrimitive("phone")) })
                })
            }),
        )
        repository.saveEntry(checkin)

        assertEquals(null, repository.moment("L"))
        assertEquals(emptyList(), repository.moments.value.map { it.uid })
        assertEquals(listOf("L"), repository.checkins.value.byDay["2026-10-02"]?.map { it.uid })
        assertEquals("湖边", repository.places.value["p-made"]?.name, "its place stays with the check-in")

        repository.updateLocal(mine.copy(text = "again"))
        assertEquals("again", repository.moment("L")?.text)
        assertEquals(null, repository.checkins.value.byDay["2026-10-02"])
        assertEquals(listOf("L"), repository.pending.value.added.map { it.uid })
        assertEquals(0, repository.pending.value.entries.size)
    }

    @Test
    fun `nothing reaches the API until the changes are published, all of them at once`() = runTest {
        val writer = FakeWriter(api)
        fun repository() = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = writer)
        val repository = repository()
        api.put(moment("S", "2026-10-01"))
        api.put(moment("T", "2026-10-04", text = "the site's"))
        api.put(moment("U", "2026-10-05"))
        repository.load()
        repository.refresh()
        val copy = File(localDirectory, "media/P.jpg").apply { parentFile.mkdirs(); writeText("photo") }
        val mine = moment("L", "2026-10-02", text = "湖边", published = false).copy(
            places = listOf("p-made"),
            media = listOf(MomentMedia("P", MediaType.IMAGE, width = 4, height = 3, local = LocalMedia(copy.toURI().toString(), copied = true))),
        )
        val other = moment("M", "2026-10-03", published = false).copy(places = listOf("p-made"))
        repository.addLocal(mine, "p-made" to Place("湖边", 32.0, 118.8))
        repository.addLocal(other)
        repository.updateLocal(repository.moment("T")!!.copy(text = "changed here"))
        repository.updateLocal(repository.moment("U")!!.copy(text = "changed, then taken back"))
        repository.delete("S")

        assertEquals(emptyList(), writer.calls, "saving and deleting stay on the phone")
        assertEquals("changed here", repository.moment("T")?.text)
        assertTrue(repository.isChanged("T") && !repository.isLocal("T"))
        assertEquals(null, repository.moment("S"), "a deleted Moment is gone from the lists at once")
        assertEquals(listOf("L", "M"), repository.pending.value.added.map { it.uid })
        assertEquals(listOf("T", "U"), repository.pending.value.changed.map { it.after.uid })
        assertEquals("the site's", repository.pending.value.changed.first().before?.text, "a change shows what it was")
        assertEquals(listOf("S"), repository.pending.value.removed.map { it.uid })

        repository.revert("U")
        assertEquals("", repository.moment("U")?.text, "a change taken back is the site's again")

        val restarted = repository()
        restarted.load()
        assertEquals(4, restarted.pending.value.size, "the changes outlast a restart")

        val progress = mutableListOf<PublishProgress>()
        restarted.publishPending { progress += it }

        assertEquals(
            listOf(
                "upload P image/jpeg",
                "changes places=[p-made] moments=[L [p-made], M [p-made], T []] deleted=[S]",
            ),
            writer.calls,
            "the photo first, then everything else in one write, oldest first, the phone's place with it",
        )
        assertEquals(
            listOf(PublishProgress(0, 2, 0, 5), PublishProgress(0, 2, 5, 5), PublishProgress(1, 2, 5, 5), PublishProgress(2, 2)),
            progress,
            "the photo's bytes as they go, then each step",
        )
        assertEquals("photo", writer.uploads["P"])
        assertEquals(0, restarted.pending.value.size)
        assertTrue(!restarted.isLocal("L"), "it leaves the phone's")
        assertTrue(!copy.exists(), "its copied photo goes")
        assertEquals("湖边", restarted.places.value["hu-bian"]?.name)
        assertEquals(null, restarted.places.value["p-made"], "the place is the API's now")
        assertEquals(listOf("hu-bian"), restarted.moment("M")?.places)
        assertEquals(listOf("U", "T", "M", "L"), restarted.moments.value.map { it.uid })

        val again = repository()
        again.load()
        again.refresh()
        assertEquals(listOf("U", "T", "M", "L"), again.moments.value.map { it.uid }, "the copy on the phone has it too, once the rows bring it")
        assertEquals(0, again.pending.value.size)
    }

    @Test
    fun `a site's place's kind changes on the phone and goes with the changes, under its own id`() = runTest {
        val writer = FakeWriter()
        fun repository() = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = writer)
        val repository = repository()
        api.put(moment("S", "2026-10-01"))
        repository.load()
        repository.refresh()

        repository.setPlaceKind("nanjing", "city")
        repository.setPlaceKind("nanjing", "scenic")
        assertEquals("scenic", repository.places.value["nanjing"]?.kind, "shown as changed at once")
        assertEquals(listOf("nanjing" to "scenic"), repository.pending.value.places.map { it.id to it.after.kind })
        assertEquals(null, repository.pending.value.places.single().before.kind, "with what it was")
        assertEquals(emptyList(), writer.calls)

        val restarted = repository()
        restarted.load()
        assertEquals(1, restarted.pending.value.size, "it outlasts a restart")
        restarted.publishPending()

        assertEquals(listOf("changes places=[nanjing] moments=[] deleted=[]"), writer.calls)
        assertEquals(0, restarted.pending.value.size)
        assertEquals("scenic", restarted.places.value["nanjing"]?.kind, "the site's now")

        restarted.setPlaceKind("nanjing", "food")
        restarted.revertPlace("nanjing")
        assertEquals("scenic", restarted.places.value["nanjing"]?.kind, "taken back, it is the site's again")
        assertEquals(0, restarted.pending.value.size)
    }

    @Test
    fun `a site's place is renamed and moved on the phone under its own id, its Moments still at it`() = runTest {
        val writer = FakeWriter()
        val repository = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = writer)
        api.put(moment("S", "2026-10-01").copy(places = listOf("nanjing")))
        repository.load()
        repository.refresh()
        val site = checkNotNull(repository.places.value["nanjing"])

        repository.setPlaceKind("nanjing", "scenic")
        repository.editPlace("nanjing") { it.copy(name = "别处", latitude = it.latitude + 0.01) }
        val edited = checkNotNull(repository.places.value["nanjing"])
        assertEquals(Triple("别处", site.latitude + 0.01, "scenic"), Triple(edited.name, edited.latitude, edited.kind), "the kind changed before kept")
        assertEquals(null, edited.division, "moved, its division is the API's to look up again")
        assertEquals(listOf("nanjing"), repository.moments.value.single().places, "its Moment still at it")
        assertEquals(1, repository.pending.value.places.size)

        repository.editPlace("nanjing") { site }
        assertEquals(site, repository.places.value["nanjing"], "back as the site has it, it is no change")
        assertEquals(0, repository.pending.value.size)

        repository.editPlace("nanjing") { it.copy(name = "别处") }
        repository.publishPending()
        assertEquals(listOf("changes places=[nanjing] moments=[] deleted=[]"), writer.calls)
        assertEquals("别处", repository.places.value["nanjing"]?.name, "the site's now")
        assertEquals(0, repository.pending.value.size)
    }

    @Test
    fun `clearing the changes deletes what was written here and takes back the rest`() = runTest {
        val repository = repository()
        api.put(moment("S", "2026-10-01", text = "the site's"))
        api.put(moment("T", "2026-10-02", text = "to delete"))
        repository.load()
        repository.refresh()
        val photo = File(localDirectory, "media/P.jpg").apply { parentFile.mkdirs(); writeText("photo") }
        repository.addLocal(
            moment("L", "2026-10-03", text = "written here", published = false).copy(
                places = listOf("p-made"),
                media = listOf(MomentMedia("P", MediaType.IMAGE, local = LocalMedia(photo.toURI().toString(), copied = true))),
            ),
            "p-made" to Place("湖边", 32.0, 118.8),
        )
        repository.updateLocal(checkNotNull(repository.moment("S")).copy(text = "changed"))
        repository.delete("T")
        repository.editPlace("nanjing") { it.copy(name = "别处") }
        assertEquals(4, repository.pending.value.size)

        repository.clearChanges()

        assertEquals(0, repository.pending.value.size)
        assertEquals(null, repository.moment("L"), "what was written here is gone")
        assertFalse(photo.exists(), "with its photo's copy")
        assertEquals(null, repository.places.value["p-made"], "and the place only it was at")
        assertEquals("the site's", repository.moment("S")?.text)
        assertEquals("to delete", repository.moment("T")?.text, "a deletion undone")
        assertEquals("南京", repository.places.value["nanjing"]?.name)

        val restarted = repository()
        restarted.load()
        assertEquals(0, restarted.pending.value.size, "and it outlasts a restart")
    }

    @Test
    fun `a publish cancelled as its change set goes still notes what the site took`() = runTest {
        val writer = FakeWriter()
        val repository = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = writer)
        repository.load()
        repository.addLocal(moment("L", "2026-10-02", text = "written here", published = false))
        lateinit var publishing: Job
        writer.sending = {
            publishing.cancel()
            delay(10)
        }
        // Started only once it is assigned, so the writer can't reach it first.
        publishing = launch(Dispatchers.Default, start = CoroutineStart.LAZY) { repository.publishPending() }
        publishing.start()
        publishing.join()

        assertEquals(1, writer.calls.count { it.startsWith("changes") })
        assertEquals(0, repository.pending.value.size, "the site has it, so the phone doesn't call it unpublished")
    }

    @Test
    fun `a deletion or a take-back still undoable when the app is closed is done when it starts again`() = runTest {
        api.put(moment("S", "2026-10-01", text = "the site's"))
        val repository = repository()
        repository.load()
        repository.refresh()
        repository.addLocal(moment("L", "2026-10-02", text = "written here", published = false))
        repository.addLocal(moment("K", "2026-10-03", text = "kept", published = false))
        repository.updateLocal(repository.moment("S")!!.copy(text = "changed here"))

        repository.setAside("L")
        repository.setAside("K")
        repository.bringBack("K")
        repository.holdRevert("S")
        assertEquals(listOf("K", "S"), repository.moments.value.map { it.uid }, "set aside, it is out of sight")
        assertEquals("the site's", repository.moments.value.first { it.uid == "S" }.text, "held, the site's shows")

        // Closed with the snackbars still up: neither went, neither was undone.
        val restarted = repository()
        restarted.load()
        assertEquals(null, restarted.moment("L"), "the deletion is done")
        assertTrue(!restarted.isLocal("L"))
        assertEquals("kept", restarted.moment("K")?.text, "one brought back stays")
        assertEquals("the site's", restarted.moment("S")?.text, "the change is taken back")
        assertTrue(!restarted.isChanged("S"))
        assertEquals(listOf("K"), restarted.pending.value.added.map { it.uid })
        assertEquals(emptyList(), restarted.pending.value.changed.map { it.after.uid })

        val again = repository()
        again.load()
        assertEquals(listOf("K", "S"), again.moments.value.map { it.uid }, "and stays done")
    }

    @Test
    fun `a write leaves the copy at its revision, for the next sync to bring what it changed`() = runTest {
        val writer = FakeWriter()
        val store = copy()
        val repository = MomentsRepository(store, api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = writer)
        api.put(moment("A", "2026-10-01"))
        repository.load()
        repository.refresh()
        assertEquals(1, store.revision())

        repository.addLocal(moment("L", "2026-10-02", published = false).copy(places = listOf("nanjing")))
        writer.revision = 2
        repository.publishPending()
        assertEquals(1, store.revision(), "what the write changed comes with the rows")

        api.put(moment("L", "2026-10-02"))
        repository.refresh()
        assertEquals(2, store.revision())
    }

    @Test
    fun `a photo the API already has, as after a publish that failed, isn't sent again`() = runTest {
        val writer = FakeWriter()
        val repository = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = writer)
        api.put(moment("A", "2026-10-01"))
        repository.load()
        repository.refresh()
        val copy = File(localDirectory, "media/Q.jpg").apply { parentFile.mkdirs(); writeText("same photo") }
        val other = File(localDirectory, "media/R.jpg").apply { writeText("new photo") }
        repository.addLocal(
            moment("L", "2026-10-02", published = false).copy(
                places = listOf("nanjing"),
                media = listOf(
                    MomentMedia("Q", MediaType.IMAGE, width = 4, height = 3, local = LocalMedia(copy.toURI().toString(), copied = true)),
                    MomentMedia("R", MediaType.IMAGE, width = 4, height = 3, local = LocalMedia(other.toURI().toString(), copied = true)),
                ),
            ),
        )
        writer.uploads["Q"] = "same photo"
        writer.uploads["R"] = "an older photo"

        repository.publishPending()

        assertEquals(listOf("upload R image/jpeg"), writer.calls.filter { it.startsWith("upload") })
    }

    @Test
    fun `an upload whose connection drops is tried again, its bytes counted once`() = runTest {
        val writer = FakeWriter().apply { drops = 1 }
        val repository = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = writer)
        repository.load()
        val copy = File(localDirectory, "media/D.jpg").apply { parentFile.mkdirs(); writeText("photo") }
        repository.addLocal(
            moment("L", "2026-10-02", published = false).copy(
                media = listOf(MomentMedia("D", MediaType.IMAGE, width = 4, height = 3, local = LocalMedia(copy.toURI().toString(), copied = true))),
            ),
        )
        val progress = mutableListOf<PublishProgress>()

        repository.publishPending { progress += it }

        assertEquals(listOf("upload D image/jpeg", "upload D image/jpeg"), writer.calls.filter { it.startsWith("upload") })
        assertEquals("photo", writer.uploads["D"])
        assertEquals(listOf(0L, 2L, 0L, 5L, 5L, 0L), progress.map { it.sent }, "the dropped try's bytes are taken back")
    }

    @Test
    fun `a live photo sends its still and its motion, and both copies go once published`() = runTest {
        val writer = FakeWriter()
        val repository = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = writer)
        repository.load()
        val still = File(localDirectory, "media/V.jpg").apply { parentFile.mkdirs(); writeText("still") }
        val motion = File(localDirectory, "media/V.mp4").apply { writeText("motion") }
        repository.addLocal(
            moment("L", "2026-10-02", published = false).copy(
                media = listOf(
                    MomentMedia(
                        "V", MediaType.LIVE_PHOTO, width = 3, height = 4,
                        local = LocalMedia(still.toURI().toString(), videoUri = motion.toURI().toString(), copied = true),
                    ),
                ),
            ),
        )

        repository.publishPending()

        assertEquals(listOf("upload V image/jpeg", "upload V/video video/mp4"), writer.calls.filter { it.startsWith("upload") })
        assertEquals("motion", writer.uploads["V/video"])
        assertTrue(!still.exists() && !motion.exists(), "the copies go with the Moment")
    }

    @Test
    fun `what was published is kept for sharing, not downloaded again`() = runTest {
        val originals = File(localDirectory, "shared-originals")
        val repository = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = FakeWriter(), originals = originals)
        repository.load()
        val photo = File(localDirectory, "media/K.jpg").apply { parentFile.mkdirs(); writeText("photo") }
        repository.addLocal(
            moment("L", "2026-10-02", published = false).copy(
                media = listOf(MomentMedia("K", MediaType.IMAGE, width = 4, height = 3, local = LocalMedia(photo.toURI().toString(), copied = true))),
            ),
        )

        repository.publishPending()

        assertTrue(!photo.exists(), "the Moment's own copy goes")
        val files = object : Outgoing.Files {
            override fun open(address: String) = null
            override fun type(address: String) = null
            override fun extension(type: String) = "jpg"
        }
        val part = Outgoing.parts(repository.moment("L")!!.media.single(), withClip = false).single()
        // Nothing answers at this origin, so a download would fail.
        val (file, type) = Outgoing.fetch(part, MediaUrls("http://127.0.0.1:1"), files, localDirectory, originals, "out")
        assertEquals("photo", file.readText())
        assertEquals("image/jpeg", type)
    }

    @Test
    fun `a video sends only itself, its poster staying on the phone until it goes`() = runTest {
        val writer = FakeWriter()
        val repository = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = writer)
        repository.load()
        val poster = File(localDirectory, "media/W-poster.jpg").apply { parentFile.mkdirs(); writeText("poster") }
        val video = File(localDirectory, "media/W.mov").apply { writeText("video") }
        repository.addLocal(
            moment("M", "2026-10-03", published = false).copy(
                media = listOf(
                    MomentMedia(
                        "W", MediaType.VIDEO, width = 1080, height = 1920,
                        local = LocalMedia(poster.toURI().toString(), videoUri = video.toURI().toString(), copied = true),
                    ),
                ),
            ),
        )

        repository.publishPending()

        assertEquals(listOf("upload W/video video/quicktime"), writer.calls.filter { it.startsWith("upload") })
        assertEquals("video", writer.uploads["W/video"])
        assertTrue(!poster.exists() && !video.exists(), "the copies go with the Moment")
    }

    @Test
    fun `a bill a check-in still carries goes out of it into its own entry, and an edit of a check-in keeps a bill the site has on it`() = runTest {
        val writer = FakeWriter()
        val part = Entries.billPart("expense", 32.0, "CNY", "餐饮", null)
        val stop = """{"uid":"STOP","at":"2026-10-02T12:00:00+08:00","place":"nanjing","parts":{"checkin":{"v":1,"venue":"Noodles","source":{"app":"phone"}},"bill":$part},"createdAt":"2026-10-02T04:00:00Z","updatedAt":"2026-10-02T04:00:00Z"}"""
        api.putRow("entries", "STOP", stop)
        val txn = Txn("BILL", "book", TxnKind.EXPENSE, 1_790_000_000_000L, 480, 3200, "CNY", carrier = "STOP", published = part.toString())
        var waiting = Outside(listOf(BillChange(txn, part, "餐饮")))
        val outside = object : OutsideChanges {
            override fun pending(site: Map<String, SiteSpot>) = waiting
            override suspend fun published(sent: Outside) { waiting = Outside() }
        }
        val repository = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = writer, outside = outside)
        repository.load()
        repository.refresh()

        repository.publishPending()

        val sent = writer.entries.associateBy { it["uid"]?.toString()?.trim('"') }
        assertEquals(setOf("BILL", "STOP"), sent.keys)
        assertEquals(setOf("bill"), (sent.getValue("BILL").getValue("parts") as JsonObject).keys)
        assertEquals(setOf("checkin"), (sent.getValue("STOP").getValue("parts") as JsonObject).keys, "taken out of the check-in")

        // A check-in the site has with a bill (as an older app published it) keeps it through an edit made without it.
        api.putRow("entries", "STOP", stop)
        repository.refresh()
        val edited = Spec.json.parseToJsonElement(stop.replace("Noodles", "Ramen").replace(",\"bill\":$part", "")).let { it as JsonObject }
        repository.saveEntry(edited)
        repository.publishPending()
        val again = writer.entries.single()
        assertEquals(setOf("checkin", "bill"), (again.getValue("parts") as JsonObject).keys)
    }

    @Test
    fun `a deletion the API no longer has the Moment for is done already`() = runTest {
        val writer = FakeWriter()
        val repository = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = writer)
        api.put(moment("GONE", "2026-10-01"))
        repository.load()
        repository.refresh()
        repository.delete("GONE")

        repository.publishPending()
        repository.publishPending()

        assertEquals(listOf("changes places=[] moments=[] deleted=[GONE]"), writer.calls)
        assertEquals(0, repository.pending.value.size)
        assertEquals(emptyList(), repository.moments.value.map { it.uid })
    }

    @Test
    fun `a trip made on the phone shows as the API's do, until it is deleted or published as a new collection`() = runTest {
        val writer = FakeWriter()
        fun repository() = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = writer)
        val repository = repository()
        repository.load()
        repository.addLocal(moment("M", "2026-10-02", published = false))
        repository.addLocal(moment("O", "2026-10-06", published = false))

        val id = repository.createTrip("江南", "2026-10-01", "2026-10-03", Visibility.PUBLIC, include = listOf("O"))
        val made = repository.trips.value.single()
        assertEquals(id, made.id)
        assertTrue(repository.isTripNew(id))
        assertEquals(
            listOf("M", "O"),
            momentsOf(made, repository.moments.value, repository.trips.value).map { it.uid },
            "its days' Moments and the one taken in from outside them",
        )
        assertEquals(null, repository.pending.value.trips.single().before)

        repository.editTrip(id, "江南游", "2026-10-01", "2026-10-03", Visibility.PRIVATE)
        assertTrue(repository.isTripPrivate(id))
        val restarted = repository()
        restarted.load()
        assertEquals("江南游", restarted.trips.value.single().title, "kept past a restart")

        restarted.revertTrip(id)
        assertEquals(emptyList(), restarted.trips.value)
        assertEquals(0, restarted.pending.value.size - restarted.pending.value.added.size)

        val again = restarted.createTrip("江南", "2026-10-01", "2026-10-03", Visibility.PUBLIC)
        restarted.publishPending()
        val sent = writer.collections.single()
        assertEquals(again, Entries.collectionKey(sent), "the API knows it by its uid in lowercase, as the phone did")
        assertEquals("trip", (sent["kind"] as JsonPrimitive).content)
        assertEquals(listOf(again), restarted.trips.value.map { it.id }, "still in sight until the copy has it")
        assertTrue(restarted.pending.value.trips.isEmpty())
        assertTrue(!restarted.isTripNew(again))
    }

    @Test
    fun `a trip between check-ins follows their times until its days are set by hand`() = runTest {
        val repository = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = FakeWriter())
        repository.load()
        fun checkin(uid: String, at: String) = buildJsonObject {
            put("uid", JsonPrimitive(uid))
            put("at", JsonPrimitive(at))
            put("parts", buildJsonObject {
                put("checkin", buildJsonObject {
                    put("venue", JsonPrimitive("家"))
                    put("source", buildJsonObject { put("app", JsonPrimitive("phone")) })
                })
            })
            put("createdAt", JsonPrimitive(at))
            put("updatedAt", JsonPrimitive(at))
        }
        val span: (String) -> Triple<String, String, Boolean> = { id ->
            val collection = repository.tripCollection(id)!!
            val span = collection["span"] as JsonObject
            Triple(
                (span["start"] as JsonPrimitive).content,
                (span["end"] as JsonPrimitive).content,
                collection.containsKey("bounds"),
            )
        }
        repository.saveEntry(checkin("01KA0000000000000000000001", "2026-10-01T08:00:00+08:00"))
        repository.saveEntry(checkin("01KA0000000000000000000002", "2026-10-03T21:00:00+08:00"))
        val leaving = "01KA0000000000000000000001"
        val back = "01KA0000000000000000000002"
        val private = Visibility.PRIVATE

        val id = repository.createTrip("江南", "2026-10-01", "2026-10-03", private, from = leaving, to = back)
        assertEquals(Triple("2026-10-01T08:00:00+08:00", "2026-10-03T21:00:00+08:00", true), span(id), "at the records' times")
        val made = repository.trips.value.single()
        assertEquals(listOf("2026-10-01", "2026-10-03", "2026-10-01T08:00:00+08:00", "2026-10-03T21:00:00+08:00"), listOf(made.start, made.end, made.startAt, made.endAt))

        repository.saveEntry(checkin(back, "2026-10-04T10:00:00+08:00"))
        assertEquals(Triple("2026-10-01T08:00:00+08:00", "2026-10-04T10:00:00+08:00", true), span(id), "following a record moved")

        // A Moment can be an end too; the other end set by hand to the minute follows nothing.
        repository.addLocal(moment("M", "2026-09-30T19:00:00+08:00", published = false))
        repository.editTrip(id, "江南游", "2026-10-01", "2026-10-04T12:00:00+08:00", private, from = "M")
        assertEquals(Triple("2026-09-30T19:00:00+08:00", "2026-10-04T12:00:00+08:00", true), span(id))
        repository.updateLocal(moment("M", "2026-09-30T18:00:00+08:00", published = false))
        assertEquals("2026-09-30T18:00:00+08:00", span(id).first, "following the Moment")

        repository.editTrip(id, "江南游", "2026-09-30", "2026-10-04", private)
        assertEquals(Triple("2026-09-30", "2026-10-04", false), span(id), "both ends by hand, its own")

        val other = repository.createTrip("又一次", "2026-10-01", "2026-10-04", private, from = leaving, to = back)
        repository.deleteEntry(leaving)
        assertEquals(Triple("2026-10-01T08:00:00+08:00", "2026-10-04T10:00:00+08:00", true), span(other), "a record gone, its end stays")
        assertEquals(null to back, repository.boundsOf(repository.tripCollection(other)!!))
    }

    @Test
    fun `a trip's cover goes with its photo when the Moment drops it or picks it again`() = runTest {
        val repository = MomentsRepository(copy(), api, Dispatchers.Unconfined, local = DataStore(localDirectory), writer = FakeWriter())
        repository.load()
        val sea = MomentMedia("sea", MediaType.IMAGE)
        val hill = MomentMedia("hill", MediaType.IMAGE)
        repository.addLocal(moment("M", "2026-10-02T09:00:00+08:00", published = false).copy(media = listOf(sea, hill)))
        repository.addLocal(moment("N", "2026-10-02T10:00:00+08:00", published = false).copy(media = listOf(MomentMedia("lake", MediaType.IMAGE))))
        val private = Visibility.PRIVATE
        val id = repository.createTrip("江南", "2026-10-01", "2026-10-03", private, covers = listOf("M" to "sea", "M" to "hill", "N" to "lake"))
        val covers = { Entries.coversOf(repository.tripCollection(id)!!) }

        // The sea picked again comes back under a new uid; its old cover goes, the rest keep their order.
        repository.updateLocal(moment("M", "2026-10-02T09:00:00+08:00", published = false).copy(media = listOf(hill, MomentMedia("sea-again", MediaType.IMAGE))))
        assertEquals(listOf("M" to "hill", "N" to "lake"), covers())

        repository.delete("N")
        assertEquals(listOf("M" to "hill"), covers(), "a deleted Moment's covers go with it")
    }

    private fun moment(uid: String, day: String, text: String = "", hidden: Boolean = false, published: Boolean = true) =
        MomentRecord(
            uid = uid,
            occurredAt = day,
            text = text,
            hidden = hidden,
            published = if (published) PublishedMoment("${day}T00:00:00Z") else null,
            createdAt = "${day}T00:00:00Z",
            updatedAt = "${day}T00:00:00Z",
        )
}
