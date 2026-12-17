import groovy.json.JsonSlurper
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import kotlin.math.roundToInt

// The Android app that records Moments, places and trips and exports them for the site.
// Kotlin comes with the Android Gradle plugin (built-in Kotlin); only the compiler plugins
// for Compose and kotlinx.serialization are applied on top.
buildscript {
    dependencies {
        // Built-in Kotlin takes this Kotlin Gradle plugin instead of the one it bundles.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:${libs.versions.kotlin.get()}")
        classpath("org.tukaani:xz:1.10")
        classpath("com.github.depsypher:pngtastic:1.8")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// Whose app this is, from the repository's site.config.json, which a fork changes to make the
// app its own: its application id, and the GitHub repository whose releases it updates from.
// The phone's and the Mac's builds read it here.
@Suppress("UNCHECKED_CAST")
val siteConfig = JsonSlurper().parse(rootProject.file("../../site.config.json")) as Map<String, Any?>
@Suppress("UNCHECKED_CAST")
extra["applicationId"] = (siteConfig["android"] as Map<String, Any?>)["applicationId"] as String
extra["githubRepo"] = siteConfig["github"] as String
@Suppress("UNCHECKED_CAST")
extra["author"] = (siteConfig["site"] as Map<String, Any?>)["author"] as String

// An app's version is its release's tag, `<prefix>1.2.3`: the release workflow passes it as
// `-PappVersion`, and other builds take the newest such tag, else [fallback].
extra["releaseVersion"] = { prefix: String, fallback: String ->
    providers.gradleProperty("appVersion").orNull
        ?: providers.exec {
            commandLine("git", "describe", "--tags", "--abbrev=0", "--match", "$prefix*")
            isIgnoreExitValue = true
        }.standardOutput.asText.get().trim().removePrefix(prefix).ifEmpty { fallback }
}

// Compose stability configuration for immutable domain/platform types, plus optional
// `-PcomposeReports` stability reports and metrics in each module's build/compose.
val composeReports = providers.gradleProperty("composeReports").isPresent
val maplibreNativeFfiVersion = libs.versions.maplibreNativeFfi.get()
subprojects {
    configurations.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.maplibre.nativeffi") {
                useVersion(maplibreNativeFfiVersion)
            }
        }
    }
    pluginManager.withPlugin("org.jetbrains.kotlin.plugin.compose") {
        extensions.configure<org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension> {
            stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("compose-stability.conf"))
            if (composeReports) {
                reportsDestination.set(layout.buildDirectory.dir("compose/reports"))
                metricsDestination.set(layout.buildDirectory.dir("compose/metrics"))
            }
        }
    }
}

@CacheableTask
abstract class PackSharedResourcesTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val citiesJson: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val gcjAreaJson: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val metroLinesJson: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val ledgerRatesJson: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    private class BinOut : ByteArrayOutputStream() {
        fun uvar(value: Int) {
            var z = value
            while (z ushr 7 != 0) {
                write((z and 0x7f) or 0x80)
                z = z ushr 7
            }
            write(z)
        }

        fun svar(value: Int) = uvar((value shl 1) xor (value shr 31))

