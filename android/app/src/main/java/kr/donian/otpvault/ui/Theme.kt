package kr.donian.otpvault.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// 로고의 남색·민트를 바탕으로 한 색상. (PC 확장프로그램과 같은 색)
private val LightColors = lightColorScheme(
    primary = Color(0xFF0B2B72), onPrimary = Color.White, primaryContainer = Color(0xFFE7EDFB), onPrimaryContainer = Color(0xFF0B2B72),
    secondary = Color(0xFF0A7A66), onSecondary = Color.White, background = Color(0xFFF3F6FB), onBackground = Color(0xFF0B1A3E),
    surface = Color.White, onSurface = Color(0xFF0B1A3E), surfaceVariant = Color(0xFFE7EDFB), onSurfaceVariant = Color(0xFF58668A),
    outline = Color(0xFFC6D0E4), error = Color(0xFFD13438), errorContainer = Color(0xFFFDECEC), onErrorContainer = Color(0xFF8C1D1F),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF3EE6C0), onPrimary = Color(0xFF03231D), primaryContainer = Color(0xFF1A2850), onPrimaryContainer = Color(0xFFCFE0FF),
    secondary = Color(0xFF5CF0CF), onSecondary = Color(0xFF03231D), background = Color(0xFF0A1226), onBackground = Color(0xFFE8EDF9),
    surface = Color(0xFF111B36), onSurface = Color(0xFFE8EDF9), surfaceVariant = Color(0xFF1A2850), onSurfaceVariant = Color(0xFF97A5C7),
    outline = Color(0xFF364A80), error = Color(0xFFFF7B80), errorContainer = Color(0xFF3A1C26), onErrorContainer = Color(0xFFFFC9CB),
)

@Composable
fun OtpTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors, content = content)
}
