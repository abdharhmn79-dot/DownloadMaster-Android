package com.downloadmaster.core.security

/** Validates the request headers a user types for a download. */
object RequestHeaders {
    private val token = Regex("""[A-Za-z0-9!#$%&'*+.^_`|~-]+""")

    // The engine sets these itself; overriding them would corrupt ranged downloads.
    private val reserved = setOf("range", "if-range", "host", "accept-encoding", "content-length", "connection")

    /** Returns null if any entry is malformed. [custom] holds one "Name: value" per line. */
    fun build(referer: String, cookie: String, authorization: String, custom: String): Map<String, String>? {
        val result = LinkedHashMap<String, String>()
        custom.lines().filter { it.isNotBlank() }.forEach { line ->
            val name = line.substringBefore(':', "").trim()
            if (!token.matches(name) || name.lowercase() in reserved) return null
            result[name] = line.substringAfter(':').trim()
        }
        listOf("Referer" to referer, "Cookie" to cookie, "Authorization" to authorization)
            .filter { it.second.isNotBlank() }
            .forEach { (name, value) -> result[name] = value.trim() }
        // A referer may contain Arabic: it is percent-encoded when sent. Other values must be ASCII.
        val valid = result.all { (name, value) ->
            value.all { it == '\t' || it in ' '..'~' || (name.equals("Referer", true) && !it.isISOControl()) }
        }
        return result.takeIf { valid }
    }
}