        fun utf8(text: String) {
            val bytes = text.toByteArray(Charsets.UTF_8)
            uvar(bytes.size)
            write(bytes)
        }
    }

    @TaskAction
    fun pack() {
        val dir = outputDir.get().asFile
        dir.mkdirs()
        packCities(citiesJson.get().asFile, File(dir, "cities.bin"))
        packGcjArea(gcjAreaJson.get().asFile, File(dir, "gcj-area.bin"))
        packMetroLines(metroLinesJson.get().asFile, File(dir, "metro-lines.bin"))
        packLedgerRates(ledgerRatesJson.get().asFile, File(dir, "ledger-rates.bin"))
    }

    @Suppress("UNCHECKED_CAST")
    private fun packCities(source: File, target: File) {
        val doc = JsonSlurper().parse(source) as Map<String, Any?>
        val features = doc["features"] as List<Map<String, Any?>>
        data class Pt(val x: Int, val y: Int)
        data class Edge(val a: Pt, val b: Pt) {
            fun canonical(): Edge = if (a.x < b.x || (a.x == b.x && a.y <= b.y)) this else Edge(b, a)
        }

        val edgeUsers = HashMap<Edge, Int>()
        val neighbors = HashMap<Pt, MutableSet<Pt>>()
        val allRings = ArrayList<List<Pt>>()

        fun toQPt(raw: List<Number>): Pt =
            Pt((raw[0].toDouble() * 10_000.0).roundToInt(), (raw[1].toDouble() * 10_000.0).roundToInt())

        for (feat in features) {
            val geom = feat["geometry"] as Map<String, Any?>
            val isMulti = geom["type"] == "MultiPolygon"
            val coords = geom["coordinates"] as List<*>
            val polys = if (isMulti) coords as List<List<List<List<Number>>>> else listOf(coords as List<List<List<Number>>>)
            for (poly in polys) {
                for (ring in poly) {
                    val qring = ring.map(::toQPt)
                    allRings += qring
                    for (i in 0 until qring.size - 1) {
                        val a = qring[i]
                        val b = qring[i + 1]
                        val e = Edge(a, b).canonical()
                        edgeUsers[e] = (edgeUsers[e] ?: 0) + 1
                        neighbors.getOrPut(a) { HashSet() } += b
                        neighbors.getOrPut(b) { HashSet() } += a
                    }
                }
            }
        }

        val junctions = HashSet<Pt>()
        for ((v, nbs) in neighbors) {
            if (nbs.size != 2) {
                junctions += v
            } else {
                val it = nbs.iterator()
                val n1 = it.next()
                val n2 = it.next()
                if (edgeUsers[Edge(v, n1).canonical()] != edgeUsers[Edge(v, n2).canonical()]) junctions += v
            }
        }
        for (qring in allRings) {
            if (qring.none { it in junctions }) junctions += qring[0]
        }

        val arcIndex = HashMap<List<Pt>, Int>()
        val arcs = ArrayList<List<Pt>>()
        fun getArc(pts: List<Pt>): Int {
            arcIndex[pts]?.let { return it }
            val rev = pts.asReversed()
            arcIndex[rev]?.let { return it.inv() }
            val idx = arcs.size
            arcs += pts
            arcIndex[pts] = idx
            return idx
        }

        data class EncFeature(
            val flags: Int,
            val id: String,
            val name: String?,
            val cx: Int,
            val cy: Int,
            val polys: List<List<List<Int>>>,
        )

        val encodedFeatures = features.map { feat ->
            val props = (feat["properties"] as? Map<String, Any?>).orEmpty()
            val geom = feat["geometry"] as Map<String, Any?>
            val isMulti = geom["type"] == "MultiPolygon"
            val coords = geom["coordinates"] as List<*>
            val polys = if (isMulti) coords as List<List<List<List<Number>>>> else listOf(coords as List<List<List<Number>>>)
            val id = (props["id"] as? String).orEmpty()
            val name = props["name"] as? String
            val fogged = props["fogged"] == true
            val cxNum = props["cx"] as? Number
            val cyNum = props["cy"] as? Number
            val hasCenter = cxNum != null && cyNum != null
            val flags = (if (isMulti) 1 else 0) or
                (if (fogged) 2 else 0) or
                (if (hasCenter) 4 else 0) or
                (if (name != null) 8 else 0)
            val encPolys = polys.map { poly ->
                poly.map { ring ->
                    val qring = ring.map(::toQPt)
                    val open = qring.subList(0, qring.size - 1)
                    val j0 = open.indexOfFirst { it in junctions }
                    val rot = ArrayList<Pt>(qring.size)
                    rot.addAll(open.subList(j0, open.size))
                    rot.addAll(open.subList(0, j0))
                    rot.add(open[j0])
                    val refs = ArrayList<Int>()
                    var start = 0
                    for (i in 1 until rot.size) {
                        if (rot[i] in junctions) {
                            refs += getArc(rot.subList(start, i + 1).toList())
                            start = i
                        }
                    }
                    refs
                }
            }
            EncFeature(
                flags = flags,
                id = id,
                name = name,
                cx = if (hasCenter) (cxNum!!.toDouble() * 10_000.0).roundToInt() else 0,
                cy = if (hasCenter) (cyNum!!.toDouble() * 10_000.0).roundToInt() else 0,
                polys = encPolys,
            )
        }

        val out = BinOut()
        out.uvar(arcs.size)
        var px = 0
        var py = 0
        for (arc in arcs) {
            out.uvar(arc.size)
            for (pt in arc) {
                out.svar(pt.x - px)
                out.svar(pt.y - py)
                px = pt.x
                py = pt.y
            }
        }
        out.uvar(encodedFeatures.size)
        var prevArc = 0
        for (ef in encodedFeatures) {
            out.uvar(ef.flags)
            out.utf8(ef.id)
            if (ef.name != null) out.utf8(ef.name)
            if ((ef.flags and 4) != 0) {
                out.svar(ef.cx)
                out.svar(ef.cy)
            }
            out.uvar(ef.polys.size)
            for (poly in ef.polys) {
                out.uvar(poly.size)
                for (ring in poly) {
                    out.uvar(ring.size)
                    for (ref in ring) {
                        out.svar(ref - prevArc)
                        prevArc = ref
                    }
                }
            }
        }
        writeLzma(target, out.toByteArray())
    }

    private fun writeLzma(target: File, raw: ByteArray) {
        val options = org.tukaani.xz.LZMA2Options(9).apply {
            dictSize = maxOf(4096, Integer.highestOneBit((raw.size - 1).coerceAtLeast(1)) shl 1)
        }
        target.outputStream().buffered().use { fileOut ->
            org.tukaani.xz.LZMAOutputStream(fileOut, options, raw.size.toLong()).use { lzma ->
                lzma.write(raw)
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun packGcjArea(source: File, target: File) {
        val doc = JsonSlurper().parse(source) as Map<String, Any?>
        val coords = doc["coordinates"] as List<*>
        val polys = if (doc["type"] == "Polygon") listOf(coords as List<List<List<Number>>>) else coords as List<List<List<List<Number>>>>
        val out = BinOut()
        out.uvar(polys.size)
        var px = 0
        var py = 0
        for (poly in polys) {
            out.uvar(poly.size)
            for (ring in poly) {
                out.uvar(ring.size)
                for (pt in ring) {
                    val x = (pt[0].toDouble() * 10_000.0).roundToInt()
                    val y = (pt[1].toDouble() * 10_000.0).roundToInt()
                    out.svar(x - px)
                    out.svar(y - py)
                    px = x
                    py = y
                }
            }
        }
        writeLzma(target, out.toByteArray())
    }

    @Suppress("UNCHECKED_CAST")
    private fun packMetroLines(source: File, target: File) {
        val doc = JsonSlurper().parse(source) as Map<String, Any?>
        val lines = doc["lines"] as List<Map<String, Any?>>
        val pool = LinkedHashMap<String, Int>()
        fun intern(s: String): Int = pool.getOrPut(s) { pool.size }
        for (line in lines) {
            intern(line["city"] as String)
            intern(line["ref"] as String)
            for (stop in line["stops"] as List<List<*>>) intern(stop[0] as String)
        }
        val out = BinOut()
        out.uvar(pool.size)
        for (s in pool.keys) out.utf8(s)
        out.uvar(lines.size)
        var px = 0
        var py = 0
        for (line in lines) {
            out.uvar(pool.getValue(line["city"] as String))
            out.uvar(pool.getValue(line["ref"] as String))
            val stops = line["stops"] as List<List<*>>
            out.uvar(stops.size)
            for (stop in stops) {
                out.uvar(pool.getValue(stop[0] as String))
                out.uvar((stop[1] as Number).toInt())
            }
            val coords = line["line"] as List<Number>
            val ptCount = coords.size / 2
            out.uvar(ptCount)
            for (i in 0 until ptCount) {
                val x = (coords[i * 2].toDouble() * 100_000.0).roundToInt()
                val y = (coords[i * 2 + 1].toDouble() * 100_000.0).roundToInt()
                out.svar(x - px)
                out.svar(y - py)
                px = x
                py = y
            }
        }
        writeLzma(target, out.toByteArray())
    }

    @Suppress("UNCHECKED_CAST")
    private fun packLedgerRates(source: File, target: File) {
        val doc = JsonSlurper().parse(source) as Map<String, Any?>
        val rates = (doc["rates"] as? Map<String, Map<String, Number>>).orEmpty()
        val sortedDays = rates.keys.map(LocalDate::parse).sorted()
        val dayIndex = HashMap<LocalDate, Int>(sortedDays.size)
        sortedDays.forEachIndexed { idx, d -> dayIndex[d] = idx }
        val byCurrency = LinkedHashMap<String, MutableList<Pair<Int, Int>>>()
        for (day in sortedDays) {
            val dIdx = dayIndex.getValue(day)
            val values = rates[day.toString()].orEmpty()
            for ((code, num) in values) {
                val v = num.toDouble()
                if (v > 0.0) {
                    byCurrency.getOrPut(code) { ArrayList() } += dIdx to (v * 1_000_000.0).roundToInt()
                }
            }
        }
        val out = BinOut()
        out.uvar(sortedDays.size)
        var prevEpoch = 0
        for ((i, d) in sortedDays.withIndex()) {
            val ep = d.toEpochDay().toInt()
            out.svar(if (i == 0) ep else ep - prevEpoch)
            prevEpoch = ep
        }
        val sortedCurrencies = byCurrency.keys.sorted()
        out.uvar(sortedCurrencies.size)
        for (code in sortedCurrencies) {
            val list = byCurrency.getValue(code)
            out.utf8(code)
            out.uvar(list.size)
            var prevIdx = 0
            var prevRate = 0
            for ((idx, micros) in list) {
                out.uvar(idx - prevIdx)
                out.svar(micros - prevRate)
                prevIdx = idx
                prevRate = micros
            }
        }
        writeLzma(target, out.toByteArray())
    }
}

tasks.register<PackSharedResourcesTask>("packSharedResources") {
    citiesJson.set(rootProject.file("../web/src/data/boundaries/cities.json"))
    gcjAreaJson.set(rootProject.file("app/src/main/resources/gcj-area.json"))
    metroLinesJson.set(rootProject.file("../api/src/metro/metro-lines.json"))
    ledgerRatesJson.set(rootProject.file("app/src/main/assets/ledger-rates.json"))
    outputDir.set(layout.buildDirectory.dir("generated/packedResources"))
}
