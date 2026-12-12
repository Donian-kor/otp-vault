package kr.donian.otpvault.core

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// 마스터 비밀번호 -> Argon2id(신규) 또는 PBKDF2-HMAC-SHA256(0.3 이전 보관소) -> AES-256-GCM.
// PC 확장프로그램(core/crypto.js)과 같은 보관소 파일 형식이다. 형식·버전·KDF 매개변수 전체를 AAD로 묶는다.

class VaultException(message: String) : Exception(message)

data class KdfParams(val name: String, val version: Int, val memoryKiB: Int, val iterations: Int, val parallelism: Int, val salt: String) {
    fun toMap(): LinkedHashMap<String, Any?> =
        if (name == Crypto.KDF_ARGON2) linkedMapOf("name" to name, "version" to version.toLong(), "memoryKiB" to memoryKiB.toLong(),
            "iterations" to iterations.toLong(), "parallelism" to parallelism.toLong(), "salt" to salt)
        else linkedMapOf("name" to name, "iterations" to iterations.toLong(), "salt" to salt)
}

data class Envelope(val format: String, val formatVersion: Int, val kdf: KdfParams, val nonce: String, val ciphertext: String) {
    fun toMap(): LinkedHashMap<String, Any?> = linkedMapOf("format" to format, "formatVersion" to formatVersion.toLong(), "kdf" to kdf.toMap(),
        "cipher" to linkedMapOf("name" to Crypto.CIPHER_NAME, "nonce" to nonce, "ciphertext" to ciphertext))
    fun toJson(): String = Json.stringify(toMap())
}

object Crypto {
    const val KDF_PBKDF2 = "PBKDF2-HMAC-SHA256"
    const val KDF_ARGON2 = "Argon2id"
    const val CIPHER_NAME = "AES-256-GCM"
    const val FORMAT = "otp-vault"
    const val FORMAT_VERSION = 2
    const val PBKDF2_ITERATIONS = 600000
    private const val KDF_MEMORY_KIB = 19456 // OWASP 권고 최소 구성(m=19 MiB, t=2, p=1)
    private const val KDF_ITERATIONS = 2
    private const val BAD_FILE = "지원하지 않거나 손상된 파일입니다."
    private val rng = SecureRandom()

    fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
    fun unb64(s: String): ByteArray = Base64.getDecoder().decode(s)
    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { rng.nextBytes(it) }

    fun newKdf(): KdfParams = KdfParams(KDF_ARGON2, 19, KDF_MEMORY_KIB, KDF_ITERATIONS, 1, b64(randomBytes(16)))

