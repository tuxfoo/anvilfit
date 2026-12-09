// SPDX-License-Identifier: AGPL-3.0-or-later
// The phone apps: a separate build (so the server's build never needs the Android SDK) that shares
// the `core` module and the root version catalog with the server. Android is in androidApp/; an
// iPhone app would sit beside it in iosApp/, sharing core once core becomes Kotlin Multiplatform.

pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
    versionCatalogs {
        create("libs") { from(files("../gradle/libs.versions.toml")) }
        create("androidx") { from(files("gradle/androidx.versions.toml")) }
    }
}

rootProject.name = "anvilfit-mobile"

include(":core")
project(":core").projectDir = file("../core")
include(":androidApp")

// A development tool for testing Health Connect reads (never shipped): see testTracker/README.md.
include(":testTracker")
