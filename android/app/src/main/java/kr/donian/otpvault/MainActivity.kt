package kr.donian.otpvault

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.edit
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.launch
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
        vm.platform = platform
        watchFoldState()
        applySecureFlag() // 화면 캡처·최근 앱 미리보기에 OTP 번호가 남지 않게 한다
        enableEdgeToEdge()
        setContent { OtpApp(vm) }
    }

    // 폴드 기기에서 커버 화면으로 넘어가면 앱을 종료한다.
    // 커버에서 이어 쓴 앱은 펼칠 때 내부 화면이 검게 멈추는 기기 문제가 있어, 접으면 홈으로 넘어가고
    // 펼친 뒤 다시 실행하는 방식이 안전하다. (다시 실행하면 비밀번호 입력부터 시작)
    // 감지: 펼친 상태에서는 힌지 정보(FoldingFeature)가 잡히고, 커버 화면에서는 잡히지 않는다.
    // 한 번이라도 힌지를 본 기기는 설정에 기억해 둬서, 커버에서 처음 실행해도 종료할 수 있게 한다.
    private fun watchFoldState() {
        val prefs = getSharedPreferences("fold", MODE_PRIVATE)
        lifecycleScope.launch {
            WindowInfoTracker.getOrCreate(this@MainActivity).windowLayoutInfo(this@MainActivity).collect { info ->
                val folding = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
                if (folding != null) {
                    if (!prefs.getBoolean("sawFoldable", false)) prefs.edit { putBoolean("sawFoldable", true) }
                } else if (prefs.getBoolean("sawFoldable", false)) {
                    finish()
                }
            }
        }
    }

    private fun applySecureFlag() {
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onStop() { super.onStop(); if (!isChangingConfigurations) vm.onBackground() } // 화면 회전 중에는 배경으로 치지 않음
    override fun onStart() {
        super.onStart()
        val fromExternal = platform.externalFlow; platform.externalFlow = false // QR 스캐너·파일 선택 등 앱 내부 흐름 복귀는 한 번만 무시
        vm.onForeground(fromExternal)
    }
}
