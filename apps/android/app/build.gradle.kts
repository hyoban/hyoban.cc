import java.util.Properties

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

    // Packed binary geography and rate tables built by the root project (`cities.bin`,
    // `gcj-area.bin`, `metro-lines.bin`, `ledger-rates.bin`).
    sourceSets["main"].resources.directories.add(
        rootProject.layout.buildDirectory.dir("generated/packedResources").get().asFile.absolutePath,
    )

    buildFeatures {
        aidl = true
        buildConfig = true
        resValues = true
        compose = true
    }
}

tasks.matching { "JavaRes" in it.name }.configureEach {
    dependsOn(rootProject.tasks.named("packSharedResources"))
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
