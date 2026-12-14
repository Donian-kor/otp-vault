package kr.donian.otpvault.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 앱의 모든 "할 일"을 모은 곳 (화면·안드로이드와 무관한 순수 Kotlin). 그래서 PC 쪽과 같은 결과가 나오는지 이 컴퓨터에서 시험할 수 있다.
// 화면(Compose)은 이 클래스를 부르기만 한다. 모든 함수는 시간이 걸릴 수 있으니(암호 계산·인터넷) 화면 스레드가 아닌 곳에서 부른다.

interface VaultFileStore { fun read(): String?; fun write(text: String); fun delete() }
interface SettingsStore { fun load(): EngineSettings; fun save(s: EngineSettings) }

class EngineSettings(
    var autoLockMin: Int = 5,            // 앱을 벗어난 뒤 이 시간(분)이 지나면 잠금. 0 = 벗어나면 바로 잠금
    var biometricDays: Int = 0,          // 지문으로 잠금 해제 유지 기간(일). 0 = 사용 안 함
    var cloudEnabled: Boolean = false,
    var cloudLastSync: Long = 0,
    var lastBackupAt: Long = 0,
    var cloudReplacePending: Boolean = false, // 비밀번호를 바꾼 뒤 클라우드 교체에 실패한 경우 다음 동기화에서 마무리
    var passwordChangedAt: Long = 0,          // 마지막 비밀번호 변경 시각. 이보다 늦게 백업했으면 백업이 낡은 것
)

class CloudInfo(val exists: Boolean, val sameVault: Boolean, val accountCount: Int, val modifiedTime: String?, val size: String?)
class CodeRow(val rec: Rec, val code: String, val secondsLeft: Int, val progress: Float)

class AppEngine(private val files: VaultFileStore, private val settingsStore: SettingsStore, private val clock: () -> Long = { System.currentTimeMillis() }) {
    val settings: EngineSettings = settingsStore.load()
    private var session: Session? = null

    @Synchronized fun hasVault(): Boolean = files.read() != null
    @Synchronized fun isUnlocked(): Boolean = session != null
    fun saveSettings() = settingsStore.save(settings)

    private fun need(): Session = session ?: throw VaultException("보관소가 잠겨 있습니다.")
    private fun clearSession() { session?.key?.fill(0); session = null } // 잠금·교체 시 메모리 속 키를 지운다
    private fun persist(s: Session) { s.data.deleted = Sync.pruneDeleted(s.data.deleted, clock()); files.write(s.seal().toJson()); rev++ }

    // ---------- 만들기 · 잠금 · 잠금 해제 ----------
    @Synchronized fun createVault(password: String, data: VaultData = VaultData(ArrayList(), ArrayList())) {
        if (password.length < 10) throw VaultException("마스터 비밀번호는 10자 이상이어야 합니다.")
        val (env, key) = Crypto.createVault(password, data.toPayload())
        files.write(env.toJson()); clearSession(); session = Session(key, env.kdf, data)
    }

    @Synchronized fun unlock(password: String) {
        val env = Crypto.parseEnvelopeText(files.read() ?: throw VaultException("보관소가 없습니다."))
        val (payload, key) = Crypto.openWithPassword(env, password)
        val data = Sync.adopt(payload)
        if (env.kdf.name != Crypto.KDF_ARGON2) { // 이전 방식 보관소는 같은 비밀번호로 Argon2id 로 자동 업그레이드
            val (env2, key2) = Crypto.createVault(password, data.toPayload()); files.write(env2.toJson()); clearSession(); session = Session(key2, env2.kdf, data)
        } else { clearSession(); session = Session(key, env.kdf, data) }
    }

    // 지문 인증으로 꺼낸 암호 키로 연다. (비밀번호 없이)
    @Synchronized fun unlockWithKey(key: ByteArray) {
        val env = Crypto.parseEnvelopeText(files.read() ?: throw VaultException("보관소가 없습니다."))
        val data = Sync.adopt(Crypto.openWithKey(env, key))
        clearSession(); session = Session(key, env.kdf, data)
    }

    @Synchronized fun lock() { clearSession() }
    @Synchronized fun saltOfVault(): String? = files.read()?.let { try { Crypto.parseEnvelopeText(it).kdf.salt } catch (e: VaultException) { null } }
    @Synchronized fun currentKey(): ByteArray = need().key.copyOf()

    @Synchronized fun deleteVault() { files.delete(); clearSession(); settings.cloudEnabled = false; settings.cloudLastSync = 0; settings.cloudReplacePending = false; saveSettings() }

    @Synchronized fun changePassword(current: String, new: String) {
        val s = need()
        Crypto.openWithPassword(Crypto.parseEnvelopeText(files.read()!!), current) // 현재 비밀번호 확인
        if (new.length < 10) throw VaultException("새 마스터 비밀번호는 10자 이상이어야 합니다.")
        val (env, key) = Crypto.createVault(new, s.data.toPayload())
        s.key.fill(0); s.key = key; s.kdf = env.kdf; files.write(env.toJson()) // 새 salt 로 다시 암호화
        settings.passwordChangedAt = clock(); saveSettings()
    }

