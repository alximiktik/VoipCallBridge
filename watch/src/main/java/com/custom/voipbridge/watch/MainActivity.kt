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
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var tvStatus: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = Runnable { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CallReceiverService.start(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            setPadding(dp(24), dp(32), dp(24), dp(28))
        }

        tvStatus = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        }

        val btnParams = LinearLayout.LayoutParams(
            dp(160),
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(6)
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

        root.addView(tvStatus)
        root.addView(btnRestart, btnParams)
        root.addView(btnTestUi, LinearLayout.LayoutParams(btnParams))
        setContentView(root)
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

    private fun refresh() {
        val overlay = if (Settings.canDrawOverlays(this)) "OK" else "NO (grant via ADB)"
        val srv = if (CallReceiverService.isRunning) "RUNNING" else "STOPPED"
        tvStatus.text = "v1.1  Service: $srv\nOverlay: $overlay"
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
}
