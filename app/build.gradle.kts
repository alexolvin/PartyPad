import java.io.File
import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.aboutlibraries)
}

// --- Signing: secrets live in ~/.partypad/keystore.properties (mode 600, outside git). ---
// The committed keystore.properties.example documents the expected keys.
val ksFile =
    File(System.getenv("PARTYPAD_KEYSTORE_PROPERTIES") ?: System.getProperty("user.home") + "/.partypad/keystore.properties")
val ksProps = Properties().apply { if (ksFile.exists()) ksFile.inputStream().use { load(it) } }
fun ks(key: String): String = ksProps.getProperty(key) ?: error("Missing '$key' in $ksFile")

android {
    namespace = "io.github.alexolvin.partypad"
    // compileSdk 37: the latest stable Compose BOM / core-ktx require >= 37.1 to
    // compile (recorded in VERSIONS.md). targetSdk stays 36 and minSdk 29 per 4.1/4.5
    // (gate T-P0-6 checks targetSdk/minSdk, not compileSdk).
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.alexolvin.partypad"
        minSdk = 29
        targetSdk = 36
        // Version scheme (Tesla-style): <year>.<major>.<minor>.<patch (if any)>.
        // First release 2026: 2026.1.0; second release 2026.1.1; UX11 import-open fix: 2026.1.2; EQ1 import note: 2026.1.3; CROP1 crop-screen fix: 2026.1.4; SIZE1 size + PGN1–3 pages + PLAY1 pause + EDT1 regulators/EQ reset: 2026.1.5; BG2 disk backgrounds + custom color picker: 2026.1.6; DEL1 delete-tile button: 2026.1.7; REL2 no-manage-storage + privacy URL: 2026.1.8; REL3 SD import on One UI (MANAGE back) + EQ2 seven-band equalizer: 2026.1.9; EQ3 EQ band range ±20 dB: 2026.1.10; REL4 MANAGE back (owner decision, quoted in the gate; REL5 found the quote unreliable) + import diagnostics: 2026.1.11; REL5 MANAGE out, «Открыть в PartyPad» (VIEW/SEND .ppad → existing import): 2026.1.12.
        // versionCode = year*10000 + major*100 + minor (major < 100,
        // minor < 100; minor resets each year per GITHUB_PUBLICATION_STANDARD).
        // The formula covers 3-part versions only; a 4th component (patch) has
        // no slot yet — the build fails instead of silently colliding.
        val ppVersionName = "2026.1.12"
        val ppVersionParts = ppVersionName.split(".").map { it.toInt() }
        require(ppVersionParts.size == 3) {
            "versionCode formula supports <year>.<major>.<minor> only; got $ppVersionName"
        }
        versionCode = ppVersionParts[0] * 10000 + ppVersionParts[1] * 100 + ppVersionParts[2]
        versionName = ppVersionName

        testInstrumentationRunner = "io.github.alexolvin.partypad.PartyPadTestRunner"
        // clearPackageData=false (P1): T-P1-7 needs the persistent app DB to survive
        // across two instrument runs (write -> pb force_stop -> launch -> read). Each
        // test that needs a clean slate calls deleteAll() itself; the in-memory DB in
        // TestAppContainer is already fresh per process, so the other androidTests are
        // unaffected.
        testInstrumentationRunnerArguments["clearPackageData"] = "false"
        // SIZE1: minSdk 29 renders vectors natively; the support-library
        // VectorDrawable impl is dead weight in every APK.
        vectorDrawables { useSupportLibrary = false }
    }

    signingConfigs {
        // Public checkout: the project also configures without a local
        // keystore.properties; debug and preview builds then fall back to the
        // Gradle debug keystore, release builds still require uploadKey.
        if (ksFile.exists()) {
        create("debugKey") {
            storeFile = File(ks("debug.keystore"))
            storePassword = ks("debug.store.password")
            keyAlias = ks("debug.key.alias")
            keyPassword = ks("debug.key.password")
        }
        create("uploadKey") {
            storeFile = File(ks("upload.keystore"))
            storePassword = ks("upload.store.password")
            keyAlias = ks("upload.key.alias")
            keyPassword = ks("upload.key.password")
        }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            isMinifyEnabled = false
            signingConfigs.findByName("debugKey")?.let { signingConfig = it }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("uploadKey")?.let { signingConfig = it }
        }
        // U0 (addendum UX1): owner-preview build — release configuration (R8, no
        // src/debug/ => no PCM capture / PP_EVT), separate applicationId so it
        // installs next to the future Play release without a signature conflict,
        // signed with the debug key. Launcher name comes from app/src/preview/res.
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".preview"
            signingConfigs.findByName("debugKey")?.let { signingConfig = it }
        }
    }

    // UX4 §3.1: the «Диагностика» settings section lives in the shared diag
    // source dir, merged into the debug and preview variants only; release
    // merges neither, so gate G6 confirms its absence there.
    sourceSets {
        getByName("debug") {
            java.srcDir("src/diag/java")
            kotlin.srcDir("src/diag/java")
            res.srcDir("src/diag/res")
            // UX8 §1: the demo photos live in the shared diag assets so the
            // preview build can seed them too (fixtures stay debug-only).
            assets.srcDir("src/diag/assets")
        }
        getByName("preview") {
            java.srcDir("src/diag/java")
            kotlin.srcDir("src/diag/java")
            res.srcDir("src/diag/res")
            assets.srcDir("src/diag/assets")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // 3.4.8: the settings screen shows BuildConfig.VERSION_NAME.
        buildConfig = true
    }

    // 3.4.5: the in-app ru/en switcher changes the locale at runtime (API < 33;
    // 33+ is system-driven). The AAB must NOT split by language, or Play serves
    // the base split without the second locale's resources and the switcher
    // breaks on store installs (lint AppBundleLocaleChanges).
    bundle {
        language {
            enableSplit = false
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            // SIZE1: per-module license texts duplicate the licenses screen's own
            // data (R.raw.aboutlibraries); kotlin/*_builtins serve kotlin-reflect,
            // which the app does not depend on.
            excludes += "META-INF/**/*.LICENSE.txt"
            excludes += "kotlin/**"
        }
        // G4: the release AAB must contain no lib/**/*.so (pure Java/Kotlin => 16 KB
        // page-ready). Two androidx artifacts ship a native lib we never need:
        //   * libandroidx.graphics.path.so   (Compose ui-graphics) — the native Path is
        //     only an optimization; Compose falls back to the pure-Java Path when absent.
        //   * libdatastore_shared_counter.so (DataStore) — loaded only for the
        //     multi-process shared counter; this app is single-process.
        // Stripping them (keeping the AAR classes) is safe and keeps the AAB native-free.
        jniLibs {
            excludes += "**/libandroidx.graphics.path.so"
            excludes += "**/libdatastore_shared_counter.so"
        }
        // SIZE1: legacy packaging keeps classes.dex deflated in the APK (~2×
        // smaller download); the uncompressed-dex mmap benefit matters mostly
        // on API 30+, and Play serves the AAB splits anyway.
        dex {
            useLegacyPackaging = true
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        baseline = file("lint-baseline.xml")
        targetSdk = 36
    }

    // UX10: Robolectric unit tests read the merged variant assets (fixtures/).
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

// Kotlin is built into AGP 9.x; jvmTarget is set here (kept in sync with compileOptions).
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Room schema export (3.7: the schema is exported; migrations tested from v2).
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Align the Kotlin stdlib with AGP 9.5.3's built-in compiler (2.2.10). The newest
// Compose BOM constrains stdlib to 2.4.10, whose metadata the 2.2.10 compiler can't
// read (see VERSIONS.md). force() overrides the BOM constraint.
configurations.all {
    resolutionStrategy {
        force(
            "org.jetbrains.kotlin:kotlin-stdlib:2.2.10",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.2.10",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.2.10",
        )
    }
}

dependencies {
    // Compose (versions pinned by the BOM)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    debugImplementation(libs.compose.ui.tooling)

    // AndroidX core / activity / lifecycle / navigation
    implementation(libs.core.ktx)
    implementation(libs.exifinterface)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.process)
    implementation(libs.lifecycle.runtime.compose)

    // Media3 (ExoPlayer) — player, no native decoders (gate G4).
    // media3-extractor is pure-Java (no .so); the MP3 index-seeking flag (3.5) needs it.
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.common)
    implementation(libs.media3.extractor)

    // Persistence
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    implementation(libs.datastore.preferences)
    ksp(libs.room.compiler)

    // Images, coroutines
    // Open-source licenses screen (3.4.7, P7): M3 UI over the plugin-generated
    // R.raw.aboutlibraries.
    implementation(libs.aboutlibraries.compose.m3)
    implementation(libs.coil.compose)
    implementation(libs.kotlinx.coroutines.android)

    // Unit tests
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // UX10: the import regression suite runs on the host JVM (Robolectric);
    // instrumented runs are not required for UX10.
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("org.robolectric:robolectric:4.14.1")

    // Instrumented tests
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.room.testing)
    debugImplementation(libs.compose.ui.test.manifest)
}