    // ---------- 계정 ----------
    @Synchronized fun rows(): List<CodeRow> {
        val nowSec = clock() / 1000
        return VaultOps.sorted(need()).map { a ->
            val period = if (a.str("type") == "hotp") 0 else a.long("period").toInt().coerceAtLeast(1)
            val left = if (period == 0) 0 else period - (nowSec % period).toInt()
            val code = try { Otp.code(a, nowSec) } catch (e: Exception) { "------" }
            CodeRow(LinkedHashMap(a), code, left, if (period == 0) 1f else left.toFloat() / period)
        }
    }

    @Synchronized fun add(list: List<Map<String, Any?>>, replace: Boolean = false): AddResult { val s = need(); val r = VaultOps.addAll(s, list, replace, clock()); persist(s); return r }
    @Synchronized fun addManual(fields: Map<String, Any?>) { val s = need(); VaultOps.addManual(s, fields, clock()); persist(s) }

    // QR·붙여넣기 글자(여러 줄 가능): otpauth:// 또는 Google Authenticator 내보내기 주소
    @Synchronized fun addFromText(text: String, replace: Boolean = false): AddResult {
        val parsed = parseAccountText(text)
        val r = add(parsed.accounts, replace)
        return AddResult(r.added, r.replaced, r.skipped + parsed.skipped)
    }

    // 가져오기 전에 중복을 확인할 때는 저장하지 않고 같은 파서만 사용한다.
    @Synchronized fun duplicateNamesInText(text: String): List<String> {
        val s = need()
        val existing = s.data.accounts.map { Accounts.key(it) }.toHashSet()
        return parseAccountText(text).accounts.filter { Accounts.key(it) in existing }.map {
            listOf(it.str("issuer"), it.str("label")).filter(String::isNotEmpty).joinToString(" · ")
        }.distinct()
    }

    private fun parseAccountText(text: String): ParsedAccounts {
        val items = ArrayList<Map<String, Any?>>(); var bad = 0
        for (line in text.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
            try {
                if (line.startsWith("otpauth-migration://", true)) { val m = OtpUri.parseMigration(line); items.addAll(m.accounts); bad += m.skipped }
                else items.add(OtpUri.parseOtpauth(line))
            } catch (e: IllegalArgumentException) { if (items.isEmpty() && bad == 0 && text.lines().count { it.isNotBlank() } == 1) throw e; bad++ }
        }
        return ParsedAccounts(items, bad)
    }

    @Synchronized fun toggleFavorite(id: String) { val s = need(); VaultOps.toggleFavorite(s, id, clock()); persist(s) }
    @Synchronized fun nextCounter(id: String) { val s = need(); VaultOps.nextCounter(s, id, clock()); persist(s) }
    @Synchronized fun edit(id: String, fields: Map<String, Any?>) { val s = need(); VaultOps.edit(s, id, fields, clock()); persist(s) }
    @Synchronized fun delete(id: String) { val s = need(); VaultOps.delete(s, id, clock()); persist(s) }

    // ---------- 백업 파일 ----------
    // 백업은 "지금 이 순간의 사본"을 파일로 만든 것. 클라우드 동기화와는 별개다.
    @Synchronized fun exportBackup(): Pair<String, String> {
        val s = need(); val d = Date(clock()); val name = "otp-vault-backup-" + SimpleDateFormat("yyyyMMdd", Locale.US).format(d) + ".json"
        // 마지막 백업 시각은 화면 쪽이 실제 저장이 끝났을 때 기록한다. (취소해도 백업한 것으로 치지 않기 위해)
        return name to s.seal("otp-vault-backup", withDeleted = false).toJson()
    }

    @Suppress("UNCHECKED_CAST")
    private fun backupAccounts(text: String, password: String): List<Map<String, Any?>> =
        Crypto.openWithPassword(Crypto.parseEnvelopeText(text, "otp-vault-backup"), password).first["accounts"] as List<Map<String, Any?>>

    // 현재 보관소에 백업을 합친다.
    @Synchronized fun importBackup(text: String, password: String, replace: Boolean): AddResult = add(backupAccounts(text, password), replace)

    // 보관소가 없는 새 기기: 백업의 비밀번호를 마스터 비밀번호로 새 보관소를 만든다.
    @Synchronized fun restoreNewVault(text: String, password: String): AddResult {
        val list = backupAccounts(text, password)
        createVault(password); val r = add(list, false); return r
    }

