// SPDX-License-Identifier: AGPL-3.0-or-later
// A development tool, never shipped: a stand-in workout tracker that writes workouts (with GPS routes,
// climb, distance and heart rate) into Health Connect as a separate app, from a JSON file pushed to it.
// AnvilFit then reads them the way it reads Iron, OpenTracks and the like — the only way to test how
// Health Connect hands another app's routes over. See testTracker/README.md.

plugins {
    alias(androidx.plugins.android.application)
}

android {
    namespace = "app.anvilfit.testtracker"
    compileSdk = 37
    defaultConfig {
        applicationId = "app.anvilfit.testtracker"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "dev"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(androidx.health.connect)
    implementation(androidx.coroutines.android)
    implementation(androidx.core.ktx)
}
