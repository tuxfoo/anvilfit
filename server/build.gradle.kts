// SPDX-License-Identifier: AGPL-3.0-or-later

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        optIn.add("kotlin.time.ExperimentalTime")
    }
}

application {
    mainClass.set("app.anvilfit.server.MainKt")
}

// The version (gradle.properties) as a resource, for GET /api/v1/version. The commit comes from the
// image's ANVILFIT_COMMIT at run time, so a new commit doesn't rebuild anything.
val versionResource = tasks.register("versionResource") {
    val version = providers.gradleProperty("anvilfitVersion")
    val out = layout.buildDirectory.dir("generated/version")
    inputs.property("version", version)
    outputs.dir(out)
    doLast { out.get().file("anvilfit-version.txt").asFile.writeText(version.get()) }
}
sourceSets.main { resources.srcDir(versionResource) }

dependencies {
    implementation(project(":core"))
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.netty)
    // Ktor 3.5.1 brings Netty 4.2.15, which has published advisories (HTTP/2, TLS SNI, pipelining).
    // Newer 4.2.x patches them; drop this once Ktor ships a Netty at least this new.
    implementation(platform("io.netty:netty-bom:4.2.21.Final"))
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.auth)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.server.caching.headers)
    implementation(libs.ktor.server.compression)
    implementation(libs.ktor.server.auto.head.response)
    implementation(libs.ktor.serialization.json)
    implementation(libs.postgresql)
    implementation(libs.hikari)
    implementation(libs.webauthn4j.core)
    implementation(libs.flyway.core)
    implementation(libs.flyway.postgresql)
    implementation(libs.bcrypt)
    implementation(libs.logback)

    testImplementation(libs.webauthn4j.test)
    testImplementation(kotlin("test"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.content.negotiation)
    testImplementation(libs.embedded.postgres)
}

tasks.test {
    useJUnitPlatform()
    // CommunityRulesTest checks the website's and the app's default rules against the server's.
    inputs.file(file("../web/src/i18n/en.json")).withPropertyName("webMessages")
    inputs.file(file("../mobile/androidApp/src/main/res/values/strings.xml")).withPropertyName("appStrings")
}

tasks.register<JavaExec>("runDev") {
    description = "Runs the API with an embedded PostgreSQL, a demo account and the built web app."
    group = "application"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("app.anvilfit.server.DevServerKt")
    workingDir = rootDir
}
