plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.spotless)
}

spotless {
    kotlin {
        target("src/**/*.kt")
        // Generated Tokens.kt is produced from design/tokens.json; hand-formatting
        // it would churn on every regen. :core (generated UniFFI bindings) is
        // never configured here — this plugin is applied only in :app — but
        // exclude any core/ paths defensively so no generated binding is checked.
        targetExclude("src/main/kotlin/app/gamevault/ui/theme/Tokens.kt", "**/Tokens.kt", "**/app/gamevault/core/**", "**/core/**")
        // Formatting only: the standard rules below are non-formatting lints that
        // conflict with idiomatic Compose code (PascalCase @Composable functions,
        // wildcard imports, _-prefixed backing fields in ViewModels). Spotless
        // Apply skips writing lint-bearing files and Check fails on them, so
        // they must be disabled here for formatting to be applied at all.
        // function-naming: PascalCase is the Compose convention for @Composable
        // functions (and for DrawScope extensions like SetShapes), so the rule
        // is disabled rather than renaming composables to camelCase.
        ktlint().editorConfigOverride(
            mapOf(
                "ktlint_standard_function-naming" to "disabled",
                "ktlint_standard_backing-property-naming" to "disabled",
                "ktlint_standard_no-wildcard-imports" to "disabled",
                "ktlint_standard_max-line-length" to "disabled",
                "ktlint_standard_property-naming" to "disabled",
                "ktlint_standard_kdoc" to "disabled",
            )
        )
    }
}

android {
    namespace = "app.gamevault"
    // 37.2: required by Compose BOM 2026.12.00 (Compose 1.13 / material3 1.5).
    // Compiling against it doesn't change runtime behaviour; targetSdk stays 36.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        // Must stay: this is the live Play Store listing of the old app.
        applicationId = "com.boltexpo.tictactoe"
        minSdk = 24
        targetSdk = 36
        versionCode = 23
        versionName = "4.0.0"

        // Only the ABIs the Rust core is built for (JNA ships more).
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signing is configured outside the repo (the Play upload key).
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs { useLegacyPackaging = false }
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
        checkDependencies = false
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material3.navigation.suite)
    implementation(libs.haze)
    implementation(libs.oneui.icons)
    debugImplementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
