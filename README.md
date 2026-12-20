# VoipCallBridge (phone v1.4 / watch v1.1)

[English](#-english) • [Русский](#-русский)

---

## 🇬🇧 English

Two lightweight, standalone Android modules with zero Google Play Services dependencies:
- **`watch`** (`com.custom.voipbridge.watch`, `targetSdk 30`, **v1.1 / versionCode 2**) — RFCOMM server for round-screen smartwatches (**OPPO Watch X3 / OWW261, 466×466, ColorOS Watch / Android 11**). Wakes the display, vibrates continuously, and shows large **Decline / Answer** buttons.
- **`phone`** (`com.custom.voipbridge.phone`, `targetSdk 34`, **v1.4 / versionCode 5**) — `NotificationListenerService` on the smartphone. Tracks incoming VoIP calls (**WhatsApp**, **Microsoft Teams**, **AyuGram / Telegram**, **Instagram**, **Messenger**, **Viber**), caches button `PendingIntent`s, and opens a Bluetooth RFCOMM channel to the watch for the duration of the call — including when the app is swiped away from recents.

> **Important:** On OWW261, third-party APKs work in full **Smart Mode** only (not in Power Save Mode). Voice audio after answering stays on the phone or a connected Bluetooth headset. The `watch` module is unchanged at **v1.1** — updating the watch APK is not required if it is already installed.

### What's New in phone v1.4 (`VoipCallBridge_v5.zip`)

- **Universal `TrampolineActivity` for all messengers** (fixes `(BAL_BLOCK) result code=3` when the app is swiped away from recents):
  - Any `PendingIntent` with `isActivity == true` (**AyuGram**, **Telegram**, **WhatsApp**, **Teams**, **Instagram**, **Messenger**, **Viber**) is launched via a transparent `TrampolineActivity` instead of directly from the background `NotificationListenerService`.
  - `pi.send()` runs after `onResume()` + `decorView.post`, once the window is considered visible, and the trampoline closes after `850 ms` via `finishAndRemoveTask()`.
  - `TrampolineActivity` runs in an isolated task (`taskAffinity=""`, `launchMode="singleInstance"`, `excludeFromRecents="true"`, `noHistory="true"`), so swiping `MainActivity` away does not affect it.
  - `broadcast` and `service` intents (typically `DECLINE`) are still sent directly with `options = null`.
- **Background launch fallback:** If `TrampolineActivity` does not reach `onResume()` within `500 ms` or fails to start, a fallback uses a temporary invisible `1×1` `TYPE_APPLICATION_OVERLAY` window (when `Overlay: OK`) with an `AtomicBoolean` guard against duplicate execution.
- **Fresh `PendingIntent` lookup & in-app diagnostics:**
  - Re-fetches fresh `PendingIntent`s from `activeNotifications` for any messenger (exact `sbn.key` match first, then same-package call notifications).
  - Logs detailed notification info (`id`, `cat`, `ct`, `sum`, action titles, and `pi=true/false`) when no `PI` is found.
  - Replaces the generic success message with explicit logs: `Trampoline запущен`, `pi.send OK`, `onSendFinished (...): code=...`, and a `+1.5s` check including `AudioManager.mode` (`IN_COMM`, `IN_CALL`, `RINGTONE`, `NORMAL`).
  - Displays `Overlay: OK / НЕТ` status, plus **Display over other apps**, **Copy Log**, and **Clear Log** buttons.
- **Stability & duplicate filtering:** Ignores repeat updates on the same notification for `8 s` after `ANSWER` / `DECLINE` (preventing duplicate rings while still allowing quick callbacks); `onTaskRemoved()` does not stop the listener service; adds `RECEIVER_EXPORTED` for Android 13+ and filters `"missed_call"` and empty `FLAG_GROUP_SUMMARY` notifications.

### 1. Build & Update in Android Studio

1. Extract `VoipCallBridge_v5.zip` to a folder without Cyrillic characters in the path.
2. Open **Android Studio → Open** and select the `VoipCallBridge` folder.
3. Wait for Gradle sync to finish.
4. Go to **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
5. Output APKs:
   - `phone/build/outputs/apk/debug/phone-debug.apk`
   - `watch/build/outputs/apk/debug/watch-debug.apk`
6. Install **`phone-debug.apk`** over the existing version (the `applicationId` is unchanged, so permissions and paired watch settings are kept). Install `watch-debug.apk` only for a fresh watch setup.

### 2. Watch Setup (`OWW261`, first-time install only)

Skip this if permissions were already granted. For a clean install, run in `adb shell`:

```sh
dumpsys deviceidle whitelist +com.custom.voipbridge.watch
cmd appops set com.custom.voipbridge.watch RUN_IN_BACKGROUND allow
cmd appops set com.custom.voipbridge.watch RUN_ANY_IN_BACKGROUND allow
cmd appops set com.custom.voipbridge.watch SYSTEM_ALERT_WINDOW allow
am start-foreground-service -n com.custom.voipbridge.watch/.CallReceiverService
```

### 3. Phone Verification

1. Open **VoIP Bridge Phone** and check the header:
   `Версия 1.4 (watch: 1.1)` and `Уведомления: OK | Слушатель: OK | BT: ВКЛ | Батарея: OK | Overlay: OK`.
2. If the listener shows waiting (`ОЖИДАНИЕ`), open Notification Access and toggle **VoIP Call Bridge** off and back on.
3. If `Overlay` is missing (`НЕТ`), tap button **4** and enable Display over other apps.
4. Confirm your watch is selected in the dropdown and tap **Test call** to verify the connection.
5. Swipe **VoIP Bridge Phone** away from recents and place a test call in **AyuGram / Telegram** and **WhatsApp** (test both **Answer** and **Decline**). If anything fails, tap **Copy Log** and inspect `SKIP`, `PI отсутствует`, `Trampoline`, `onSendFinished`, and `+1.5s`.

---

## 🇷🇺 Русский

Два автономных Android-модуля без Google Play Services и лишних библиотек:
- **`watch`** (`com.custom.voipbridge.watch`, `targetSdk 30`, **v1.1 / versionCode 2**) — лёгкий RFCOMM-сервер для круглых часов **OPPO Watch X3 (OWW261, 466×466, Android 11)**. Будит экран, вибрирует и показывает крупные кнопки **Отклонить / Ответить**.
- **`phone`** (`com.custom.voipbridge.phone`, `targetSdk 34`, **v1.4 / versionCode 5**) — `NotificationListenerService` на смартфоне. Отслеживает входящие VoIP-вызовы (**WhatsApp**, **Teams**, **AyuGram / Telegram**, **Instagram**, **Messenger**, **Viber**), хранит `PendingIntent` кнопок и открывает Bluetooth RFCOMM-канал на часы на время звонка — в том числе при смахнутом из недавних окне приложения.

> **Важно:** на OWW261 сторонние APK работают только в полном **Smart Mode** (не в Power Save Mode). Голос после нажатия «Ответить» идёт через телефон или подключённую гарнитуру. Модуль `watch` не изменялся и остаётся на версии **1.1** — переустанавливать APK на часах не требуется.

### Что обновлено в phone v1.4 (`VoipCallBridge_v5.zip`)

- **Универсальный `TrampolineActivity` для всех мессенджеров** (исправляет `(BAL_BLOCK) result code=3` после смахивания приложения из недавних):
  - любой `PendingIntent` с `isActivity == true` (**AyuGram**, **Telegram**, **WhatsApp**, **Teams**, **Instagram**, **Messenger**, **Viber**) запускается через прозрачный `TrampolineActivity`, а не напрямую из фонового `NotificationListenerService`;
  - `pi.send()` вызывается после `onResume()` + `decorView.post`, когда окно считается видимым, а трамплин закрывается через `850 мс` (`finishAndRemoveTask()`);
  - у `TrampolineActivity` отдельная задача (`taskAffinity=""`, `launchMode="singleInstance"`, `excludeFromRecents="true"`, `noHistory="true"`), поэтому смахивание `MainActivity` на него не влияет;
  - интенты типа `broadcast` и `service` (обычно `DECLINE
