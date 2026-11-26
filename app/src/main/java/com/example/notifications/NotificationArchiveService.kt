package com.example.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.AiSmsApplication
import com.example.core.compat.AndroidCompat
import com.example.core.links.LinkExtractor
import com.example.core.links.LiveNotificationIntentCache
import com.example.data.local.NotificationItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

class NotificationArchiveService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        activeInstance = WeakReference(this)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = WeakReference(this)
        val app = applicationContext as? AiSmsApplication ?: return
        serviceScope.launch {
            runCatching {
                app.container.notificationRepository.purgeExcludedPackages(
                    SmsAppExclusion.getExcludedSmsPackages(this@NotificationArchiveService)
                )
            }
            syncActiveNotificationsInternal()
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        runCatching {
            requestRebind(ComponentName(this, NotificationArchiveService::class.java))
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        serviceScope.launch {
            processStatusBarNotification(sbn)
        }
    }

    private suspend fun syncActiveNotificationsInternal() {
        val active = runCatching { activeNotifications }.getOrNull() ?: return
        for (sbn in active) {
            processStatusBarNotification(sbn)
        }
    }

    private suspend fun processStatusBarNotification(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (SmsAppExclusion.isSmsPackage(this, pkg)) return

        val notification = sbn.notification ?: return
        val extras = notification.extras ?: Bundle.EMPTY

        val titleCs = extras.getCharSequence(Notification.EXTRA_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG)
        val bigTextCs = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
        val textCs = extras.getCharSequence(Notification.EXTRA_TEXT)
        val subTextCs = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)
        val summaryTextCs = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)
        val infoTextCs = extras.getCharSequence(Notification.EXTRA_INFO_TEXT)

        val title = titleCs?.toString()?.trim().orEmpty()
        val bigText = bigTextCs?.toString()?.trim().orEmpty()
        val text = textCs?.toString()?.trim().orEmpty()
        val subText = (subTextCs ?: summaryTextCs ?: infoTextCs)?.toString()?.trim().orEmpty()

        val inboxLines = extractInboxLines(extras)
        val messagingLines = extractMessagingLines(extras)
        val ticker = notification.tickerText?.toString()?.trim().orEmpty()

        val body = listOf(
            messagingLines,
            bigText,
            inboxLines,
            text,
            ticker
        ).firstOrNull { it.isNotBlank() }.orEmpty()

        if (title.isBlank() && body.isBlank()) return

        // Skip empty group-summary placeholders that carry no actual body lines
        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        if (isGroupSummary && body.isBlank()) return

        val appName = resolveAppName(pkg)
        val senderOrTitle = title.ifBlank { appName }
        val timestamp = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        val key = sbn.key ?: "$pkg:${sbn.id}"

        val extractedUrlsList = LinkExtractor.extractUrlsFromNotification(
            notification = notification,
            fallbackTexts = arrayOf(titleCs, bigTextCs, textCs, subTextCs, summaryTextCs, infoTextCs, notification.tickerText)
        )
        val serializedUrls = LinkExtractor.serializeUrls(extractedUrlsList)
        LiveNotificationIntentCache.put(key, notification.contentIntent)

        val app = applicationContext as? AiSmsApplication ?: return
        try {
            val settings = app.container.settingsRepository.getCurrentSettings()
            if (!settings.captureNotifications) return
            if (pkg in settings.notificationBlockListPackages) return
            if (settings.notificationBlockListKeywords.any { kw ->
                kw.isNotBlank() && (title.contains(kw, true) || body.contains(kw, true) || appName.contains(kw, true))
            }) return

            app.container.notificationRepository.saveIfNotDuplicate(
                NotificationItem(
                    notificationKey = key,
                    threadId = "$pkg:$senderOrTitle",
                    sender = senderOrTitle,
                    packageName = pkg,
                    appName = appName,
                    senderOrTitle = senderOrTitle,
                    body = body.ifBlank { senderOrTitle },
                    subText = subText,
                    extractedUrls = serializedUrls,
                    timestamp = timestamp,
                    isRead = false
                )
            )
        } catch (e: Exception) {
            Log.e("NotificationArchiveSvc", "Failed archiving notification", e)
        }
    }

    @Suppress("DEPRECATION")
    private fun extractInboxLines(extras: Bundle): String {
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES) ?: return ""
        return lines.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
            .joinToString("\n")
    }

    @Suppress("DEPRECATION")
    private fun extractMessagingLines(extras: Bundle): String {
        val raw = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return ""
        return raw.mapNotNull { parcel ->
            val bundle = parcel as? Bundle ?: return@mapNotNull null
            val msgText = bundle.getCharSequence("text")?.toString()?.trim().orEmpty()
            val sender = bundle.getCharSequence("sender")?.toString()?.trim().orEmpty()
            when {
                sender.isNotEmpty() && msgText.isNotEmpty() -> "$sender: $msgText"
                msgText.isNotEmpty() -> msgText
                else -> null
            }
        }.joinToString("\n")
    }

    private fun resolveAppName(packageName: String): String {
        return try {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            packageName.substringAfterLast('.')
        } catch (_: Exception) {
            packageName
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (activeInstance?.get() === this) {
            activeInstance = null
        }
        serviceScope.cancel()
    }

    companion object {
        @Volatile
        private var activeInstance: WeakReference<NotificationArchiveService>? = null

        fun requestRebindAndSync(context: Context) {
            if (!AndroidCompat.isNotificationListenerEnabled(context)) return
            runCatching {
                requestRebind(ComponentName(context, NotificationArchiveService::class.java))
            }
            val instance = activeInstance?.get() ?: return
            instance.serviceScope.launch {
                val app = context.applicationContext as? AiSmsApplication
                if (app != null) {
                    runCatching {
                        app.container.notificationRepository.purgeExcludedPackages(
                            SmsAppExclusion.getExcludedSmsPackages(context)
                        )
                    }
                }
                instance.syncActiveNotificationsInternal()
            }
        }
    }
}
