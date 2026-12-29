package com.downloadmaster.feature.browser

/**
 * Domain blocking from hosts files and the domain rules of Adblock lists:
 * `||domain^`, `||domain^$third-party` and `@@||domain^`. Cosmetic and path rules are skipped.
 */
class AdFilter private constructor(
    private val blocked: Set<String>,
    private val thirdPartyOnly: Set<String>,
    private val allowed: Set<String>,
) {
    val ruleCount: Int get() = blocked.size + thirdPartyOnly.size

    fun blocks(requestHost: String, pageHost: String): Boolean {
        val host = requestHost.lowercase().trimEnd('.')
        if (host.isEmpty() || matches(allowed, host)) return false
        if (matches(blocked, host)) return true
        return matches(thirdPartyOnly, host) && site(host) != site(pageHost.lowercase())
    }

    private fun matches(rules: Set<String>, host: String): Boolean {
        var suffix = host
        while (true) {
            if (suffix in rules) return true
            val dot = suffix.indexOf('.')
            if (dot < 0) return false
            suffix = suffix.substring(dot + 1)
        }
    }

    companion object {
        private val domain = Regex("""[a-z0-9_-]+(\.[a-z0-9_-]+)+""")
        private val adblock = Regex("""(@@)?\|\|([a-z0-9._-]+)\^(\$(third-party|3p))?""")
        private val hostsPrefixes = setOf("0.0.0.0", "127.0.0.1")
        private val local = setOf("localhost.localdomain", "0.0.0.0", "127.0.0.1")
        private val secondLevel = setOf("co", "com", "net", "org", "gov", "edu", "ac")

        /** Well-known advertising hosts, so blocking works before any list is downloaded. */
        val builtIn: List<String> = listOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
            "adnxs.com", "taboola.com", "outbrain.com", "popads.net", "popcash.net", "propellerads.com",
            "adsterra.com", "exoclick.com", "exosrv.com", "juicyads.com", "trafficjunky.net",
            "amazon-adsystem.com", "criteo.com", "rubiconproject.com", "pubmatic.com", "openx.net",
            "smartadserver.com", "revcontent.com", "mgid.com", "onclickads.net", "adcash.com", "hilltopads.net",
        )

        /** The registrable domain, approximated: enough to tell a page from a third party. */
        fun site(host: String): String {
            if (host.all { it.isDigit() || it == '.' }) return host
            val labels = host.split('.')
            val take = if (labels.size > 2 && labels.last().length == 2 && labels[labels.size - 2] in secondLevel) 3 else 2
            return labels.takeLast(take).joinToString(".")
        }

        fun parse(vararg lists: String): AdFilter {
            val blocked = HashSet<String>()
            val third = HashSet<String>()
            val allowed = HashSet<String>()
            blocked.addAll(builtIn)
            lists.forEach { list ->
                list.lineSequence().forEach { raw ->
                    val line = raw.trim().lowercase()
                    if (line.isEmpty() || line.startsWith('#') || line.startsWith('!') || line.startsWith('[')) return@forEach
                    val rule = adblock.matchEntire(line)
                    if (rule != null) {
                        val host = rule.groupValues[2]
                        when {
                            rule.groupValues[1].isNotEmpty() -> allowed += host
                            rule.groupValues[3].isNotEmpty() -> third += host
                            else -> blocked += host
                        }
                        return@forEach
                    }
                    val fields = line.substringBefore('#').split(' ', '\t').filter { it.isNotEmpty() }
                    val host = when {
                        fields.size >= 2 && fields[0] in hostsPrefixes -> fields[1]
                        fields.size == 1 -> fields[0]
                        else -> return@forEach
                    }
                    if (domain.matches(host) && host !in local) blocked += host
                }
            }
            return AdFilter(blocked, third, allowed)
        }
    }
}
