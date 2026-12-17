// What the phone's app and the Mac's share: Kotlin Multiplatform, for Android and the desktop's JVM.
// Code moves here from :app a part at a time; what only a phone has stays there.
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
}

val packSharedResources = rootProject.tasks.named("packSharedResources")

kotlin {
    jvmToolchain(25)

    android {
        namespace = "cc.hyoban.moments.shared"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        // The words both apps show are Compose resources, which an Android library packs as assets.
        androidResources { enable = true }
        // The phone's own code is Java 17 bytecode and inlines this module's functions, so the
        // Android build matches it; the Mac's JVM build keeps the toolchain's 25.
        compilations.configureEach {
            compileTaskProvider.configure {
                compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
            }
        }
    }

    jvm()

    sourceSets {
        commonMain.dependencies {
            api(libs.compose.multiplatform.runtime)
            api(libs.compose.multiplatform.foundation)
            api(libs.compose.multiplatform.ui)
            api(libs.compose.multiplatform.resources)
            api(libs.kotlinx.coroutines.core)
            api(libs.kotlinx.serialization.json)
            api(libs.okhttp)
            api(libs.sqlite)
            api(libs.haze)
            api(libs.haze.blur)
            api(libs.coil.compose)
            api(libs.coil.network.okhttp)
            api(libs.lifecycle.runtime.compose.multiplatform)
            api(libs.lifecycle.viewmodel.compose.multiplatform)
            api(libs.maplibre.compose)
            implementation(libs.zip4j)
            // The viewer's zoom and pan, the phone's and the Mac's alike.
            api(libs.telephoto.zoomable)
            implementation(libs.reorderable)
            implementation(libs.java.diff.utils)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            // The bundled SQLite, which the stores' tests open their databases with.
            implementation(libs.sqlite.bundled.jvm)
            // runTest: suspending tests on virtual time, failing on a coroutine left running.
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmMain.get().resources.srcDir(packSharedResources)
        jvmTest.get().resources.srcDir(packSharedResources)
        jvmMain.dependencies {
            implementation(libs.metadata.extractor)
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.core.ktx)
            implementation(libs.exifinterface)
            // A picked photo's original read in tiles as it zooms; the Mac has no build of it.
            implementation(libs.telephoto.zoomable.image.coil3)
            implementation(libs.capsule)
            implementation(libs.mlkit.faces)
            implementation(libs.mlkit.text.chinese)
        }
    }
}

// The words of both apps (composeResources/values, Chinese, and values-en), read as `Res.string.*`
// from `cc.hyoban.moments.res` by :app and :desktop alike.
compose.resources {
    publicResClass = true
    packageOfResClass = "cc.hyoban.moments.res"
}

