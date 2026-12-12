package kr.donian.otpvault.core

import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.util.Base64

object OtpUri {
    // decodeURIComponent 와 같다. '+' 는 공백으로 바꾸지 않는다.
    private fun percentDecode(s: String): String {
        val out = ByteArrayOutputStream(); var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%') {
                if (i + 3 > s.length) throw IllegalArgumentException("bad percent")
                val v = s.substring(i + 1, i + 3).toIntOrNull(16) ?: throw IllegalArgumentException("bad percent")
                out.write(v); i += 3
            } else {
                val cp = s.codePointAt(i)
                out.write(String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)); i += Character.charCount(cp)
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    // URLSearchParams 와 같다. 같은 이름이 여러 개면 첫 번째 값을 쓴다.
    private fun parseQuery(qs: String): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        for (part in qs.split('&')) {
            if (part.isEmpty()) continue
            val i = part.indexOf('=')
            val k = if (i >= 0) part.substring(0, i) else part; val v = if (i >= 0) part.substring(i + 1) else ""
            val dk = try { URLDecoder.decode(k, "UTF-8") } catch (e: Exception) { k }
            val dv = try { URLDecoder.decode(v, "UTF-8") } catch (e: Exception) { v }
            if (!m.containsKey(dk)) m[dk] = dv
        }
        return m
    }

    // otpauth://totp/Issuer:account?secret=...&issuer=...&algorithm=...&digits=...&period=...
    fun parseOtpauth(uri: String): Rec {
        val m = Regex("^otpauth://([a-z]+)/([^?]*)\\?(.*)$", RegexOption.IGNORE_CASE).find(uri.trim())
            ?: throw IllegalArgumentException("otpauth:// 로 시작하는 올바른 주소가 아닙니다.")
        val type = m.groupValues[1].lowercase()
        if (type != "totp" && type != "hotp") throw IllegalArgumentException("지원하지 않는 OTP 종류입니다.")
        val label = try { percentDecode(m.groupValues[2]) } catch (e: Exception) { throw IllegalArgumentException("계정 이름의 인코딩이 잘못되었습니다.") }
        val q = parseQuery(m.groupValues[3])
        if (q["secret"].isNullOrEmpty()) throw IllegalArgumentException("주소에 secret(비밀키)이 없습니다.")
        if (type == "hotp" && !q.containsKey("counter")) throw IllegalArgumentException("HOTP 주소에 counter(카운터)가 없습니다.")
        var issuer = (q["issuer"] ?: "").trim(); var name = label
        val i = label.indexOf(':')
        if (i >= 0) { name = label.substring(i + 1).trim(); if (issuer.isEmpty()) issuer = label.substring(0, i).trim() }
        return Accounts.normalize(mapOf(
            "type" to type, "counter" to (q["counter"] ?: 0), "issuer" to issuer, "label" to name, "secret" to q["secret"],
            "algorithm" to (q["algorithm"]?.ifEmpty { null } ?: "SHA1"), "digits" to (q["digits"]?.ifEmpty { null } ?: 6), "period" to (q["period"]?.ifEmpty { null } ?: 30)))
    }

    private class Field(val num: Int, val varint: Long?, val bytes: ByteArray?)

    private fun fields(b: ByteArray): List<Field> {
        val out = ArrayList<Field>(); var p = 0
        fun varint(): Long {
            var r = 0L; var s = 0
            while (true) {
                if (p >= b.size) throw IllegalArgumentException("truncated")
                val x = b[p++].toInt() and 0xff
                r = r or ((x and 127).toLong() shl s)
                if (x and 128 == 0) return r
                s += 7; if (s > 63) throw IllegalArgumentException("varint")
            }
        }
        while (p < b.size) {
            val tag = varint().toInt(); val field = tag ushr 3; val wt = tag and 7
            when (wt) {
                0 -> out.add(Field(field, varint(), null))
                2 -> { val n = varint().toInt(); if (n < 0 || p + n > b.size) throw IllegalArgumentException("truncated"); out.add(Field(field, null, b.copyOfRange(p, p + n))); p += n }
                1 -> p += 8
                5 -> p += 4
                else -> throw IllegalArgumentException("wire type")
            }
        }
        return out
    }

    class Migration(val accounts: List<Map<String, Any?>>, val skipped: Int)

    // Google Authenticator "계정 내보내기" QR (otpauth-migration://offline?data=...) 해석
    fun parseMigration(uri: String): Migration {
        val m = Regex("^otpauth-migration://offline\\?(.*)$", RegexOption.IGNORE_CASE).find(uri.trim())
            ?: throw IllegalArgumentException("Google Authenticator 내보내기 주소가 아닙니다.")
        val data = parseQuery(m.groupValues[1])["data"]
        if (data.isNullOrEmpty()) throw IllegalArgumentException("내보내기 주소에 data가 없습니다.")
        val bytes = try { Base64.getDecoder().decode(data.replace(' ', '+').replace('-', '+').replace('_', '/')) }
        catch (e: Exception) { throw IllegalArgumentException("내보내기 데이터를 읽을 수 없습니다.") }
        val accounts = ArrayList<Map<String, Any?>>(); var skipped = 0
        try {
            for (f in fields(bytes)) {
                if (f.num != 1 || f.bytes == null) continue
                var secret: ByteArray? = null; var name = ""; var issuer = ""; var algorithm = 1L; var digits = 1L; var type = 2L; var counter = 0L
                for (g in fields(f.bytes)) {
                    when (g.num) {
                        1 -> secret = g.bytes; 2 -> name = String(g.bytes ?: ByteArray(0), Charsets.UTF_8); 3 -> issuer = String(g.bytes ?: ByteArray(0), Charsets.UTF_8)
                        4 -> algorithm = g.varint ?: 0; 5 -> digits = g.varint ?: 0; 6 -> type = g.varint ?: 0; 7 -> counter = g.varint ?: 0
                    }
                }
                val algo = when (algorithm) { 0L, 1L -> "SHA1"; 2L -> "SHA256"; 3L -> "SHA512"; else -> null }
                val dig = when (digits) { 0L, 1L -> 6; 2L -> 8; else -> null }
                if (secret == null || secret.isEmpty() || algo == null || dig == null || type !in 0L..2L) { skipped++; continue } // MD5 등 미지원
                var label = name.trim(); var iss = issuer.trim()
                val i = label.indexOf(':')
                if (i >= 0) { val pre = label.substring(0, i).trim(); if (iss.isEmpty()) iss = pre; if (issuer.isEmpty() || pre == iss) label = label.substring(i + 1).trim() }
                accounts.add(linkedMapOf("type" to (if (type == 1L) "hotp" else "totp"), "issuer" to iss, "label" to label.ifEmpty { iss },
                    "secret" to Base32.encode(secret), "algorithm" to algo, "digits" to dig.toLong(), "period" to 30L, "counter" to counter))
            }
        } catch (e: Exception) { throw IllegalArgumentException("내보내기 데이터가 손상되었거나 지원하지 않는 형식입니다.") }
        return Migration(accounts, skipped)
    }
}
