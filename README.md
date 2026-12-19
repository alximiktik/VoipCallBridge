# VoipCallBridge (v1.1) — Перехват VoIP-звонков (WhatsApp / Teams / AyuGram) с кнопками на часы

Два автономных Android-модуля без Google Play Services и лишних библиотек:
- **`watch`** (`com.custom.voipbridge.watch`, `targetSdk 30`, v1.1) — лёгкий RFCOMM-сервер для круглых часов **OPPO Watch X3 (OWW261, 466×466, Android 11)**. Будит экран, вибрирует и показывает крупные кнопки **Отклонить / Ответить**.
- **`phone`** (`com.custom.voipbridge.phone`, `targetSdk 34`, v1.1) — `NotificationListenerService` на смартфоне. Отслеживает входящие VoIP-вызовы (включая уведомления без `FLAG_ONGOING_EVENT`, как у AyuGram), хранит `PendingIntent` кнопок и открывает Bluetooth RFCOMM-канал на часы на время звонка.

> **Важно:** на OWW261 сторонние APK работают только в полном Smart Mode (не в Power Save Mode). Голос после нажатия «Ответить» идёт через телефон или подключённую гарнитуру.

---

## Что обновлено в v1.1 (`VoipCallBridge_v2.zip`)

- **Исправлен перехват AyuGram / Telegram:** убрано жёсткое требование `FLAG_ONGOING_EVENT` (AyuGram присылает входящий звонок только с `flags=HIGH_PRIORITY`, `CallStyle`, `callType=1`).
- **Явная фильтрация пропущенных и групповых уведомлений:** `category="missed_call"` и `FLAG_GROUP_SUMMARY` отсекаются и корректно закрывают экран звонка на часах.
- **Диагностика в самом приложении:** отображается статус слушателя (`Слушатель: OK / НЕТ`) и состояние Bluetooth (`BT: ВКЛ / ВЫКЛ / НЕТ ПРАВ`), добавлено логирование `onListenerConnected()` / `onListenerDisconnected()`, автообновление при переключении Bluetooth и лог `SKIP ...` для нестандартных звонковых уведомлений.
- **Повышена надёжность RFCOMM и UI:** проверка активности вызова сразу после `connect()` (чтобы не будить часы, если звонок уже сбросили), авто-rebind `NotificationListenerService` при обрыве, кнопка очистки лога, защита от сброса уведомления нового вызова на часах и синхронизация запуска серверного потока.

---

## 1. Сборка и обновление в Android Studio

1. Распакуйте `VoipCallBridge_v2.zip` в любую папку (желательно без кириллицы в пути).
2. Откройте **Android Studio → Open** и выберите папку `VoipCallBridge`.
3. Дождитесь синхронизации Gradle.
4. Нажмите **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
5. Готовые APK появятся по путям:
   - `phone/build/outputs/apk/debug/phone-debug.apk`
   - `watch/build/outputs/apk/debug/watch-debug.apk`
6. Установите оба APK поверх текущих версий (пакеты `applicationId` не менялись, разрешения и настройки сохранятся).

---

## 2. Настройка на часах (`OWW261`, при первой установке)

Если разрешения уже выданы ранее, достаточно просто обновить `watch-debug.apk`. Для чистой установки выполните в консоли часов (`adb shell`):

```sh
dumpsys deviceidle whitelist +com.custom.voipbridge.watch
cmd appops set com.custom.voipbridge.watch RUN_IN_BACKGROUND allow
cmd appops set com.custom.voipbridge.watch RUN_ANY_IN_BACKGROUND allow
cmd appops set com.custom.voipbridge.watch SYSTEM_ALERT_WINDOW allow
am start-foreground-service -n com.custom.voipbridge.watch/.CallReceiverService
```

---

## 3. Проверка на смартфоне

1. Откройте **VoIP Bridge Phone** — вверху должно быть: `Уведомления: OK | Слушатель: OK | BT: ВКЛ | Батарея: OK` и `Версия 1.1`.
2. Если `Слушатель: НЕТ`, нажмите **1. Доступ к уведомлениям**, выключите и снова включите тумблер **VoIP Call Bridge**.
3. Проверьте, что в списке выбраны ваши часы, и нажмите **«Тест звонка на часы»**.
4. Сделайте реальный звонок в **AyuGram**, **WhatsApp** и **Teams**:
   - Если какой-то мессенджер не распознаётся, в логе появится `Звонок из неизвестного пакета: ...` или `SKIP ...` — пришлите эту строку.
   - Если нажатие `ANSWER` доходит в лог, но окно звонка не поднимается на Android 14+, пришлите текст строки `Ошибка PendingIntent: ...`.
