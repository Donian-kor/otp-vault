package kr.donian.otpvault.data

import android.content.Context
import androidx.core.content.edit
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// 지문(또는 얼굴)으로 잠금 해제: 보관소 암호 키를 안드로이드 키스토어의 키로 한 번 더 감싸 저장한다.
// 키스토어 키는 "지문 인증을 한 번 할 때마다 한 번만 쓸 수 있게" 만들어서, 지문 없이는 꺼낼 수 없다.
// 새 지문이 등록되면 키가 무효가 되어 비밀번호를 다시 입력해야 한다.
class BiometricStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("bio", Context.MODE_PRIVATE)
    private val alias = "otpvault_unlock_key"

    fun isAvailable(): Boolean = BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    fun isEnrolled(): Boolean = prefs.contains("ct") && prefs.contains("iv")

    private fun key(create: Boolean): SecretKey? {
        val ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null)
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        val b = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256)
            .setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(true)
        if (android.os.Build.VERSION.SDK_INT >= 30) b.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"); g.init(b.build())
        return g.generateKey()
    }

    fun clear() {
        prefs.edit { clear() }
        try { val ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null); ks.deleteEntry(alias) } catch (_: Exception) { }
    }

    private fun prompt(activity: FragmentActivity, cipher: Cipher, title: String, onOk: (Cipher) -> Unit, onFail: (String) -> Unit) {
        val p = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val c = result.cryptoObject?.cipher
                if (c == null) onFail("인증 정보를 받지 못했습니다.") else onOk(c)
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { onFail(errString.toString()) }
        })
        val info = BiometricPrompt.PromptInfo.Builder().setTitle(title).setNegativeButtonText("취소")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).build()
        p.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    fun enroll(activity: FragmentActivity, secret: ByteArray, onDone: (String?) -> Unit) {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key(true))
            prompt(activity, cipher, "지문으로 잠금 해제 설정", { c ->
                try {
                    val ct = c.doFinal(secret)
                    prefs.edit {
                        putString("iv", Base64.encodeToString(c.iv, Base64.NO_WRAP))
                        putString("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
                    }
                    onDone(null)
                } catch (e: Exception) { clear(); onDone(e.message ?: "저장하지 못했습니다.") }
            }, { msg -> clear(); onDone(msg) })
        } catch (e: Exception) { clear(); onDone(e.message ?: "지문 인증을 설정하지 못했습니다.") }
    }

    fun unlock(activity: FragmentActivity, onResult: (ByteArray?, String?) -> Unit) {
        try {
            val iv = Base64.decode(prefs.getString("iv", "") ?: "", Base64.NO_WRAP); val ct = Base64.decode(prefs.getString("ct", "") ?: "", Base64.NO_WRAP)
            val k = key(false) ?: run { clear(); onResult(null, "저장된 지문 정보가 없습니다. 비밀번호로 열어 주세요."); return }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv))
            prompt(activity, cipher, "OTP Vault 잠금 해제", { c ->
                try { onResult(c.doFinal(ct), null) } catch (e: Exception) { onResult(null, e.message ?: "열지 못했습니다.") }
            }, { msg -> onResult(null, msg) })
        } catch (e: KeyPermanentlyInvalidatedException) {
            clear(); onResult(null, "기기의 지문이 바뀌어 보안을 위해 지문 잠금 해제를 껐습니다. 비밀번호로 열어 주세요.")
        } catch (e: Exception) { onResult(null, e.message ?: "지문 인증을 시작하지 못했습니다.") }
    }
}
