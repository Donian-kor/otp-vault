package kr.donian.otpvault.data

import android.content.Context
import androidx.core.content.edit
import kr.donian.otpvault.core.EngineSettings
import kr.donian.otpvault.core.SettingsStore
import kr.donian.otpvault.core.VaultFileStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

// 암호화된 보관소 파일은 앱 전용 저장 공간(filesDir)에 둔다. 다른 앱은 읽을 수 없고, 자동 백업 대상에서도 뺐다. (data_extraction_rules.xml)
class FileVaultStore(context: Context) : VaultFileStore {
    private val file = File(context.filesDir, "vault.json")
    override fun read(): String? = if (file.exists()) file.readText(Charsets.UTF_8) else null
    override fun write(text: String) {
        val tmp = File(file.parentFile, "vault.json.tmp")
        // 먼저 임시 파일에 끝까지 쓰고(동기화) 바꿔치기해서, 쓰다가 꺼져도 기존 보관소가 망가지지 않게 한다
        FileOutputStream(tmp).use { it.write(text.toByteArray(Charsets.UTF_8)); it.fd.sync() }
        if (!tmp.renameTo(file)) { tmp.delete(); throw IOException("보관소 파일 저장에 실패했습니다") }
    }
    override fun delete() { file.delete(); File(file.parentFile, "vault.json.tmp").delete() }
}

class PrefsSettingsStore(context: Context) : SettingsStore {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    override fun load(): EngineSettings = EngineSettings(
        autoLockMin = p.getInt("autoLockMin", 5), biometricDays = p.getInt("biometricDays", 0),
        cloudEnabled = p.getBoolean("cloudEnabled", false), cloudLastSync = p.getLong("cloudLastSync", 0),
        lastBackupAt = p.getLong("lastBackupAt", 0), cloudReplacePending = p.getBoolean("cloudReplacePending", false),
        passwordChangedAt = p.getLong("passwordChangedAt", 0),
    )
    override fun save(s: EngineSettings) {
        // 작은 설정이라 바로 디스크에 쓴다. (켜고 바로 종료해도 클라우드 교체 대기 표시가 남아야 한다)
        p.edit(commit = true) {
            putInt("autoLockMin", s.autoLockMin)
            putInt("biometricDays", s.biometricDays)
            putBoolean("cloudEnabled", s.cloudEnabled)
            putLong("cloudLastSync", s.cloudLastSync)
            putLong("lastBackupAt", s.lastBackupAt)
            putBoolean("cloudReplacePending", s.cloudReplacePending)
            putLong("passwordChangedAt", s.passwordChangedAt)
        }
    }
}
