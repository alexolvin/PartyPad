# PartyPad — черновики ответов Play Console (§4 STORE1)

Владелец переносит ответы сам; ничего в Play Console не загружено.
Формат: «вопрос анкеты → ответ → обоснование (файл:строка)».
Источник разрешений — смерженный манифест релизной сборки:
`app/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml`
и blame-отчёт `app/build/intermediates/manifest_merge_blame_file/release/processReleaseMainManifest/manifest-merger-blame-release-report.txt`.

| Вопрос анкеты | Ответ | Обоснование |
|---|---|---|
| Data safety: собирает ли приложение данные пользователя? | **Никакие.** Ни учётной записи, ни аналитики: звук, фотографии, имена плиток и настройки хранятся только на устройстве. | В смерженном манифесте релиза нет `INTERNET` и нет прав на сеть, кроме служебных: полный список шести прав (READ_MEDIA_AUDIO, MANAGE_EXTERNAL_STORAGE, READ_EXTERNAL_STORAGE, DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION, ACCESS_NETWORK_STATE, WAKE_LOCK); MANAGE_EXTERNAL_STORAGE снят в REL2 §2 и возвращён в REL3 — без all-files view провайдер One UI отказывает в чтении документов с SD-карты. Хранилище на устройстве: Room — `app/src/main/java/io/github/alexolvin/partypad/ProdAppContainer.kt:25`, настройки — `app/src/main/java/io/github/alexolvin/partypad/data/SettingsDataStore.kt:18`. |
| Data safety: передаёт ли приложение данные? | **Нет.** Единственная сетевая константа в коде — ссылка на политику; письмо разработчику открывается почтовым приложением пользователя, а не сетевым вызовом приложения. | `Tunables.kt:253` (privacyPolicyUrl — константа, не передача); `<queries>` с `mailto` — `app/src/main/AndroidManifest.xml:39–44`; сетевых вызовов в коде нет (см. отчёт STORE1 §1). |
| Data safety: шифрование при передаче? | **Не применимо** — передачи нет; хранение — файловая система устройства (Room / DataStore). | `ProdAppContainer.kt:25`, `SettingsDataStore.kt:18`. |
| Data safety: удаление данных? | Данные живут на устройстве: удаление приложения или файла `.ppad`/БД удаляет всё; экспорт — ручное действие пользователя (SAF), файл остаётся у пользователя. | `ProdAppContainer.kt:25`; экспорт/импорт `.ppad` — действие пользователя в UI. |
| IARC: содержимое пользователя (UGC)? | **Нет** — пользовательские фотографии и имена плиток создаются и остаются только на устройстве: сетка приватная, публикации, шеринга и видимости другим пользователям нет (REL2 §5). | Выбор фото — `app/src/main/java/io/github/alexolvin/partypad/ui/editor/EditorActivity.kt:199` (`PickVisualMedia`); имена плиток — редактор; экспорт `.ppad` — ручное действие пользователя в SAF. |
| IARC: насилие, сексуальный контент, нецензурная речь? | **Нет** ни в одном из языков интерфейса (en, ru и остальные). | Строки интерфейса `app/src/main/res/values*/strings.xml`; рейтинг считает консоль по анкете. |
| IARC / реклама: есть ли реклама? | **Нет.** | `AD_ID` в запрещённых правах — `tools/gates/allowed_permissions.txt:26`; в зависимостях только media3 — `app/build.gradle.kts:229–231`; `billing` в `app/build.gradle.kts` — 0 вхождений. |
| Целевая аудитория? | **13+.** Реклама и покупки отсутствуют, контент — звуковой пульт; ограничение задаётся владельцем. | Как выше: `allowed_permissions.txt:33`, `app/build.gradle.kts:229–231`; вход в приложение — `MainActivity.kt:69`. |
| Доступ к приложению: нужен ли вход / демо-доступ? | **Всё доступно без входа:** сетка и редактор открываются сразу после запуска; учётной записи нет. | `MainActivity.kt:69`, `setContent` без авторизации — `MainActivity.kt:116`. |
| Реклама (поле анкеты)? | **Нет.** | `allowed_permissions.txt:33` (AD_ID запрещён гейтом), `app/build.gradle.kts:229–231`. |

Ожидаемый итог IARC при этих ответах — «Everyone (3+)»; окончательный рейтинг 콘соль вычисляет сама.