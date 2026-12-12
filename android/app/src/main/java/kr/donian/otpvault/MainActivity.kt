package kr.donian.otpvault

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.fragment.app.FragmentActivity
import kr.donian.otpvault.data.AndroidPlatform
import kr.donian.otpvault.ui.AppViewModel
import kr.donian.otpvault.ui.OtpApp

// 지문 인증(BiometricPrompt)이 FragmentActivity 를 요구해서 이것을 쓴다.
class MainActivity : FragmentActivity() {
    private val vm: AppViewModel by viewModels()
    private lateinit var platform: AndroidPlatform // 생성자 단계에서는 컨텍스트가 아직 연결되지 않아 onCreate 에서 만든다

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        platform = AndroidPlatform(this) // 결과를 받는 창구를 등록해야 해서 Activity 와 함께 만든다
        // 화면 캡처·최근 앱 미리보기에 OTP 번호가 남지 않게 한다
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        vm.platform = platform
        setContent { OtpApp(vm) }
    }

    override fun onStop() { super.onStop(); if (!isChangingConfigurations) vm.onBackground() } // 화면 회전 중에는 배경으로 치지 않음
    override fun onStart() {
        super.onStart()
        val fromExternal = platform.externalFlow; platform.externalFlow = false // QR 스캐너·파일 선택 등 앱 내부 흐름 복귀는 한 번만 무시
        vm.onForeground(fromExternal)
    }
}
