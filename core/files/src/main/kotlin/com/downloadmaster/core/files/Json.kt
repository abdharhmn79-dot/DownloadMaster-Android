package com.downloadmaster.core.files

/** A small JSON reader for package manifests: maps, lists, strings, numbers, booleans and null. */
object Json {
    /** Quotes [text] as a JSON string. */
    fun quote(text: String): String = buildString {
        append('"')
        text.forEach { c ->
            when {
                c == '"' || c == '\\' -> append('\\').append(c)
                c < ' ' -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
                else -> append(c)
            }
        }
        append('"')
    }

    fun parse(text: String): Any? {
        val reader = Reader(text.removePrefix("\uFEFF"))
        val value = reader.value(0)
        reader.space()
        require(reader.done()) { "Unexpected text after JSON" }
        return value
    }

    private class Reader(private val text: String) {
        private var at = 0

        fun done() = at >= text.length

        fun space() {
            while (!done() && text[at].isWhitespace()) at++
        }

        private fun expect(char: Char) {
            space()
            require(!done() && text[at] == char) { "Expected $char" }
            at++
        }

        private fun take(char: Char): Boolean {
            space()
            if (done() || text[at] != char) return false
            at++
            return true
        }

        fun value(depth: Int): Any? {
            require(depth < 32) { "JSON is nested too deeply" }
            space()
            require(!done()) { "Unexpected end" }
            return when (text[at]) {
                '{' -> {
                    at++
                    val map = LinkedHashMap<String, Any?>()
                    if (!take('}')) {
                        do {
                            space()
                            val key = string()
                            expect(':')
                            map[key] = value(depth + 1)
                        } while (take(','))
                        expect('}')
                    }
                    map
                }
                '[' -> {
                    at++
                    val list = mutableListOf<Any?>()
                    if (!take(']')) {
                        do list.add(value(depth + 1)) while (take(','))
                        expect(']')
                    }
                    list
                }
                '"' -> string()
                else -> literal()
            }
        }

        private fun string(): String {
            require(!done() && text[at] == '"') { "Expected a string" }
            at++
            val out = StringBuilder()
            while (true) {
                require(!done()) { "Unterminated string" }
                val char = text[at++]
                if (char == '"') return out.toString()
                if (char != '\\') {
                    out.append(char)
                    continue
                }
                require(!done()) { "Unterminated escape" }
                when (val escaped = text[at++]) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    'r' -> out.append('\r')
                    'b' -> out.append('\b')
                    'f' -> out.append('\u000C')
                    'u' -> {
                        require(at + 4 <= text.length) { "Bad unicode escape" }
                        out.append(text.substring(at, at + 4).toInt(16).toChar())
                        at += 4
                    }
                    else -> out.append(escaped)
                }
            }
        }

        private fun literal(): Any? {
            val start = at
            while (!done() && text[at] !in ",]}" && !text[at].isWhitespace()) at++
            return when (val word = text.substring(start, at)) {
                "true" -> true
                "false" -> false
                "null" -> null
                else -> word.toLongOrNull() ?: word.toDouble()
            }
        }
    }
}
