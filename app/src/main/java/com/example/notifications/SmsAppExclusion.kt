package com.example.notifications

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Telephony

/**
 * Identifies Android SMS/MMS packages (the device default SMS app, SMS_DELIVER receivers,
 * our own app, and known stock OEM SMS apps) so incoming SMS alerts are excluded from
 * the third-party Notification Archive.
 */
object SmsAppExclusion {

    private val knownSmsPackages = setOf(
        "com.google.android.apps.messaging",
        "com.android.mms",
        "com.android.messaging",
        "com.samsung.android.messaging",
        "com.miui.mms",
        "com.oneplus.mms",
        "com.huawei.message",
        "com.oppo.mms",
        "com.coloros.mms",
        "com.vivo.mms",
        "com.sonyericsson.conversations",
        "com.motorola.messaging",
        "com.lge.message",
        "com.asus.message",
        "com.htc.sense.mms",
        "com.android.providers.telephony",
        "com.android.mms.service"
    )

    fun getExcludedSmsPackages(context: Context): Set<String> {
        val excluded = linkedSetOf<String>()
        excluded.add(context.packageName)
        excluded.addAll(knownSmsPackages)

        runCatching {
            Telephony.Sms.getDefaultSmsPackage(context)
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { excluded.add(it) }

        val pm = context.packageManager
        runCatching {
            val smsDeliverIntent = Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION)
            @Suppress("DEPRECATION")
            pm.queryBroadcastReceivers(smsDeliverIntent, 0).forEach { info ->
                info.activityInfo?.packageName?.takeIf { it.isNotBlank() }?.let { excluded.add(it) }
            }
        }

        runCatching {
            val smsToIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(smsToIntent, 0).forEach { info ->
                val pkg = info.activityInfo?.packageName
                // Only add dedicated SMS handlers; avoid generic share targets if any
                if (!pkg.isNullOrBlank() && (pkg.contains("sms", ignoreCase = true) ||
                        pkg.contains("mms", ignoreCase = true) ||
                        pkg.contains("messag", ignoreCase = true))
                ) {
                    excluded.add(pkg)
                }
            }
        }

        return excluded
    }

    fun isSmsPackage(context: Context, packageName: String): Boolean {
        if (packageName.isBlank()) return false
        return packageName in getExcludedSmsPackages(context)
    }
}
