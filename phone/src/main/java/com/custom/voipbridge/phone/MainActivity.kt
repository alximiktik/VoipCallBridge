package com.custom.voipbridge.phone

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var tvStatus: TextView
    private lateinit var btnPostNotif: Button
    private lateinit var tvUpdateStatus: TextView
    private lateinit var tvLogs: TextView
    private lateinit var spinner: Spinner
    private var bondedList: List<BluetoothDevice> = emptyList()
    private var ignoreSpinnerSelection = false

    private val logListener: (String) -> Unit = { text ->
        runOnUiThread { tvLogs.text = text }
    }

    private val updateStatusListener: (String) -> Unit = { text ->
        runOnUiThread { tvUpdateStatus.text = text }
    }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                refreshStatusAndDevices()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 48, 40, 48)
        }

        val tvVersion = TextView(this).apply {
            text = "VoIP Bridge Phone — Версия 1.8 (watch: 1.4)"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, 12)
        }

        tvStatus = TextView(this).apply {
            textSize = 13f
            setPadding(0, 0, 0, 18)
        }

        val btnNotif = Button(this).apply {
            text = "1. Доступ к уведомлениям"
            isAllCaps = false
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }

        val btnBt = Button(this).apply {
            text = "2. Разрешение Bluetooth"
            isAllCaps = false
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 101)
                }
            }
        }

        @SuppressLint("BatteryLife")
        val btnBattery = Button(this).apply {
            text = "3. Батарея: Без ограничений"
            isAllCaps = false
            setOnClickListener {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            }
        }

        val btnOverlay = Button(this).apply {
            text = "4. Поверх других приложений (для фона)"
            isAllCaps = false
            setOnClickListener {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }

        btnPostNotif = Button(this).apply {
            text = "5. Уведомления об обновлениях"
            isAllCaps = false
            visibility = View.GONE
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 102)
                }
            }
        }

        val btnCheckUpdate = Button(this).apply {
            text = "Проверить обновления (GitHub)"
            isAllCaps = false
            setOnClickListener {
                startUpdateCheck(silent = false)
            }
        }

        tvUpdateStatus = TextView(this).apply {
            textSize = 12f
            setPadding(4, 4, 4, 8)
            text = ""
        }

        val tvSelect = TextView(this).apply {
            text = "\nВыберите часы:"
            textSize = 14f
        }

        spinner = Spinner(this).apply {
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(
                    parent: AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long
                ) {
                    if (ignoreSpinnerSelection) return
                    val idx = position - 1 // 0 = плейсхолдер
                    val dev = bondedList.getOrNull(idx) ?: return
                    if (dev.address != CallBridgeManager.getWatchMac(this@MainActivity)) {
                        CallBridgeManager.saveWatchMac(this@MainActivity, dev.address)
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }

        val btnTest = Button(this).apply {
            text = "Тест звонка на часы"
            isAllCaps = false
            setOnClickListener {
                CallBridgeManager.handleIncomingCall(
                    context = applicationContext,
                    sbnKey = "test_call_key",
                    pkgName = packageName,
                    appLabel = "WhatsApp",
                    caller = "Test Call (OnePlus)",
                    answerPi = null,
                    declinePi = null,
                    isTest = true
                )
            }
        }

        val btnStopTest = Button(this).apply {
            text = "Сбросить тест"
            isAllCaps = false
            setOnClickListener {
                CallBridgeManager.endCallByKey("test_call_key")
            }
        }

        val logButtonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 12, 0, 8)
        }

        val btnCopyLog = Button(this).apply {
            text = "Копировать лог"
            isAllCaps = false
            setOnClickListener {
                val cm = getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("VoipBridgeLog", CallBridgeManager.getLogs()))
                Toast.makeText(this@MainActivity, "Лог скопирован", Toast.LENGTH_SHORT).show()
            }
        }

        val btnClearLog = Button(this).apply {
            text = "Очистить лог"
            isAllCaps = false
            setOnClickListener {
                CallBridgeManager.clearLogs()
            }
        }

        val halfParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        logButtonsRow.addView(btnCopyLog, halfParams)
        logButtonsRow.addView(btnClearLog, LinearLayout.LayoutParams(halfParams))

        tvLogs = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setPadding(0, 12, 0, 0)
        }

        root.addView(tvVersion)
        root.addView(tvStatus)
        root.addView(btnNotif)
        root.addView(btnBt)
        root.addView(btnBattery)
        root.addView(btnOverlay)
        root.addView(btnPostNotif)
        root.addView(btnCheckUpdate)
        root.addView(tvUpdateStatus)
        root.addView(tvSelect)
        root.addView(spinner)
        root.addView(btnTest)
        root.addView(btnStopTest)
        root.addView(logButtonsRow)
        root.addView(tvLogs)
        scroll.addView(root)
        setContentView(scroll)

        CallBridgeManager.onLogUpdated = logListener
        UpdateManager.onStatusChanged = updateStatusListener
        tvLogs.text = CallBridgeManager.getLogs()

        UpdateManager.scheduleBackgroundCheck(this)
        if (intent?.getBooleanExtra(UpdateManager.EXTRA_OPEN_UPDATES, false) == true) {
            startUpdateCheck(silent = false)
        } else if (UpdateManager.shouldAutoCheck(this)) {
            startUpdateCheck(silent = true)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(UpdateManager.EXTRA_OPEN_UPDATES, false)) {
            startUpdateCheck(silent = false)
        }
    }

    private fun startUpdateCheck(silent: Boolean) {
        UpdateManager.checkForUpdates(this, silent = silent) { res ->
            if (isFinishing || isDestroyed) return@checkForUpdates
            if (res.error != null) {
                if (!silent) {
                    Toast.makeText(this, "Ошибка проверки: ${res.error}", Toast.LENGTH_LONG).show()
                }
                return@checkForUpdates
            }

            val showDialog = if (silent) {
                res.hasPhoneUpdate || (res.watchLocalCode != null && res.hasWatchUpdate)
            } else {
                true
            }
            if (!showDialog) return@checkForUpdates

            val msg = buildString {
                val pRemote = res.phoneRemote
                append("Телефон: v${res.phoneLocalName} (код ${res.phoneLocalCode})\n")
                if (pRemote != null) {
                    if (res.hasPhoneUpdate) {
                        append("  → Доступна v${pRemote.versionName}")
                        if (pRemote.notes.isNotEmpty()) append(": ${pRemote.notes}")
                        append("\n")
                    } else {
                        append("  → Актуальная версия (GitHub: v${pRemote.versionName})\n")
                    }
                }
                val wRemote = res.watchRemote
                if (wRemote != null) {
                    val localLabel = when {
                        res.watchLocalName != null && res.watchQueriedLive ->
                            "v${res.watchLocalName} (код ${res.watchLocalCode})"
                        res.watchLocalName != null ->
                            "v${res.watchLocalName} (кэш, часы не в сети)"
                        else -> "не опрошены"
                    }
                    append("\nЧасы: $localLabel\n")
                    if (res.watchLocalCode != null && !res.hasWatchUpdate) {
                        append("  → Актуальная версия (GitHub: v${wRemote.versionName})")
                    } else {
                        append("  → Доступна v${wRemote.versionName} (передача по BT)")
                        if (wRemote.notes.isNotEmpty()) append(": ${wRemote.notes}")
                    }
                }
            }

            val builder = AlertDialog.Builder(this)
                .setTitle(
                    if (res.hasPhoneUpdate || res.hasWatchUpdate) "Обновления на GitHub"
                    else "Проверка обновлений"
                )
                .setMessage(msg.trim())
                .setNegativeButton("Закрыть", null)

            if (res.hasPhoneUpdate && res.phoneRemote != null) {
                builder.setPositiveButton("Обновить телефон") { _, _ ->
                    UpdateManager.downloadAndInstallPhone(this, res.phoneRemote)
                }
            }
            if (res.watchRemote != null && (res.hasWatchUpdate || !silent)) {
                val wBtnText = if (res.hasWatchUpdate && res.watchLocalCode != null) {
                    "Обновить часы (BT)"
                } else {
                    "Отправить APK на часы"
                }
                builder.setNeutralButton(wBtnText) { _, _ ->
                    UpdateManager.downloadAndPushWatch(this, res.watchRemote)
                }
            }
            builder.show()
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(btReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(btReceiver, filter)
        }
    }

    override fun onStop() {
        try {
            unregisterReceiver(btReceiver)
        } catch (_: Exception) {
        }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refreshStatusAndDevices()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshStatusAndDevices()
    }

    override fun onDestroy() {
        if (CallBridgeManager.onLogUpdated === logListener) {
            CallBridgeManager.onLogUpdated = null
        }
        if (UpdateManager.onStatusChanged === updateStatusListener) {
            UpdateManager.onStatusChanged = null
        }
        super.onDestroy()
    }

    @SuppressLint("MissingPermission")
    private fun refreshStatusAndDevices() {
        val notifEnabled = Settings.Secure.getString(
            contentResolver,
            "enabled_notification_listeners"
        )?.contains(packageName) == true

        if (notifEnabled && !CallBridgeManager.isListenerConnected) {
            try {
                NotificationListenerService.requestRebind(
                    ComponentName(this, VoipListenerService::class.java)
                )
            } catch (_: Exception) {
            }
        }

        val btGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        val btStatus = when {
            !btGranted -> "НЕТ ПРАВ"
            adapter == null -> "НЕТ BT"
            adapter.isEnabled -> "ВКЛ"
            else -> "ВЫКЛ"
        }

        val pm = getSystemService(PowerManager::class.java)
        val batteryOk = pm?.isIgnoringBatteryOptimizations(packageName) == true
        val overlayOk = Settings.canDrawOverlays(this)
        val postNotifOk = UpdateManager.canPostNotifications(this)
        val listenerText = if (CallBridgeManager.isListenerConnected) "OK" else "ОЖИДАНИЕ"

        btnPostNotif.visibility = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !postNotifOk
        ) {
            View.VISIBLE
        } else {
            View.GONE
        }

        tvStatus.text = "Уведомления: ${if (notifEnabled) "OK" else "НЕТ"}  |  " +
            "Слушатель: $listenerText  |  " +
            "BT: $btStatus\n" +
            "Батарея: ${if (batteryOk) "OK" else "ограничена"}  |  " +
            "Overlay: ${if (overlayOk) "OK" else "НЕТ"}  |  " +
            "Апдейты: ${if (postNotifOk) "OK" else "НЕТ прав"}"

        ignoreSpinnerSelection = true
        if (!btGranted) {
            bondedList = emptyList()
            spinner.adapter = ArrayAdapter(
                this,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("— Выдайте разрешение Bluetooth —")
            )
            ignoreSpinnerSelection = false
            return
        }

        if (adapter == null || !adapter.isEnabled) {
            bondedList = emptyList()
            spinner.adapter = ArrayAdapter(
                this,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("— Включите Bluetooth —")
            )
            ignoreSpinnerSelection = false
            return
        }

        bondedList = adapter.bondedDevices?.toList().orEmpty()
        val labels = mutableListOf("— Выберите часы —")
        labels.addAll(bondedList.map { "${it.name ?: "Device"} (${it.address})" })
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)

        val savedMac = CallBridgeManager.getWatchMac(this)
        val idx = when {
            savedMac != null -> bondedList.indexOfFirst { it.address == savedMac }
            else -> bondedList.indexOfFirst {
                (it.name ?: "").contains("OPPO", true) ||
                    (it.name ?: "").contains("Watch", true)
            }
        }
        if (idx >= 0) {
            spinner.setSelection(idx + 1, false)
            if (savedMac == null) {
                CallBridgeManager.saveWatchMac(this, bondedList[idx].address)
            }
        } else {
            spinner.setSelection(0, false)
        }
        ignoreSpinnerSelection = false
    }
}
