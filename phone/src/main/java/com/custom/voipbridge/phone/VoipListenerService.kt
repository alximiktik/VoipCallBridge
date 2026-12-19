package com.custom.voipbridge.phone

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class VoipListenerService : NotificationListenerService() {

    private val knownPackages = mapOf(
        "com.whatsapp" to "WhatsApp",
        "com.whatsapp.w4b" to "WA Business",
        "com.microsoft.teams" to "Teams",
        "com.radolyn.ayugram" to "AyuGram",
        "org.telegram.messenger" to "Telegram",
        "org.telegram.messenger.web" to "Telegram",
        "org.telegram.plus" to "Telegram"
    )

    private val answerWords = listOf(
        "answer", "accept", "ответить", "принять", "պատասխանել"
    )
    private val declineWords = listOf(
        "decline", "reject", "dismiss", "hang up", "end",
        "отклонить", "сбросить", "завершить", "մերժել", "անջատել"
    )

    override fun onListenerConnected() {
        super.onListenerConnected()
        CallBridgeManager.isListenerConnected = true
        CallBridgeManager.log("Служба уведомлений подключена")
    }

    override fun onListenerDisconnected() {
        CallBridgeManager.isListenerConnected = false
        CallBridgeManager.log("Служба уведомлений отключена")
        try {
            requestRebind(ComponentName(this, VoipListenerService::class.java))
        } catch (_: Exception) {
        }
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val n = sbn.notification ?: return
        val extras = n.extras ?: return

        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        if (n.category == "missed_call") {
            CallBridgeManager.endCallByKey(sbn.key)
            return
        }

        val isCallCategory = n.category == Notification.CATEGORY_CALL
        val template = extras.getString(Notification.EXTRA_TEMPLATE)
        val isCallStyle = template == "android.app.Notification\$CallStyle"
        if (!isCallCategory && !isCallStyle) return

        val appLabel = resolveAppLabel(sbn.packageName)
        if (appLabel == null) {
            CallBridgeManager.log("Звонок из неизвестного пакета: ${sbn.packageName}")
            return
        }

        // 1 = incoming, 2 = ongoing (принят на телефоне), 3 = screening
        val callType = extras.getInt("android.callType", -1)
        if (callType == 2 || callType == 3) {
            CallBridgeManager.endCallByKey(sbn.key)
            return
        }

        val isOngoing = (n.flags and
            (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE)) != 0
        val (answerPi, declinePi) = extractActions(n, extras)

        // Не требуем FLAG_ONGOING_EVENT: AyuGram шлёт звонок только с HIGH_PRIORITY
        val isIncoming = when {
            callType != -1 -> callType == 1
            answerPi != null -> true
            isOngoing -> (n.actions?.size ?: 0) >= 2
            else -> false
        }
        if (!isIncoming) {
            CallBridgeManager.endCallByKey(sbn.key)
            CallBridgeManager.log(
                "SKIP $appLabel: flags=0x${n.flags.toString(16)} type=$callType " +
                    "actions=${n.actions?.size ?: 0} ans=${answerPi != null} " +
                    "dec=${declinePi != null} cat=${n.category ?: "null"}"
            )
            return
        }

        val caller = extractCaller(extras)
        CallBridgeManager.handleIncomingCall(
            context = this,
            sbnKey = sbn.key,
            appLabel = appLabel,
            caller = caller,
            answerPi = answerPi,
            declinePi = declinePi
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        CallBridgeManager.endCallByKey(sbn.key)
    }

    private fun resolveAppLabel(pkg: String): String? {
        knownPackages[pkg]?.let { return it }
        if (pkg.contains("ayugram", ignoreCase = true)) return "AyuGram"
        if (pkg.contains("telegram", ignoreCase = true)) return "Telegram"
        return null
    }

    private fun extractCaller(extras: Bundle): String {
        extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?.takeIf { it.isNotBlank() }?.let { return it }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val person = getParcelableSafe(extras, "android.callPerson", Person::class.java)
            person?.name?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
        }

        return "Incoming call"
    }

    private fun extractActions(
        n: Notification,
        extras: Bundle
    ): Pair<PendingIntent?, PendingIntent?> {
        var answerPi = getParcelableSafe(extras, "android.answerIntent", PendingIntent::class.java)
        var declinePi = getParcelableSafe(extras, "android.declineIntent", PendingIntent::class.java)

        val actions = n.actions ?: emptyArray()
        for (action in actions) {
            val title = action.title?.toString()?.lowercase().orEmpty()
            if (answerPi == null && answerWords.any { title.contains(it) }) {
                answerPi = action.actionIntent
            } else if (declinePi == null && declineWords.any { title.contains(it) }) {
                declinePi = action.actionIntent
            }
        }
        return answerPi to declinePi
    }

    @Suppress("DEPRECATION")
    private fun <T : Parcelable> getParcelableSafe(
        extras: Bundle,
        key: String,
        clazz: Class<T>
    ): T? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(key, clazz)
        } else {
            extras.getParcelable(key)
        }
    }
}
