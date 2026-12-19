package com.custom.voipbridge.phone

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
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

class MainActivity : Activity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvLogs: TextView
    private lateinit var spinner: Spinner
    private var bondedList: List<BluetoothDevice> = emptyList()
    private var hasPlaceholder = false
    private var suppressSpinnerCallback = false

    private val logListener: (String) -> Unit = { text ->
        runOnUiThread {
            tvLogs.text = text
            updateStatusText()
        }
    }

    private val btStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                refreshStatusAndDevices()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 48)
        }

        val tvVersion = TextView(this).apply {
            text = "Версия 1.1  (WhatsApp / Teams / AyuGram / Telegram)"
            textSize = 12f
            alpha = 0.7f
            setPadding(0, 0, 0, 10)
        }

        tvStatus = TextView(this).apply {
            textSize = 13f
            setPadding(0, 0, 0, 20)
        }

        val btnNotif = Button(this).apply {
            text = "1. Доступ к уведомлениям"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }

        val btnBt = Button(this).apply {
            text = "2. Разрешение Bluetooth"
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 101)
                }
            }
        }

        @SuppressLint("BatteryLife")
        val btnBattery = Button(this).apply {
            text = "3. Батарея: Без ограничений"
            setOnClickListener {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            }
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
                    if (suppressSpinnerCallback) return
                    val listIdx = if (hasPlaceholder) position - 1 else position
                    val dev = bondedList.getOrNull(listIdx) ?: return
                    if (dev.address != CallBridgeManager.getWatchMac(this@MainActivity)) {
                        CallBridgeManager.saveWatchMac(this@MainActivity, dev.address)
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }

        val btnTest = Button(this).apply {
            text = "Тест звонка на часы"
            setOnClickListener {
                CallBridgeManager.handleIncomingCall(
                    context = this@MainActivity,
                    sbnKey = "test_call_key",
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
            setOnClickListener {
                CallBridgeManager.endCallByKey("test_call_key")
            }
        }

        val btnClearLogs = Button(this).apply {
            text = "Очистить лог"
            setOnClickListener {
                CallBridgeManager.clearLogs()
            }
        }

        tvLogs = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(0, 20, 0, 0)
        }

        root.addView(tvVersion)
        root.addView(tvStatus)
        root.addView(btnNotif)
        root.addView(btnBt)
        root.addView(btnBattery)
        root.addView(tvSelect)
        root.addView(spinner)
        root.addView(btnTest)
        root.addView(btnStopTest)
        root.addView(btnClearLogs)
        root.addView(tvLogs)
        scroll.addView(root)
        setContentView(scroll)

        CallBridgeManager.onLogUpdated = logListener
        tvLogs.text = CallBridgeManager.getLogs()
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(btStateReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
    }

    override fun onStop() {
        try {
            unregisterReceiver(btStateReceiver)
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
        if (requestCode == 101) {
            refreshStatusAndDevices()
        }
    }

    override fun onDestroy() {
        if (CallBridgeManager.onLogUpdated === logListener) {
            CallBridgeManager.onLogUpdated = null
        }
        super.onDestroy()
    }

    private fun isNotifAccessEnabled(): Boolean =
        Settings.Secure.getString(
            contentResolver,
            "enabled_notification_listeners"
        )?.contains(packageName) == true

    private fun isBtPermissionGranted(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    private fun updateStatusText() {
        val notifEnabled = isNotifAccessEnabled()
        val btGranted = isBtPermissionGranted()
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        val btState = when {
            !btGranted -> "НЕТ ПРАВ"
            adapter == null -> "НЕТ"
            adapter.isEnabled -> "ВКЛ"
            else -> "ВЫКЛ"
        }
        val batteryOk = getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(packageName) == true
        val listenerState = if (CallBridgeManager.isListenerConnected) "OK" else "ОЖИДАНИЕ"

        tvStatus.text = "Уведомления: ${if (notifEnabled) "OK" else "НЕТ"}  |  " +
            "Слушатель: $listenerState\n" +
            "BT: $btState  |  Батарея: ${if (batteryOk) "OK" else "ограничена"}"
    }

    @SuppressLint("MissingPermission")
    private fun refreshStatusAndDevices() {
        val notifEnabled = isNotifAccessEnabled()
        if (notifEnabled && !CallBridgeManager.isListenerConnected) {
            try {
                NotificationListenerService.requestRebind(
                    ComponentName(this, VoipListenerService::class.java)
                )
            } catch (_: Exception) {
            }
        }
        updateStatusText()

        if (!isBtPermissionGranted()) {
            bondedList = emptyList()
            hasPlaceholder = false
            spinner.adapter = ArrayAdapter(
                this,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Нет разрешения Bluetooth")
            )
            return
        }

        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            bondedList = emptyList()
            hasPlaceholder = false
            spinner.adapter = ArrayAdapter(
                this,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Bluetooth выключен — включите BT")
            )
            return
        }

        bondedList = adapter.bondedDevices?.toList().orEmpty()
        if (bondedList.isEmpty()) {
            hasPlaceholder = false
            spinner.adapter = ArrayAdapter(
                this,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Нет сопряжённых устройств")
            )
            return
        }

        val savedMac = CallBridgeManager.getWatchMac(this)
        val matchedIdx = when {
            savedMac != null -> bondedList.indexOfFirst { it.address == savedMac }
            else -> bondedList.indexOfFirst {
                (it.name ?: "").contains("OPPO", true) ||
                    (it.name ?: "").contains("Watch", true)
            }
        }

        val labels = bondedList.map { "${it.name ?: "Device"} (${it.address})" }
        suppressSpinnerCallback = true
        if (matchedIdx >= 0) {
            hasPlaceholder = false
            spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
            spinner.setSelection(matchedIdx, false)
            if (savedMac == null) {
                bondedList.getOrNull(matchedIdx)?.let {
                    CallBridgeManager.saveWatchMac(this, it.address)
                }
            }
        } else {
            hasPlaceholder = true
            val withPlaceholder = listOf("— Выберите часы —") + labels
            spinner.adapter = ArrayAdapter(
                this,
                android.R.layout.simple_spinner_dropdown_item,
                withPlaceholder
            )
            spinner.setSelection(0, false)
        }
        spinner.post { suppressSpinnerCallback = false }
    }
}
