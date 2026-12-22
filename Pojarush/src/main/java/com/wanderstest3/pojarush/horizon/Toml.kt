package com.wanderstest3.pojarush.horizon

/** Reads TOML as mod manifests write it: tables, arrays of tables, inline tables, arrays, the
 * four kinds of string, numbers and booleans (dates stay text). */
internal object Toml {
    class Bad(message: String) : IllegalArgumentException(message)

    fun parse(text: String): Map<String, Any> = Reader(text.removePrefix("\uFEFF")).document()

    @Suppress("UNCHECKED_CAST")
    fun table(value: Any?): Map<String, Any> = value as? Map<String, Any> ?: emptyMap()

    fun strings(value: Any?): List<String> = (value as? List<*>)?.filterIsInstance<String>().orEmpty()

    private class Reader(private val s: String) {
        private var i = 0

        fun document(): Map<String, Any> {
            val root = LinkedHashMap<String, Any>()
            var current: MutableMap<String, Any> = root
            while (true) {
                blank()
                if (i >= s.length) return root
                if (s[i] == '[') {
                    val many = s.startsWith("[[", i)
                    i += if (many) 2 else 1
                    val path = keys()
                    expect(if (many) "]]" else "]")
                    current = open(root, path, many)
                } else {
                    val path = keys()
                    expect("=")
                    inline()
                    into(current, path.dropLast(1))[path.last()] = value()
                }
                inline()
                if (i < s.length && s[i] == '#') comment()
                if (i < s.length && s[i] != '\n' && s[i] != '\r') fail()
            }
        }

        private fun fail(): Nothing = throw Bad("line ${s.take(i).count { it == '\n' } + 1}")

        private fun inline() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\t')) i++
        }

        private fun comment() {
            while (i < s.length && s[i] != '\n') i++
        }

        /** Spaces, line ends and comments. */
        private fun blank() {
            while (i < s.length) when (s[i]) {
                ' ', '\t', '\r', '\n' -> i++
                '#' -> comment()
                else -> return
            }
        }

        private fun expect(token: String) {
            inline()
            if (!s.startsWith(token, i)) fail()
            i += token.length
        }

        private fun keys(): List<String> {
            val out = mutableListOf<String>()
            while (true) {
                inline()
                out += key()
                inline()
                if (i < s.length && s[i] == '.') i++ else return out
            }
        }

        private fun key(): String {
            if (i >= s.length) fail()
            if (s[i] == '"' || s[i] == '\'') return string()
            val start = i
            while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_' || s[i] == '-')) i++
            if (i == start) fail()
            return s.substring(start, i)
        }

        @Suppress("UNCHECKED_CAST")
        private fun into(root: MutableMap<String, Any>, path: List<String>): MutableMap<String, Any> {
            var at = root
            for (key in path) {
                val next = at.getOrPut(key) { LinkedHashMap<String, Any>() }
                at = when (next) {
                    is MutableMap<*, *> -> next as MutableMap<String, Any>
                    is List<*> -> next.lastOrNull() as? MutableMap<String, Any> ?: fail()
                    else -> fail()
                }
            }
            return at
        }

        @Suppress("UNCHECKED_CAST")
        private fun open(root: MutableMap<String, Any>, path: List<String>, many: Boolean): MutableMap<String, Any> {
            if (!many) return into(root, path)
            val parent = into(root, path.dropLast(1))
            val list = parent.getOrPut(path.last()) { mutableListOf<Any>() } as? MutableList<Any> ?: fail()
            return LinkedHashMap<String, Any>().also { list += it }
        }

        private fun value(): Any {
            if (i >= s.length) fail()
            return when (s[i]) {
                '"', '\'' -> string()
                '[' -> array()
                '{' -> inlineTable()
                else -> scalar()
            }
        }

        private fun array(): List<Any> {
            val out = mutableListOf<Any>()
            i++
            while (true) {
                blank()
                if (i >= s.length) fail()
                if (s[i] == ']') { i++; return out }
                out += value()
                blank()
                if (i < s.length && s[i] == ',') i++
                else if (i >= s.length || s[i] != ']') fail()
            }
        }

        private fun inlineTable(): Map<String, Any> {
            val out = LinkedHashMap<String, Any>()
            i++
            while (true) {
                blank()
                if (i >= s.length) fail()
                if (s[i] == '}') { i++; return out }
                val path = keys()
                expect("=")
                blank()
                into(out, path.dropLast(1))[path.last()] = value()
                blank()
                if (i < s.length && s[i] == ',') i++
                else if (i >= s.length || s[i] != '}') fail()
            }
        }

        private fun scalar(): Any {
            val start = i
            while (i < s.length && s[i] !in ",]}#\r\n") i++
            val word = s.substring(start, i).trim()
            if (word.isEmpty()) fail()
            return when (word) {
                "true" -> true
                "false" -> false
                else -> word.replace("_", "").let { it.toLongOrNull() ?: it.toDoubleOrNull() ?: word }
            }
        }

        private fun string(): String {
            val quote = s[i]
            val triple = s.startsWith("$quote$quote$quote", i)
            if (triple) {
                i += 3
                if (s.startsWith("\r\n", i)) i += 2 else if (s.startsWith("\n", i)) i++
            } else i++
            val out = StringBuilder()
            while (true) {
                if (i >= s.length) fail()
                val c = s[i]
                when {
                    triple && s.startsWith("$quote$quote$quote", i) -> {
                        i += 3
                        // Up to two quotes may come right before the closing ones.
                        while (i < s.length && s[i] == quote) { out.append(quote); i++ }
                        return out.toString()
                    }
                    !triple && c == quote -> { i++; return out.toString() }
                    !triple && c == '\n' -> fail()
                    c == '\\' && quote == '"' -> escape(out, triple)
                    else -> { out.append(c); i++ }
                }
            }
        }

        private fun escape(out: StringBuilder, triple: Boolean) {
            i++
            if (i >= s.length) fail()
            val c = s[i++]
            when (c) {
                'b' -> out.append('\b')
                't' -> out.append('\t')
                'n' -> out.append('\n')
                'f' -> out.append('\u000C')
                'r' -> out.append('\r')
                'e' -> out.append('\u001B')
                '"', '\\' -> out.append(c)
                'u', 'U', 'x' -> {
                    val size = when (c) { 'u' -> 4; 'U' -> 8; else -> 2 }
                    val code = s.substring(i, minOf(i + size, s.length)).toIntOrNull(16) ?: fail()
                    if (!Character.isValidCodePoint(code)) fail()
                    out.appendCodePoint(code)
                    i += size
                }
                ' ', '\t', '\r', '\n' -> {
                    // A backslash at a line's end joins it with the next.
                    if (!triple) fail()
                    while (i < s.length && s[i].isWhitespace()) i++
                }
                else -> fail()
            }
        }
    }
}
