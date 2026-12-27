package com.downloadmaster.core.security

import java.net.URLDecoder

/** Turns untrusted server or URL text into a safe single-segment file name. */
object FileNames {
    private const val FALLBACK = "download"
    private const val MAX_BYTES = 200
    private val forbidden = Regex("""[\\/:*?"<>|\p{Cntrl}\u200E\u200F\u202A-\u202E\u2066-\u2069]""")

    fun sanitize(name: String): String {
        val cleaned = name.replace(forbidden, "_").trim().trimStart('.', ' ').trimEnd('.', ' ')
        if (cleaned.isEmpty()) return FALLBACK
        if (cleaned.utf8Size() <= MAX_BYTES) return cleaned
        val dot = cleaned.lastIndexOf('.')
        val extension = if (dot > 0 && cleaned.length - dot <= 16) cleaned.substring(dot) else ""
        return cleaned.dropLast(extension.length).takeUtf8(MAX_BYTES - extension.utf8Size()) + extension
    }

    fun fromUrl(url: String): String {
        val path = url.substringBefore('#').substringBefore('?').substringAfter("://")
        val last = if ('/' in path) path.substringAfterLast('/') else ""
        return sanitize(decode(last))
    }

    fun fromContentDisposition(header: String?): String? {
        if (header == null) return null
        Regex("""filename\*\s*=\s*UTF-8''([^;]+)""", RegexOption.IGNORE_CASE).find(header)
            ?.let { return sanitize(decode(it.groupValues[1].trim())) }
        val plain = Regex("""filename\s*=\s*(?:"([^"]*)"|([^;]+))""", RegexOption.IGNORE_CASE).find(header)
            ?: return null
        val value = plain.groupValues[1].ifEmpty { plain.groupValues[2] }.trim()
        return value.takeIf { it.isNotEmpty() }?.let(::sanitize)
    }

    private fun decode(value: String): String = try {
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
    } catch (_: IllegalArgumentException) {
        value
    }

    private fun String.utf8Size() = toByteArray(Charsets.UTF_8).size

    private fun String.takeUtf8(limit: Int): String {
        val result = StringBuilder()
        var used = 0
        var index = 0
        while (index < length) {
            val codePoint = codePointAt(index)
            val piece = String(Character.toChars(codePoint))
            used += piece.utf8Size()
            if (used > limit) break
            result.append(piece)
            index += Character.charCount(codePoint)
        }
        return result.toString()
    }
}
