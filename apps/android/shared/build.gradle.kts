// What the phone's app and the Mac's share: Kotlin Multiplatform, for Android and the desktop's JVM.
// Code moves here from :app a part at a time; what only a phone has stays there.
plugins {
    id("org.jetbrains.kotlin.multiplatform")
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
}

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
            implementation(libs.gson)
            implementation(libs.reorderable)
            implementation(libs.java.diff.utils)
            implementation(libs.lunar)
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
        // Where China's shifted coordinates apply, the file the phone and the Mac carry in their resources.
        jvmTest.get().resources.srcDir(rootProject.file("app/src/main/resources"))
        // The metro networks a ride is drawn along, the API's own file, carried the same way.
        jvmTest.get().resources.srcDir(rootProject.file("../api/src/metro"))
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
