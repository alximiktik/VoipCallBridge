package com.custom.voipbridge.phone

import android.Manifest
import android.app.ActivityOptions
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object CallBridgeManager {

    const val TAG = "VoipBridgePhone"
    const val PREFS_NAME = "voip_bridge_prefs"
    const val KEY_WATCH_MAC = "watch_mac"
    val SERVICE_UUID: UUID = UUID.fromString("6f1c9a20-4b3e-4e7f-9b2a-8d1e3c5a7b91")

    private const val ACTION_DEBOUNCE_MS = 8_000L
    private const val RING_DEBOUNCE_MS = 25_000L
    private const val SKIP_LOG_DEBOUNCE_MS = 10_000L
    private const val TRAMPOLINE_TIMEOUT_MS = 500L
    private const val MAX_LOG_LINES = 60

    data class ActiveCall(
        @Volatile var sbnKey: String,
        val pkgName: String,
        val callId: String,
        val appLabel: String,
        val caller: String,
        @Volatile var answerIntent: PendingIntent?,
        @Volatile var declineIntent: PendingIntent?,
        @Volatile var hangupIntent: PendingIntent? = null,
        @Volatile var isOngoing: Boolean = false,
        @Volatile var ongoingSent: Boolean = false,
        @Volatile var audioActiveSeen: Boolean = false,
        @Volatile var normalModeCount: Int = 0,
        @Volatile var lastNotifiedAt: Long = 0L,
        @Volatile var actionSentAt: Long = 0L,
        @Volatile var ended: Boolean = false,
        val isTest: Boolean = false
    )

    data class PendingActionRequest(
        val id: String,
        val pi: PendingIntent,
        val label: String,
        val kind: String,
        val dispatched: AtomicBoolean = AtomicBoolean(false)
    )

    private val callsByKey = ConcurrentHashMap<String, ActiveCall>()
    private val callsById = ConcurrentHashMap<String, ActiveCall>()
    private val pendingActions = ConcurrentHashMap<String, PendingActionRequest>()
    private val lastSkipLogByPkg = ConcurrentHashMap<String, Long>()

    private val connectExecutor = Executors.newSingleThreadExecutor()
    private val writeExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val socketLock = Any()

    @Volatile
    private var activeSocket: BluetoothSocket? = null

    @Volatile
    private var activeCallId: String? = null

    @Volatile
    var isListenerConnected: Boolean = false

    private val audioWatchRunning = AtomicBoolean(false)

    @Volatile
    private var audioWatchCtx: Context? = null

    private const val AUDIO_POLL_MS = 600L
    private const val NORMAL_END_CONFIRM_POLLS = 2

    private val audioWatchRunnable = object : Runnable {
        override fun run() {
            val ctx = audioWatchCtx
            if (ctx == null || callsById.isEmpty()) {
                audioWatchRunning.set(false)
                return
            }
            val mode = audioModeName(ctx)
            val isAudioInCall = mode == "IN_COMM" || mode == "IN_CALL"

            for (call in callsById.values) {
                if (call.isTest || call.ended) continue
                if (isAudioInCall) {
                    call.audioActiveSeen = true
                    call.normalModeCount = 0
                    if (!call.isOngoing) {
                        // Вызов принят (на телефоне или часах) — сразу закрываем экран звонка на часах
                        call.isOngoing = true
                        log("AUTO-END (audio=$mode): ${call.appLabel}")
                        sendCmdToWatch(
                            appCtx = ctx,
                            callId = call.callId,
                            payload = JSONObject()
                                .put("cmd", "end")
                                .put("id", call.callId)
                                .toString() + "\n",
                            closeAfter = false,
                            allowFallback = true
                        )
                    }
                } else if (call.audioActiveSeen && mode == "NORMAL") {
                    call.normalModeCount += 1
                    if (call.normalModeCount >= NORMAL_END_CONFIRM_POLLS) {
                        // Разговор завершился по аудиорежиму (подтверждено 2 опросами подряд)
                        log("AUDIO NORMAL -> END: ${call.appLabel}")
                        endCallByKey(call.sbnKey)
                    }
                } else {
                    call.normalModeCount = 0
                }
            }

            if (callsById.isNotEmpty()) {
                mainHandler.postDelayed(this, AUDIO_POLL_MS)
            } else {
                audioWatchRunning.set(false)
            }
        }
    }

    private fun ensureAudioWatch(appCtx: Context) {
        audioWatchCtx = appCtx.applicationContext
        if (!audioWatchRunning.compareAndSet(false, true)) return
        mainHandler.postDelayed(audioWatchRunnable, AUDIO_POLL_MS)
    }

    private val logLines = ArrayDeque<String>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Volatile
    var onLogUpdated: ((String) -> Unit)? = null

    fun log(msg: String) {
        val line = "${timeFmt.format(Date())}  $msg"
        Log.d(TAG, line)
        val snapshot = synchronized(logLines) {
            logLines.addFirst(line)
            while (logLines.size > MAX_LOG_LINES) logLines.removeLast()
            logLines.joinToString("\n")
        }
        onLogUpdated?.invoke(snapshot)
    }

    fun getLogs(): String = synchronized(logLines) { logLines.joinToString("\n") }

    fun hasActiveCall(): Boolean = callsById.isNotEmpty()

    fun clearLogs() {
        synchronized(logLines) { logLines.clear() }
        onLogUpdated?.invoke("")
    }

    fun getWatchMac(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_WATCH_MAC, null)

    fun saveWatchMac(context: Context, mac: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_WATCH_MAC, mac).apply()
        log("Часы сохранены: $mac")
    }

    private fun describePiShort(pi: PendingIntent?): String {
        if (pi == null) return "none"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            when {
                pi.isActivity -> "act"
                pi.isService -> "svc"
                pi.isBroadcast -> "br"
                else -> "pi"
            }
        } else {
            "pi"
        }
    }

    private fun describePiFull(pi: PendingIntent): String {
        val pkg = try {
            pi.creatorPackage ?: "?"
        } catch (_: Exception) {
            "?"
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            "act=${pi.isActivity} br=${pi.isBroadcast} svc=${pi.isService} pkg=$pkg"
        } else {
            "legacy pkg=$pkg"
        }
    }

    private fun audioModeName(ctx: Context): String {
        return try {
            when (ctx.getSystemService(AudioManager::class.java)?.mode) {
                AudioManager.MODE_IN_COMMUNICATION -> "IN_COMM"
                AudioManager.MODE_IN_CALL -> "IN_CALL"
                AudioManager.MODE_RINGTONE -> "RINGTONE"
                AudioManager.MODE_NORMAL -> "NORMAL"
                else -> "OTHER"
            }
        } catch (_: Exception) {
            "?"
        }
    }

    private fun logSkipRingThrottled(pkgName: String, msg: String) {
        val now = System.currentTimeMillis()
        val prev = lastSkipLogByPkg[pkgName] ?: 0L
        if (now - prev >= SKIP_LOG_DEBOUNCE_MS) {
            lastSkipLogByPkg[pkgName] = now
            log(msg)
        }
    }

    fun handleIncomingCall(
        context: Context,
        sbnKey: String,
        pkgName: String,
        appLabel: String,
        caller: String,
        answerPi: PendingIntent?,
        declinePi: PendingIntent?,
        isTest: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        val audioMode = audioModeName(context)
        val isAudioInCall = audioMode == "IN_COMM" || audioMode == "IN_CALL"
        val hasOngoingSamePkg = !isTest && callsById.values.any {
            !it.isTest && !it.ended && (it.isOngoing || it.audioActiveSeen) && it.pkgName == pkgName
        }

        val existing = callsByKey[sbnKey]
        if (existing != null) {
            if (!existing.isOngoing) {
                if (answerPi != null) existing.answerIntent = answerPi
                if (declinePi != null) existing.declineIntent = declinePi
            } else if (existing.hangupIntent == null && declinePi != null) {
                existing.hangupIntent = declinePi
            }
            // Не отправляем повторный RING, если вызов уже принят или идёт разговор
            if (!isTest && (existing.isOngoing || existing.audioActiveSeen || isAudioInCall)) {
                logSkipRingThrottled(pkgName, "SKIP RING(upd, in call, mode=$audioMode): $appLabel")
                return
            }
            val debounce = if (existing.actionSentAt > 0L) ACTION_DEBOUNCE_MS else RING_DEBOUNCE_MS
            val lastRef = if (existing.actionSentAt > 0L) existing.actionSentAt else existing.lastNotifiedAt
            if (now - lastRef < debounce) return
            if (!isTest && answerPi == null) return

            // Повторный звонок на том же sbnKey после таймаута
            existing.actionSentAt = 0L
            existing.ended = false
            existing.lastNotifiedAt = now
            log(
                "RING(upd): $appLabel — $caller " +
                    "(ans=${describePiShort(existing.answerIntent)}, dec=${describePiShort(existing.declineIntent)})"
            )
            connectAndRing(context.applicationContext, existing)
            return
        }

        // Не поднимаем новый RING для того же пакета, пока уже идёт принятый разговор
        if (!isTest && (hasOngoingSamePkg || (isAudioInCall && answerPi == null))) {
            logSkipRingThrottled(pkgName, "SKIP RING (in call, mode=$audioMode, pkgOngoing=$hasOngoingSamePkg): $appLabel")
            return
        }

        val callId = UUID.randomUUID().toString()
        val call = ActiveCall(
            sbnKey = sbnKey,
            pkgName = pkgName,
            callId = callId,
            appLabel = appLabel,
            caller = caller,
            answerIntent = answerPi,
            declineIntent = declinePi,
            lastNotifiedAt = now,
            isTest = isTest
        )
        callsByKey[sbnKey] = call
        callsById[callId] = call
        log(
            "RING: $appLabel — $caller " +
                "(ans=${describePiShort(answerPi)}, dec=${describePiShort(declinePi)})"
        )
        if (!isTest) ensureAudioWatch(context.applicationContext)
        connectAndRing(context.applicationContext, call)
    }

    fun handleOngoingCall(
        context: Context,
        sbnKey: String,
        pkgName: String,
        appLabel: String,
        caller: String,
        hangupPi: PendingIntent?
    ) {
        val appCtx = context.applicationContext
        // Находим вызов по sbnKey или любому активному вызову того же пакета
        val matching = callsById.values.filter {
            !it.isTest && !it.ended && (it.sbnKey == sbnKey || it.pkgName == pkgName)
        }
        val target = matching.firstOrNull { it.sbnKey == sbnKey } ?: matching.firstOrNull()
        if (target != null) {
            val hadOngoingSent = target.ongoingSent
            val hadHangup = target.hangupIntent != null
            target.isOngoing = true
            if (hangupPi != null) target.hangupIntent = hangupPi
            val hasHangup = target.hangupIntent != null
            // Закрываем возможные дубли того же пакета с другим sbnKey
            for (other in matching) {
                if (other.callId != target.callId) {
                    cleanupCall(other)
                }
            }
            if (target.sbnKey != sbnKey) {
                callsByKey.remove(target.sbnKey)
                target.sbnKey = sbnKey
                callsByKey[sbnKey] = target
            }
            ensureAudioWatch(appCtx)
            if (!hadOngoingSent || (!hadHangup && hasHangup)) {
                target.ongoingSent = true
                log("ONGOING: $appLabel (hangup=${describePiShort(target.hangupIntent)})")
                val payload = JSONObject()
                    .put("cmd", "ongoing")
                    .put("id", target.callId)
                    .put("app", appLabel)
                    .put("caller", caller)
                    .put("canHangup", hasHangup)
                    .toString() + "\n"
                sendCmdToWatch(appCtx, target.callId, payload, closeAfter = false, allowFallback = true)
            }
            return
        }

        // Если входящий звонок не успел зафиксироваться, регистрируем активный разговор сразу
        val callId = UUID.randomUUID().toString()
        val call = ActiveCall(
            sbnKey = sbnKey,
            pkgName = pkgName,
            callId = callId,
            appLabel = appLabel,
            caller = caller,
            answerIntent = null,
            declineIntent = null,
            hangupIntent = hangupPi,
            isOngoing = true,
            ongoingSent = true,
            lastNotifiedAt = System.currentTimeMillis()
        )
        callsByKey[sbnKey] = call
        callsById[callId] = call
        log("ONGOING(new): $appLabel (hangup=${describePiShort(hangupPi)})")
        ensureAudioWatch(appCtx)
        val payload = JSONObject()
            .put("cmd", "ongoing")
            .put("id", callId)
            .put("app", appLabel)
            .put("caller", caller)
            .put("canHangup", hangupPi != null)
            .toString() + "\n"
        sendCmdToWatch(appCtx, callId, payload, closeAfter = false, allowFallback = true)
    }

    fun endCallByKey(sbnKey: String) {
        val call = callsByKey.remove(sbnKey) ?: return
        call.ended = true
        callsById.remove(call.callId)
        log("END: ${call.appLabel}")
        val payload = JSONObject()
            .put("cmd", "end")
            .put("id", call.callId)
            .toString() + "\n"
        sendCmdToWatch(
            appCtx = audioWatchCtx,
            callId = call.callId,
            payload = payload,
            closeAfter = true,
            allowFallback = !call.isTest
        )
    }

    private fun connectAndRing(appCtx: Context, call: ActiveCall) {
        val mac = getWatchMac(appCtx)
        if (mac.isNullOrBlank()) {
            log("Ошибка: не выбраны часы")
            cleanupCall(call)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            appCtx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) {
            log("Ошибка: нет BLUETOOTH_CONNECT")
            cleanupCall(call)
            return
        }

        connectExecutor.execute {
            val pm = appCtx.getSystemService(PowerManager::class.java)
            val wl = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:ring")
            wl?.acquire(20_000L)
            try {
                val adapter = appCtx.getSystemService(BluetoothManager::class.java)?.adapter
                if (adapter == null || !adapter.isEnabled) {
                    log("Bluetooth выключен")
                    cleanupCall(call)
                    return@execute
                }
                val device = adapter.getRemoteDevice(mac)
                var socket: BluetoothSocket? = null
                val delays = longArrayOf(0L, 1_000L, 1_800L)

                for ((attempt, delay) in delays.withIndex()) {
                    if (delay > 0) Thread.sleep(delay)
                    if (!callsById.containsKey(call.callId)) return@execute
                    if (!call.isTest && (call.isOngoing || call.audioActiveSeen ||
                            audioModeName(appCtx) in setOf("IN_COMM", "IN_CALL"))
                    ) {
                        log("Отмена RING до подключения (уже в разговоре): ${call.appLabel}")
                        return@execute
                    }
                    var candidate: BluetoothSocket? = null
                    try {
                        candidate = device.createRfcommSocketToServiceRecord(SERVICE_UUID)
                        candidate.connect()
                        socket = candidate
                        break
                    } catch (e: Exception) {
                        try {
                            candidate?.close()
                        } catch (_: IOException) {
                        }
                        log("Попытка ${attempt + 1} не удалась: ${e.javaClass.simpleName}: ${e.message}")
                    }
                }

                if (socket == null) {
                    log("Не удалось подключиться к часам")
                    cleanupCall(call)
                    return@execute
                }

                if (!callsById.containsKey(call.callId)) {
                    closeSocket(socket)
                    return@execute
                }

                if (!call.isTest && (call.isOngoing || call.audioActiveSeen ||
                        audioModeName(appCtx) in setOf("IN_COMM", "IN_CALL"))
                ) {
                    log("Отмена RING перед отправкой (уже в разговоре): ${call.appLabel}")
                    closeSocket(socket)
                    return@execute
                }

                synchronized(socketLock) {
                    try {
                        activeSocket?.close()
                    } catch (_: IOException) {
                    }
                    activeSocket = socket
                    activeCallId = call.callId
                }

                val payload = JSONObject()
                    .put("cmd", "ring")
                    .put("id", call.callId)
                    .put("app", call.appLabel)
                    .put("caller", call.caller)
                    .toString() + "\n"
                socket.outputStream.write(payload.toByteArray(Charsets.UTF_8))
                socket.outputStream.flush()
                log("Отправлено на часы")

                listenForReply(appCtx, socket, call)
            } catch (e: SecurityException) {
                log("SecurityException: ${e.message}")
                cleanupCall(call)
            } catch (e: Exception) {
                log("Ошибка соединения: ${e.javaClass.simpleName}: ${e.message}")
                cleanupCall(call)
            } finally {
                if (wl?.isHeld == true) wl.release()
            }
        }
    }

    private fun listenForReply(appCtx: Context, socket: BluetoothSocket, call: ActiveCall) {
        try {
            val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                val json = JSONObject(line)
                val cmd = json.optString("cmd")
                val id = json.optString("id")
                val target = callsById[id] ?: call

                when (cmd) {
                    "answer" -> {
                        log("Часы -> ANSWER (${target.appLabel})")
                        if (!target.isTest) {
                            target.actionSentAt = System.currentTimeMillis()
                            target.lastNotifiedAt = target.actionSentAt
                            target.isOngoing = true
                            handleCallAction(appCtx, target, isAnswer = true, isHangup = false)
                            // Оставляем сокет открытым, чтобы передать "ongoing" и принять "hangup"
                            continue
                        } else {
                            cleanupCall(target)
                            break
                        }
                    }

                    "decline" -> {
                        log("Часы -> DECLINE (${target.appLabel})")
                        if (!target.isTest) {
                            target.actionSentAt = System.currentTimeMillis()
                            target.lastNotifiedAt = target.actionSentAt
                            handleCallAction(appCtx, target, isAnswer = false, isHangup = false)
                        } else {
                            cleanupCall(target)
                        }
                        break
                    }

                    "hangup" -> {
                        log("Часы -> HANGUP (${target.appLabel})")
                        if (!target.isTest) {
                            target.actionSentAt = System.currentTimeMillis()
                            handleCallAction(appCtx, target, isAnswer = false, isHangup = true)
                            cleanupCall(target)
                        }
                        break
                    }
                }
            }
        } catch (e: IOException) {
            log("Сокет закрыт: ${e.message}")
        } finally {
            closeSocket(socket)
        }
    }

    private fun handleCallAction(
        appCtx: Context,
        call: ActiveCall,
        isAnswer: Boolean,
        isHangup: Boolean
    ) {
        val pm = appCtx.getSystemService(PowerManager::class.java)
        val wl = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:action")
        wl?.acquire(5_000L)

        val actionName = when {
            isHangup -> "HANGUP"
            isAnswer -> "ANSWER"
            else -> "DECLINE"
        }
        val label = "${call.appLabel} $actionName"

        // Сначала пробуем вытащить свежие PI из activeNotifications для любого мессенджера
        val freshResult = VoipListenerService.fetchFreshActions(call.sbnKey, call.pkgName)
        val cachedPi = when {
            isHangup -> call.hangupIntent ?: call.declineIntent
            isAnswer -> call.answerIntent
            else -> call.declineIntent
        }
        val freshPi = if (isAnswer) freshResult.answerPi else freshResult.declinePi
        val pi = freshPi ?: cachedPi
        val isFresh = freshPi != null

        if (pi == null) {
            log("$label: PI отсутствует (fresh=false, ${freshResult.debugInfo})")
            return
        }

        val kind = describePiFull(pi)
        val overlayOk = Settings.canDrawOverlays(appCtx)
        val isAct = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && pi.isActivity
        log("$label: fresh=$isFresh overlay=$overlayOk ($kind)")

        if (isAct) {
            launchViaTrampoline(appCtx, pi, label, kind, overlayOk)
        } else {
            // broadcast / service (обычно DECLINE) отправляем напрямую без ActivityOptions
            sendPendingIntentDirect(appCtx, pi, label, "PI прямой", kind)
        }

        // Проверяем реальное состояние через 1.5 сек (по конкретному call.callId и AudioManager.mode)
        mainHandler.postDelayed({
            val mode = audioModeName(appCtx)
            val closed = call.ended || !callsById.containsKey(call.callId)
            val stateText = when {
                mode == "IN_COMM" || mode == "IN_CALL" -> "разговор активен ($mode)"
                closed -> "уведомление закрыто (mode=$mode)"
                else -> "вызов ещё активен (mode=$mode)"
            }
            log("$label +1.5s: $stateText")
        }, 1_500L)
    }

    private fun launchViaTrampoline(
        appCtx: Context,
        pi: PendingIntent,
        label: String,
        kind: String,
        overlayOk: Boolean
    ) {
        val reqId = UUID.randomUUID().toString()
        val req = PendingActionRequest(
            id = reqId,
            pi = pi,
            label = label,
            kind = kind
        )
        pendingActions[reqId] = req

        val trampolineIntent = Intent(appCtx, TrampolineActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_NO_ANIMATION
            putExtra(TrampolineActivity.EXTRA_REQ_ID, reqId)
        }

        try {
            appCtx.startActivity(trampolineIntent)
            log("$label: Trampoline запущен")
        } catch (e: Exception) {
            log("$label: старт Trampoline не удался (${e.javaClass.simpleName}: ${e.message})")
            if (req.dispatched.compareAndSet(false, true)) {
                pendingActions.remove(reqId)
                fallbackSendWithOverlay(appCtx, pi, label, kind, overlayOk)
            }
            return
        }

        // Сторож: если OxygenOS тихо подавила старт TrampolineActivity (при смахнутой задаче)
        mainHandler.postDelayed({
            val pending = pendingActions.remove(reqId) ?: return@postDelayed
            if (pending.dispatched.compareAndSet(false, true)) {
                log("$label: Trampoline не дошёл до onResume за ${TRAMPOLINE_TIMEOUT_MS}мс -> резервный запуск")
                fallbackSendWithOverlay(appCtx, pending.pi, pending.label, pending.kind, Settings.canDrawOverlays(appCtx))
            }
        }, TRAMPOLINE_TIMEOUT_MS)
    }

    fun executeTrampolineAction(activityContext: Context, reqId: String) {
        val req = pendingActions.remove(reqId)
        if (req == null) {
            log("Trampoline: запрос $reqId уже обработан")
            return
        }
        if (!req.dispatched.compareAndSet(false, true)) return
        sendPendingIntentDirect(
            context = activityContext,
            pi = req.pi,
            label = req.label,
            origin = "Trampoline",
            kind = req.kind
        )
    }

    private fun fallbackSendWithOverlay(
        appCtx: Context,
        pi: PendingIntent,
        label: String,
        kind: String,
        overlayOk: Boolean
    ) {
        if (!overlayOk) {
            sendPendingIntentDirect(appCtx, pi, label, "PI прямой (нет overlay)", kind)
            return
        }

        val wm = appCtx.getSystemService(WindowManager::class.java)
        if (wm == null) {
            sendPendingIntentDirect(appCtx, pi, label, "PI прямой", kind)
            return
        }

        // Невидимое окно 1x1 переводит realCallingUidHasNonAppVisibleWindow в true на время pi.send()
        val anchor = View(appCtx)
        val params = WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }

        val added = try {
            wm.addView(anchor, params)
            true
        } catch (e: Exception) {
            log("$label: overlay anchor ошибка (${e.javaClass.simpleName})")
            false
        }

        val runSend = {
            sendPendingIntentDirect(
                context = appCtx,
                pi = pi,
                label = label,
                origin = if (added) "OverlayAnchor" else "PI прямой",
                kind = kind
            )
            if (added) {
                mainHandler.postDelayed({
                    try {
                        wm.removeViewImmediate(anchor)
                    } catch (_: Exception) {
                    }
                }, 1_200L)
            }
        }

        if (added) {
            mainHandler.postDelayed({ runSend() }, 60L)
        } else {
            runSend()
        }
    }

    private fun sendPendingIntentDirect(
        context: Context,
        pi: PendingIntent,
        label: String,
        origin: String,
        kind: String
    ) {
        val onFinished = PendingIntent.OnFinished { _, _, resultCode, _, _ ->
            log("$label onSendFinished ($kind): code=$resultCode")
        }
        val isAct = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && pi.isActivity
        val options = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            isAct
        ) {
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
                .toBundle()
        } else {
            null
        }

        try {
            pi.send(context, 0, null, onFinished, mainHandler, null, options)
            log("$label $origin -> pi.send OK ($kind)")
        } catch (e: Exception) {
            log("$label $origin ошибка (${e.javaClass.simpleName}: ${e.message})")
            if (options != null) {
                try {
                    pi.send(context, 0, null, onFinished, mainHandler)
                    log("$label $origin повтор без options OK")
                } catch (e2: Exception) {
                    log("$label $origin ошибка повтора (${e2.javaClass.simpleName}: ${e2.message})")
                }
            }
        }
    }

    private fun sendCmdToWatch(
        appCtx: Context?,
        callId: String,
        payload: String,
        closeAfter: Boolean,
        allowFallback: Boolean
    ) {
        writeExecutor.execute {
            val existing = synchronized(socketLock) {
                if (activeCallId == callId) activeSocket else null
            }
            if (existing != null) {
                try {
                    existing.outputStream.write(payload.toByteArray(Charsets.UTF_8))
                    existing.outputStream.flush()
                    if (closeAfter) closeSocket(existing)
                    return@execute
                } catch (_: IOException) {
                    closeSocket(existing)
                }
            }

            if (!allowFallback || appCtx == null) return@execute
            val mac = getWatchMac(appCtx) ?: return@execute
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                appCtx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED
            ) {
                return@execute
            }

            var fallbackSocket: BluetoothSocket? = null
            try {
                val adapter = appCtx.getSystemService(BluetoothManager::class.java)?.adapter
                if (adapter == null || !adapter.isEnabled) return@execute
                val device = adapter.getRemoteDevice(mac)
                fallbackSocket = device.createRfcommSocketToServiceRecord(SERVICE_UUID)
                fallbackSocket.connect()
                fallbackSocket.outputStream.write(payload.toByteArray(Charsets.UTF_8))
                fallbackSocket.outputStream.flush()
                log("Команда доставлена через резервный BT-сокет")
            } catch (_: Exception) {
            } finally {
                try {
                    fallbackSocket?.close()
                } catch (_: IOException) {
                }
            }
        }
    }

    private fun cleanupCall(call: ActiveCall) {
        call.ended = true
        callsByKey.remove(call.sbnKey)
        callsById.remove(call.callId)
    }

    private fun closeSocket(target: BluetoothSocket?) {
        synchronized(socketLock) {
            if (target != null && activeSocket === target) {
                activeSocket = null
                activeCallId = null
            }
            try {
                target?.close()
            } catch (_: IOException) {
            }
        }
    }
}
