package kr.donian.otpvault.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
fun OtpApp(vm: AppViewModel) {
    OtpTheme {
        val snack = remember { SnackbarHostState() }
        LaunchedEffect(Unit) { vm.messages.collect { snack.showSnackbar(it) } }
        LaunchedEffect(vm.screen) { while (vm.screen == Screen.Main) { vm.refreshRows(); delay(1000) } } // 1초마다 번호·남은 시간 갱신
        Scaffold(containerColor = MaterialTheme.colorScheme.background, contentWindowInsets = WindowInsets(0, 0, 0, 0)) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (vm.screen) {
                    Screen.Welcome -> WelcomeScreen(vm)
                    Screen.Unlock -> UnlockScreen(vm)
                    Screen.Main -> MainScreen(vm)
                }
                if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                // 에러·안내 메시지는 화면 하단 버튼에 가리지 않게 상단에 띄운다
                SnackbarHost(snack, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp))
            }
        }
        if (vm.pendingBackupText != null) BackupPasswordDialog(vm)
        if (vm.showBackupPrompt) BackupPromptDialog(vm)
        vm.pendingDuplicateImport?.let { DuplicateImportDialog(vm, it) }
    }
}

@Composable
fun WelcomeScreen(vm: AppViewModel) {
    val uriHandler = LocalUriHandler.current
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var cloudPw by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("OTP Vault", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Hint("서버 없이 이 휴대폰 안에서 OTP(일회용 인증번호)를 암호화해 보관합니다.")
        Section("구글 드라이브에서 가져오기") {
            Hint("PC 확장프로그램에서 \"클라우드 연결\"을 켜 두었다면 여기서 가져오세요. 새 보관소를 만들지 않아도 됩니다. 클라우드 보관소의 마스터 비밀번호가 이 휴대폰의 비밀번호가 됩니다.")
            Field(cloudPw, { cloudPw = it }, "클라우드 보관소의 마스터 비밀번호", password = true)
            Button({ vm.restoreFromCloud(cloudPw); cloudPw = "" }, Modifier.fillMaxWidth()) { Text("구글 드라이브에서 가져오기") }
        }
        Section("새 보관소 만들기") {
            Hint("마스터 비밀번호를 잊으면 개발자도 복구할 수 없습니다. 반드시 안전한 곳에 따로 적어 두세요. 데이터는 이 휴대폰 안에만 암호화되어 저장되며, 클라우드 연결을 켜지 않는 한 어디로도 전송되지 않습니다.")
            Field(pw, { pw = it }, "마스터 비밀번호 (10자 이상)", password = true)
            Field(pw2, { pw2 = it }, "비밀번호 확인", password = true)
            Button({ vm.createVault(pw, pw2); pw = ""; pw2 = "" }, Modifier.fillMaxWidth()) { Text("보관소 만들기") }
        }
        Section("백업 파일로 복원") {
            Hint("이전에 내보낸 백업 파일과 그 비밀번호로 계정을 되돌립니다. 이 비밀번호가 새 보관소의 마스터 비밀번호가 됩니다.")
            Button({ vm.pickBackup(true) }, Modifier.fillMaxWidth()) { Text("백업 파일 고르기") }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ uriHandler.openUri(PRIVACY_POLICY_URL) }) { Text("개인정보처리방침") }
            Spacer(Modifier.weight(1f))
            Text("© 2026 Donian. All rights reserved.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 4.dp))
        }
    }
}

@Composable
fun UnlockScreen(vm: AppViewModel) {
    val uriHandler = LocalUriHandler.current
    var pw by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text("OTP Vault", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Hint("마스터 비밀번호를 입력해 잠금을 해제하세요.")
            Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Field(pw, { pw = it }, "마스터 비밀번호", password = true)
                Button({ vm.unlock(pw); pw = "" }, Modifier.fillMaxWidth()) { Text("잠금 해제") }
                if (vm.platform.biometricEnrolled()) TextButton({ vm.unlockWithBiometric() }, Modifier.fillMaxWidth()) { Text("지문으로 잠금 해제") }
            }
        }
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ uriHandler.openUri(PRIVACY_POLICY_URL) }) { Text("개인정보처리방침") }
            Spacer(Modifier.weight(1f))
            Text("© 2026 Donian. All rights reserved.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun DuplicateImportDialog(vm: AppViewModel, pending: PendingDuplicateImport) {
    AlertDialog(
        onDismissRequest = { vm.cancelDuplicateImport() },
        title = { Text("같은 계정이 이미 있습니다") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(pending.duplicateNames.joinToString("\n"), fontWeight = FontWeight.SemiBold)
                Hint("스캔한 내용으로 기존 계정을 덮어쓸까요? 기존 계정을 유지하면 중복은 건너뛰고 새 계정만 추가합니다.")
            }
        },
        confirmButton = { TextButton({ vm.confirmDuplicateImport() }) { Text("덮어쓰기") } },
        dismissButton = {
            Row {
                TextButton({ vm.cancelDuplicateImport() }) { Text("취소") }
                TextButton({ vm.keepDuplicateImport() }) { Text("기존 계정 유지") }
            }
        },
    )
}

// 백업 파일을 골랐을 때 비밀번호를 받는 창
@Composable
fun BackupPasswordDialog(vm: AppViewModel) {
    var pw by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { vm.cancelBackup() },
        title = { Text(if (vm.pendingBackupForRestore) "백업 파일로 복원" else "백업 가져오기") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint("백업 파일을 만들 때 쓴 비밀번호를 입력하세요.")
                Field(pw, { pw = it }, "백업 비밀번호", password = true)
                if (!vm.pendingBackupForRestore) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = replace, onCheckedChange = { replace = it })
                    Text("같은 이름이 있으면 덮어쓰기", style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { TextButton({ vm.confirmBackup(pw, replace) }) { Text("확인") } },
        dismissButton = { TextButton({ vm.cancelBackup() }) { Text("취소") } },
    )
}

// 비밀번호를 바꾼 직후 백업을 권하는 창
@Composable
fun BackupPromptDialog(vm: AppViewModel) {
    AlertDialog(
        onDismissRequest = { vm.showBackupPrompt = false },
        title = { Text("백업을 만드세요") },
        text = { Text("비밀번호가 변경되었으니 백업도 새로 바뀐 비밀번호로 만드세요. 기존 백업은 바뀐 비밀번호로 불러올 수 없습니다. 지금 백업하면 안전한 곳에 보관할 수 있습니다.") },
        confirmButton = { TextButton({ vm.showBackupPrompt = false; vm.exportBackup() }) { Text("백업 확인") } },
        dismissButton = { TextButton({ vm.showBackupPrompt = false }) { Text("나중에") } },
    )
}
