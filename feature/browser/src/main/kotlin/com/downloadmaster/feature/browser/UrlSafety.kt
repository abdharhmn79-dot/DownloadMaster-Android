package com.downloadmaster.feature.browser

import java.net.URI

enum class Navigation { LOAD, ASK_EXTERNAL, BLOCK }

object UrlSafety {
    private val external = setOf("mailto", "tel", "sms", "geo")

    /** Only web pages load in the browser; a few harmless schemes may leave it after asking. */
    fun classify(url: String): Navigation = when (url.substringBefore(':', "").lowercase()) {
        "http", "https" -> Navigation.LOAD
        in external -> Navigation.ASK_EXTERNAL
        else -> Navigation.BLOCK
    }

    fun host(url: String): String = parse(url)?.host?.lowercase() ?: ""

    /** "https://host[:port]", the unit site permissions are granted to. */
    fun origin(url: String): String? {
        val uri = parse(url) ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        return if (uri.port < 0) "$scheme://$host" else "$scheme://$host:${uri.port}"
    }

    fun isSecure(url: String) = url.startsWith("https://", ignoreCase = true)

    /** Punycode names can imitate other sites, and "user@host" can hide the real host. */
    fun isSuspicious(url: String): Boolean {
        val authority = url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringAfterLast('@').lowercase()
        return '@' in authority || host.split('.').any { it.startsWith("xn--") }
    }

    /** Removes "user:password@" so credentials are never written to history or saved tabs. */
    fun withoutCredentials(url: String): String {
        val start = url.indexOf("://").takeIf { it >= 0 }?.plus(3) ?: return url
        val end = url.indexOfAny(charArrayOf('/', '?', '#'), start).takeIf { it >= 0 } ?: url.length
        val at = url.lastIndexOf('@', end - 1)
        return if (at >= start) url.substring(0, start) + url.substring(at + 1) else url
    }

    /** Set-Cookie strings that expire every cookie in a "a=1; b=2" header, for the host and its parents. */
    fun expiredCookies(cookieHeader: String, host: String): List<String> {
        val names = cookieHeader.split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }
        val labels = host.split('.')
        val domains = listOf<String?>(null) +
            (0..labels.size - 2).map { labels.drop(it).joinToString(".") }
        return names.flatMap { name ->
            domains.map { domain ->
                val secure = if (name.startsWith("__Secure-") || name.startsWith("__Host-")) "; Secure" else ""
                "$name=; Max-Age=0; Path=/$secure" + (domain?.let { "; Domain=$it" } ?: "")
            }
        }
    }

    private fun parse(url: String): URI? = try {
        // Spaces and Arabic text in paths are common; only the scheme and authority matter here.
        val start = url.indexOf("://")
        if (start < 0) null else {
            val end = url.indexOfAny(charArrayOf('/', '?', '#'), start + 3).takeIf { it >= 0 } ?: url.length
            URI(url.substring(0, end))
        }
    } catch (_: java.net.URISyntaxException) {
        null
    }
}
