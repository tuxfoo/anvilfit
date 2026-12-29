// SPDX-License-Identifier: AGPL-3.0-or-later

import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

plugins {
    kotlin("multiplatform")
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
    jvm()

    if (System.getProperty("os.name").startsWith("Mac")) {
        val framework = XCFramework("AnvilFitCore")
        listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
            target.binaries.framework {
                baseName = "AnvilFitCore"
                isStatic = true
                framework.add(this)
            }
        }
    }

    compilerOptions {
        optIn.add("kotlin.time.ExperimentalTime")
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.datetime)
            api(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            implementation(project.dependencies.platform(libs.junit.bom))
            implementation(libs.junit.jupiter)
            runtimeOnly(libs.junit.launcher)
        }
    }
}

tasks.named<Test>("jvmTest") {
    useJUnitPlatform()
    // Number formatting tests expect English decimal separators.
    systemProperty("user.language", "en")
    systemProperty("user.country", "US")
    // Compare the website's English with the server's insights and calorie breakdowns.
    inputs.file(file("../web/src/i18n/en.json")).withPropertyName("webMessages")
}
