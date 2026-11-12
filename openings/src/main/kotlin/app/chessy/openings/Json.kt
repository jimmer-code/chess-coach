package app.chessy.openings

/**
 * 极小 JSON 解析器：只服务本模块的两个资源文件（对象、数组、字符串、整数、布尔、null）。
 *
 * 之所以不引入序列化库：资源格式固定、体积不到 1MB，手写解析足够快，也少一个运行时依赖。
 * 解析结果是 `Map<String, Any?>` / `List<Any?>` / `String` / `Long` / `Boolean` / `null`。
 */
internal object Json {

    fun parse(text: String): Any? {
        val reader = Reader(text)
        val value = reader.readValue()
        reader.skipWhitespace()
        check(reader.atEnd()) { "JSON 末尾有多余内容（位置 ${reader.pos}）" }
        return value
    }

    private class Reader(private val text: String) {
        var pos = 0
            private set

        fun atEnd(): Boolean = pos >= text.length

        fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun readValue(): Any? {
            skipWhitespace()
            check(pos < text.length) { "JSON 意外结束" }
            return when (val c = text[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                else -> if (c == '-' || c.isDigit()) readNumber() else fail("非法字符 '$c'")
            }
        }

        private fun readObject(): Map<String, Any?> {
            expect('{')
            val result = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return result
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                expect(':')
                result[key] = readValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return result
                    }
                    else -> fail("对象里缺少 ',' 或 '}'")
                }
            }
        }

        private fun readArray(): List<Any?> {
            expect('[')
            val result = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return result
            }
            while (true) {
                result.add(readValue())
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return result
                    }
                    else -> fail("数组里缺少 ',' 或 ']'")
                }
            }
        }

        private fun readString(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                check(pos < text.length) { "字符串未闭合" }
                when (val c = text[pos++]) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        check(pos < text.length) { "转义符未结束" }
                        when (val esc = text[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                check(pos + 4 <= text.length) { "\\u 转义不完整" }
                                sb.append(text.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> fail("不支持的转义 '\\$esc'")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun readNumber(): Any {
            val start = pos
            if (peek() == '-') pos++
            while (pos < text.length && text[pos].isDigit()) pos++
            if (pos < text.length && text[pos] == '.') {
                pos++
                while (pos < text.length && text[pos].isDigit()) pos++
                return text.substring(start, pos).toDouble()
            }
            return text.substring(start, pos).toLong()
        }

        private fun readLiteral(literal: String, value: Any?): Any? {
            check(text.startsWith(literal, pos)) { "非法字面量，位置 $pos" }
            pos += literal.length
            return value
        }

        private fun peek(): Char {
            check(pos < text.length) { "JSON 意外结束" }
            return text[pos]
        }

        private fun expect(c: Char) {
            check(peek() == c) { "期望 '$c'，实际 '${peek()}'（位置 $pos）" }
            pos++
        }

        private fun fail(message: String): Nothing = error("$message（位置 $pos）")
    }
}