    private fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int, dkLen: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (password.isEmpty()) ByteArray(1) else password, "HmacSHA256")) // 빈 키와 0 한 바이트 키는 HMAC에서 같다
        val out = ByteArray(dkLen)
        var pos = 0; var block = 1
        while (pos < dkLen) {
            mac.update(salt); mac.update(byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte()))
            var u = mac.doFinal(); val t = u.copyOf()
            for (i in 1 until iterations) { u = mac.doFinal(u); for (j in t.indices) t[j] = (t[j].toInt() xor u[j].toInt()).toByte() }
            val n = minOf(t.size, dkLen - pos); System.arraycopy(t, 0, out, pos, n); pos += n; block++
        }
        return out
    }

    fun deriveKey(password: String, kdf: KdfParams): ByteArray {
        val pw = password.toByteArray(Charsets.UTF_8); val salt = unb64(kdf.salt)
        return if (kdf.name == KDF_ARGON2) Argon2.id(pw, salt, kdf.iterations, kdf.memoryKiB, kdf.parallelism, 32) else pbkdf2(pw, salt, kdf.iterations, 32)
    }

    // AAD 에 들어가는 문자열: 키 순서가 고정이며 PC 쪽 JSON.stringify 결과와 같다.
    private fun aad(format: String, formatVersion: Int, k: KdfParams): ByteArray {
        val kd = if (k.name == KDF_ARGON2)
            "{\"name\":${Json.quote(k.name)},\"version\":${k.version},\"memoryKiB\":${k.memoryKiB},\"iterations\":${k.iterations},\"parallelism\":${k.parallelism},\"salt\":${Json.quote(k.salt)}}"
        else "{\"name\":${Json.quote(k.name)},\"iterations\":${k.iterations},\"salt\":${Json.quote(k.salt)}}"
        return "{\"format\":${Json.quote(format)},\"formatVersion\":$formatVersion,\"kdf\":$kd}".toByteArray(Charsets.UTF_8)
    }

    fun seal(key: ByteArray, format: String, formatVersion: Int, kdf: KdfParams, payload: Any?): Envelope {
        val nonce = randomBytes(12)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        c.updateAAD(aad(format, formatVersion, kdf))
        val ct = c.doFinal(Json.stringify(payload).toByteArray(Charsets.UTF_8))
        return Envelope(format, formatVersion, kdf, b64(nonce), b64(ct))
    }

    fun createVault(password: String, payload: Any?, format: String = FORMAT): Pair<Envelope, ByteArray> {
        val kdf = newKdf(); val key = deriveKey(password, kdf)
        return seal(key, format, FORMAT_VERSION, kdf, payload) to key
    }

    private fun validKdf(k: KdfParams): Boolean = when (k.name) {
        KDF_PBKDF2 -> k.iterations in 100000..5000000
        // 변조된 파일로 과도한 메모리·시간을 쓰지 않도록 상한을 둔다
        KDF_ARGON2 -> k.version == 19 && k.parallelism == 1 && k.iterations in 1..10 && k.memoryKiB in 8..65536
        else -> false
    }

    // JSON 객체(Map)로 읽은 보관소 파일을 검사해 Envelope 로 만든다.
    fun parseEnvelope(json: Any?, format: String = FORMAT): Envelope {
        try {
            val m = json as Map<*, *>
            val k = m["kdf"] as Map<*, *>; val c = m["cipher"] as Map<*, *>
            val name = k["name"] as String
            val kdf = KdfParams(name, (k["version"] as? Number)?.toInt() ?: 0, (k["memoryKiB"] as? Number)?.toInt() ?: 0,
                (k["iterations"] as Number).toInt(), (k["parallelism"] as? Number)?.toInt() ?: 0, k["salt"] as String)
            val fv = (m["formatVersion"] as Number).toInt()
            if (m["format"] != format || (fv != 1 && fv != 2) || !validKdf(kdf) || c["name"] != CIPHER_NAME) throw VaultException(BAD_FILE)
            val env = Envelope(format, fv, kdf, c["nonce"] as String, c["ciphertext"] as String)
            if (unb64(kdf.salt).size != 16 || unb64(env.nonce).size != 12 || unb64(env.ciphertext).size < 16) throw VaultException(BAD_FILE)
            return env
        } catch (e: VaultException) { throw e } catch (e: Exception) { throw VaultException(BAD_FILE) }
    }
    fun parseEnvelopeText(text: String, format: String = FORMAT): Envelope =
        parseEnvelope(try { Json.parse(text) } catch (e: Exception) { throw VaultException(BAD_FILE) }, format)

    @Suppress("UNCHECKED_CAST")
    fun openWithKey(env: Envelope, key: ByteArray): Map<String, Any?> {
        val payload: Any?
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, unb64(env.nonce)))
            c.updateAAD(aad(env.format, env.formatVersion, env.kdf))
            payload = Json.parse(String(c.doFinal(unb64(env.ciphertext)), Charsets.UTF_8))
        } catch (e: Exception) { throw VaultException("비밀번호가 틀렸거나 데이터가 손상되었습니다.") }
        if (payload !is Map<*, *> || payload["accounts"] !is List<*>) throw VaultException(BAD_FILE)
        return payload as Map<String, Any?>
    }

    fun openWithPassword(env: Envelope, password: String): Pair<Map<String, Any?>, ByteArray> {
        val key = deriveKey(password, env.kdf)
        return openWithKey(env, key) to key
    }
}
