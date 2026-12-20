package com.custom.voipbridge.phone

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View

class TrampolineActivity : Activity() {

    companion object {
        const val EXTRA_REQ_ID = "extra_req_id"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var dispatched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
        setContentView(View(this))
    }

    override fun onResume() {
        super.onResume()
        if (dispatched) return
        dispatched = true

        val reqId = intent?.getStringExtra(EXTRA_REQ_ID).orEmpty()
        window.decorView.post {
            CallBridgeManager.executeTrampolineAction(this, reqId)
            // Даём ActivityTaskManager время завершить запуск окна мессенджера до закрытия трамплина
            handler.postDelayed({
                try {
                    finishAndRemoveTask()
                    @Suppress("DEPRECATION")
                    overridePendingTransition(0, 0)
                } catch (_: Exception) {
                    finish()
                }
            }, 850L)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
