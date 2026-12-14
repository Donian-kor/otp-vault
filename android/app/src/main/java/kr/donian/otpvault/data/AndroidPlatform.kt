package kr.donian.otpvault.data

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kr.donian.otpvault.core.CloudError
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// 안드로이드 기능 구현. 반드시 Activity 가 만들어질 때 함께 만들어야 한다. (결과를 받는 창구 등록 때문)
class AndroidPlatform(private val activity: FragmentActivity) : Platform {
    private val bio = BiometricStore(activity)
    private val handler = Handler(Looper.getMainLooper())
    override val packageName: String = activity.packageName

    // ----- 구글 드라이브 접근 허용 (AuthorizationClient) -----
    private val driveScope = Scope("https://www.googleapis.com/auth/drive.appdata")
    private var token: String? = null
    private var tokenUntil = 0L
    private var authWait: CancellableContinuation<String>? = null
    private var authInFlight = false
    var externalFlow = false // 이 앱이 외부 화면(스캐너·파일 선택·구글 동의)을 띄웠음을 표시. 복귀 시 자동 잠금을 건너뛰기 위함

    private val authLauncher = activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val c = authWait; authWait = null
        if (c != null && c.isActive) {
            if (res.resultCode != Activity.RESULT_OK) c.resumeWithException(CloudError("DENIED"))
            else try {
                val t = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(res.data).accessToken
                if (t == null) c.resumeWithException(CloudError("DENIED")) else { keep(t); c.resume(t) }
            } catch (e: ApiException) { c.resumeWithException(CloudError("DENIED", e.message)) }
        }
    }

    private fun keep(t: String) { token = t; tokenUntil = System.currentTimeMillis() + 45 * 60 * 1000 } // 토큰은 보통 1시간짜리라 45분만 쓴다

    override suspend fun googleToken(interactive: Boolean): String {
        token?.let { if (System.currentTimeMillis() < tokenUntil) return it }
        if (authInFlight) throw CloudError("AUTH", "구글 연결이 이미 진행 중입니다. 잠시만 기다려 주세요.")
        authInFlight = true
        try {
            return suspendCancellableCoroutine { cont ->
                val request = AuthorizationRequest.builder().setRequestedScopes(listOf(driveScope)).build()
                Identity.getAuthorizationClient(activity).authorize(request)
                    .addOnSuccessListener { r ->
                        if (r.hasResolution()) {
                            val pi = r.pendingIntent
                            if (!interactive || pi == null) cont.resumeWithException(CloudError("AUTH"))
                            else { authWait = cont; externalFlow = true; authLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build()) } // 구글이 허용 화면을 띄운다
                        } else {
                            val t = r.accessToken
                            if (t == null) cont.resumeWithException(CloudError("AUTH")) else { keep(t); cont.resume(t) }
                        }
                    }
                    .addOnFailureListener { e -> cont.resumeWithException(CloudError("AUTH", e.message)) }
            }
        } finally { authInFlight = false }
    }

    override fun invalidateGoogleToken() { token = null; tokenUntil = 0 }

    @Suppress("DEPRECATION")
    override fun signingSha1(): String = try {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val pi = activity.packageManager.getPackageInfo(activity.packageName, flags)
        val sigs: Array<Signature> = if (Build.VERSION.SDK_INT >= 28) (pi.signingInfo?.apkContentsSigners ?: emptyArray()) else (pi.signatures ?: emptyArray())
        MessageDigest.getInstance("SHA-1").digest(sigs[0].toByteArray()).joinToString(":") { "%02X".format(it) }
    } catch (e: Exception) { "(확인하지 못했습니다)" }

    // ----- QR 스캔 (구글 플레이 서비스의 스캐너: 카메라 권한이 필요 없다) -----
    override fun scanQr(onResult: (String?, String?) -> Unit) {
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        externalFlow = true
        GmsBarcodeScanning.getClient(activity, options).startScan()
            .addOnSuccessListener { b -> onResult(b.rawValue, null) }
            .addOnCanceledListener { onResult(null, null) }
            .addOnFailureListener { e -> onResult(null, e.message ?: "QR 스캐너를 열지 못했습니다. (구글 플레이 서비스가 필요합니다)") }
    }

    // ----- 지문 -----
    override fun biometricAvailable() = bio.isAvailable()
    override fun biometricEnrolled() = bio.isEnrolled()
    override fun biometricEnroll(secret: ByteArray, onDone: (String?) -> Unit) = bio.enroll(activity, secret, onDone)
    override fun biometricUnlock(onResult: (ByteArray?, String?) -> Unit) = bio.unlock(activity, onResult)
    override fun biometricClear() = bio.clear()

    // ----- 백업 파일 저장·열기 (안드로이드 파일 선택 화면) -----
    private var pendingText: String? = null
    private var pendingSave: ((String?) -> Unit)? = null
    private val createDoc = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = pendingText; val done = pendingSave; pendingText = null; pendingSave = null
        if (uri == null || text == null) done?.invoke("저장을 취소했습니다.")
        else try {
            // "wt"는 새 내용만 앞부분에 쓰고 예전 파일의 남은 뒷부분이 남는 경우를 막기 위해
            // 기존 파일을 명시적으로 잘라쓰도록 하는 모드다.
            val out = activity.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("저장할 파일을 열지 못했습니다. 다시 시도해 주세요.")
            out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            done?.invoke(null)
        }
        catch (e: Exception) { done?.invoke(e.message ?: "저장하지 못했습니다.") }
    }
    override fun saveFile(name: String, text: String, onDone: (String?) -> Unit) { pendingText = text; pendingSave = onDone; externalFlow = true; createDoc.launch(name) }

    private var pendingOpen: ((String?, String?) -> Unit)? = null
    private val openDoc = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val done = pendingOpen; pendingOpen = null
        if (uri == null) done?.invoke(null, null)
        else try {
            val bytes = activity.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
            if (bytes.size > 5_000_000) done?.invoke(null, "파일이 너무 큽니다.") else done?.invoke(String(bytes, Charsets.UTF_8), null)
        } catch (e: Exception) { done?.invoke(null, e.message ?: "파일을 읽지 못했습니다.") }
    }
    override fun openFile(onResult: (String?, String?) -> Unit) { pendingOpen = onResult; externalFlow = true; openDoc.launch(arrayOf("application/json", "text/plain", "*/*")) }

    // ----- 복사: 민감한 내용으로 표시하고, 30초 뒤에 지운다 -----
    override fun copy(text: String) {
        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("OTP", text)
        if (Build.VERSION.SDK_INT >= 33) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        cm.setPrimaryClip(clip)
        handler.postDelayed({
            try {
                if (cm.primaryClip?.getItemAt(0)?.text?.toString() == text) {
                    if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip()
                    else cm.setPrimaryClip(ClipData.newPlainText("", "")) // API 26~27에도 clearPrimaryClip이 없어 빈 클립으로 교체
                }
            } catch (_: Exception) { }
        }, 30_000)
    }
}
