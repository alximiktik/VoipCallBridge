# VoipCallBridge (phone v1.4 / watch v1.1) — Перехват VoIP-звонков на часы

Два автономных Android-модуля без Google Play Services и лишних библиотек:
- **`watch`** (`com.custom.voipbridge.watch`, `targetSdk 30`, **v1.1 / versionCode 2**) — лёгкий RFCOMM-сервер для круглых часов **OPPO Watch X3 (OWW261, 466×466, Android 11)**. Будит экран, вибрирует и показывает крупные кнопки **Отклонить / Ответить**.
- **`phone`** (`com.custom.voipbridge.phone`, `targetSdk 34`, **v1.4 / versionCode 5**) — `NotificationListenerService` на смартфоне. Отслеживает входящие VoIP-вызовы (**WhatsApp**, **Teams**, **AyuGram / Telegram**, **Instagram**, **Messenger**, **Viber**), хранит `PendingIntent` кнопок и открывает Bluetooth RFCOMM-канал на часы на время звонка — в том числе при смахнутом из недавних окне приложения.

> **Важно:** на OWW261 сторонние APK работают только в полном **Smart Mode** (не в Power Save Mode). Голос после нажатия «Ответить» идёт через телефон или подключённую гарнитуру. Модуль `watch` не изменялся и остаётся на версии **1.1** — переустанавливать APK на часах не требуется.

---

## Что обновлено в phone v1.4 (`VoipCallBridge_v5.zip`)

- **Универсальный `TrampolineActivity` для всех мессенджеров** (исправляет `(BAL_BLOCK) result code=3` после смахивания приложения из недавних):
  - любой `PendingIntent` с `isActivity == true` (**AyuGram**, **Telegram**, **WhatsApp**, **Teams**, **Instagram**, **Messenger**, **Viber**) запускается через прозрачный `TrampolineActivity`, а не напрямую из фонового `NotificationListenerService`;
  - `pi.send()` вызывается после `onResume()` + `decorView.post`, когда окно считается видимым, а трамплин закрывается через `850 мс` (`finishAndRemoveTask()`);
  - у `TrampolineActivity` отдельная задача (`taskAffinity=""`, `launchMode="singleInstance"`, `excludeFromRecents="true"`, `noHistory="true"`), поэтому смахивание `MainActivity` на него не влияет;
  - интенты типа `broadcast` и `service` (обычно `DECLINE`) отправляются напрямую с `options = null`.
- **Резервный запуск из фона:** если `TrampolineActivity` не доходит до `onResume()` за `500 мс` или его старт блокируется, срабатывает фолбэк через временное невидимое окно `1×1` (`TYPE_APPLICATION_OVERLAY`, при `Overlay: OK`) с защитой `AtomicBoolean` от двойной отправки.
- **Свежие `PendingIntent` и диагностика в приложении:**
  - повторный поиск актуальных `PendingIntent` из `activeNotifications` работает для всех мессенджеров (сначала по `sbn.key`, затем по пакету);
  - при отсутствии `PI` выводятся детали уведомления (`id`, `cat`, `ct`, `sum`, заголовки кнопок и флаг `pi=true/false`);
  - вместо общей строки `Действие выполнено` логируются `Trampoline запущен`, `pi.send OK`, `onSendFinished (...): code=...` и проверка `+1.5s` с текущим `AudioManager.mode` (`IN_COMM`, `IN_CALL`, `RINGTONE`, `NORMAL`);
  - добавлены статус `Overlay: OK / НЕТ`, кнопка **«4. Поверх других приложений (для фона)»**, **«Копировать лог»** и **«Очистить лог»**.
- **Защита от дубликатов и стабильность в фоне:** повторные обновления того же уведомления после нажатия `ANSWER` / `DECLINE` игнорируются `8 с` (не мешает быстрому перезвону в Telegram/AyuGram); `onTaskRemoved()` не останавливает службу; учтены `RECEIVER_EXPORTED` для Android 13+ и фильтрация `"missed_call"` / пустых `FLAG_GROUP_SUMMARY`.

---

## 1. Сборка и обновление в Android Studio

1. Распакуйте `VoipCallBridge_v5.zip` в любую папку (желательно без кириллицы в пути).
2. Откройте **Android Studio → Open** и выберите папку `VoipCallBridge`.
3. Дождитесь синхронизации Gradle.
4. Нажмите **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
5. Готовые APK появятся по путям:
   - `phone/build/outputs/apk/debug/phone-debug.apk`
   - `watch/build/outputs/apk/debug/watch-debug.apk`
6. Установите **только `phone-debug.apk`** поверх текущей версии (пакет `applicationId` не менялся, настройки и разрешения сохранятся). Обновлять `watch-debug.apk` на часах нужно только при чистой установке.

---

## 2. Настройка на часах (`OWW261`, при первой установке)

Если разрешения уже выданы ранее, этот шаг можно пропустить. Для чистой установки выполните в консоли часов (`adb shell`):

```sh
dumpsys deviceidle whitelist +com.custom.voipbridge.watch
cmd appops set com.custom.voipbridge.watch RUN_IN_BACKGROUND allow
cmd appops set com.custom.voipbridge.watch RUN_ANY_IN_BACKGROUND allow
cmd appops set com.custom.voipbridge.watch SYSTEM_ALERT_WINDOW allow
am start-foreground-service -n com.custom.voipbridge.watch/.CallReceiverService
