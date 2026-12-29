// SPDX-License-Identifier: AGPL-3.0-or-later
package app.anvilfit.core.model

/** Where an entry came from, in words: common Health Connect apps by package (or package prefix), like the website's. */
object Origins {
    private val APPS = listOf(
        "app.anvilfit.android" to "AnvilFit (phone)", "de.dennisguse.opentracks" to "OpenTracks", "nodomain.freeyourgadget.gadgetbridge" to "Gadgetbridge",
        "com.google.android.apps.fitness" to "Google Fit", "com.google.android.apps.healthdata" to "Health Connect",
        "com.sec.android.app.shealth" to "Samsung Health", "com.samsung.android.wear.shealth" to "Samsung Health", "com.fitbit.FitbitMobile" to "Fitbit",
        "com.garmin.android.apps.connectmobile" to "Garmin Connect", "com.ouraring.oura" to "Oura", "com.withings.wiscale2" to "Withings",
        "com.strava" to "Strava", "fi.polar.polarflow" to "Polar Flow", "com.huawei.health" to "Huawei Health", "com.mi.health" to "Mi Fitness",
        "com.xiaomi.wearable" to "Mi Fitness", "com.zepp" to "Zepp", "com.myfitnesspal.android" to "MyFitnessPal", "com.whoop.android" to "WHOOP",
        "com.suunto" to "Suunto", "com.coros" to "COROS", "com.urbandroid.sleep" to "Sleep as Android", "com.health.openscale" to "openScale",
        // The demo server's made-up apps (FakeDataGenerator).
        "example.fake.runner" to "Demo run tracker", "example.fake.watch" to "Demo watch", "example.fake.scale" to "Demo scale", "example.fake.food" to "Demo food diary", "example.fake.drinks" to "Demo water tracker", "example.fake.classes" to "Demo gym classes", "example.fake.phone" to "Demo phone",
    )

    /** The app's name for a known package, else null. AnvilFit itself and file imports are for the caller to word. */
    fun appName(origin: String): String? = APPS.firstOrNull { (p) -> origin == p || origin.startsWith("$p.") }?.second
}
