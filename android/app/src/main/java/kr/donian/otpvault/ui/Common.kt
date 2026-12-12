package kr.donian.otpvault.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

const val PRIVACY_POLICY_URL = "https://sites.google.com/view/donian-privacy/"

// 여러 화면이 같이 쓰는 작은 부품

@Composable
fun Section(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
fun Hint(text: String) { Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }

@Composable
fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, password: Boolean = false, singleLine: Boolean = true, placeholder: String? = null, noSpaces: Boolean = false) {
    val ph: (@Composable () -> Unit)? = if (placeholder == null) null else { { Text(placeholder) } }
    var showPassword by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        // 비밀번호·비밀키처럼 공백이 있으면 안 되는 칸은 공백 문자를 바로 지운다. 여러 줄 붙여넣기는 줄바꿈만 남긴다.
        onValueChange = { v -> onChange(if (password || noSpaces) v.filter { c -> !c.isWhitespace() || (!singleLine && c == '\n') } else v) },
        label = { Text(label) }, singleLine = singleLine, modifier = modifier.fillMaxWidth(),
        placeholder = ph,
        visualTransformation = if (password && !showPassword) PasswordVisualTransformation() else VisualTransformation.None,
        // 비밀번호는 자동 교정·자동 대문자 변환을 끈다. (키보드 설정과 무관하게 입력 바이트가 달라지지 않게)
        keyboardOptions = KeyboardOptions(
            keyboardType = if (password) KeyboardType.Password else KeyboardType.Text,
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
        ),
        trailingIcon = if (password) {
            {
                IconButton({ showPassword = !showPassword }) {
                    Icon(
                        if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = if (showPassword) "비밀번호 숨기기" else "비밀번호 표시"
                    )
                }
            }
        } else null,
    )
}
