package kr.donian.otpvault.data

// 화면과 엔진이 "안드로이드 기능"을 부르는 창구. 실제 구현은 AndroidPlatform.kt
interface Platform {
    val packageName: String
    fun signingSha1(): String                                      // 구글 클라우드의 Android 클라이언트에 등록할 서명 지문
    suspend fun googleToken(interactive: Boolean): String         // 드라이브 접근 토큰. 로그인·허용이 필요하면 CloudError(AUTH/DENIED)
    fun invalidateGoogleToken()
    fun scanQr(onResult: (text: String?, error: String?) -> Unit)
    fun biometricAvailable(): Boolean
    fun biometricEnrolled(): Boolean
    fun biometricEnroll(secret: ByteArray, onDone: (error: String?) -> Unit)
    fun biometricUnlock(onResult: (secret: ByteArray?, error: String?) -> Unit)
    fun biometricClear()
    fun saveFile(name: String, text: String, onDone: (error: String?) -> Unit)
    fun openFile(onResult: (text: String?, error: String?) -> Unit)
    fun copy(text: String)
}
