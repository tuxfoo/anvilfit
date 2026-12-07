// SPDX-License-Identifier: AGPL-3.0-or-later

plugins {
    alias(androidx.plugins.android.application)
    alias(androidx.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.anvilfit.android"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.anvilfit.android"
        // Health Connect is part of Android from 14 (API 34), including on GrapheneOS.
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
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
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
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
