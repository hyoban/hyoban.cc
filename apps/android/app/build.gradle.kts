import com.android.apksig.ApkSigner
import com.android.build.api.instrumentation.AsmClassVisitorFactory
import com.android.build.api.instrumentation.ClassContext
import com.android.build.api.instrumentation.ClassData
import com.android.build.api.instrumentation.FramesComputationMode
import com.android.build.api.instrumentation.InstrumentationParameters
import com.android.build.api.instrumentation.InstrumentationScope
import com.googlecode.pngtastic.core.processing.zopfli.Options
import com.googlecode.pngtastic.core.processing.zopfli.Zopfli
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Properties
import java.util.concurrent.Callable
import java.util.concurrent.ForkJoinPool
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.tree.InvokeDynamicInsnNode
import org.objectweb.asm.tree.LdcInsnNode
import org.objectweb.asm.tree.MethodNode

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Whose app this is (site.config.json, read by the root build). The code keeps its package,
// cc.hyoban.moments, whatever the id.
val appId = rootProject.extra["applicationId"] as String
val githubRepo: String by rootProject.extra
val releaseVersion: (String, String) -> String by rootProject.extra

val localProperties: Properties? = rootProject.file("local.properties").takeIf { it.exists() }
    ?.let { file -> Properties().apply { file.inputStream().use(::load) } }

// The release key's settings: `release.storeFile` and the rest in local.properties, else
// `ANDROID_RELEASE_STORE_FILE` and the rest in the environment, as the release workflow sets them.
fun releaseSetting(name: String): String? =
    localProperties?.getProperty("release.$name")
        ?: providers.environmentVariable(
            "ANDROID_RELEASE_" + name.replace(Regex("([A-Z])"), "_\$1").uppercase(),
        ).orNull?.takeIf { it.isNotBlank() }

// The version is the release's tag, `android-v1.2.3`, so a build from here installs over the
// release on the phone. Each part stays under 100 to keep the code growing with the name.
val appVersion: String = releaseVersion("android-v", "0.1.0")
val appVersionCode: Int = appVersion.split(".").map(String::toInt)
    .also { parts -> require(parts.size == 3 && parts.all { it in 0..99 }) { "appVersion must be x.y.z, each under 100: $appVersion" } }
    .let { (major, minor, patch) -> major * 10000 + minor * 100 + patch }

