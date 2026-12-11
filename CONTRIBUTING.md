# Contributing

Thank you for your interest in improving PartyPad!

## How to build

- JDK 21 and an Android SDK with platform `android-37.x` are required.
- `./gradlew assembleDebug` — debug APK (separate application ID `io.github.alexolvin.partypad.debug`).
- `./gradlew test` — JVM unit tests; `./gradlew connectedDebugAndroidTest` — instrumented tests (device or emulator with ADB).
- Release builds need the signing configuration described in `keystore.properties.example`.

## Code style

- Kotlin official code style (`kotlin.code.style=official` in `gradle.properties`).
- User-facing strings exist in 11 locale files under `app/src/main/res` (plus `values/`); update all of them together so no locale falls behind.

## Pull requests

1. Open an issue first for anything beyond a small fix.
2. Branch from `main`; one logical change per pull request.
3. Keep `README.md` and `README.ru.md` in sync when behavior or setup changes.
4. Do not include secrets, personal data, device logs, or local machine paths.
5. `./gradlew test` must pass before you ask for a review.

## License

By contributing you agree that your contributions are licensed under GPL-3.0.

## По-русски

Спасибо за интерес к PartyPad! Для сборки нужны JDK 21 и Android SDK с платформой
`android-37.x`; `./gradlew assembleDebug` собирает debug-APK, `./gradlew test`
запускает JVM-тесты, `./gradlew connectedDebugAndroidTest` — instrumented-тесты
(нужно устройство или эмулятор с ADB). Стиль кода — официальный стиль Kotlin.
Строки интерфейса есть в 11 файлах локалей под `app/src/main/res` — обновляйте их
все вместе. В pull request не кладите секреты, персональные данные и локальные
пути; `README.md` и `README.ru.md` обновляйте синхронно. Вкладывая изменения,
вы соглашаетесь, что они распространяются по лицензии GPL-3.0.