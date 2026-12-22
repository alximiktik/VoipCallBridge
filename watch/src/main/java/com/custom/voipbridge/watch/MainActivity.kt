package com.custom.voipbridge.watch

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var tvStatus: TextView
    private lateinit var tvUpdate: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = Runnable { refresh() }

    private val updateListener: (String) -> Unit = { msg ->
        runOnUiThread { tvUpdate.text = msg }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CallReceiverService.start(this)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            setPadding(dp(20), dp(26), dp(20), dp(28))
        }

        tvStatus = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(8))
        }

        tvUpdate = TextView(this).apply {
            setTextColor(Color.parseColor("#81D4FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(4), dp(6), dp(4))
            text = ""
        }

        val btnParams = LinearLayout.LayoutParams(
            dp(156),
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(4)
        }

        val btnRestart = Button(this).apply {
            text = "Start Service"
            isAllCaps = false
            setOnClickListener {
                CallReceiverService.start(this@MainActivity)
                handler.postDelayed(refreshRunnable, 400L)
            }
        }

        val btnTestUi = Button(this).apply {
            text = "Test Screen"
            isAllCaps = false
            setOnClickListener {
                val intent = Intent(
                    this@MainActivity,
                    IncomingCallActivity::class.java
                ).apply {
                    putExtra(CallReceiverService.EXTRA_CALL_ID, CallReceiverService.LOCAL_TEST_ID)
                    putExtra(CallReceiverService.EXTRA_APP, "WhatsApp")
                    putExtra(CallReceiverService.EXTRA_CALLER, "Test Caller")
                }
                startActivity(intent)
            }
        }

        val btnUpdate = Button(this).apply {
            text = "Check Update"
            isAllCaps = false
            setOnClickListener {
                WatchUpdater.checkAndUpdateOverWifi(this@MainActivity)
            }
        }

        root.addView(tvStatus)
        root.addView(btnRestart, btnParams)
        root.addView(btnTestUi, LinearLayout.LayoutParams(btnParams))
        root.addView(btnUpdate, LinearLayout.LayoutParams(btnParams))
        root.addView(tvUpdate)
        scroll.addView(root)
        setContentView(scroll)

        WatchUpdater.onStatusChanged = updateListener
    }

    override fun onResume() {
        super.onResume()
        refresh()
        handler.postDelayed(refreshRunnable, 500L)
    }

    override fun onPause() {
        handler.removeCallbacks(refreshRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        if (WatchUpdater.onStatusChanged === updateListener) {
            WatchUpdater.onStatusChanged = null
        }
        super.onDestroy()
    }

    private fun refresh() {
        val overlay = if (Settings.canDrawOverlays(this)) "OK" else "NO (ADB)"
        val install = if (packageManager.canRequestPackageInstalls()) "OK" else "NO"
        val srv = if (CallReceiverService.isRunning) "RUNNING" else "STOPPED"
        tvStatus.text = "v1.4  Service: $srv\nOverlay: $overlay  Install: $install"
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
}
