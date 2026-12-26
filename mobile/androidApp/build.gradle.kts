// SPDX-License-Identifier: AGPL-3.0-or-later

plugins {
    alias(androidx.plugins.android.application)
    alias(androidx.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// One version for the server, the website and the app (the repo's gradle.properties). CI passes
// -PversionCode (rising with every build), the commit and, for a release, -PversionName (the tag);
// a local build is versionCode 1 and has no commit.
val anvilfitVersion = providers.fileContents(rootProject.layout.projectDirectory.file("../gradle.properties")).asText
    .map { t -> t.lineSequence().first { it.startsWith("anvilfitVersion=") }.substringAfter('=').trim() }
val buildCommit = (providers.gradleProperty("commit").orElse(providers.environmentVariable("GITHUB_SHA"))).orElse("")
    .map { c -> c.trim().lowercase().takeIf { it.matches(Regex("[0-9a-f]{7,40}")) }?.take(12).orEmpty() }

// Release signing, only when a keystore is given (the release workflow decodes it from secrets).
val releaseKeystore = providers.environmentVariable("ANVILFIT_KEYSTORE")

android {
    namespace = "app.anvilfit.android"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.anvilfit.android"
        // Health Connect is part of Android from 14 (API 34), including on GrapheneOS.
        minSdk = 34
        targetSdk = 36
        versionCode = providers.gradleProperty("versionCode").map(String::toInt).getOrElse(1)
        versionName = providers.gradleProperty("versionName").orElse(anvilfitVersion).get()
        buildConfigField("String", "COMMIT", "\"${buildCommit.get()}\"")
    }

    signingConfigs {
        if (releaseKeystore.isPresent) create("release") {
            storeFile = file(releaseKeystore.get())
            storePassword = providers.environmentVariable("ANVILFIT_KEYSTORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("ANVILFIT_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("ANVILFIT_KEY_PASSWORD").orElse(providers.environmentVariable("ANVILFIT_KEYSTORE_PASSWORD")).get()
        }
    }

    buildTypes {
        debug {
            // Settings → System → Languages → "English (XA)" shows [Ŝţŕéţçĥéð] text: anything still
            // hard-coded stands out, and so does a layout that can't take longer words.
            isPseudoLocalesEnabled = true
        }
        release {
            // R8 drops the unused parts of Compose and the icon set (debug builds are ~70 MB).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    // Lists the app's languages for Android's per-app language setting (from the values-* folders).
    androidResources { generateLocaleConfig = true }
    packaging {
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        optIn.add("kotlin.time.ExperimentalTime")
        // Mindfulness sessions: experimental in Health Connect 1.1; read only where the phone has the feature.
        optIn.add("androidx.health.connect.client.feature.ExperimentalMindfulnessSessionApi")
    }
}

dependencies {
    constraints {
        // Health Connect and coroutines-guava pull Guava 32.0.0 (GHSA-xxph-c9ww-hj94); the app never
        // deserializes untrusted Java objects, but the fixed release costs nothing.
        implementation("com.google.guava:guava:33.8.0-android") { because("GHSA-xxph-c9ww-hj94") }
    }
    implementation(project(":core"))
    implementation(androidx.core.ktx)
    implementation(androidx.activity.compose)
    implementation(platform(androidx.compose.bom))
    implementation(androidx.compose.ui)
    implementation(androidx.compose.ui.tooling.preview)
    implementation(androidx.compose.material3)
    implementation(androidx.compose.material.icons)
    implementation(androidx.lifecycle.runtime.compose)
    implementation(androidx.lifecycle.viewmodel.compose)
    implementation(androidx.work.runtime)
    implementation(androidx.health.connect)
    implementation(androidx.coroutines.android)
    implementation(androidx.unifiedpush.connector)
    implementation(androidx.camera.camera2)
    implementation(androidx.camera.lifecycle)
    implementation(androidx.camera.view)
    implementation(androidx.zxing.core)
    debugImplementation(androidx.compose.ui.tooling)

    testImplementation(androidx.junit4)
    testImplementation(kotlin("test-junit"))
}
