package kr.donian.otpvault.core

// 의존성 없는 아주 작은 JSON 도구. 객체는 LinkedHashMap, 배열은 ArrayList, 숫자는 Long(정수) 또는 Double 로 읽는다.
// 암호화 헤더(AAD)와 동기화 비교 문자열은 PC 확장프로그램의 JSON.stringify 와 글자 단위로 같아야 하므로 형식을 맞춰 두었다.
object Json {
    fun parse(text: String): Any? {
        val p = Parser(text)
        p.ws()
        val v = p.value()
        p.ws()
        if (p.i != text.length) throw IllegalArgumentException("JSON 뒤에 남는 내용이 있습니다")
        return v
    }

    fun stringify(v: Any?, sortKeys: Boolean = false): String { val sb = StringBuilder(); write(sb, v, sortKeys); return sb.toString() }

    fun quote(s: String): String { val sb = StringBuilder(); quoteTo(sb, s); return sb.toString() }

    private fun quoteTo(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\b' -> sb.append("\\b")
                c == '\u000C' -> sb.append("\\f")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u").append(String.format("%04x", c.code))
                else -> sb.append(c)
            }
        }
        sb.append('"')
    }

    private fun write(sb: StringBuilder, v: Any?, sortKeys: Boolean) {
        when (v) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (v) "true" else "false")
            is String -> quoteTo(sb, v)
            is Int, is Long, is Short, is Byte -> sb.append(v.toString())
            is Double -> sb.append(if (v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong().toString() else v.toString())
            is Float -> write(sb, v.toDouble(), sortKeys)
            is Map<*, *> -> {
                sb.append('{')
                val keys = v.keys.map { it as String }.let { if (sortKeys) it.sorted() else it }
                var first = true
                for (k in keys) {
                    if (!first) sb.append(',')
                    first = false
                    quoteTo(sb, k); sb.append(':'); write(sb, v[k], sortKeys)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (x in v) { if (!first) sb.append(','); first = false; write(sb, x, sortKeys) }
                sb.append(']')
            }
            else -> throw IllegalArgumentException("JSON으로 바꿀 수 없는 값: " + v::class.java.name)
        }
    }

    private class Parser(val s: String) {
        var i = 0
        fun ws() { while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++ }
        fun fail(msg: String): Nothing = throw IllegalArgumentException("JSON 오류($i): $msg")
        fun value(): Any? {
            ws()
            if (i >= s.length) fail("끝났습니다")
            return when (val c = s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else fail("알 수 없는 글자 $c")
            }
        }
        fun lit(w: String, v: Any?): Any? { if (!s.startsWith(w, i)) fail("잘못된 값"); i += w.length; return v }
        fun obj(): Any? {
            val m = LinkedHashMap<String, Any?>()
            i++; ws()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                ws(); if (i >= s.length || s[i] != '"') fail("키가 필요합니다")
                val k = str(); ws()
                if (i >= s.length || s[i] != ':') fail(": 가 필요합니다")
                i++
                m[k] = value(); ws()
                if (i >= s.length) fail("객체가 끝나지 않았습니다")
                if (s[i] == ',') { i++; continue }
                if (s[i] == '}') { i++; return m }
                fail("객체 구분이 잘못되었습니다")
            }
        }
        fun arr(): Any? {
            val l = ArrayList<Any?>()
            i++; ws()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (true) {
                l.add(value()); ws()
                if (i >= s.length) fail("배열이 끝나지 않았습니다")
                if (s[i] == ',') { i++; continue }
                if (s[i] == ']') { i++; return l }
                fail("배열 구분이 잘못되었습니다")
            }
        }
        fun str(): String {
            val sb = StringBuilder()
            i++
            while (true) {
                if (i >= s.length) fail("문자열이 끝나지 않았습니다")
                val c = s[i++]
                if (c == '"') return sb.toString()
                if (c != '\\') { sb.append(c); continue }
                if (i >= s.length) fail("잘못된 이스케이프")
                when (val e = s[i++]) {
                    '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                    'b' -> sb.append('\b'); 'f' -> sb.append('\u000C'); 'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                    'u' -> { if (i + 4 > s.length) fail("잘못된 \\u"); sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                    else -> fail("잘못된 이스케이프 \\$e")
                }
            }
        }
        fun num(): Any? {
            val st = i
            if (s[i] == '-') i++
            while (i < s.length && s[i] in '0'..'9') i++
            var isInt = true
            if (i < s.length && s[i] == '.') { isInt = false; i++; while (i < s.length && s[i] in '0'..'9') i++ }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                isInt = false; i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                while (i < s.length && s[i] in '0'..'9') i++
            }
            val t = s.substring(st, i)
            if (isInt) return t.toLongOrNull() ?: t.toDouble()
            return t.toDouble()
        }
    }
}
