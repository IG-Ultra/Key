package org.lineageos.pckeymapper.core

class JsonException(message: String) : Exception(message)

/**
 * A small JSON reader and writer for profile files, so the core needs no library. Values are Map,
 * List, String, Double, Boolean and null.
 */
object MiniJson {
    fun parse(text: String): Any? {
        val reader = Reader(text)
        val value = reader.readValue()
        reader.requireEnd()
        return value
    }

    fun write(value: Any?, indent: String = ""): String = when (value) {
        null -> "null"
        is String -> quote(value)
        is Boolean -> value.toString()
        is Int, is Long -> value.toString()
        is Number -> formatNumber(value.toDouble())
        is Map<*, *> -> writeMap(value, indent)
        is List<*> -> writeList(value, indent)
        else -> throw JsonException("Cannot write ${value::class.simpleName}")
    }

    private fun formatNumber(value: Double): String =
        if (value == Math.floor(value) && Math.abs(value) < 1e9) value.toLong().toString() else value.toString()

    private fun writeMap(map: Map<*, *>, indent: String): String {
        if (map.isEmpty()) return "{}"
        val inner = "$indent  "
        val body = map.entries.joinToString(",\n") { "$inner${quote(it.key.toString())}: ${write(it.value, inner)}" }
        return "{\n$body\n$indent}"
    }

    private fun writeList(list: List<*>, indent: String): String {
        if (list.isEmpty()) return "[]"
        val inner = "$indent  "
        val body = list.joinToString(",\n") { "$inner${write(it, inner)}" }
        return "[\n$body\n$indent]"
    }

    private val ESCAPES: Map<Char, String> = mapOf(
        '"' to "\\\"", '\\' to "\\\\", '\n' to "\\n", '\r' to "\\r", '\t' to "\\t", '\b' to "\\b",
        '\u000C' to "\\f",
    )

    private fun quote(text: String): String {
        val out = StringBuilder("\"")
        text.forEach { c ->
            val escaped = ESCAPES[c]
            when {
                escaped != null -> out.append(escaped)
                c < ' ' -> out.append("\\u%04x".format(c.code))
                else -> out.append(c)
            }
        }
        return out.append('"').toString()
    }

    private class Reader(private val text: String) {
        private var pos = 0

        fun requireEnd() {
            skipSpace()
            if (pos != text.length) fail("Unexpected text after the value")
        }

        fun readValue(): Any? {
            skipSpace()
            val c = peek() ?: fail("Unexpected end")
            return when {
                c == '{' -> readObject()
                c == '[' -> readArray()
                c == '"' -> readString()
                c == 't' -> readWord("true", true)
                c == 'f' -> readWord("false", false)
                c == 'n' -> readWord("null", null)
                else -> readNumber()
            }
        }

        private fun readObject(): Map<String, Any?> {
            val map = linkedMapOf<String, Any?>()
            pos++
            skipSpace()
            if (consumeIf('}')) return map
            do {
                skipSpace()
                val key = readString()
                skipSpace()
                expect(':')
                map[key] = readValue()
                skipSpace()
            } while (consumeIf(','))
            expect('}')
            return map
        }

        private fun readArray(): List<Any?> {
            val list = mutableListOf<Any?>()
            pos++
            skipSpace()
            if (consumeIf(']')) return list
            do {
                list.add(readValue())
                skipSpace()
            } while (consumeIf(','))
            expect(']')
            return list
        }

        private fun readString(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                val c = next() ?: fail("Unterminated string")
                if (c == '"') return out.toString()
                out.append(if (c == '\\') readEscape() else c)
            }
        }

        private fun readEscape(): Char = when (val e = next() ?: fail("Unterminated escape")) {
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            'b' -> '\b'
            'f' -> '\u000C'
            'u' -> readHex4()
            '"', '\\', '/' -> e
            else -> fail("Bad escape")
        }

        private fun readHex4(): Char {
            if (pos + 4 > text.length) fail("Bad unicode escape")
            val code = text.substring(pos, pos + 4).toIntOrNull(16) ?: fail("Bad unicode escape")
            pos += 4
            return code.toChar()
        }

        private fun readWord(word: String, value: Any?): Any? {
            if (!text.startsWith(word, pos)) fail("Unexpected word")
            pos += word.length
            return value
        }

        private fun readNumber(): Double {
            val start = pos
            while (pos < text.length && text[pos] in NUMBER_CHARS) pos++
            return text.substring(start, pos).toDoubleOrNull() ?: fail("Bad number")
        }

        private fun skipSpace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        private fun peek(): Char? = text.getOrNull(pos)

        private fun next(): Char? = text.getOrNull(pos)?.also { pos++ }

        private fun consumeIf(c: Char): Boolean {
            if (peek() != c) return false
            pos++
            return true
        }

        private fun expect(c: Char) {
            if (!consumeIf(c)) fail("Expected '$c'")
        }

        private fun fail(message: String): Nothing = throw JsonException("$message at $pos")

        private companion object {
            const val NUMBER_CHARS = "+-0123456789.eE"
        }
    }
}
