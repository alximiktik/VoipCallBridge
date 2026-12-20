package com.custom.voipbridge.watch

import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

class IncomingCallActivity : Activity() {

    private var callId: String = ""
    private var vibrator: Vibrator? = null
    private val handler = Handler(Looper.getMainLooper())
    private val timeoutRunnable = Runnable { closeToWatchFace() }

    private val endCallback: (String) -> Unit = { endedId ->
        runOnUiThread {
            if (endedId.isEmpty() || endedId == callId) {
                closeToWatchFace()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val incomingId = intent.getStringExtra(CallReceiverService.EXTRA_CALL_ID).orEmpty()
        if (!CallReceiverService.isCallActive(incomingId)) {
            finish()
            return
        }

        CallReceiverService.onCallEnded = endCallback
        renderCall(intent)
        startVibrating()
        handler.postDelayed(timeoutRunnable, 55_000L)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handler.removeCallbacks(timeoutRunnable)
        renderCall(intent)
        handler.postDelayed(timeoutRunnable, 55_000L)
    }

    override fun onDestroy() {
        handler.removeCallbacks(timeoutRunnable)
        vibrator?.cancel()
        if (CallReceiverService.onCallEnded === endCallback) {
            CallReceiverService.onCallEnded = null
        }
        val currentId = CallReceiverService.activeCallId
        if (currentId == null || currentId == callId) {
            getSystemService(NotificationManager::class.java)?.cancel(CallReceiverService.NOTIF_CALL_ID)
        }
        super.onDestroy()
    }

    private fun renderCall(src: Intent) {
        callId = src.getStringExtra(CallReceiverService.EXTRA_CALL_ID).orEmpty()
        val app = src.getStringExtra(CallReceiverService.EXTRA_APP) ?: "VoIP"
        val caller = src.getStringExtra(CallReceiverService.EXTRA_CALLER) ?: "Incoming call"

        val badgeColor = when {
            app.contains("WhatsApp", true) || app.contains("WA ", true) -> "#4CAF50"
            app.contains("Teams", true) -> "#7C4DFF"
            app.contains("Ayu", true) || app.contains("Telegram", true) -> "#29B6F6"
            else -> "#FFB300"
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(26), dp(22), dp(24))
        }

        val tvApp = TextView(this).apply {
            text = app.uppercase()
            setTextColor(Color.parseColor(badgeColor))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
        }

        val tvCaller = TextView(this).apply {
            text = caller
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(8), 0, 0)
        }

        val tvSub = TextView(this).apply {
            text = "Incoming call"
            setTextColor(Color.parseColor("#9E9E9E"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(18))
        }

        val buttonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val btnDecline = buildRoundButton(
            colorHex = "#E53935",
            iconRes = android.R.drawable.ic_menu_close_clear_cancel
        ) {
            CallReceiverService.sendAction("decline", callId)
            closeToWatchFace()
        }

        val spacer = View(this)

        val btnAnswer = buildRoundButton(
            colorHex = "#2E7D32",
            iconRes = android.R.drawable.sym_action_call
        ) {
            CallReceiverService.sendAction("answer", callId)
            closeToWatchFace()
        }

        buttonsRow.addView(btnDecline, LinearLayout.LayoutParams(dp(58), dp(58)))
        buttonsRow.addView(spacer, LinearLayout.LayoutParams(dp(28), dp(1)))
        buttonsRow.addView(btnAnswer, LinearLayout.LayoutParams(dp(58), dp(58)))

        col.addView(tvApp)
        col.addView(tvCaller)
        col.addView(tvSub)
        col.addView(buttonsRow)

        root.addView(
            col,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)
    }

    private fun buildRoundButton(colorHex: String, iconRes: Int, onClick: () -> Unit): ImageButton {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(colorHex))
        }
        return ImageButton(this).apply {
            background = bg
            setImageResource(iconRes)
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = dp(15)
            setPadding(pad, pad, pad, pad)
            setOnClickListener { onClick() }
        }
    }

    private fun startVibrating() {
        val vib = getSystemService(Vibrator::class.java) ?: return
        vibrator = vib
        val pattern = longArrayOf(0, 600, 350, 600, 800)
        val effect = VibrationEffect.createWaveform(pattern, 0)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        vib.vibrate(effect, attrs)
    }

    private fun closeToWatchFace() {
        try {
            finishAndRemoveTask()
        } catch (_: Exception) {
            finish()
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
}
