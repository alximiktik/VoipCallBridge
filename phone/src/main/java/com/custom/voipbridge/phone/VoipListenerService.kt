package com.custom.voipbridge.phone

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.ComponentName
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class VoipListenerService : NotificationListenerService() {

    data class FreshActionsResult(
        val answerPi: PendingIntent?,
        val declinePi: PendingIntent?,
        val debugInfo: String
    )

    companion object {
        @Volatile
        private var instance: VoipListenerService? = null

        private val knownPackages = mapOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp Business",
            "com.microsoft.teams" to "Teams",
            "com.radolyn.ayugram" to "AyuGram",
            "org.telegram.messenger" to "Telegram",
            "org.telegram.messenger.web" to "Telegram",
            "org.thunderdog.challegram" to "Telegram X",
            "com.instagram.android" to "Instagram",
            "com.facebook.orca" to "Messenger",
            "com.viber.voip" to "Viber"
        )

        private val answerWords = listOf(
            "answer", "accept", "ответить", "принять", "պատասխանել"
        )

        private val declineWords = listOf(
            "decline", "reject", "dismiss", "hang up", "end",
            "отклонить", "сбросить", "завершить", "մերժել", "անջատել"
        )

        fun fetchFreshActions(sbnKey: String, pkgName: String): FreshActionsResult {
            val svc = instance ?: return FreshActionsResult(null, null, "listener=null")
            val active = try {
                svc.activeNotifications ?: emptyArray()
            } catch (e: Exception) {
                return FreshActionsResult(null, null, "activeNotifErr=${e.javaClass.simpleName}")
            }

            // 1. Точное совпадение по sbn.key
            val exact = active.firstOrNull { it.key == sbnKey }
            if (exact != null) {
                val (ans, dec) = extractActionsStatic(exact.notification, exact.notification.extras)
                if (ans != null || dec != null) {
                    return FreshActionsResult(ans, dec, "src=exact")
                }
            }

            // 2. Поиск среди других уведомлений того же пакета (например, дочернее рядом с GROUP_SUMMARY)
            val samePkg = active.filter { it.packageName == pkgName }
            for (sbn in samePkg) {
                val n = sbn.notification
                val extras = n.extras ?: continue
                val isMissed = n.category == "missed_call"
                if (isMissed) continue
                val isCall = n.category == Notification.CATEGORY_CALL ||
                    extras.getString(Notification.EXTRA_TEMPLATE) ==
                    "android.app.Notification\$CallStyle"
                if (!isCall && (n.actions?.size ?: 0) < 2) continue
                val (ans, dec) = extractActionsStatic(n, extras)
                if (ans != null || dec != null) {
                    return FreshActionsResult(ans, dec, "src=pkg id=${sbn.id}")
                }
            }

            // Диагностика, если ни одно уведомление не отдало PendingIntent
            val info = if (samePkg.isEmpty()) {
                "pkgNotifs=0"
            } else {
                samePkg.joinToString(";") { sbn ->
                    val n = sbn.notification
                    val ex = n.extras
                    val callType = ex?.getInt("android.callType", -1) ?: -1
                    val isSum = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0
                    val acts = n.actions?.joinToString(",") { a ->
                        val t = a.title?.toString() ?: "null"
                        val hasPi = a.actionIntent != null
                        "$t(pi=$hasPi)"
                    } ?: "none"
                    "id=${sbn.id},cat=${n.category},ct=$callType,sum=$isSum,acts=[$acts]"
                }
            }
            return FreshActionsResult(null, null, info)
        }

        private fun extractActionsStatic(
            n: Notification,
            extras: Bundle?
        ): Pair<PendingIntent?, PendingIntent?> {
            var answerPi = if (extras != null) {
                getParcelableSafeStatic(extras, "android.answerIntent", PendingIntent::class.java)
            } else {
                null
            }
            var declinePi = if (extras != null) {
                getParcelableSafeStatic(extras, "android.declineIntent", PendingIntent::class.java)
            } else {
                null
            }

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
        private fun <T : Parcelable> getParcelableSafeStatic(
            bundle: Bundle,
            key: String,
            clazz: Class<T>
        ): T? {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                bundle.getParcelable(key, clazz)
            } else {
                bundle.getParcelable(key)
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        CallBridgeManager.isListenerConnected = true
        CallBridgeManager.log("Слушатель уведомлений подключён")
        UpdateManager.scheduleBackgroundCheck(this)
    }

    override fun onListenerDisconnected() {
        instance = null
        CallBridgeManager.isListenerConnected = false
        CallBridgeManager.log("Слушатель уведомлений отключён, запрос rebind")
        try {
            requestRebind(ComponentName(this, VoipListenerService::class.java))
        } catch (_: Exception) {
        }
        super.onListenerDisconnected()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Не останавливаем службу при смахивании MainActivity из недавних
        CallBridgeManager.log("Задача закрыта (слушатель остаётся активным)")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        CallBridgeManager.isListenerConnected = false
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        val n = sbn.notification ?: return
        val extras = n.extras ?: Bundle()

        val isMissed = n.category == "missed_call"
        if (isMissed) {
            CallBridgeManager.endCallByKey(sbn.key)
            return
        }

        val isCallCategory = n.category == Notification.CATEGORY_CALL
        val isCallStyle = extras.getString(Notification.EXTRA_TEMPLATE) ==
            "android.app.Notification\$CallStyle"
        if (!isCallCategory && !isCallStyle) return

        val appLabel = resolveAppLabel(pkg)
        if (appLabel == null) {
            CallBridgeManager.log("Звонок из неизвестного пакета: $pkg")
            return
        }

        val isOngoing = (n.flags and (
            Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE
            )) != 0
        val isGroupSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val callType = extras.getInt("android.callType", -1)
        val (answerPi, declinePi) = extractActionsStatic(n, extras)

        // Отсекаем пустое групповое резюме, только если в нём нет ни callType=1, ни кнопок
        if (isGroupSummary && callType != 1 && answerPi == null && declinePi == null) {
            return
        }

        val audioMode = try {
            getSystemService(AudioManager::class.java)?.mode
        } catch (_: Exception) {
            null
        }
        val isAudioInCall = audioMode == AudioManager.MODE_IN_COMMUNICATION ||
            audioMode == AudioManager.MODE_IN_CALL
        val audioModeLabel = when (audioMode) {
            AudioManager.MODE_IN_COMMUNICATION -> "IN_COMM"
            AudioManager.MODE_IN_CALL -> "IN_CALL"
            AudioManager.MODE_RINGTONE -> "RINGTONE"
            AudioManager.MODE_NORMAL -> "NORMAL"
            null -> "?"
            else -> "OTHER($audioMode)"
        }

        val isIncoming = when {
            callType == 1 && !isAudioInCall -> true
            callType != -1 -> false // 2 = ongoing, 3 = screening, or stale callType=1 in call
            answerPi != null && !isAudioInCall -> true
            isAudioInCall -> false
            isOngoing && declinePi == null -> (n.actions?.size ?: 0) >= 2
            else -> false
        }

        if (!isIncoming) {
            if (callType == 2 || (isOngoing && isAudioInCall)) {
                val caller = extractCaller(extras)
                CallBridgeManager.handleOngoingCall(
                    context = applicationContext,
                    sbnKey = sbn.key,
                    pkgName = pkg,
                    appLabel = appLabel,
                    caller = caller,
                    hangupPi = declinePi
                )
            } else if (callType == 3) {
                CallBridgeManager.endCallByKey(sbn.key)
            } else {
                CallBridgeManager.log(
                    "SKIP $appLabel: callType=$callType ongoing=$isOngoing sum=$isGroupSummary " +
                        "audio=$audioModeLabel actions=${n.actions?.size ?: 0} ans=${answerPi != null} " +
                        "dec=${declinePi != null} cat=${n.category ?: "null"}"
                )
            }
            return
        }

        val caller = extractCaller(extras)
        CallBridgeManager.handleIncomingCall(
            context = applicationContext,
            sbnKey = sbn.key,
            pkgName = pkg,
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
        if (pkg.contains("whatsapp", ignoreCase = true)) return "WhatsApp"
        return null
    }

    private fun extractCaller(extras: Bundle): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val person = getParcelableSafeStatic(extras, "android.callPerson", Person::class.java)
            val personName = person?.name?.toString()?.trim()
            if (!personName.isNullOrEmpty()) return personName
        }
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
        if (!title.isNullOrEmpty()) return title
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
        if (!text.isNullOrEmpty()) return text
        return "Входящий звонок"
    }
}
