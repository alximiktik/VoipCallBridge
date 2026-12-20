# VoipCallBridge (phone v1.5 / watch v1.3)

[English](#-english) • [Русский](#-русский)

---

## 🇬🇧 English

Two lightweight, standalone Android modules with zero Google Play Services dependencies:
- **`watch`** (`com.custom.voipbridge.watch`, `targetSdk 30`, **v1.3 / versionCode 4**) — RFCOMM server for round-screen smartwatches (**OPPO Watch X3 / OWW261, 466×466, ColorOS Watch / Android 11**).
- **`phone`** (`com.custom.voipbridge.phone`, `targetSdk 34`, **v1.5 / versionCode 6**) — `NotificationListenerService` on the smartphone (**WhatsApp**, **Microsoft Teams**, **AyuGram / Telegram**, **Instagram**, **Messenger**, **Viber**).

### What's New in phone v1.5 / watch v1.3 (`VoipCallBridge_v7.zip`)

- **Auto-dismiss when answered on the phone:** The phone now polls `AudioManager.mode` (`600 ms`) during active calls and immediately sends `end` to the watch when audio enters `MODE_IN_COMMUNICATION` or `MODE_IN_CALL` (even via a short fallback RFCOMM connection if the original socket already closed).
- **Hang up active calls from the watch:** When a call becomes ongoing (`callType == 2`), the watch closes the ringing screen and shows a quiet ongoing notification (`Active call`) with a **Hang up** button.
- **Same-package call cleanup:** If `callType == 2` arrives with a new `sbn.key`, earlier ringing notifications from the same messenger are automatically cleared.

---

## 🇷🇺 Русский

Два автономных Android-модуля без Google Play Services:
- **`watch`** (`com.custom.voipbridge.watch`, `targetSdk 30`, **v1.3 / versionCode 4**) — лёгкий RFCOMM-сервер для круглых часов **OPPO Watch X3 (OWW261, 466×466, Android 11)**.
- **`phone`** (`com.custom.voipbridge.phone`, `targetSdk 34`, **v1.5 / versionCode 6**) — `NotificationListenerService` на смартфоне (**WhatsApp**, **Microsoft Teams**, **AyuGram / Telegram**, **Instagram**, **Messenger**, **Viber**).

### Что обновлено в phone v1.5 / watch v1.3 (`VoipCallBridge_v7.zip`)

- **Автосброс при ответе на телефоне:** во время входящего вызова телефон проверяет `AudioManager.mode` (каждые `600 мс`) и сразу отправляет `end` на часы при переходе в `MODE_IN_COMMUNICATION` / `MODE_IN_CALL` (с резервным коротким RFCOMM-подключением, если старый сокет уже закрыт).
- **Кнопка «Завершить» (Hang up) для активного разговора:** при переходе вызова в `callType == 2` на часах закрывается экран звонка и появляется тихое уведомление **Active call** с кнопкой **Hang up**.
- **Очистка дублей того же мессенджера:** если `callType == 2` приходит с новым `sbn.key`, старые входящие уведомления этого же пакета закрываются автоматически.

### Обновление в Android Studio

1. Распакуйте `VoipCallBridge_v7.zip` (либо скопируйте только 8 изменённых файлов в ваш Git-репозиторий).
2. Выполните **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
3. Установите оба обновлённых APK поверх текущих:
   - `phone/build/outputs/apk/debug/phone-debug.apk` (**v1.5**)
   - `watch/build/outputs/apk/debug/watch-debug.apk` (**v1.3**)