android {
    namespace = "cc.hyoban.moments"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = appId
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = appVersionCode
        versionName = appVersion
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The map's styles in light and dark, what the app draws until its settings say otherwise.
        // There is no API or media origin of the build's own: the app works on the phone alone
        // until one is set under 同步与来源.
        // Where places are searched for by name and found around a pin: Photon, over the
        // same OpenStreetMap data the map draws.
        buildConfigField("String", "PLACE_SEARCH_URL", "\"https://photon.komoot.io\"")
        // The repository whose GitHub releases the app updates from (site.config.json).
        buildConfigField("String", "GITHUB_REPO", "\"$githubRepo\"")
        // The accessibility service watches the app itself, by its id (res/xml/share_accessibility.xml).
        resValue("string", "application_id", appId)
        // Phones are all arm64; the map's native library for the other ABIs would triple the
        // APK, and a debug build's install on the phone with it.
        ndk { abiFilters += "arm64-v8a" }
    }

    // With the release key, debug and release builds are both signed with it, so a debug build
    // installs over the release from GitHub and keeps its data; without it, both take the debug key.
    val releaseStore = releaseSetting("storeFile")?.let(rootProject::file)

    signingConfigs {
        getByName("debug") {
            enableV1Signing = false
            enableV2Signing = false
            enableV3Signing = true
        }
        if (releaseStore != null) {
            create("release") {
                storeFile = releaseStore
                storePassword = releaseSetting("storePassword")
                keyAlias = releaseSetting("keyAlias")
                keyPassword = releaseSetting("keyPassword")
                enableV1Signing = false
                enableV2Signing = false
                enableV3Signing = true
            }
        }
    }
    val signing = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")

    buildTypes {
        debug {
            signingConfig = signing
            // Debuggable, the owner's choice, so `run-as` reads the app's data on the phone whenever
            // asked. It runs in ART's debuggable mode, Compose and all, several times slower than
            // the release (a cold start took three times as long), and the phone won't compile it
            // ahead of time; `-Pfast` builds it not debuggable, with its profile, to judge speed.
            isDebuggable = !providers.gradleProperty("fast").isPresent
        }
        release {
            signingConfig = signing
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // The app speaks Chinese and English, so the libraries' strings in other languages are left
    // out. Chinese takes its regions: the libraries keep theirs as zh-rCN and the like, not zh.
    androidResources {
        localeFilters += listOf("en", "zh-rCN", "zh-rHK", "zh-rTW")
        noCompress += "bin"
        ignoreAssetsPatterns += listOf(
            "ledger-rates.json",
            "maplibre_logo.xml",
            "compass_needle.xml",
            "add.xml",
            "remove.xml",
        )
    }

    // The map's native library compressed in the APK, a third of its size, and the code to half
    // of its, both unpacked on install: a smaller APK to pass around for a little more on the phone.
    packaging {
        jniLibs.useLegacyPackaging = true
        dex.useLegacyPackaging = true
        resources.excludes += setOf(
            "/gcj-area.json",
            "/okhttp3/internal/publicsuffix/**",
            "META-INF/**/LICENSE*",
            "META-INF/LICENSE*",
            "META-INF/NOTICE*",
            "META-INF/*.version",
            "DebugProbesKt.bin",
            "/kotlin/**",
            "**/*.kotlin_builtins",
            "/*.properties",
        )
    }

    // Lint's release check adds about ten seconds to every release build; CI's weekly run lints the
    // debug build instead, failing only on what isn't in the baseline (`:app:updateLintBaseline`).
    lint {
        checkReleaseBuilds = false
        baseline = file("lint-baseline.xml")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Packed binary geography, rate and bilingual string tables (`cities.bin`, `gcj-area.bin`,
    // `metro-lines.bin`, `ledger-rates.bin`, `here-strings.bin`).
    sourceSets["main"].resources.directories.add(
        rootProject.layout.buildDirectory.dir("generated/packedResources").get().asFile.absolutePath,
    )
    sourceSets["main"].resources.directories.add(
        layout.buildDirectory.dir("generated/packedStrings").get().asFile.absolutePath,
    )

    buildFeatures {
        aidl = true
        buildConfig = true
        resValues = true
        compose = true
    }
}

@CacheableTask
abstract class PackAndroidStringsTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val preparedResources: ConfigurableFileCollection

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
    }

    @TaskAction
    fun pack() {
        val roots = preparedResources.files.filter { it.exists() }
        fun findCvr(dirName: String): File {
            for (root in roots) {
                val direct = File(root, "$dirName/strings.commonMain.cvr")
                if (direct.isFile) return direct
                val nested = File(root, "composeResources/$dirName/strings.commonMain.cvr")
                if (nested.isFile) return nested
            }
            error("Missing $dirName/strings.commonMain.cvr in $roots")
        }

        val pluralOrder = mapOf("ZERO" to 0, "ONE" to 1, "TWO" to 2, "FEW" to 3, "MANY" to 4, "OTHER" to 5)
        val decoder = Base64.getDecoder()

        fun parseCvr(file: File): Pair<IntArray, ByteArray> {
            val raw = file.readBytes()
            val offsets = ArrayList<Int>()
            val payloadOut = BinOut()
            var outSize = 0
            var pos = 0
            while (pos <= raw.size) {
                var nl = pos
                while (nl < raw.size && raw[nl] != '\n'.code.toByte()) nl++
                val line = String(raw, pos, nl - pos, Charsets.UTF_8)
                val p1 = line.indexOf('|')
                val p2 = if (p1 >= 0) line.indexOf('|', p1 + 1) else -1
                val compacted = when {
                    p2 < 0 -> line
                    line.startsWith("string|") -> line.substring(p2 + 1)
                    line.startsWith("plurals|") -> "plurals|" + line.substring(p2 + 1)
                    line.startsWith("string-array|") -> "string-array|" + line.substring(p2 + 1)
                    else -> line
                }
                if (p2 >= 0) {
                    val body = line.substring(p2 + 1)
                    when {
                        line.startsWith("string|") -> {
                            offsets += outSize
                            val bytes = decoder.decode(body)
                            payloadOut.uvar((bytes.size shl 2) or 0)
                            payloadOut.write(bytes)
                        }
                        line.startsWith("plurals|") -> {
                            offsets += outSize
                            val parts = if (body.isEmpty()) emptyList() else body.split(',')
                            payloadOut.uvar((parts.size shl 2) or 1)
                            for (part in parts) {
                                val colon = part.indexOf(':')
                                val cat = pluralOrder.getValue(part.substring(0, colon).uppercase())
                                val bytes = decoder.decode(part.substring(colon + 1))
                                payloadOut.write(cat)
                                payloadOut.uvar(bytes.size)
                                payloadOut.write(bytes)
                            }
                        }
                        line.startsWith("string-array|") -> {
                            offsets += outSize
                            val parts = body.split(',')
                            payloadOut.uvar((parts.size shl 2) or 2)
                            for (part in parts) {
                                val bytes = decoder.decode(part)
                                payloadOut.uvar(bytes.size)
                                payloadOut.write(bytes)
                            }
                        }
                    }
                }
                outSize += compacted.toByteArray(Charsets.UTF_8).size
                if (nl == raw.size) break
                outSize += 1
                pos = nl + 1
            }
            return offsets.toIntArray() to payloadOut.toByteArray()
        }

        val (zhOffsets, zhPayloads) = parseCvr(findCvr("values"))
        val (enOffsets, enPayloads) = parseCvr(findCvr("values-en"))

        val out = BinOut()
        fun writeOffsets(arr: IntArray) {
            out.uvar(arr.size)
            var prev = 0
            for (v in arr) {
                out.uvar(v - prev)
                prev = v
            }
        }
        writeOffsets(zhOffsets)
        writeOffsets(enOffsets)
        out.write(zhPayloads)
        out.write(enPayloads)

        val rawBytes = out.toByteArray()
        val dir = outputDir.get().asFile
        dir.mkdirs()
        val target = File(dir, "here-strings.bin")
        val options = org.tukaani.xz.LZMA2Options(9).apply {
            dictSize = maxOf(4096, Integer.highestOneBit((rawBytes.size - 1).coerceAtLeast(1)) shl 1)
        }
        target.outputStream().buffered().use { fileOut ->
            org.tukaani.xz.LZMAOutputStream(fileOut, options, rawBytes.size.toLong()).use { lzma ->
                lzma.write(rawBytes)
            }
        }
    }
}

val packAndroidStrings = tasks.register<PackAndroidStringsTask>("packAndroidStrings") {
    val sharedProject = project(":shared")
    dependsOn(":shared:prepareComposeResourcesTaskForCommonMain")
    preparedResources.from(
        sharedProject.layout.buildDirectory.dir("generated/compose/resourceGenerator/preparedResources/commonMain/composeResources"),
    )
    outputDir.set(layout.buildDirectory.dir("generated/packedStrings"))
}

tasks.matching { "JavaRes" in it.name || (it.name.startsWith("process") && it.name.endsWith("JavaRes")) }.configureEach {
    dependsOn(rootProject.tasks.named("packSharedResources"))
    dependsOn(packAndroidStrings)
}

tasks.withType<Test>().configureEach {
    dependsOn(rootProject.tasks.named("packSharedResources"))
    dependsOn(packAndroidStrings)
}

// `here-strings.bin` replaces Here's `.cvr` Base64 string assets on Android; keep `files/` (such as
// bundled map styles `positron.json` and `dark.json`) and MapLibre's `.cvr` assets intact.
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach {
    inputs.property("herePackedStringsRevision", 2)
    doLast {
        for (dir in outputs.files.files) {
            File(dir, "composeResources/cc.hyoban.moments.res/values").deleteRecursively()
            File(dir, "composeResources/cc.hyoban.moments.res/values-en").deleteRecursively()
        }
    }
}

interface HereBytecodeParams : InstrumentationParameters {
    @get:Input
    val revision: Property<Int>
}

abstract class HereBytecodeVisitorFactory : AsmClassVisitorFactory<HereBytecodeParams> {
    override fun createClassVisitor(classContext: ClassContext, nextClassVisitor: ClassVisitor): ClassVisitor {
        val api = instrumentationContext.apiVersion.get()
        val className = classContext.currentClassData.className
        if (className == STRING_UTILS_CLASS) {
            return object : ClassVisitor(api, nextClassVisitor) {
                override fun visitMethod(
                    access: Int,
                    name: String?,
                    descriptor: String?,
                    signature: String?,
                    exceptions: Array<out String>?,
                ): MethodVisitor {
                    val mv = super.visitMethod(access, name, descriptor, signature, exceptions)
                    if (name == "getStringItem" && descriptor == GET_STRING_ITEM_DESC) {
                        return object : MethodVisitor(api, mv) {
                            override fun visitCode() {
                                super.visitCode()
                                val fallThrough = Label()
                                super.visitVarInsn(Opcodes.ALOAD, 0)
                                super.visitMethodInsn(
                                    Opcodes.INVOKESTATIC,
                                    "cc/hyoban/moments/res/AndroidPackedStrings",
                                    "getOrNull",
                                    "(Lorg/jetbrains/compose/resources/ResourceItem;)Lorg/jetbrains/compose/resources/StringItem;",
                                    false,
                                )
                                super.visitInsn(Opcodes.DUP)
                                super.visitJumpInsn(Opcodes.IFNULL, fallThrough)
                                super.visitInsn(Opcodes.ARETURN)
                                super.visitLabel(fallThrough)
                                super.visitInsn(Opcodes.POP)
                            }
                        }
                    }
                    return mv
                }
            }
        }

        val simpleName = className.substringAfterLast('.').substringAfterLast('$')
        val expectedPrefix = "$simpleName("
        return object : ClassVisitor(api, nextClassVisitor) {
            private var eligible = false

            override fun visit(
                version: Int,
                access: Int,
                name: String?,
                signature: String?,
                superName: String?,
                interfaces: Array<out String>?,
            ) {
                val blockedFlags = Opcodes.ACC_INTERFACE or Opcodes.ACC_ENUM or Opcodes.ACC_ANNOTATION
                eligible = superName == "java/lang/Object" &&
                    (access and blockedFlags) == 0 &&
                    interfaces.orEmpty().none { it == "java/lang/CharSequence" }
                super.visit(version, access, name, signature, superName, interfaces)
            }

            override fun visitAnnotation(descriptor: String?, visible: Boolean): AnnotationVisitor? {
                if (descriptor == "Lkotlinx/serialization/Serializable;" || descriptor == "Lkotlin/jvm/JvmInline;") {
                    eligible = false
                }
                return super.visitAnnotation(descriptor, visible)
            }

            override fun visitMethod(
                access: Int,
                name: String?,
                descriptor: String?,
                signature: String?,
                exceptions: Array<out String>?,
            ): MethodVisitor? {
                val flags = Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_ABSTRACT or Opcodes.ACC_NATIVE
                if (eligible && (access and flags) == Opcodes.ACC_PUBLIC && name == "toString" && descriptor == "()Ljava/lang/String;") {
                    val parent = cv
                    return object : MethodNode(api, access, name, descriptor, signature, exceptions) {
                        override fun visitEnd() {
                            super.visitEnd()
                            var syntheticDataToString = false
                            var sawLdc = false
                            var insn = instructions.first
                            while (insn != null) {
                                if (insn is InvokeDynamicInsnNode && insn.name == "makeConcatWithConstants") {
                                    val recipe = insn.bsmArgs?.firstOrNull()
                                    if (recipe is String && recipe.startsWith(expectedPrefix)) {
                                        syntheticDataToString = true
                                        break
                                    }
                                } else if (!sawLdc && insn is LdcInsnNode) {
                                    sawLdc = true
                                    val cst = insn.cst
                                    if (cst is String && cst.startsWith(expectedPrefix)) {
                                        syntheticDataToString = true
                                        break
                                    }
                                }
                                insn = insn.next
                            }
                            if (!syntheticDataToString && parent != null) {
                                accept(parent)
                            }
                        }
                    }
                }
                return super.visitMethod(access, name, descriptor, signature, exceptions)
            }
        }
    }

    override fun isInstrumentable(classData: ClassData): Boolean {
        val name = classData.className
        if (name == STRING_UTILS_CLASS) return true
        if (name == "cc.hyoban.moments.data.local.PhotoRef") return false
        if (name.startsWith("org.maplibre.compose.expressions.")) return false
        return ALLOWED_PREFIXES.any(name::startsWith)
    }

    companion object {
        private const val STRING_UTILS_CLASS = "org.jetbrains.compose.resources.StringResourcesUtilsKt"
        private const val GET_STRING_ITEM_DESC =
            "(Lorg/jetbrains/compose/resources/ResourceItem;Lorg/jetbrains/compose/resources/ResourceReader;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;"
        private val ALLOWED_PREFIXES = listOf(
            "cc.hyoban.moments.",
            "androidx.compose.",
            "org.jetbrains.compose.",
            "org.maplibre.nativeffi.",
            "org.maplibre.compose.",
            "me.saket.telephoto.",
            "dev.chrisbanes.haze.",
            "sh.calvin.reorderable.",
            "com.kyant.capsule.",
            "coil3.",
        )
    }
}

androidComponents {
    onVariants { variant ->
        variant.instrumentation.transformClassesWith(
            HereBytecodeVisitorFactory::class.java,
            InstrumentationScope.ALL,
        ) { params ->
            params.revision.set(2)
        }
        variant.instrumentation.setAsmFramesComputationMode(
            FramesComputationMode.COMPUTE_FRAMES_FOR_INSTRUMENTED_METHODS,
        )
    }
}

// Re-encode DEFLATED entries in the release APK with Google Zopfli (`--i15`, standard RFC 1951
// Deflate method 8 — zero runtime decompression cost after install), preserve 4-byte alignment on
// STORED entries, and re-sign with APK Signature Scheme v3.
object ZopfliApkRepacker {
    private class RawEntry(val name: String, val method: Int, val raw: ByteArray)
    private class EncodedEntry(
        val nameBytes: ByteArray,
        val flags: Int,
        val method: Int,
        val crc: Int,
        val rawSize: Int,
        val payload: ByteArray,
    )

    private fun deflateBest(raw: ByteArray): ByteArray {
        val def = Deflater(Deflater.BEST_COMPRESSION, true)
        def.setInput(raw)
        def.finish()
        val out = ByteArrayOutputStream(raw.size)
        val buf = ByteArray(16384)
        while (!def.finished()) {
            val n = def.deflate(buf)
            if (n > 0) out.write(buf, 0, n)
        }
        def.end()
        return out.toByteArray()
    }

    private fun verifyInflate(comp: ByteArray, raw: ByteArray) {
        val inf = Inflater(true)
        inf.setInput(comp)
        val check = ByteArray(raw.size)
        var pos = 0
        while (pos < raw.size) {
            val n = inf.inflate(check, pos, raw.size - pos)
            if (n == 0 && inf.finished()) break
            pos += n
        }
        inf.end()
        check(pos == raw.size && check.contentEquals(raw)) { "Zopfli inflate verification failed" }
    }

    fun repackAndSign(
        apk: File,
        storeFileCfg: File?,
        storePassCfg: String?,
        keyAliasCfg: String?,
        keyPassCfg: String?,
        storeTypeCfg: String?,
        minSdkVal: Int,
    ) {
        val zopfliOpts = Options(Options.OutputFormat.DEFLATE, Options.BlockSplitting.FIRST, 15)
        val entries = ArrayList<RawEntry>()
        ZipFile(apk).use { zf ->
            val en = zf.entries()
            while (en.hasMoreElements()) {
                val e = en.nextElement()
                if (e.isDirectory) continue
                val upper = e.name.uppercase()
                if (upper.startsWith("META-INF/") && (
                        upper == "META-INF/MANIFEST.MF" ||
                            upper.endsWith(".SF") ||
                            upper.endsWith(".RSA") ||
                            upper.endsWith(".DSA") ||
                            upper.endsWith(".EC")
                        )
                ) {
                    continue
                }
                entries += RawEntry(e.name, e.method, zf.getInputStream(e).readBytes())
            }
        }

        val tasks = entries.map { entry ->
            Callable {
                val nameBytes = entry.name.toByteArray(Charsets.UTF_8)
                val hasNonAscii = nameBytes.any { (it.toInt() and 0x80) != 0 }
                val flags = if (hasNonAscii) 0x0800 else 0
                val crc = CRC32().apply { update(entry.raw) }.value.toInt()
                if (entry.method == ZipEntry.STORED || entry.raw.isEmpty()) {
                    EncodedEntry(nameBytes, flags, ZipEntry.STORED, crc, entry.raw.size, entry.raw)
                } else {
                    val zopOut = ByteArrayOutputStream(entry.raw.size / 2 + 64)
                    Zopfli(1_000_000).compress(zopfliOpts, entry.raw, zopOut)
                    val zopBytes = zopOut.toByteArray()
                    val zlibBytes = deflateBest(entry.raw)
                    val chosen = if (zopBytes.size <= zlibBytes.size) zopBytes else zlibBytes
                    verifyInflate(chosen, entry.raw)
                    EncodedEntry(nameBytes, flags, ZipEntry.DEFLATED, crc, entry.raw.size, chosen)
                }
            }
        }
        val encoded = ForkJoinPool.commonPool().invokeAll(tasks).map { it.get() }

        val unsignedFile = File(apk.parentFile, "${apk.nameWithoutExtension}-zopfli-unsigned.apk")
        BufferedOutputStream(unsignedFile.outputStream(), 65536).use { out ->
            var offset = 0
            val localOffsets = IntArray(encoded.size)
            val hdr = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)

            fun writeBuf(len: Int) {
                out.write(hdr.array(), 0, len)
                offset += len
            }

            for ((i, e) in encoded.withIndex()) {
                localOffsets[i] = offset
                val dataStart = offset + 30 + e.nameBytes.size
                val pad = if (e.method == ZipEntry.STORED) ((4 - (dataStart % 4)) % 4) else 0
                val verNeeded = if (e.method == ZipEntry.DEFLATED) 20 else 10
                hdr.clear()
                hdr.putInt(0x04034b50)
                hdr.putShort(verNeeded.toShort())
                hdr.putShort(e.flags.toShort())
                hdr.putShort(e.method.toShort())
                hdr.putShort(0x0821.toShort())
                hdr.putShort(0x0221.toShort())
                hdr.putInt(e.crc)
                hdr.putInt(e.payload.size)
                hdr.putInt(e.rawSize)
                hdr.putShort(e.nameBytes.size.toShort())
                hdr.putShort(pad.toShort())
                writeBuf(30)
                out.write(e.nameBytes)
                offset += e.nameBytes.size
                if (pad > 0) {
                    out.write(ByteArray(pad))
                    offset += pad
                }
                out.write(e.payload)
                offset += e.payload.size
            }

            val cdStart = offset
            for ((i, e) in encoded.withIndex()) {
                val verNeeded = if (e.method == ZipEntry.DEFLATED) 20 else 10
                hdr.clear()
                hdr.putInt(0x02014b50)
                hdr.putShort(20)
                hdr.putShort(verNeeded.toShort())
                hdr.putShort(e.flags.toShort())
                hdr.putShort(e.method.toShort())
                hdr.putShort(0x0821.toShort())
                hdr.putShort(0x0221.toShort())
                hdr.putInt(e.crc)
                hdr.putInt(e.payload.size)
                hdr.putInt(e.rawSize)
                hdr.putShort(e.nameBytes.size.toShort())
                hdr.putShort(0)
                hdr.putShort(0)
                hdr.putShort(0)
                hdr.putShort(0)
                hdr.putInt(0)
                hdr.putInt(localOffsets[i])
                writeBuf(46)
                out.write(e.nameBytes)
                offset += e.nameBytes.size
            }
            val cdSize = offset - cdStart
            hdr.clear()
            hdr.putInt(0x06054b50)
            hdr.putShort(0)
            hdr.putShort(0)
            hdr.putShort(encoded.size.toShort())
            hdr.putShort(encoded.size.toShort())
            hdr.putInt(cdSize)
            hdr.putInt(cdStart)
            hdr.putShort(0)
            writeBuf(22)
        }

        val resolvedStore = storeFileCfg ?: File(System.getProperty("user.home"), ".android/debug.keystore")
        val resolvedStorePass = (storePassCfg ?: "android").toCharArray()
        val resolvedAlias = keyAliasCfg ?: "androiddebugkey"
        val resolvedKeyPass = (keyPassCfg ?: storePassCfg ?: "android").toCharArray()
        val ks = KeyStore.getInstance(storeTypeCfg ?: KeyStore.getDefaultType())
        resolvedStore.inputStream().use { ks.load(it, resolvedStorePass) }
        val privateKey = ks.getKey(resolvedAlias, resolvedKeyPass) as PrivateKey
        val certs = ks.getCertificateChain(resolvedAlias).map { it as X509Certificate }
        val signerConfig = ApkSigner.SignerConfig.Builder(resolvedAlias, privateKey, certs).build()
        val signedTmp = File(apk.parentFile, "${apk.nameWithoutExtension}-zopfli-signed.apk")
        ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(unsignedFile)
            .setOutputApk(signedTmp)
            .setMinSdkVersion(minSdkVal)
            .setV1SigningEnabled(false)
            .setV2SigningEnabled(false)
            .setV3SigningEnabled(true)
            .setV4SigningEnabled(false)
            .setAlignmentPreserved(true)
            .build()
            .sign()
        unsignedFile.delete()
        signedTmp.copyTo(apk, overwrite = true)
        signedTmp.delete()
    }
}

