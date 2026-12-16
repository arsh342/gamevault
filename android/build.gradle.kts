// AGP 9 has built-in Kotlin support (no org.jetbrains.kotlin.android plugin).
// AGP 9.0–9.5 would default to KGP 2.2.10; this pins the Kotlin version from the catalog.
buildscript {
    dependencies {
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.spotless) apply false
}
