package com.custom.voipbridge.watch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors

class CallReceiverService : Service() {

    companion object {
        const val TAG = "VoipBridgeWatch"
        const val SERVICE_NAME = "VoipCallBridge"
        val SERVICE_UUID: UUID = UUID.fromString("6f1c9a20-4b3e-4e7f-9b2a-8d1e3c5a7b91")

        const val CHANNEL_BG = "voip_bridge_bg"
        const val CHANNEL_CALL = "voip_bridge_call"
        const val CHANNEL_ONGOING = "voip_bridge_ongoing"
        const val NOTIF_BG_ID = 1001
        const val NOTIF_CALL_ID = 1002
        const val NOTIF_ONGOING_ID = 1003

        const val ACTION_HANGUP = "com.custom.voipbridge.watch.ACTION_HANGUP"

        const val EXTRA_CALL_ID = "extra_call_id"
        const val EXTRA_APP = "extra_app"
        const val EXTRA_CALLER = "extra_caller"
        const val LOCAL_TEST_ID = "local_test_call"

        private val socketLock = Any()
        private val writeExecutor = Executors.newSingleThreadExecutor()

        @Volatile
        private var activeSocket: BluetoothSocket? = null

        @Volatile
        var activeCallId: String? = null

        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var onCallEnded: ((String) -> Unit)? = null

        fun isCallActive(callId: String): Boolean =
            callId == LOCAL_TEST_ID || (callId.isNotEmpty() && activeCallId == callId)

        fun start(context: Context) {
            try {
                val intent = Intent(context, CallReceiverService::class.java)
                context.startForegroundService(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Cannot start service: ${e.message}")
            }
        }

        fun sendAction(cmd: String, callId: String) {
            if (callId == LOCAL_TEST_ID) return
            writeExecutor.execute {
                val socket = synchronized(socketLock) { activeSocket }
                if (socket == null || !socket.isConnected) return@execute
                var failed = false
                try {
                    val payload = JSONObject()
                        .put("cmd", cmd)
                        .put("id", callId)
                        .toString() + "\n"
                    socket.outputStream.write(payload.toByteArray(Charsets.UTF_8))
                    socket.outputStream.flush()
                    Log.d(TAG, "Sent -> $cmd ($callId)")
                } catch (e: IOException) {
                    failed = true
                    Log.e(TAG, "Send failed: ${e.message}")
                } finally {
                    // Оставляем сокет открытым после answer, чтобы принять ongoing / отправить hangup
                    if (failed || cmd == "decline" || cmd == "hangup") {
                        closeSocket(socket)
                    }
                }
            }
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

    @Volatile
    private var serverSocket: BluetoothServerSocket? = null

    @Volatile
    private var serverThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createChannels()
        startForeground(NOTIF_BG_ID, buildBgNotification())
        startServerLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_HANGUP) {
            val id = intent.getStringExtra(EXTRA_CALL_ID) ?: activeCallId.orEmpty()
            sendAction("hangup", id)
            cancelOngoingNotification()
        }
        if (serverThread?.isAlive != true) {
            startServerLoop()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        try {
            serverSocket?.close()
        } catch (_: IOException) {
        }
        synchronized(socketLock) {
            try {
                activeSocket?.close()
            } catch (_: IOException) {
            }
            activeSocket = null
            activeCallId = null
        }
        super.onDestroy()
    }

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_BG) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_BG,
                    "VoIP Bridge Service",
                    NotificationManager.IMPORTANCE_MIN
                ).apply {
                    setShowBadge(false)
                    enableVibration(false)
                }
            )
        }
        if (nm.getNotificationChannel(CHANNEL_CALL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_CALL,
                    "Incoming VoIP Calls",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    setShowBadge(false)
                    enableVibration(false)
                }
            )
        }
        if (nm.getNotificationChannel(CHANNEL_ONGOING) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ONGOING,
                    "Active VoIP Calls",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    setShowBadge(false)
                    enableVibration(false)
                }
            )
        }
    }

    private fun buildBgNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_BG)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle("VoIP Bridge active")
            .setContentText("Waiting for phone calls")
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    @Synchronized
    private fun startServerLoop() {
        if (serverThread?.isAlive == true) return
        serverThread = Thread {
            val btManager = getSystemService(BluetoothManager::class.java)
            val adapter = btManager?.adapter

            while (isRunning) {
                if (adapter == null || !adapter.isEnabled) {
                    try {
                        Thread.sleep(5_000L)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }

                try {
                    val ss = adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SERVICE_UUID)
                    serverSocket = ss
                    Log.d(TAG, "RFCOMM server listening")

                    while (isRunning) {
                        val socket = ss.accept()
                        Log.d(TAG, "Client connected: ${socket.remoteDevice?.address}")
                        Thread { handleClient(socket) }.start()
                    }
                } catch (e: IOException) {
                    Log.w(TAG, "Server socket error: ${e.message}")
                    try {
                        serverSocket?.close()
                    } catch (_: IOException) {
                    }
                    serverSocket = null
                    if (isRunning) {
                        try {
                            Thread.sleep(3_000L)
                        } catch (_: InterruptedException) {
                            break
                        }
                    }
                }
            }
        }.apply {
            name = "RfcommServerThread"
            isDaemon = true
            start()
        }
    }

    private fun handleClient(socket: BluetoothSocket) {
        var handledCallId: String? = null
        try {
            while (isRunning) {
                val line = readUtf8Line(socket.inputStream) ?: break
                if (line.isBlank()) continue
                Log.d(TAG, "Recv <- $line")
                val json = JSONObject(line)
                when (json.optString("cmd")) {
                    "ring" -> {
                        val id = json.optString("id", System.currentTimeMillis().toString())
                        val app = json.optString("app", "VoIP")
                        val caller = json.optString("caller", "Incoming call")
                        handledCallId = id

                        synchronized(socketLock) {
                            if (activeSocket !== socket) {
                                try {
                                    activeSocket?.close()
                                } catch (_: IOException) {
                                }
                            }
                            activeSocket = socket
                            activeCallId = id
                        }
                        wakeAndShowCall(id, app, caller)
                    }

                    "ongoing" -> {
                        val id = json.optString("id", handledCallId.orEmpty())
                        val app = json.optString("app", "VoIP")
                        val caller = json.optString("caller", "Active call")
                        val canHangup = json.optBoolean("canHangup", true)
                        handledCallId = id
                        synchronized(socketLock) {
                            activeSocket = socket
                            activeCallId = id
                        }
                        dismissRingingOnly(id)
                        showOngoingNotification(id, app, caller, canHangup)
                    }

                    "end" -> {
                        val id = json.optString("id")
                        dismissCallUi(id)
                        break
                    }

                    "ping" -> {
                        val pong = JSONObject().put("cmd", "pong").toString() + "\n"
                        socket.outputStream.write(pong.toByteArray(Charsets.UTF_8))
                        socket.outputStream.flush()
                    }

                    "version" -> {
                        val resp = JSONObject()
                            .put("cmd", "version")
                            .put("versionCode", WatchUpdater.getInstalledVersionCode(this))
                            .put("versionName", WatchUpdater.getInstalledVersionName(this))
                            .toString() + "\n"
                        socket.outputStream.write(resp.toByteArray(Charsets.UTF_8))
                        socket.outputStream.flush()
                        break
                    }

                    "ota_begin" -> {
                        handleOtaReceive(socket, json)
                        break
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Client loop ended: ${e.message}")
        } finally {
            val wasActive = synchronized(socketLock) { activeSocket === socket }
            closeSocket(socket)
            if (wasActive && handledCallId != null) {
                dismissCallUi(handledCallId)
            }
        }
    }

    private fun readUtf8Line(input: InputStream): String? {
        val buf = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (buf.size() == 0) null else String(buf.toByteArray(), Charsets.UTF_8)
            }
            if (b == '\n'.code) {
                return String(buf.toByteArray(), Charsets.UTF_8)
            }
            if (b != '\r'.code) {
                buf.write(b)
                if (buf.size() > 65_536) {
                    throw IOException("Line too long")
                }
            }
        }
    }

    private fun handleOtaReceive(socket: BluetoothSocket, header: JSONObject) {
        val size = header.optLong("size", -1L)
        val expectedSha = header.optString("sha256").trim()
        val versionLabel = header.optString("version", "?")

        if (size < 10_240L || size > 60L * 1024L * 1024L) {
            val err = JSONObject().put("cmd", "ota_err").put("msg", "Invalid APK size").toString() + "\n"
            socket.outputStream.write(err.toByteArray(Charsets.UTF_8))
            socket.outputStream.flush()
            return
        }

        val pm = getSystemService(PowerManager::class.java)
        val wl = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:ota")
        wl?.acquire(180_000L)
        val outFile = WatchUpdater.getUpdateFile(this)
        try {
            val ready = JSONObject().put("cmd", "ota_ready").toString() + "\n"
            socket.outputStream.write(ready.toByteArray(Charsets.UTF_8))
            socket.outputStream.flush()
            WatchUpdater.reportStatus("Receiving v$versionLabel...")

            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(8192)
            var remaining = size
            FileOutputStream(outFile).use { fos ->
                while (remaining > 0L) {
                    val toRead = if (remaining < buf.size.toLong()) remaining.toInt() else buf.size
                    val read = socket.inputStream.read(buf, 0, toRead)
                    if (read == -1) {
                        throw IOException("Incomplete OTA stream")
                    }
                    digest.update(buf, 0, read)
                    fos.write(buf, 0, read)
                    remaining -= read
                }
                fos.flush()
            }

            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (expectedSha.isNotEmpty() && !actualSha.equals(expectedSha, ignoreCase = true)) {
                outFile.delete()
                val err = JSONObject().put("cmd", "ota_err").put("msg", "SHA-256 mismatch").toString() + "\n"
                socket.outputStream.write(err.toByteArray(Charsets.UTF_8))
                socket.outputStream.flush()
                WatchUpdater.reportStatus("OTA checksum mismatch")
                return
            }

            val ok = JSONObject().put("cmd", "ota_ok").toString() + "\n"
            socket.outputStream.write(ok.toByteArray(Charsets.UTF_8))
            socket.outputStream.flush()
            WatchUpdater.installReceivedApk(this, outFile, versionLabel)
        } catch (e: Exception) {
            outFile.delete()
            Log.e(TAG, "OTA receive error: ${e.message}")
            try {
                val err = JSONObject()
                    .put("cmd", "ota_err")
                    .put("msg", e.message ?: e.javaClass.simpleName)
                    .toString() + "\n"
                socket.outputStream.write(err.toByteArray(Charsets.UTF_8))
                socket.outputStream.flush()
            } catch (_: Exception) {
            }
            WatchUpdater.reportStatus("OTA error")
        } finally {
            if (wl?.isHeld == true) wl.release()
        }
    }

    @Suppress("DEPRECATION")
    private fun wakeAndShowCall(callId: String, app: String, caller: String) {
        val pm = getSystemService(PowerManager::class.java)
        try {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:cpu")
                ?.acquire(10_000L)
            pm?.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "$TAG:screen"
            )?.acquire(5_000L)
        } catch (e: Exception) {
            Log.w(TAG, "WakeLock skipped: ${e.message}")
        }

        val callIntent = Intent(this, IncomingCallActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_CALL_ID, callId)
            putExtra(EXTRA_APP, app)
            putExtra(EXTRA_CALLER, caller)
        }

        val fullScreenPi = PendingIntent.getActivity(
            this,
            NOTIF_CALL_ID,
            callIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nm = getSystemService(NotificationManager::class.java)
        val notif = Notification.Builder(this, CHANNEL_CALL)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle("CALL: $app")
            .setContentText(caller)
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setAutoCancel(true)
            .setFullScreenIntent(fullScreenPi, true)
            .build()
        nm?.notify(NOTIF_CALL_ID, notif)

        if (Settings.canDrawOverlays(this)) {
            try {
                startActivity(callIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Direct startActivity failed: ${e.message}")
            }
        }
    }

    private fun dismissRingingOnly(callId: String) {
        getSystemService(NotificationManager::class.java)?.cancel(NOTIF_CALL_ID)
        onCallEnded?.invoke(callId)
    }

    private fun dismissCallUi(callId: String) {
        val current = activeCallId
        if (current == null || current == callId) {
            getSystemService(NotificationManager::class.java)?.cancel(NOTIF_CALL_ID)
            cancelOngoingNotification()
        }
        onCallEnded?.invoke(callId)
    }

    private fun cancelOngoingNotification() {
        getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ONGOING_ID)
    }

    private fun showOngoingNotification(
        callId: String,
        app: String,
        caller: String,
        canHangup: Boolean
    ) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val builder = Notification.Builder(this, CHANNEL_ONGOING)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle("$app — Active call")
            .setContentText(caller)
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)

        if (canHangup) {
            val hangupIntent = Intent(this, CallReceiverService::class.java).apply {
                action = ACTION_HANGUP
                putExtra(EXTRA_CALL_ID, callId)
            }
            val hangupPi = PendingIntent.getService(
                this,
                NOTIF_ONGOING_ID,
                hangupIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Hang up",
                    hangupPi
                ).build()
            )
        }
        nm.notify(NOTIF_ONGOING_ID, builder.build())
    }
}
