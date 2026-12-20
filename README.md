# VoipCallBridge (phone v1.4 / watch v1.2)

[English](#-english) • [Русский](#-русский)

---

## 🇬🇧 English

Two lightweight, standalone Android modules with zero Google Play Services dependencies:
- **`watch`** (`com.custom.voipbridge.watch`, `targetSdk 30`, **v1.2 / versionCode 3**) — RFCOMM server for round-screen smartwatches (**OPPO Watch X3 / OWW261, 466×466, ColorOS Watch / Android 11**). Wakes the display, vibrates continuously, and shows large **Decline / Answer** buttons.
- **`phone`** (`com.custom.voipbridge.phone`, `targetSdk 34`, **v1.4 / versionCode 5**) — `NotificationListenerService` on the smartphone. Tracks incoming VoIP calls (**WhatsApp**, **Microsoft Teams**, **AyuGram / Telegram**, **Instagram**, **Messenger**, **Viber**), caches button `PendingIntent`s, and opens a Bluetooth RFCOMM channel to the watch for the duration of the call — including when the app is swiped away from recents.

> **Important:** On OWW261, third-party APKs work in full **Smart Mode** only (not in Power Save Mode). Voice audio after answering stays on the phone or a connected Bluetooth headset.

### What's New in watch v1.2 (`VoipCallBridge_v6.zip`)

- **Auto-minimize back to the watch face:** `IncomingCallActivity` now runs in its own isolated task (`android:taskAffinity=""`, `android:noHistory="true"`) and closes via `finishAndRemoveTask()` when pressing **Decline** / **Answer** (or when the call ends / times out), instead of returning to `MainActivity`.
- **`phone` module is unchanged** (remains at **v1.4 / versionCode 5**) — reinstalling the phone APK is not required if you already have v1.4.

### Build & Update in Android Studio

1. Extract `VoipCallBridge_v6.zip` to a folder without Cyrillic characters in the path.
2. Open **Android Studio → Open** and select the `VoipCallBridge` folder.
3. Wait for Gradle sync to finish.
4. Go to **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
5. Install **`watch/build/outputs/apk/debug/watch-debug.apk`** over the existing watch app.

---

## 🇷🇺 Русский

Два автономных Android-модуля без Google Play Services и лишних библиотек:
- **`watch`** (`com.custom.voipbridge.watch`, `targetSdk 30`, **v1.2 / versionCode 3**) — лёгкий RFCOMM-сервер для круглых часов **OPPO Watch X3 (OWW261, 466×466, Android 11)**. Будит экран, вибрирует и показывает крупные кнопки **Отклонить / Ответить**.
- **`phone`** (`com.custom.voipbridge.phone`, `targetSdk 34`, **v1.4 / versionCode 5**) — `NotificationListenerService` на смартфоне. Отслеживает входящие VoIP-вызовы (**WhatsApp**, **Microsoft Teams**, **AyuGram / Telegram**, **Instagram**, **Messenger**, **Viber**), хранит `PendingIntent` кнопок и открывает Bluetooth RFCOMM-канал на часы на время звонка — в том числе при смахнутом из недавних окне приложения.

> **Важно:** на OWW261 сторонние APK работают только в полном **Smart Mode** (не в Power Save Mode). Голос после нажатия «Ответить» идёт через телефон или подключённую гарнитуру.

### Что обновлено в watch v1.2 (`VoipCallBridge_v6.zip`)

- **Автоматическое сворачивание на циферблат:** экран входящего вызова `IncomingCallActivity` вынесен в отдельную задачу (`android:taskAffinity=""`, `android:noHistory="true"`) и закрывается через `finishAndRemoveTask()` после нажатия **Отклонить** / **Ответить**, завершения вызова или таймаута — `MainActivity` больше не остаётся открытым поверх циферблата.
- **Модуль `phone` не изменялся** (остаётся на **v1.4 / versionCode 5**) — переустанавливать APK на смартфоне не требуется.

### Сборка и обновление в Android Studio

1. Распакуйте `VoipCallBridge_v6.zip` в папку без кириллицы в пути.
2. Откройте **Android Studio → Open** и выберите папку `VoipCallBridge`.
3. Дождитесь синхронизации Gradle.
4. Нажмите **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
5. Установите **`watch/build/outputs/apk/debug/watch-debug.apk`** поверх текущей версии на часах (фоновые права и разрешения сохраняются).
