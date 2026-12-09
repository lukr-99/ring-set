import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    kotlin("kapt")
}

// Ring BLE address is NOT stored in the repo. It is resolved at build time from:
//   1. the RING_MAC environment variable, or
//   2. `ring.mac=...` in local.properties (git-ignored),
// falling back to a harmless placeholder so the project still builds without it.
val ringMac: String = run {
    System.getenv("RING_MAC")?.takeIf { it.isNotBlank() }?.let { return@run it }
    val lp = rootProject.file("local.properties")
    if (lp.exists()) {
        val props = Properties().apply { lp.inputStream().use { load(it) } }
        props.getProperty("ring.mac")?.takeIf { it.isNotBlank() }?.let { return@run it }
    }
    "00:00:00:00:00:00"
}

// Release signing is resolved from a gitignored keystore.properties at the repo root
// (storeFile/storePassword/keyAlias/keyPassword). Absent -> release builds are UNSIGNED. Create and
// BACK UP the keystore before distributing — see docs/RELEASING.md.
val keystoreProperties = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val releaseSigningReady = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
    .all { !keystoreProperties.getProperty(it).isNullOrBlank() }

android {
    namespace = "com.krejci.halo"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.krejci.halo"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "2.2"

        buildConfigField("String", "RING_MAC", "\"$ringMac\"")
    }

    signingConfigs {
        create("release") {
            if (releaseSigningReady) {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (releaseSigningReady) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    // Findings that existed when CI was added; only new ones fail lint. Regenerate with
    // `gradlew updateLintBaseline` after fixing old ones.
    lint {
        baseline = file("lint-baseline.xml")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        // JVM unit tests run RingBle against the fake ring; android.util.Log calls become no-ops.
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")

    // Compose
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Charts: custom Compose Canvas (Vico 3.x pulls Compose 1.11 / AGP 8.8+, which is
    // too bleeding-edge for a stable build right now; revisit once we're on AGP 9).

    // Room
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // JVM unit tests (fake-ring sync, bridge frames, packet codec)
    testImplementation("junit:junit:4.13.2")
}
