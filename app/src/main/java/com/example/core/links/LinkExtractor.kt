package com.example.core.links

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Spanned
import android.text.style.URLSpan
import java.util.concurrent.ConcurrentHashMap

object LinkExtractor {

    private val urlRegex = Regex(
        """(?i)\b(?:https?://|intent://|tg://|whatsapp://|rubika://|eitaa://|bale://|snapp://|digikala://|divar://|torob://|instagram://|market://|mailto:|tel:|www\.)[^\s<>"'\]\)،؛؟«»]+"""
    )

    private val htmlHrefRegex = Regex(
        """(?i)<a\s+[^>]*href\s*=\s*["']([^"']+)["']""",
        setOf(RegexOption.IGNORE_CASE)
    )

    private val blockedSchemes = setOf("file", "content", "javascript", "data", "android.resource")

    fun extractUrlsFromTexts(vararg texts: CharSequence?): List<String> {
        val found = linkedSetOf<String>()
        for (raw in texts) {
            if (raw.isNullOrBlank()) continue

            // Extract hidden URLSpans from Spanned / HTML-formatted notification texts
            if (raw is Spanned) {
                val spans = raw.getSpans(0, raw.length, URLSpan::class.java)
                for (span in spans) {
                    val cleaned = cleanUrl(span.url.orEmpty())
                    if (isAllowedUrl(cleaned)) {
                        found.add(cleaned)
                    }
                }
            }

            val rawStr = raw.toString()
            htmlHrefRegex.findAll(rawStr).forEach { match ->
                val cleaned = cleanUrl(match.groupValues.getOrNull(1).orEmpty())
                if (isAllowedUrl(cleaned)) {
                    found.add(cleaned)
                }
            }

            urlRegex.findAll(rawStr).forEach { match ->
                val cleaned = cleanUrl(match.value)
                if (isAllowedUrl(cleaned)) {
                    found.add(cleaned)
                }
            }
        }
        return found.toList()
    }

    fun extractUrlsFromNotification(
        notification: Notification,
        vararg fallbackTexts: CharSequence?
    ): List<String> {
        val collected = mutableListOf<CharSequence?>()
        collected.addAll(fallbackTexts)
        notification.tickerText?.let { collected.add(it) }

        collectBundleValues(notification.extras, collected, depth = 0)

        @Suppress("DEPRECATION")
        notification.actions?.forEach { action ->
            action.title?.let { collected.add(it) }
            collectBundleValues(action.extras, collected, depth = 0)
        }

        return extractUrlsFromTexts(*collected.toTypedArray())
    }

    @Suppress("DEPRECATION")
    private fun collectBundleValues(bundle: Bundle?, out: MutableList<CharSequence?>, depth: Int) {
        if (bundle == null || depth > 3) return
        val keys = runCatching { bundle.keySet() }.getOrNull() ?: return
        for (key in keys) {
            val value = runCatching { bundle.get(key) }.getOrNull() ?: continue
            when (value) {
                is CharSequence -> out.add(value)
                is Uri -> out.add(value.toString())
                is Bundle -> collectBundleValues(value, out, depth + 1)
                is Array<*> -> value.forEach { item ->
                    when (item) {
                        is CharSequence -> out.add(item)
                        is Bundle -> collectBundleValues(item, out, depth + 1)
                        is Uri -> out.add(item.toString())
                    }
                }
                is Iterable<*> -> value.forEach { item ->
                    when (item) {
                        is CharSequence -> out.add(item)
                        is Bundle -> collectBundleValues(item, out, depth + 1)
                        is Uri -> out.add(item.toString())
                    }
                }
            }
        }
    }

    fun serializeUrls(urls: List<String>): String =
        urls.distinct().joinToString("\n")

    fun parseSerializedUrls(serialized: String, vararg extraTexts: CharSequence?): List<String> {
        val saved = serialized
            .lineSequence()
            .map { cleanUrl(it) }
            .filter { isAllowedUrl(it) }
            .toList()
        val fromTexts = extractUrlsFromTexts(*extraTexts)
        return (saved + fromTexts).distinct()
    }

    fun cleanUrl(raw: String): String {
        var u = raw.trim().trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '،', '؛', '؟', '»', '«')
        if (u.startsWith("www.", ignoreCase = true)) {
            u = "https://$u"
        }
        return u
    }

    private fun isAllowedUrl(cleaned: String): Boolean {
        if (cleaned.isBlank()) return false
        val scheme = runCatching { Uri.parse(cleaned).scheme?.lowercase() }.getOrNull()
        if (scheme.isNullOrBlank()) return false
        return scheme !in blockedSchemes
    }

    fun openUrlSafely(context: Context, rawUrl: String): Boolean {
        val normalized = cleanUrl(rawUrl)
        if (!isAllowedUrl(normalized)) return false
        val uri = runCatching { Uri.parse(normalized) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme in blockedSchemes) return false

        if (scheme == "intent") {
            return runCatching {
                val parsedIntent = Intent.parseUri(normalized, Intent.URI_INTENT_SCHEME).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    component = null
                    selector = null
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val resolved = parsedIntent.resolveActivity(context.packageManager)
                if (resolved != null) {
                    context.startActivity(parsedIntent)
                    true
                } else {
                    val fallbackUrl = parsedIntent.getStringExtra("browser_fallback_url")
                    if (!fallbackUrl.isNullOrBlank()) {
                        openUrlSafely(context, fallbackUrl)
                    } else {
                        false
                    }
                }
            }.getOrDefault(false)
        }

        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun openPackageApp(context: Context, packageName: String): Boolean {
        if (packageName.isBlank()) return false
        return runCatching {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } ?: return false
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }

    fun openNotificationTarget(
        context: Context,
        notificationKey: String,
        packageName: String,
        primaryUrl: String?
    ): Boolean {
        if (LiveNotificationIntentCache.launch(context, notificationKey)) return true
        if (!primaryUrl.isNullOrBlank() && openUrlSafely(context, primaryUrl)) return true
        return openPackageApp(context, packageName)
    }
}

object LiveNotificationIntentCache {
    private val cache = ConcurrentHashMap<String, PendingIntent>()

    fun put(notificationKey: String, pendingIntent: PendingIntent?) {
        if (notificationKey.isBlank() || pendingIntent == null) return
        if (cache.size > 300) {
            cache.clear()
        }
        cache[notificationKey] = pendingIntent
    }

    fun hasIntent(notificationKey: String): Boolean =
        cache.containsKey(notificationKey)

    fun launch(context: Context, notificationKey: String): Boolean {
        val pi = cache[notificationKey] ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val opts = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                pi.send(context, 0, null, null, null, null, opts.toBundle())
            } else {
                pi.send()
            }
            true
        }.getOrElse {
            runCatching {
                pi.send()
                true
            }.getOrDefault(false)
        }
    }

    fun launch(notificationKey: String): Boolean {
        val pi = cache[notificationKey] ?: return false
        return runCatching {
            pi.send()
            true
        }.getOrDefault(false)
    }
}
