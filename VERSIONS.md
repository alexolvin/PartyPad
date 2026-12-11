# PartyPad — tool & dependency versions (P0, 2026-11-29)

Single registry of every tool and dependency version used to build PartyPad, with the
`maven-metadata.xml` (or repo) provenance each version was read from. The live source
of the library versions is `gradle/libs.versions.toml`; this file records the *versions*
and *where they came from*, per spec 3.x ("версии всех инструментов ... и URL
maven-metadata, откуда взяты ... фиксируются в VERSIONS.md").

## Build toolchain (build host: AlmaLinux 10)

| Tool            | Version                 | Location / provenance |
|-----------------|-------------------------|-----------------------|
| JDK             | OpenJDK 21.0.13.1 (LTS) | `~/.opt/jdk21` (user-space, no sudo) |
| Gradle (wrapper)| 9.9.3                   | `services.gradle.org/distributions/gradle-9.9.3-bin.zip` |
| Android Gradle Plugin | 9.5.3             | `dl.google.com/dl/android/maven2/com/android/tools/build/gradle/maven-metadata.xml` |
| Kotlin          | 2.2.10 (built into AGP 9.5.3) | `repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/maven-metadata.xml` |
| Android SDK     | platforms `android-36`, `android-37.0`, `android-37.0-2`; build-tools `36.0.0`, `36.1.0` | `~/Android/Sdk` (user-space) |
| git             | 2.52.0                  | distro (AlmaLinux 10) |

## Python (fixture generator `tools/fixtures/gen_fixtures.py`)

| Tool    | Version | provenance |
|---------|---------|------------|
| numpy   | 2.5.5   | PyPI |
| Pillow  | 13.0.0  | PyPI |

## Media coders (installed by `tools/setup/root_deps.sh`, EPEL on AlmaLinux 10)

| Binary         | Package         | rpm version            | provenance (EPEL 10) |
|----------------|-----------------|------------------------|----------------------|
| `ffmpeg`       | `ffmpeg-free`   | 7.1.5-2.el10_3         | EPEL 10 repo metadata |
| `flac`         | `flac`          | 1.4.3-6.el10           | EPEL 10 repo metadata |
| `lame`         | `lame`          | 3.100-19.el10          | EPEL 10 repo metadata |
| `heif-convert` | `libheif-tools` | 1.23.7-1.el10_4        | EPEL 10 repo metadata |

The fixture `MANIFEST.json` records the exact coder versions present at generation
time (see `tools/fixtures/MANIFEST.json` → `versions`).

## Android / Jetpack libraries (pinned in `gradle/libs.versions.toml`)

| Library                       | Version  | maven-metadata provenance |
|-------------------------------|----------|---------------------------|
| `composeBom`                  | 2026.09.00 | `dl.google.com/dl/android/maven2/androidx/compose/compose-bom/maven-metadata.xml` |
| `media3` (ExoPlayer)          | 1.11.1   | `dl.google.com/dl/android/maven2/androidx/media3/media3-exoplayer/maven-metadata.xml` |
| `room`                        | 2.8.5    | `dl.google.com/dl/android/maven2/androidx/room/room-runtime/maven-metadata.xml` |
| `datastore`                   | 1.3.0    | `dl.google.com/dl/android/maven2/androidx/datastore/datastore-preferences/maven-metadata.xml` |
| `lifecycle`                   | 2.11.1   | `dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-runtime-ktx/maven-metadata.xml` |
| `navigation`                  | 2.10.2   | `dl.google.com/dl/android/maven2/androidx/navigation/navigation-compose/maven-metadata.xml` |
| `billing`                     | 9.1.0    | `dl.google.com/dl/android/maven2/com/android/billingclient/billing-ktx/maven-metadata.xml` |
| `coil3`                       | 3.6.3    | `repo1.maven.org/maven2/io/coil-kt/coil3/coil-compose/maven-metadata.xml` |
| `activityCompose`             | 1.13.0   | `dl.google.com/dl/android/maven2/androidx/activity/activity-compose/maven-metadata.xml` |
| `coroutines` (kotlinx)        | 1.11.0   | `repo1.maven.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-android/maven-metadata.xml` |
| `coreKtx`                     | 1.19.1   | `dl.google.com/dl/android/maven2/androidx/core/core-ktx/maven-metadata.xml` |
| `junit`                       | 4.13.2   | `repo1.maven.org/maven2/junit/junit/maven-metadata.xml` |

### Test libraries (instrumented)

| Library               | Version | maven-metadata provenance |
|-----------------------|---------|---------------------------|
| `testCore` (test core-ktx) | 1.7.0 | `dl.google.com/dl/android/maven2/androidx/test/core-ktx/maven-metadata.xml` |
| `testRunner`          | 1.7.0   | `dl.google.com/dl/android/maven2/androidx/test/runner/maven-metadata.xml` |
| `testExtJunit`        | 1.3.0   | `dl.google.com/dl/android/maven2/androidx/test/ext/junit/maven-metadata.xml` |
| `espresso`            | 3.7.0   | `dl.google.com/dl/android/maven2/androidx/test/espresso/espresso-core/maven-metadata.xml` |

## SDK / target levels (`app/build.gradle.kts`)

| Property     | Value | Note |
|--------------|-------|------|
| `compileSdk` | 37    | The newest stable Compose BOM (2026.09.00 → foundation/ui 1.12.1) requires `compileSdk >= 37.0` (`minCompileMinorSdk=0`). AGP 9.5.3, given an integer `compileSdk = 37`, compiles against the `android-37.0` platform. The *next* BOM (2026.11.01 → foundation 1.13.0) needs `37.1`, which AGP 9.5.3 does not select for an integer compileSdk, so the BOM is pinned at 2026.09.00. |
| `minSdk`     | 29    | spec 4.1 (Android 10+) |
| `targetSdk`  | 36    | spec 4.5 (gate T-P0-6 checks targetSdk/minSdk, not compileSdk) |
| `versionCode`| 1     | |
| `versionName`| 0.1.0 | debug adds suffix `-debug` |

## Key build decisions (why the pins are what they are)

- **AGP 9.5.3 has built-in Kotlin** — no `org.jetbrains.kotlin.android` plugin; the
  Compose compiler is a Kotlin compiler plugin pinned to the same Kotlin version AGP
  bundles (`2.2.10`).
- **Kotlin stdlib forced to 2.2.10** — the newest Compose BOM constrains stdlib to
  2.4.10, whose metadata the 2.2.10 compiler (bundled with AGP 9.5.3) cannot read;
  `configurations.all { resolutionStrategy { force(...) } }` overrides the BOM constraint.
- **`compileSdk = 37`** (integer) → AGP selects the `android-37.0` platform
  (the `37.2`/`37.1` content was renamed to the `android-37.0` directory in this SDK
  layout); see `~/Android/Sdk/platforms`.
- **G4 (no native libs in the release AAB)** — `packaging.jniLibs.excludes` strips two
  transitive androidx native libs that are never needed here:
  `libandroidx.graphics.path.so` (Compose `ui-graphics`; the pure-Java `Path` fallback
  is used when the native one is absent) and `libdatastore_shared_counter.so`
  (DataStore multi-process counter; this app is single-process). The AAR classes are
  kept; only the `.so` is stripped, so the AAB is native-free and 16 KB page-ready.
- **Media3** is added in its pure-Java form (no native decoders) to keep G4 green.

## App identity

| Variant  | applicationId                          | artifact (build host)                          |
|----------|----------------------------------------|------------------------------------------------|
| debug    | `io.github.alexolvin.partypad.debug`   | `app/build/outputs/apk/debug/app-debug.apk`    |
| release  | `io.github.alexolvin.partypad`         | `app/build/outputs/bundle/release/app-release.aab` (store) / `app/build/outputs/apk/release/app-release.apk` (device) |

