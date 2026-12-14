package kr.donian.otpvault.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kr.donian.otpvault.core.*
import kr.donian.otpvault.data.FileVaultStore
import kr.donian.otpvault.data.OkHttpTransport
import kr.donian.otpvault.data.Platform
import kr.donian.otpvault.data.PrefsSettingsStore

enum class Screen { Welcome, Unlock, Main }
class PendingDuplicateImport(val text: String, val duplicateNames: List<String>)

// 화면이 보는 상태와, 버튼을 눌렀을 때의 동작. 실제 일은 AppEngine 이 하고, 여기서는 "화면 스레드가 멈추지 않게" 다른 스레드에서 부르기만 한다.
class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val engine = AppEngine(FileVaultStore(app), PrefsSettingsStore(app))
    private val http = OkHttpTransport()
    lateinit var platform: Platform

    var screen by mutableStateOf(if (engine.hasVault()) Screen.Unlock else Screen.Welcome)
    var tab by mutableIntStateOf(0)
    var rows by mutableStateOf<List<CodeRow>>(emptyList())
    var busy by mutableStateOf(false)
    var settingsVersion by mutableIntStateOf(0)            // 설정이 바뀌면 올려서 화면을 다시 그리게 한다
    var cloudStatus by mutableStateOf("idle")               // idle, syncing, ok, needs-login, error, other-vault
    var cloudMessage by mutableStateOf("")
    var cloudCheckText by mutableStateOf("")
    var pendingBackupText by mutableStateOf<String?>(null)  // 선택한 백업 파일 내용 (비밀번호 입력을 기다리는 중)
    var showBackupPrompt by mutableStateOf(false)            // 비밀번호 변경 직후 백업 확인 모달 표시 여부
    var pendingDuplicateImport by mutableStateOf<PendingDuplicateImport?>(null) // QR·주소의 중복 확인을 기다리는 내용
    var pendingBackupForRestore by mutableStateOf(false)    // true: 새 보관소 복원, false: 현재 보관소에 가져오기
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 16)

    private var remoteForAdopt: Remote? = null
    private var syncJob: Job? = null
    private var backgroundAt = 0L

    // ---- 설정 읽기 (화면이 settingsVersion 을 읽으면 바뀔 때 다시 그려진다)
    val autoLockMin: Int get() { settingsVersion; return engine.settings.autoLockMin }
    val biometricDays: Int get() { settingsVersion; return engine.settings.biometricDays }
    val cloudEnabled: Boolean get() { settingsVersion; return engine.settings.cloudEnabled }
    val lastSync: Long get() { settingsVersion; return engine.settings.cloudLastSync }
    val lastBackup: Long get() { settingsVersion; return engine.settings.lastBackupAt }
    val passwordChangedAt: Long get() { settingsVersion; return engine.settings.passwordChangedAt }
    private fun settingsChanged() { engine.saveSettings(); settingsVersion++ }

    private fun say(text: String) { messages.tryEmit(text) }

    private fun errorText(e: Throwable): String = when (e) {
        is CloudError -> when (e.code) {
            "AUTH" -> "구글 연결이 안 됩니다. 클라우드 연결 화면의 안내(특히 3번 Android 클라이언트의 패키지 이름·SHA-1)를 확인하세요." + (e.message?.takeIf { it != "AUTH" }?.let { " ($it)" } ?: "")
            "DENIED" -> "구글 연결을 허용하지 않았거나 취소했습니다."
            "FORBIDDEN" -> "구글 드라이브가 요청을 거부했습니다. Drive API 사용 설정과 drive.appdata 권한, 테스트 사용자 등록을 확인하세요."
            "CONFLICT" -> "다른 기기와 동시에 바뀌었습니다. 잠시 뒤 다시 시도해 주세요."
            "BAD_DATA" -> "클라우드에 있는 파일이 올바른 형식이 아닙니다."
            "NETWORK" -> "인터넷에 연결하지 못했습니다."
            else -> e.message ?: "클라우드 오류"
        }
        is VaultException, is IllegalArgumentException -> e.message ?: "오류가 났습니다."
        else -> "오류가 났습니다: " + (e.message ?: e.javaClass.simpleName)
    }

    // 시간이 걸리는 일을 화면과 분리해서 실행하고, 오류는 안내 문구로 보여 준다.
    private fun task(block: suspend () -> Unit) {
        viewModelScope.launch { busy = true; try { block() } catch (e: Throwable) { say(errorText(e)) } finally { busy = false } }
    }
    private suspend fun <T> work(block: () -> T): T = withContext(Dispatchers.Default) { block() }

    suspend fun refreshRows() { rows = if (engine.isUnlocked()) work { engine.rows() } else emptyList() } // 번호 계산은 백그라운드 스레드에서

    private suspend fun opened() {
        screen = Screen.Main; refreshRows()
        if (engine.settings.cloudEnabled) syncNow(false)
        // 지문 등록 팝업은 설정에서 기간을 고른 경우에만 띄운다. (잠금 해제 때마다 뜨면 취소해도 반복됨)
    }

    // ---- 처음 시작 · 잠금 해제
    fun createVault(pw: String, pw2: String) {
        if (pw != pw2) { say("비밀번호 확인이 일치하지 않습니다."); return }
        task { work { engine.createVault(pw) }; opened() }
    }
    fun unlock(pw: String) = task { work { engine.unlock(pw) }; opened() }
    fun lock() {
        syncJob?.cancel()
        engine.lock()
        rows = emptyList()
        pendingDuplicateImport = null
        pendingBackupText = null
        screen = Screen.Unlock
        tab = 0
    }

    fun unlockWithBiometric() {
        if (!platform.biometricEnrolled()) { say("지문 잠금 해제가 설정되어 있지 않습니다. 비밀번호로 열고 설정에서 켜세요."); return }
        platform.biometricUnlock { secret, err ->
            if (secret == null) { if (err != null) say(err); return@biometricUnlock }
            task {
                val m = Json.parse(String(secret, Charsets.UTF_8)) as Map<*, *>
                val exp = (m["exp"] as Number).toLong()
                if (System.currentTimeMillis() > exp || m["salt"] != engine.saltOfVault()) { platform.biometricClear(); say("지문 잠금 해제 기간이 끝났습니다. 비밀번호로 열어 주세요."); return@task }
                work { engine.unlockWithKey(Crypto.unb64(m["key"] as String)) }; opened()
            }
        }
    }

    private fun enrollBiometric(days: Int) {
        val secret = Json.stringify(linkedMapOf("key" to Crypto.b64(engine.currentKey()), "salt" to engine.saltOfVault(),
            "exp" to (System.currentTimeMillis() + days * 86_400_000L))).toByteArray(Charsets.UTF_8)
        platform.biometricEnroll(secret) { err -> if (err != null) say(err) else say("지문으로 잠금 해제를 켰습니다. (${days}일)") }
    }

    fun setBiometricDays(days: Int) {
        if (days == 0) { platform.biometricClear(); engine.settings.biometricDays = 0; settingsChanged(); return }
        if (!platform.biometricAvailable()) { say("이 기기에서 쓸 수 있는 지문·생체 인증이 없습니다. 기기 설정에서 등록해 주세요."); return }
        engine.settings.biometricDays = days; settingsChanged()
        platform.biometricClear(); enrollBiometric(days)
    }
    fun setAutoLock(min: Int) { engine.settings.autoLockMin = min; settingsChanged() }

    // ---- 앱이 화면에서 사라지면 시간을 재고, 돌아왔을 때 정한 시간이 지났으면 잠근다
    fun onBackground() { backgroundAt = System.currentTimeMillis() }
    fun onForeground(fromExternal: Boolean = false) {
        if (fromExternal) { backgroundAt = 0L; return } // QR 스캐너·파일 선택 같은 앱 내부 흐름의 복귀는 잠그지 않음
        if (screen != Screen.Main || backgroundAt == 0L) return
        val away = System.currentTimeMillis() - backgroundAt
        if (away >= engine.settings.autoLockMin * 60_000L) lock()
    }

    // ---- 계정
    private suspend fun changed() { refreshRows(); scheduleSync() }
    fun copyCode(code: String) { platform.copy(code); say("복사했습니다. (30초 뒤 지워집니다)") }
    fun toggleFavorite(id: String) = task { work { engine.toggleFavorite(id) }; changed() }
    fun nextCounter(id: String) = task { work { engine.nextCounter(id) }; changed(); say("다음 번호로 넘겼습니다") }
    fun deleteAccount(id: String) = task { work { engine.delete(id) }; changed(); say("삭제했습니다") }
    fun editAccount(id: String, fields: Map<String, Any?>, onDone: () -> Unit) = task { work { engine.edit(id, fields) }; changed(); onDone() }

    private fun report(r: AddResult) {
        say(if (r.added > 0) "${r.added}개를 추가했습니다" + (if (r.skipped > 0) " (건너뜀 ${r.skipped}개: 이미 있거나 올바르지 않음)" else "") + (if (r.replaced > 0) " · ${r.replaced}개 덮어씀" else "")
            else if (r.replaced > 0) "${r.replaced}개를 덮어썼습니다" else "추가된 계정이 없습니다. (이미 있거나 올바르지 않은 정보입니다)")
    }
    fun addText(text: String, onDone: () -> Unit = {}) = task {
        val duplicates = work { engine.duplicateNamesInText(text) }
        if (duplicates.isNotEmpty()) {
            pendingDuplicateImport = PendingDuplicateImport(text, duplicates)
            say("같은 이름의 계정이 있습니다. 덮어쓸지 선택해 주세요.")
        } else {
            val r = work { engine.addFromText(text) }; changed(); report(r); onDone()
        }
    }
    fun confirmDuplicateImport() {
        val pending = pendingDuplicateImport ?: return
        pendingDuplicateImport = null
        task { val r = work { engine.addFromText(pending.text, replace = true) }; changed(); report(r); tab = 0 }
    }
    fun keepDuplicateImport() {
        val pending = pendingDuplicateImport ?: return
        pendingDuplicateImport = null
        task { val r = work { engine.addFromText(pending.text) }; changed(); report(r); tab = 0 }
    }
    fun cancelDuplicateImport() { pendingDuplicateImport = null }
    fun addManual(fields: Map<String, Any?>, onDone: () -> Unit) = task {
        work { engine.addManual(fields) }; changed(); say("추가했습니다"); onDone()
    }
    fun scan() = platform.scanQr { text, err ->
        if (err != null) say(err) else if (text != null) addText(text) { tab = 0 }
    }

    // ---- 백업 파일 (이 컴퓨터가 아니라 "이 휴대폰"에 파일로 저장. 클라우드 동기화와는 별개)
    fun exportBackup() = task {
        val (name, text) = work { engine.exportBackup() }
        platform.saveFile(name, text) { err ->
            if (err == null) { engine.settings.lastBackupAt = System.currentTimeMillis(); settingsChanged() }
            say(err ?: "백업 파일을 저장했습니다.")
        }
    }
    fun pickBackup(forRestore: Boolean) = platform.openFile { text, err ->
        if (err != null) say(err) else if (text != null) { pendingBackupForRestore = forRestore; pendingBackupText = text }
    }
    fun confirmBackup(password: String, replace: Boolean) {
        val text = pendingBackupText ?: return
        task {
            if (pendingBackupForRestore) { val r = work { engine.restoreNewVault(text, password) }; pendingBackupText = null; opened(); report(r) }
            else { val r = work { engine.importBackup(text, password, replace) }; pendingBackupText = null; changed(); report(r) }
        }
    }
    fun cancelBackup() { pendingBackupText = null }

    // ---- 보안
    fun changePassword(cur: String, n1: String, n2: String, onDone: () -> Unit) {
        if (n1 != n2) { say("새 비밀번호 확인이 일치하지 않습니다."); return }
        task {
            if (engine.settings.cloudEnabled) { // 다른 기기에서 바뀐 내용이 사라지지 않도록 먼저 동기화
                val tok = platform.googleToken(false)
                val r = work { engine.cloudSync(provider(tok)) }
                if (r.status == "other-vault") throw VaultException("클라우드에 다른 보관소가 있어 비밀번호를 바꾸지 않았습니다. 먼저 클라우드 연결 화면에서 합쳐 주세요.")
            }
            work { engine.changePassword(cur, n1) }
            platform.biometricClear() // 키가 바뀌었으므로 지문 저장분은 무효
            if (engine.settings.biometricDays > 0) enrollBiometric(engine.settings.biometricDays)
            var cloudNote = ""
            if (engine.settings.cloudEnabled) {
                val ok = try { val tok = platform.googleToken(false); work { engine.cloudAfterPasswordChange(provider(tok)) } } catch (e: Throwable) { false }
                settingsChanged()
                cloudNote = if (ok) " 다른 기기는 다음 동기화 때 새 비밀번호를 한 번 입력하면 됩니다." else " 클라우드 보관소는 아직 교체하지 못했습니다. 클라우드 연결 화면에서 \"지금 동기화\"를 눌러 마무리하세요."
            }
            settingsChanged()
            say("비밀번호를 바꿨습니다." + cloudNote); onDone()
            showBackupPrompt = true // 변경 완료 후 백업 확인 모달을 띄운다
        }
    }
    fun deleteVault() = task {
        work { engine.deleteVault() }; platform.biometricClear(); platform.invalidateGoogleToken()
        rows = emptyList(); settingsChanged(); setCloud("idle", ""); screen = Screen.Welcome; tab = 0; say("보관소를 삭제했습니다.")
    }

    // ---- 클라우드 (구글 드라이브)
    private fun provider(token: String) = DriveProvider(http, { token }, { platform.invalidateGoogleToken() })
    private fun setCloud(status: String, message: String) { cloudStatus = status; cloudMessage = message }

    private var syncing = false
    fun syncNow(interactive: Boolean) {
        if (syncing || !engine.isUnlocked()) return
        viewModelScope.launch {
            syncing = true; setCloud("syncing", "")
            try {
                val tok = platform.googleToken(interactive)
                val r = work { engine.cloudSync(provider(tok)) }
                if (r.status == "other-vault") { remoteForAdopt = r.remote; setCloud("other-vault", ""); say("클라우드에 다른 보관소가 있습니다. 동기화 버튼으로는 합쳐지지 않으니, 아래 입력창에 클라우드 보관소의 마스터 비밀번호를 입력하고 [합치기]를 누르세요.") }
                else { setCloud("ok", ""); refreshRows(); settingsChanged() }
            } catch (e: Throwable) {
                if (!engine.isUnlocked()) { setCloud("idle", ""); return@launch } // 동기화 중에 잠금이 걸린 경우는 조용히 끝낸다
                val login = e is CloudError && e.code in listOf("AUTH", "DENIED")
                setCloud(if (login) "needs-login" else "error", errorText(e))
            } finally { syncing = false }
        }
    }
    private fun scheduleSync() {
        if (!engine.settings.cloudEnabled || !engine.isUnlocked()) return
        syncJob?.cancel(); syncJob = viewModelScope.launch { delay(3000); syncNow(false) }
    }

    fun cloudConnect() = task {
        val was = engine.settings.cloudEnabled
        try {
            val tok = platform.googleToken(true) // 구글이 계정 선택·허용 화면을 띄운다
            engine.settings.cloudEnabled = true; settingsChanged()
            val r = work { engine.cloudSync(provider(tok)) }
            if (r.status == "other-vault") { remoteForAdopt = r.remote; setCloud("other-vault", ""); say("클라우드에 다른 보관소가 있습니다. 동기화 버튼으로는 합쳐지지 않으니, 아래 입력창에 클라우드 보관소의 마스터 비밀번호를 입력하고 [합치기]를 누르세요.") } else { setCloud("ok", ""); refreshRows(); settingsChanged(); say("동기화했습니다.") }
        } catch (e: Throwable) {
            if (!was) { engine.settings.cloudEnabled = false; settingsChanged() } // 연결에 실패하면 켜지지 않은 상태로 둔다
            throw e
        }
    }
    fun cloudDisconnect() { engine.settings.cloudEnabled = false; settingsChanged(); platform.invalidateGoogleToken(); setCloud("idle", ""); cloudCheckText = ""; say("연결을 해제했습니다. 구글 드라이브의 앱 데이터 파일은 그대로 남아 있습니다.") }
    fun cloudAdopt(password: String) = task {
        val remote = remoteForAdopt ?: throw VaultException("클라우드 보관소 정보가 없습니다. 다시 동기화해 주세요.")
        val tok = platform.googleToken(false)
        work { engine.cloudAdopt(remote, password, provider(tok)) }
        remoteForAdopt = null; setCloud("ok", ""); refreshRows(); settingsChanged()
        platform.biometricClear(); if (engine.settings.biometricDays > 0) enrollBiometric(engine.settings.biometricDays)
        say("클라우드 보관소와 합쳤습니다. 이 기기의 마스터 비밀번호가 클라우드 보관소의 비밀번호로 바뀌었습니다.")
    }
    fun cloudCheck() = task {
        val tok = platform.googleToken(true)
        val info = work { engine.cloudCheck(provider(tok)) }
        cloudCheckText = if (!info.exists) "클라우드에 파일이 아직 없습니다. \"지금 동기화\"를 눌러 올려 주세요."
            else if (!info.sameVault) "클라우드에 파일은 있지만 이 기기와 다른 보관소입니다. 아래 입력창에 클라우드 보관소의 마스터 비밀번호를 입력하고 \"합치기\"를 누르세요."
            else "클라우드에 암호화된 보관소가 있습니다 · 계정 ${info.accountCount}개 · 저장 시각 ${info.modifiedTime ?: "알 수 없음"}" + (info.size?.let { " · ${it.toLongOrNull()?.let { n -> "%.1f".format(n / 1024.0) } ?: it}KB" } ?: "")
    }
    fun restoreFromCloud(password: String) = task {
        val tok = platform.googleToken(true)
        work { engine.cloudRestoreNew(provider(tok), password) }
        opened(); say("클라우드에서 가져왔습니다.")
    }
}
