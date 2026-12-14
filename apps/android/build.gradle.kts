import groovy.json.JsonSlurper

// The Android app that records Moments, places and trips and exports them for the site.
// Kotlin comes with the Android Gradle plugin (built-in Kotlin); only the compiler plugins
// for Compose and kotlinx.serialization are applied on top.
buildscript {
    dependencies {
        // Built-in Kotlin takes this Kotlin Gradle plugin instead of the one it bundles.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:${libs.versions.kotlin.get()}")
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
subprojects {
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