    // ---------- 클라우드 동기화 ----------
    // 인터넷 통신은 오래 걸릴 수 있으므로 "잠금(synchronized)을 잡은 채로" 하지 않는다. (화면이 멈추지 않게)
    // 대신 보관소의 복사본으로 통신·합치기를 하고, 반영할 때 그 사이 이 기기에서 계정이 바뀌지 않았는지(rev) 확인한다.
    // 바뀌었다면 처음부터 다시 하고, 끝까지 계속 바뀌면 마지막 한 번은 잠금을 잡고 안전하게 처리한다.
    private var rev = 0L
    private fun cloneSession(s: Session) = Session(s.key.copyOf(), s.kdf, VaultData(s.data.accounts.map { LinkedHashMap(it) as Rec }.toMutableList(), s.data.deleted.toMutableList()))

    // 한 번 동기화한다. other-vault 이면 호출한 쪽이 비밀번호를 받아 cloudAdopt 를 부른다.
    fun cloudSync(provider: CloudProvider): SyncResult {
        for (attempt in 0 until 3) {
            val snap: Session; val startRev: Long; val pending: Boolean
            synchronized(this) { snap = cloneSession(need()); startRev = rev; pending = settings.cloudReplacePending }
            if (pending) { CloudSync.replaceRemote(snap, provider); synchronized(this) { settings.cloudReplacePending = false; saveSettings() } }
            val r = CloudSync.syncOnce(snap, provider)
            if (r.status == "other-vault") return r
            synchronized(this) {
                if (rev == startRev) {
                    val s = need()
                    if (r.merged != null && r.merged.changedLocal) { CloudSync.applyMerged(s, r.merged); persist(s) }
                    settings.cloudLastSync = clock(); saveSettings()
                    return r
                }
            } // 통신하는 사이 이 기기에서 계정이 바뀌었다 → 처음부터 다시
        }
        synchronized(this) { // 계속 바뀌는 경우: 마지막 한 번은 잠금을 잡고 처리 (변경이 사라지지 않게)
            val s = need()
            if (settings.cloudReplacePending) { CloudSync.replaceRemote(s, provider); settings.cloudReplacePending = false }
            val r = CloudSync.syncOnce(s, provider)
            if (r.status == "other-vault") return r
            if (r.merged != null && r.merged.changedLocal) { CloudSync.applyMerged(s, r.merged); persist(s) }
            settings.cloudLastSync = clock(); saveSettings()
            return r
        }
    }

    // 클라우드 보관소를 이 기기의 보관소로 삼는다. 이 기기에 열린 보관소가 있으면 그 계정을 합친다.
    fun cloudAdopt(remote: Remote, password: String, provider: CloudProvider) {
        val local: VaultData?; val startRev: Long
        synchronized(this) { local = session?.let { cloneSession(it).data }; startRev = rev }
        val ad = CloudSync.adoptCloudVault(remote, password, local)
        if (ad.changedRemote) provider.write(ad.env, remote) // 올리는 데 실패하면 이 기기는 아직 바꾸지 않는다
        synchronized(this) {
            if (session != null && rev != startRev) throw VaultException("동기화하는 사이 계정이 바뀌었습니다. 다시 시도해 주세요.")
            files.write(ad.env.toJson()); clearSession(); session = ad.session; rev++
            settings.cloudEnabled = true; settings.cloudLastSync = clock(); settings.cloudReplacePending = false; saveSettings()
        }
    }

    // 새 기기에서 클라우드 보관소 가져오기 (보관소가 아직 없을 때)
    fun cloudRestoreNew(provider: CloudProvider, password: String) {
        val remote = provider.read() ?: throw CloudError("EMPTY", "이 구글 계정의 드라이브에 동기화된 보관소가 없습니다. 먼저 다른 기기에서 클라우드 연결을 켜 주세요.")
        synchronized(this) { clearSession() }
        cloudAdopt(remote, password, provider)
    }

    // 비밀번호를 바꾼 뒤 클라우드 보관소도 새 비밀번호로 교체한다. 실패하면 다음 동기화에서 마무리한다.
    fun cloudAfterPasswordChange(provider: CloudProvider): Boolean {
        val snap = synchronized(this) { cloneSession(need()) }
        return try { CloudSync.replaceRemote(snap, provider); synchronized(this) { settings.cloudLastSync = clock(); saveSettings() }; true }
        catch (e: CloudError) { synchronized(this) { settings.cloudReplacePending = true; saveSettings() }; false }
    }

    // 지금 클라우드에 정말 저장돼 있는지 확인한다.
    fun cloudCheck(provider: CloudProvider): CloudInfo {
        val key: ByteArray; val salt: String
        synchronized(this) { val s = need(); key = s.key.copyOf(); salt = s.kdf.salt }
        val remote = provider.read() ?: return CloudInfo(false, false, 0, null, null)
        if (remote.env.kdf.salt != salt) return CloudInfo(true, false, 0, remote.modifiedTime, remote.size)
        val n = (Crypto.openWithKey(remote.env, key)["accounts"] as List<*>).size
        return CloudInfo(true, true, n, remote.modifiedTime, remote.size)
    }
}
