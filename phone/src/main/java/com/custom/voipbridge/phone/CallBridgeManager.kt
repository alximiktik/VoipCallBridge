package com.custom.voipbridge.phone

import android.Manifest
import android.app.ActivityOptions
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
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

object CallBridgeManager {

    const val TAG = "VoipBridgePhone"
    const val PREFS_NAME = "voip_bridge_prefs"
    const val KEY_WATCH_MAC = "watch_mac"
    val SERVICE_UUID: UUID = UUID.fromString("6f1c9a20-4b3e-4e7f-9b2a-8d1e3c5a7b91")

    data class ActiveCall(
        val sbnKey: String,
        val callId: String,
        val appLabel: String,
        val caller: String,
        @Volatile var answerIntent: PendingIntent?,
        @Volatile var declineIntent: PendingIntent?,
        @Volatile var lastNotifiedAt: Long = 0L,
        val isTest: Boolean = false
    )

    private val callsByKey = ConcurrentHashMap<String, ActiveCall>()
    private val callsById = ConcurrentHashMap<String, ActiveCall>()
    private val connectExecutor = Executors.newSingleThreadExecutor()
    private val writeExecutor = Executors.newSingleThreadExecutor()
    private val socketLock = Any()

    @Volatile
    private var activeSocket: BluetoothSocket? = null

    @Volatile
    private var activeCallId: String? = null

    @Volatile
    var isListenerConnected: Boolean = false

    private val logLines = ArrayDeque<String>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Volatile
    var onLogUpdated: ((String) -> Unit)? = null

    fun log(msg: String) {
        val line = "${timeFmt.format(Date())}  $msg"
        Log.d(TAG, line)
        val snapshot = synchronized(logLines) {
            logLines.addFirst(line)
            while (logLines.size > 50) logLines.removeLast()
            logLines.joinToString("\n")
        }
        onLogUpdated?.invoke(snapshot)
    }

    fun getLogs(): String = synchronized(logLines) { logLines.joinToString("\n") }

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

    fun handleIncomingCall(
        context: Context,
        sbnKey: String,
        appLabel: String,
        caller: String,
        answerPi: PendingIntent?,
        declinePi: PendingIntent?,
        isTest: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        val existing = callsByKey[sbnKey]
        if (existing != null) {
            existing.answerIntent = answerPi ?: existing.answerIntent
            existing.declineIntent = declinePi ?: existing.declineIntent
            if (now - existing.lastNotifiedAt < 25_000L) return
            existing.lastNotifiedAt = now
            connectAndRing(context.applicationContext, existing)
            return
        }

        val callId = UUID.randomUUID().toString()
        val call = ActiveCall(
            sbnKey = sbnKey,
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
        log("RING: $appLabel — $caller (ans=${answerPi != null}, dec=${declinePi != null})")
        connectAndRing(context.applicationContext, call)
    }

    fun endCallByKey(sbnKey: String) {
        val call = callsByKey.remove(sbnKey) ?: return
        callsById.remove(call.callId)
        log("END: ${call.appLabel}")
        sendEndAndClose(call.callId)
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
            wl?.acquire(15_000L)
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

                // Вызов мог завершиться прямо во время подключения по Bluetooth
                if (!callsById.containsKey(call.callId)) {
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
                            triggerPendingIntent(appCtx, target.answerIntent)
                        }
                        cleanupCall(target)
                        break
                    }

                    "decline" -> {
                        log("Часы -> DECLINE (${target.appLabel})")
                        if (!target.isTest) {
                            triggerPendingIntent(appCtx, target.declineIntent)
                        }
                        cleanupCall(target)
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

    private fun triggerPendingIntent(context: Context, pi: PendingIntent?) {
        if (pi == null) {
            log("PendingIntent отсутствует")
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                    .toBundle()
                pi.send(context, 0, null, null, null, null, options)
            } else {
                pi.send()
            }
            log("Действие выполнено")
        } catch (e: Exception) {
            log("Ошибка PendingIntent: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun sendEndAndClose(callId: String) {
        writeExecutor.execute {
            val socket = synchronized(socketLock) {
                if (activeCallId == callId) activeSocket else null
            } ?: return@execute
            try {
                val payload = JSONObject()
                    .put("cmd", "end")
                    .put("id", callId)
                    .toString() + "\n"
                socket.outputStream.write(payload.toByteArray(Charsets.UTF_8))
                socket.outputStream.flush()
            } catch (_: IOException) {
            } finally {
                closeSocket(socket)
            }
        }
    }

    private fun cleanupCall(call: ActiveCall) {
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
