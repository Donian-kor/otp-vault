package kr.donian.otpvault.core

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// 계정은 JSON 객체(Map) 그대로 다룬다. (PC 쪽에서 추가한 필드도 잃지 않고 그대로 보존하기 위해)
typealias Rec = MutableMap<String, Any?>

fun Map<String, Any?>.str(k: String): String = (this[k] as? String) ?: ""
fun Map<String, Any?>.long(k: String): Long = (this[k] as? Number)?.toLong() ?: 0L
fun Map<String, Any?>.bool(k: String): Boolean = this[k] == true

object Base32 {
    private const val A = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    fun clean(s: String): String = s.replace(Regex("[\\s-]"), "").trimEnd('=').uppercase()

    // 잘못된 문자는 조용히 지우지 않고 오류로 처리한다. (RFC 4648)
    fun decode(input: String): ByteArray {
        val s = clean(input)
        if (s.isEmpty()) throw IllegalArgumentException("비밀키가 비어 있습니다.")
        var bits = 0; var v = 0
        val out = ArrayList<Byte>()
        for (ch in s) {
            val i = A.indexOf(ch)
            if (i < 0) throw IllegalArgumentException("사용할 수 없는 문자 '$ch' 가 있습니다. Base32 는 A~Z 와 2~7 만 쓸 수 있어서, 0·1·8·9 는 넣을 수 없습니다. (예: 0→O 아님, 1→I 아님. 서비스가 알려준 비밀키를 그대로 붙여넣으세요)")
            v = (v shl 5) or i; bits += 5
            if (bits >= 8) { out.add(((v ushr (bits - 8)) and 255).toByte()); bits -= 8; v = v and ((1 shl bits) - 1) }
        }
        if (out.size < 10) throw IllegalArgumentException("비밀키가 너무 짧습니다. (16자 이상)")
        return out.toByteArray()
    }

    fun encode(bytes: ByteArray): String {
        val sb = StringBuilder(); var bits = 0; var v = 0
        for (b in bytes) {
            v = (v shl 8) or (b.toInt() and 255); bits += 8
            while (bits >= 5) { sb.append(A[(v ushr (bits - 5)) and 31]); bits -= 5 }
            v = v and ((1 shl bits) - 1)
        }
        if (bits > 0) sb.append(A[(v shl (5 - bits)) and 31])
        return sb.toString()
    }
}

object Otp {
    private fun hmacName(algorithm: String) = when (algorithm) { "SHA1" -> "HmacSHA1"; "SHA256" -> "HmacSHA256"; "SHA512" -> "HmacSHA512"
        else -> throw IllegalArgumentException("지원하지 않는 알고리즘입니다.") }

    // RFC 4226 (HOTP)
    fun hotp(key: ByteArray, counter: Long, algorithm: String = "SHA1", digits: Int = 6): String {
        val mac = Mac.getInstance(hmacName(algorithm)); mac.init(SecretKeySpec(key, hmacName(algorithm)))
        val msg = ByteArray(8) { ((counter ushr (8 * (7 - it))) and 0xff).toByte() }
        val h = mac.doFinal(msg)
        val o = h[h.size - 1].toInt() and 15
        val bin = ((h[o].toInt() and 0x7f) shl 24) or ((h[o + 1].toInt() and 0xff) shl 16) or ((h[o + 2].toInt() and 0xff) shl 8) or (h[o + 3].toInt() and 0xff)
        var pow = 1L; repeat(digits) { pow *= 10 }
        return (bin.toLong() % pow).toString().padStart(digits, '0') // 앞자리 0 유지
    }

    // RFC 6238 (TOTP)
    fun totp(key: ByteArray, unixSeconds: Long, algorithm: String = "SHA1", digits: Int = 6, period: Int = 30): String =
        hotp(key, Math.floorDiv(unixSeconds, period.toLong()), algorithm, digits)

    fun format(code: String): String = when (code.length) { 6 -> code.substring(0, 3) + " " + code.substring(3); 8 -> code.substring(0, 4) + " " + code.substring(4); else -> code }

    // 계정(Map)의 현재 번호
    fun code(a: Map<String, Any?>, unixSeconds: Long): String {
        val key = Base32.decode(a.str("secret"))
        val algo = a.str("algorithm").ifEmpty { "SHA1" }; val digits = a.long("digits").toInt().let { if (it == 0) 6 else it }
        return if (a.str("type") == "hotp") hotp(key, a.long("counter"), algo, digits)
        else totp(key, unixSeconds, algo, digits, a.long("period").toInt().let { if (it == 0) 30 else it })
    }
}

object Accounts {
    val ALGOS = listOf("SHA1", "SHA256", "SHA512")

    private fun num(v: Any?, def: Double): Double = when (v) {
        null -> def
        is Number -> v.toDouble()
        is String -> if (v.isBlank()) 0.0 else (v.trim().toDoubleOrNull() ?: Double.NaN)
        else -> Double.NaN
    }
    private fun isInt(d: Double) = !d.isNaN() && !d.isInfinite() && d == Math.floor(d)

    // 등록·URI·백업 가져오기 모두 이 검증을 거친다. (PC 쪽 normalizeAccount 와 같은 규칙)
    fun normalize(a: Map<String, Any?>): Rec {
        val type = (a["type"]?.toString()?.ifEmpty { null } ?: "totp").lowercase()
        val acc: Rec = linkedMapOf(
            "type" to type,
            "issuer" to (a["issuer"]?.toString() ?: "").trim().take(100),
            "label" to (a["label"]?.toString() ?: "").trim().take(200),
            "secret" to Base32.clean(a["secret"]?.toString() ?: ""),
            "algorithm" to (a["algorithm"]?.toString() ?: "SHA1").uppercase(),
        )
        val digits = num(a["digits"], 6.0); val period = num(a["period"], 30.0)
        acc["digits"] = digits.toLong(); acc["period"] = period.toLong()
        if (type != "totp" && type != "hotp") throw IllegalArgumentException("지원하지 않는 OTP 방식입니다. (TOTP, HOTP)")
        if (acc.str("label").isEmpty()) throw IllegalArgumentException("계정 이름을 입력해 주세요.")
        Base32.decode(acc.str("secret"))
        if (acc.str("algorithm") !in ALGOS) throw IllegalArgumentException("지원하지 않는 알고리즘입니다. (SHA1, SHA256, SHA512)")
        if (!isInt(digits) || digits < 6 || digits > 10) throw IllegalArgumentException("자릿수는 6~10이어야 합니다.")
        if (!isInt(period) || period < 1 || period > 3600) throw IllegalArgumentException("주기는 1~3600초여야 합니다.")
        if (type == "hotp") {
            val c = num(a["counter"], 0.0)
            if (!isInt(c) || c < 0 || c > 9007199254740991.0) throw IllegalArgumentException("카운터는 0 이상의 정수여야 합니다.")
            acc["counter"] = c.toLong()
        }
        return acc
    }

    // 같은 서비스·같은 계정 이름이면 중복으로 본다 (대소문자 무시)
    fun key(a: Map<String, Any?>): String = (a.str("issuer").trim() + "|" + a.str("label").trim()).lowercase()
}
