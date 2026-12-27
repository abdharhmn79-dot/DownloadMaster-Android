package com.downloadmaster.feature.browser

import java.net.URLEncoder

/** Decides whether address-bar text is a web address or a search query. */
object AddressResolver {
    fun resolve(input: String): String? {
        val text = input.trim()
        return when {
            text.isEmpty() -> null
            text.startsWith("http://", true) || text.startsWith("https://", true) -> text
            text.none { it.isWhitespace() } && '.' in text && "://" !in text -> "https://$text"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(text, "UTF-8")
        }
    }
}
