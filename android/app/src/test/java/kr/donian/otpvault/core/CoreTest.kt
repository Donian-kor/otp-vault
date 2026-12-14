package kr.donian.otpvault.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// PC 확장프로그램(tests/)의 정답 벡터와 같은 결과가 나오는지 고정하는 시험.
// 코어(core 패키지)는 안드로이드와 무관한 순수 Kotlin이라 JVM에서 바로 실행된다.
class CoreTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    // tests/argon2_vectors.json
    @Test fun argon2VectorSmall() {
        val out = Argon2.id(unhex("70617373776f7264"), unhex("736f6d6573616c743132333435363738"), 2, 64, 1, 32)
        assertEquals("d1dd9f4bfa15a408c1ae553f4c84aa83d73afcdb94a3b5b597e8eb201489b96b", hex(out))
    }

    @Test fun argon2VectorProductionSize() {
        val out = Argon2.id(unhex("636f727265637420686f7273652062617474657279"), unhex("202122232425262728292a2b2c2d2e2f"), 2, 19456, 1, 32)
        assertEquals("c71340987d03b184adfa7ec6bad018d31748b3728de1400c02056979cc2d91df", hex(out))
    }

    // tests/run.mjs 의 HOTP 벡터 (RFC 4226)
    @Test fun hotpVectors() {
        val key = "12345678901234567890".toByteArray(Charsets.UTF_8)
        val exp = listOf("755224", "287082", "359152", "969429", "338314", "254676", "287922", "162583", "399871", "520489")
        for (c in 0..9) assertEquals(exp[c], Otp.hotp(key, c.toLong()))
    }

    // RFC 6238 시험 시각 59초
    @Test fun totpVector() {
        val key = "12345678901234567890".toByteArray(Charsets.UTF_8)
        assertEquals("94287082", Otp.totp(key, 59, "SHA1", 8, 30))
        assertEquals("287082", Otp.totp(key, 59, "SHA1", 6, 30))
    }

    @Test fun sealAndOpenRoundtrip() {
        val payload = linkedMapOf<String, Any?>(
            "accounts" to listOf(linkedMapOf<String, Any?>("id" to "x", "secret" to "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ")),
            "deleted" to emptyList<Any?>()
        )
        val (env, _) = Crypto.createVault("correct horse battery staple", payload)
        val (opened, _) = Crypto.openWithPassword(Crypto.parseEnvelopeText(env.toJson()), "correct horse battery staple")
        assertEquals(1, (opened["accounts"] as List<*>).size)

        var threw = false
        try { Crypto.openWithPassword(Crypto.parseEnvelopeText(env.toJson()), "wrong password wrong") } catch (e: VaultException) { threw = true }
        assertTrue("잘못된 비밀번호는 거부해야 한다", threw)
    }

    @Test fun parseOtpauth() {
        val a = OtpUri.parseOtpauth("otpauth://totp/GitHub:me%40example.com?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&issuer=GitHub")
        assertEquals("totp", a.str("type"))
        assertEquals("GitHub", a.str("issuer"))
        assertEquals("me@example.com", a.str("label"))
        assertEquals(6L, a.long("digits"))
    }

    private fun rec(id: String, label: String, updatedAt: Long, counter: Long = 0, counterAt: Long = 0): Rec = linkedMapOf(
        "id" to id, "type" to "totp", "issuer" to "GitHub", "label" to label,
        "secret" to "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", "algorithm" to "SHA1",
        "digits" to 6L, "period" to 30L, "counter" to counter,
        "createdAt" to 50L, "updatedAt" to updatedAt, "counterAt" to counterAt
    )

    @Test fun mergePicksNewerRecord() {
        val m = Sync.merge(
            VaultData(mutableListOf(rec("a", "old", 100)), mutableListOf()),
            VaultData(mutableListOf(rec("a", "new", 200)), mutableListOf())
        )
        assertEquals("new", m.data.accounts[0].str("label"))
        assertTrue(m.changedLocal)
        assertFalse(m.changedRemote)
    }

    @Test fun mergeTombstoneDeletesOlderRecord() {
        val m = Sync.merge(
            VaultData(mutableListOf(), mutableListOf(Tomb("a", 300))),
            VaultData(mutableListOf(rec("a", "x", 200)), mutableListOf())
        )
        assertTrue(m.data.accounts.isEmpty())
    }

    @Test fun mergeHotpCounterFollowsCounterAt() {
        val local = rec("a", "acct", 300, counter = 5, counterAt = 200).also { it["type"] = "hotp" }
        val remote = rec("a", "renamed", 400, counter = 9, counterAt = 100).also { it["type"] = "hotp" }
        val m = Sync.merge(VaultData(mutableListOf(local), mutableListOf()), VaultData(mutableListOf(remote), mutableListOf()))
        assertEquals("renamed", m.data.accounts[0].str("label")) // 본문은 updatedAt 큰 쪽
        assertEquals(5L, m.data.accounts[0].long("counter"))     // 카운터는 counterAt 큰 쪽
    }

    @Test fun manualAccountIsAddedAndInvalidSecretIsNotSilentlySkipped() {
        val s = Session(ByteArray(32), KdfParams(Crypto.KDF_ARGON2, 19, 8, 1, 1, ""), VaultData(mutableListOf(), mutableListOf()))
        val raw = linkedMapOf<String, Any?>("issuer" to "테스트", "label" to "가상계정", "secret" to "JBSWY3DPEHPK3PXP")
        val added = VaultOps.addManual(s, raw)
        assertEquals("JBSWY3DPEHPK3PXP", added.str("secret"))
        assertEquals(1, s.data.accounts.size)

        var duplicate = false
        try { VaultOps.addManual(s, raw) } catch (e: IllegalArgumentException) { duplicate = true }
        assertTrue("같은 계정은 중복 추가하지 않아야 한다", duplicate)
        var invalid = false
        try { VaultOps.addManual(s, raw + ("label" to "다른 계정") + ("secret" to "ABCDEFGH01010101")) }
        catch (e: IllegalArgumentException) { invalid = e.message?.contains("비밀키") == true }
        assertTrue("잘못된 키는 구체적인 오류를 알려야 한다", invalid)
    }

    @Test fun passwordChangeRecordsTimestampAndExportDoesNotMarkBackup() {
        class MemFiles(var t: String? = null) : VaultFileStore {
            override fun read(): String? = t
            override fun write(text: String) { t = text }
            override fun delete() { t = null }
        }
        class MemSettings(var s: EngineSettings = EngineSettings()) : SettingsStore {
            override fun load(): EngineSettings = s
            override fun save(s2: EngineSettings) { s = s2 }
        }
        val e = AppEngine(MemFiles(), MemSettings())
        e.createVault("password1234")
        e.exportBackup()
        assertEquals(0L, e.settings.lastBackupAt) // 내보내기 시작만으로 백업한 것으로 치지 않는다
        e.changePassword("password1234", "newpassword5678")
        assertTrue(e.settings.passwordChangedAt > 0L)
    }
}