run {
    val activeSigning = android.buildTypes.getByName("release").signingConfig!!
    val storeFileCfg = activeSigning.storeFile
    val storePassCfg = activeSigning.storePassword
    val keyAliasCfg = activeSigning.keyAlias
    val keyPassCfg = activeSigning.keyPassword
    val storeTypeCfg = activeSigning.storeType
    val minSdkVal = libs.versions.android.minSdk.get().toInt()

    tasks.matching { it.name == "packageRelease" }.configureEach {
        doLast {
            val apkFiles = outputs.files.files
                .flatMap { root ->
                    if (root.isDirectory) root.walkTopDown().filter { it.isFile && it.extension == "apk" }.toList()
                    else if (root.isFile && root.extension == "apk") listOf(root)
                    else emptyList()
                }
            for (apk in apkFiles) {
                ZopfliApkRepacker.repackAndSign(
                    apk = apk,
                    storeFileCfg = storeFileCfg,
                    storePassCfg = storePassCfg,
                    keyAliasCfg = keyAliasCfg,
                    keyPassCfg = keyPassCfg,
                    storeTypeCfg = storeTypeCfg,
                    minSdkVal = minSdkVal,
                )
            }
        }
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile>().configureEach {
    compilerOptions {
        freeCompilerArgs.addAll(
            "-Xno-param-assertions",
            "-Xno-call-assertions",
            "-Xno-receiver-assertions",
        )
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.play.services.location)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.coil.video)
    implementation(libs.kotlinx.coroutines.android)
    runtimeOnly(libs.maplibre.compose.runtime.opengl.android)
    // A picked photo's original read in tiles as it is zoomed, through Coil.
    implementation(libs.telephoto.zoomable.image.coil3)
    implementation(libs.capsule)
    implementation(libs.exifinterface)
    implementation(libs.zip4j)
    implementation(libs.sqlite.framework)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.sqlite.bundled.jvm)
}