// Compose's resource generator emits a `by lazy` delegate, a lambda class and two key strings for
// every one of the 1,700+ strings, adding ~250 KiB of DEX and eager `<clinit>` allocations. Rewrite
// the generated `String*` and `Plurals*` accessors into compact cached slot lookups so R8 still
// strips unused getters while kept ones compile to a single helper call.
tasks.matching { it.name == "generateResourceAccessorsForCommonMain" }.configureEach {
    doLast {
        val resDir = outputs.files.files
            .map { File(it, "cc/hyoban/moments/res") }
            .firstOrNull { it.isDirectory } ?: return@doLast
        val propRegex = Regex(
            """(@delegate:ResourceContentHash\([^\n]+\)\s+)?public val Res\.(string|plurals)\.(\w+): (StringResource|PluralStringResource) by lazy \{\s+(?:StringResource|PluralStringResource)\([^,]+,[^,]+,\s*setOf\((.*?)\)\)\s+\}""",
            setOf(RegexOption.DOT_MATCHES_ALL),
        )
        val itemRegex = Regex("""ResourceItem\((.*?),\s*"[^"]*values(-en)?/strings\.commonMain\.cvr",\s*(\d+),\s*(\d+)\)""")
        val collectRegex = Regex("""internal fun (_collectCommonMain(?:String|Plurals)\d+Resources)\(map: MutableMap<String, (StringResource|PluralStringResource)>\) \{.*\}""", setOf(RegexOption.DOT_MATCHES_ALL))

        var stringCount = 0
        var pluralCount = 0
        val targets = resDir.listFiles().orEmpty()
            .filter { (it.name.startsWith("String") || it.name.startsWith("Plurals")) && it.name.endsWith(".commonMain.kt") }
            .sortedBy { it.name }

        for (file in targets) {
            val text = file.readText()
            if (!text.contains("by lazy {")) continue
            val sb = StringBuilder()
            val isPlurals = file.name.startsWith("Plurals")
            val collectMatch = collectRegex.find(text)
            sb.appendLine("@file:OptIn(org.jetbrains.compose.resources.InternalResourceApi::class)")
            sb.appendLine("package cc.hyoban.moments.res")
            sb.appendLine("import kotlin.collections.MutableMap")
            sb.appendLine("import org.jetbrains.compose.resources.${if (isPlurals) "PluralStringResource" else "StringResource"}")
            sb.appendLine()
            for (m in propRegex.findAll(text)) {
                val kind = m.groupValues[2]
                val name = m.groupValues[3]
                val type = m.groupValues[4]
                val body = m.groupValues[5]
                var enOff = -1
                var enLen = 0
                var zhOff = 0
                var zhLen = 0
                for (im in itemRegex.findAll(body)) {
                    val isEn = im.groupValues[2] == "-en"
                    val off = im.groupValues[3].toInt()
                    val len = im.groupValues[4].toInt()
                    if (isEn) {
                        enOff = off
                        enLen = len
                    } else {
                        zhOff = off
                        zhLen = len
                    }
                }
                val idx = if (isPlurals) pluralCount++ else stringCount++
                val fn = if (isPlurals) "_pluralAt" else "_stringAt"
                if (enOff >= 0 && enOff < (1 shl 20) && zhOff < (1 shl 20) && enLen < (1 shl 12) && zhLen < (1 shl 12)) {
                    val packed = ((enOff.toLong() and 0xfffffL) shl 44) or
                        ((enLen.toLong() and 0xfffL) shl 32) or
                        ((zhOff.toLong() and 0xfffffL) shl 12) or
                        (zhLen.toLong() and 0xfffL)
                    sb.appendLine("public val Res.$kind.$name: $type get() = $fn($idx, \"$name\", ${packed}L)")
                } else {
                    sb.appendLine("public val Res.$kind.$name: $type get() = ${fn}Full($idx, \"$name\", $enOff, $enLen, $zhOff, $zhLen)")
                }
            }
            if (collectMatch != null) {
                sb.appendLine()
                sb.appendLine("@org.jetbrains.compose.resources.InternalResourceApi")
                sb.appendLine("internal fun ${collectMatch.groupValues[1]}(map: MutableMap<String, ${collectMatch.groupValues[2]}>) {}")
            }
            file.writeText(sb.toString())
        }

        File(resDir, "CompactStringSupport.commonMain.kt").delete()
        val hostFile = File(resDir, "String0.commonMain.kt").takeIf { it.isFile } ?: targets.firstOrNull()
        if (hostFile != null && (stringCount > 0 || pluralCount > 0)) {
            hostFile.appendText(
                "\n" + """
                private const val _EN_PATH = "composeResources/cc.hyoban.moments.res/values-en/strings.commonMain.cvr"
                private const val _ZH_PATH = "composeResources/cc.hyoban.moments.res/values/strings.commonMain.cvr"
                private val _EN_SET: Set<org.jetbrains.compose.resources.Qualifier> = setOf(org.jetbrains.compose.resources.LanguageQualifier("en"))
                private val _ZH_SET: Set<org.jetbrains.compose.resources.Qualifier> = emptySet()
                private val _STRINGS = arrayOfNulls<org.jetbrains.compose.resources.StringResource>(${maxOf(stringCount, 1)})
                private val _PLURALS = arrayOfNulls<org.jetbrains.compose.resources.PluralStringResource>(${maxOf(pluralCount, 1)})

                private fun _itemsOf(enOff: Int, enLen: Int, zhOff: Int, zhLen: Int): Set<org.jetbrains.compose.resources.ResourceItem> =
                    if (enOff < 0) setOf(org.jetbrains.compose.resources.ResourceItem(_ZH_SET, _ZH_PATH, zhOff.toLong(), zhLen.toLong()))
                    else setOf(
                        org.jetbrains.compose.resources.ResourceItem(_EN_SET, _EN_PATH, enOff.toLong(), enLen.toLong()),
                        org.jetbrains.compose.resources.ResourceItem(_ZH_SET, _ZH_PATH, zhOff.toLong(), zhLen.toLong()),
                    )

                internal fun _stringAt(index: Int, key: String, packed: Long): org.jetbrains.compose.resources.StringResource =
                    _STRINGS[index] ?: _stringAtFull(
                        index,
                        key,
                        (packed ushr 44).toInt(),
                        ((packed ushr 32) and 0xfffL).toInt(),
                        ((packed ushr 12) and 0xfffffL).toInt(),
                        (packed and 0xfffL).toInt(),
                    )

                internal fun _stringAtFull(index: Int, key: String, enOff: Int, enLen: Int, zhOff: Int, zhLen: Int): org.jetbrains.compose.resources.StringResource =
                    _STRINGS[index] ?: org.jetbrains.compose.resources.StringResource("s:${'$'}key", key, _itemsOf(enOff, enLen, zhOff, zhLen)).also { _STRINGS[index] = it }

                internal fun _pluralAt(index: Int, key: String, packed: Long): org.jetbrains.compose.resources.PluralStringResource =
                    _PLURALS[index] ?: _pluralAtFull(
                        index,
                        key,
                        (packed ushr 44).toInt(),
                        ((packed ushr 32) and 0xfffL).toInt(),
                        ((packed ushr 12) and 0xfffffL).toInt(),
                        (packed and 0xfffL).toInt(),
                    )

                internal fun _pluralAtFull(index: Int, key: String, enOff: Int, enLen: Int, zhOff: Int, zhLen: Int): org.jetbrains.compose.resources.PluralStringResource =
                    _PLURALS[index] ?: org.jetbrains.compose.resources.PluralStringResource("p:${'$'}key", key, _itemsOf(enOff, enLen, zhOff, zhLen)).also { _PLURALS[index] = it }
                """.trimIndent() + "\n",
            )
        }
    }
}
