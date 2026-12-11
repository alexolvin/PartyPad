# PartyPad

**Languages:** English | [Русский](README.ru.md)

<p align="left">
  <img alt="License" src="https://img.shields.io/badge/license-GPL--3.0-blue.svg">
</p>

PartyPad is a fully offline Android soundboard: a grid of customizable sound tiles — ambience, music, and jingles you trigger with a single tap and arrange around photos, colors, and names.

## Features

- **Grid of sound tiles** — tap a tile to play its sound, long-press to edit it.
- **Your audio** — bundled demo sets plus your own FLAC, MP3, WAV and other files from device memory and SD card (SAF).
- **Tile editor** — pick a photo with crop, pan and zoom; choose one of 8 background colors; rename the tile.
- **Grid resize without data loss** — shrinking the grid moves tiles that hold data to free positions inside the new window in one transaction; enlarging never loses anything.
- **Backup** — export and import the entire grid as a single `.ppad` archive.
- **Appearance** — dark and light themes, 8 main-screen background colors.
- **11 languages** — English, Russian, Ukrainian, Czech, Polish, German, French, Spanish, Italian, Turkish, Brazilian Portuguese.
- **Private by design** — no accounts, no ads, no network permission; all data stays on the device.
- **Feedback** — a built-in composer ("Suggest an improvement!") that pre-fills version, Android version, device model and language.

## Requirements

- **Runtime:** Android 10+ (API 29).
- **Build:** JDK 21, Android SDK with platform `android-37.x` (compileSdk 37), Gradle via the wrapper.
- **Optional:** a physical device or emulator with ADB for instrumented tests.

## Quick start

    git clone https://github.com/AlexOlvin/PartyPad.git
    cd PartyPad
    ./gradlew assembleDebug
    adb install -r app/build/outputs/apk/debug/app-debug.apk

Point `JAVA_HOME` at JDK 21 (or put `java` on `PATH`) and set the SDK location in `local.properties` (`sdk.dir=...`) or via `ANDROID_HOME`.

## Configuration

| File | Purpose | Example value | Required |
|---|---|---|---|
| `local.properties` | Android SDK location (`sdk.dir`) | `sdk.dir=/path/to/Android/Sdk` | for builds |
| `keystore.properties` | release signing keys | see `keystore.properties.example` | only for release builds |

The real `keystore.properties` never enters the repository; copy `keystore.properties.example` and fill in the placeholders.

## Usage

Build and install a debug build as shown in the Quick start, then open **Party Pad** on the device. The debug build uses a separate application ID (`io.github.alexolvin.partypad.debug`) so it can sit next to a release install. Release builds (`./gradlew assembleRelease`) require the signing configuration above.

## Project structure

    app/                  # Android application (Kotlin, Jetpack Compose, Room)
      src/main/           # application code and resources
      src/test/           # JVM unit tests
      src/androidTest/    # instrumented tests
    docs/                 # technical notes (media pipeline, frame model)
    legal/                # privacy policy (English and Russian)
    gradle/               # version catalog and Gradle wrapper

## Testing

    ./gradlew test                        # JVM unit tests
    ./gradlew connectedDebugAndroidTest   # instrumented tests (device or emulator)

The device-lab tooling used during development (phone broker, release gates, fixture generators) is intentionally not part of the repository.

## Security

The repository contains no secrets or personal data. Report vulnerabilities via [SECURITY.md](SECURITY.md).

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## License

The entire project — source code and the bundled background images alike — is licensed under the GNU General Public License v3.0. See [LICENSE](LICENSE). Provenance of the bundled and third-party material (owner-provided backgrounds, design references) is described in [NOTICE](NOTICE).