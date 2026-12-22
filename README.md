# VoipCallBridge (phone v1.8 / watch v1.4)

[English](#-english) • [Русский](#-русский)

---

## 🇬🇧 English

Two lightweight, standalone Android modules with zero Google Play Services dependencies:
- **`phone`** (`com.custom.voipbridge.phone`, `targetSdk 34`, **v1.8 / versionCode 9**) — `NotificationListenerService` on the smartphone (**WhatsApp**, **Microsoft Teams**, **AyuGram / Telegram**, **Instagram**, **Messenger**, **Viber**).
- **`watch`** (`com.custom.voipbridge.watch`, `targetSdk 30`, **v1.4 / versionCode 5**) — RFCOMM server for round-screen smartwatches (**OPPO Watch X3 / OWW261, 466×466, ColorOS Watch / Android 11**).

### What's New in `VoipCallBridge_v10.zip` (phone v1.8 / watch v1.4)

- **Background update notifications (`UpdateCheckJobService`):**
  - Checks `https://raw.githubusercontent.com/alximiktik/VoipCallBridge/master/version.json` every ~12 hours in the background via `JobScheduler` (`NETWORK_TYPE_ANY`, persisted across reboots).
  - Posts a system notification when a newer `phone` or `watch` version is released (deduplicated per `versionCode` so you are notified once per release).
  - Tapping the notification opens `VoIP Bridge Phone` straight to the update dialog where you can download and install the phone APK or push the watch APK over Bluetooth RFCOMM.
- **Safer Android 14+ install prompts & timeouts:**
  - `InstallResultReceiver` now also posts a clickable notification for `STATUS_PENDING_USER_ACTION`, ensuring the install confirmation prompt is reachable even if the app went to the background during download.
  - Added timeouts (`4 s` / `10 s` / `20 s`) when reading Bluetooth OTA responses from the watch, and skipped live watch-version queries while a call is active.
  - Added a `POST_NOTIFICATIONS` permission button (shown on Android 13+ only until granted).
- **Watch module (`v1.4 / versionCode 5`):** includes both **Check Update** over Wi-Fi and Bluetooth RFCOMM OTA receiver (`ota_begin` → `ota_ready` → raw APK stream → `ota_ok`).

### First-Time Watch Permissions (`adb shell`)

```sh
dumpsys deviceidle whitelist +com.custom.voipbridge.watch
cmd appops set com.custom.voipbridge.watch RUN_IN_BACKGROUND allow
cmd appops set com.custom.voipbridge.watch RUN_ANY_IN_BACKGROUND allow
cmd appops set com.custom.voipbridge.watch SYSTEM_ALERT_WINDOW allow
cmd appops set com.custom.voipbridge.watch REQUEST_INSTALL_PACKAGES allow
am start-foreground-service -n com.custom.voipbridge.watch/.CallReceiverService
```

### Build & Publish Releases on GitHub

1. Extract `VoipCallBridge_v10.zip` and open the `VoipCallBridge` folder in **Android Studio → Open**.
2. Wait for Gradle sync, then run **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
3. Install `phone/build/outputs/apk/debug/phone-debug.apk` (**v1.8**) and `watch/build/outputs/apk/debug/watch-debug.apk` (**v1.4**) over your existing apps.
4. Commit and push the project changes (including `version.json`) to the `master` branch on GitHub.
5. Create a GitHub Release (mark **Set as the latest release**) and attach **`phone-debug.apk`** and **`watch-debug.apk`** with those exact filenames.
6. **For future updates:** bump `versionCode` / `versionName` in `build.gradle`, rebuild using the **same signing key**, upload the new APKs to a new Latest Release, and update `version.json`.

---

## 🇷🇺 Русский

Два автономных Android-модуля без Google Play Services:
- **`phone`** (`com.custom.voipbridge.phone`, `targetSdk 34`, **v1.8 / versionCode 9**) — `NotificationListenerService` на смартфоне (**WhatsApp**, **Microsoft Teams**, **AyuGram / Telegram**, **Instagram**, **Messenger**, **Viber**).
- **`watch`** (`com.custom.voipbridge.watch`, `targetSdk 30`, **v1.4 / versionCode 5**) — лёгкий RFCOMM-сервер для круглых часов **OPPO Watch X3 (OWW261, 466×466, Android 11)**.

### Что нового в `VoipCallBridge_v10.zip` (phone v1.8 / watch v1.4)

- **Фоновые уведомления об обновлениях (`UpdateCheckJobService`):**
  - Раз в ~12 часов проверяет `https://raw.githubusercontent.com/alximiktik/VoipCallBridge/master/version.json` в фоне через системный `JobScheduler` (с сохранением после перезагрузки телефона, без лимитов GitHub API).
  - При появлении более новой версии `phone` или `watch` присылает системное уведомление (по одному разу на каждый новый `versionCode`, без спама).
  - По нажатию на уведомление открывается окно проверки с кнопками загрузки и установки **«Обновить телефон»** и **«Обновить часы (BT)»**.
- **Надёжный запуск установщика на Android 14+ и таймауты OTA:**
  - `InstallResultReceiver` дополнительно показывает нажимаемое уведомление при `STATUS_PENDING_USER_ACTION`, чтобы окно **«Обновить приложение?»** не терялось, если пользователь свернул приложение во время загрузки.
  - Добавлены таймауты ответа часов (`4 с` / `10 с` / `20 с`) при проверке версии и передаче APK по Bluetooth, а также защита от опроса версии часов во время активного звонка.
  - На Android 13+ при отсутствии права `POST_NOTIFICATIONS` показывается кнопка **«5. Уведомления об обновлениях»** (после выдачи автоматически скрывается).
- **Модуль часов (`v1.4 / versionCode 5`):** умеет принимать обновления по Bluetooth RFCOMM со смартфона и проверять GitHub напрямую по Wi-Fi (кнопка **Check Update**).

### Настройка прав на часах (один раз через `adb shell`)

Если часы уже были настроены ранее, достаточно добавить разрешение на установку обновлений:

```sh
cmd appops set com.custom.voipbridge.watch REQUEST_INSTALL_PACKAGES allow
```

Для чистой установки:

```sh
dumpsys deviceidle whitelist +com.custom.voipbridge.watch
cmd appops set com.custom.voipbridge.watch RUN_IN_BACKGROUND allow
cmd appops set com.custom.voipbridge.watch RUN_ANY_IN_BACKGROUND allow
cmd appops set com.custom.voipbridge.watch SYSTEM_ALERT_WINDOW allow
cmd appops set com.custom.voipbridge.watch REQUEST_INSTALL_PACKAGES allow
am start-foreground-service -n com.custom.voipbridge.watch/.CallReceiverService
```

### Сборка и публикация на GitHub

1. Распакуйте `VoipCallBridge_v10.zip` (желательно в путь без кириллицы) и откройте папку `VoipCallBridge` через **Android Studio → Open**.
2. Дождитесь синхронизации Gradle и выполните **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
3. Установите оба файла поверх текущих версий:
   - `phone/build/outputs/apk/debug/phone-debug.apk` (**v1.8**)
   - `watch/build/outputs/apk/debug/watch-debug.apk` (**v1.4**)
4. Загрузите изменения и `version.json` в ветку `master` на GitHub.
5. Создайте новый Release (с галочкой **Set as the latest release**) и прикрепите **`phone-debug.apk`** и **`watch-debug.apk`** с точными именами (не переименовывайте файлы).
6. **Для будущих обновлений:** увеличьте `versionCode` и `versionName` в `build.gradle`, пересоберите **тем же ключом подписи** (на том же ПК), выложите новые APK в новый Latest Release и обновите числа/описание в `version.json` (поле `sha256` по желанию можно оставлять пустым `""`).
