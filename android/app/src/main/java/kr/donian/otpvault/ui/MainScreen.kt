package kr.donian.otpvault.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.layout.heightIn
import kr.donian.otpvault.R
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kr.donian.otpvault.core.CodeRow
import kr.donian.otpvault.core.Otp
import kr.donian.otpvault.core.Rec
import kr.donian.otpvault.core.long
import kr.donian.otpvault.core.str
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun fmtTime(ms: Long): String = if (ms <= 0) "없음" else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA).format(Date(ms))

@Composable
fun MainScreen(vm: AppViewModel) {
    val tabs = listOf("계정" to Icons.Filled.VpnKey, "추가" to Icons.Filled.Add, "클라우드" to Icons.Filled.Cloud, "설정" to Icons.Filled.Settings)
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().statusBarsPadding()) {
            when (vm.tab) { 0 -> AccountsTab(vm); 1 -> AddTab(vm); 2 -> CloudTab(vm); else -> SettingsTab(vm) }
        }
        NavigationBar {
            tabs.forEachIndexed { i, t ->
                NavigationBarItem(selected = vm.tab == i, onClick = { vm.tab = i }, icon = { Icon(t.second, contentDescription = t.first) }, label = { Text(t.first) })
            }
        }
    }
}

// ---------------- 계정 ----------------
@Composable
fun AccountsTab(vm: AppViewModel) {
    var query by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var deleting by remember { mutableStateOf<Map<String, Any?>?>(null) }
    val list = vm.rows.filter { query.isBlank() || (it.rec.str("issuer") + " " + it.rec.str("label")).contains(query.trim(), ignoreCase = true) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("계정", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton({ vm.lock() }) { Icon(Icons.Filled.Lock, contentDescription = "잠금") }
        }
        if (vm.rows.size > 4) Field(query, { query = it }, "검색", modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (list.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (vm.rows.isEmpty()) "아직 계정이 없습니다" else "검색 결과가 없습니다", style = MaterialTheme.typography.titleMedium)
                if (vm.rows.isEmpty()) { Hint("아래 \"추가\" 탭에서 QR을 스캔하거나 주소를 붙여넣어 등록하세요."); TextButton({ vm.tab = 1 }) { Text("계정 추가하기") } }
            }
        } else LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list, key = { it.rec.str("id") }) { row -> AccountCard(row, vm, { editing = row.rec }, { deleting = row.rec }) }
        }
    }
    editing?.let { rec -> EditDialog(rec, vm) { editing = null } }
    deleting?.let { rec ->
        AlertDialog(
            onDismissRequest = { deleting = null }, title = { Text("계정을 삭제할까요?") },
            text = { Text("${rec.str("issuer")} ${rec.str("label")}\n\n해당 서비스의 2단계 인증을 먼저 해제하거나 다른 방법을 준비해 두지 않았다면 로그인할 수 없게 될 수 있습니다. 클라우드 연결을 켜 두었다면 다른 기기에서도 지워집니다.") },
            confirmButton = { TextButton({ vm.deleteAccount(rec.str("id")); deleting = null }) { Text("삭제", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ deleting = null }) { Text("취소") } },
        )
    }
}

@Composable
fun AccountCard(row: CodeRow, vm: AppViewModel, onEdit: () -> Unit, onDelete: () -> Unit) {
    val rec = row.rec; val isHotp = rec.str("type") == "hotp"
    val low = !isHotp && row.secondsLeft <= 5
    var menu by remember { mutableStateOf(false) }
    val title = rec.str("issuer").ifEmpty { rec.str("label") }
    Card(Modifier.fillMaxWidth().clickable { vm.copyCode(row.code) }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) {
                if (!isHotp) CircularProgressIndicator(progress = { row.progress }, modifier = Modifier.fillMaxSize(), strokeWidth = 3.dp,
                    color = if (low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary, trackColor = MaterialTheme.colorScheme.surfaceVariant)
                Text(title.take(1).uppercase(), fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                    if (rec["favorite"] == true) Icon(Icons.Filled.Star, contentDescription = "즐겨찾기", tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(start = 4.dp).size(14.dp))
                }
                Text(if (rec.str("issuer").isEmpty()) "" else rec.str("label"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                if (isHotp) Text("HOTP · 카운터 ${rec.long("counter")}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(Otp.format(row.code), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 22.sp,
                    color = if (low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                if (!isHotp) Text("${row.secondsLeft}초", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "더보기") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("복사") }, onClick = { menu = false; vm.copyCode(row.code) })
                    if (isHotp) DropdownMenuItem(text = { Text("다음 번호로 넘기기") }, onClick = { menu = false; vm.nextCounter(rec.str("id")) })
                    DropdownMenuItem(text = { Text(if (rec["favorite"] == true) "즐겨찾기 해제" else "즐겨찾기") }, onClick = { menu = false; vm.toggleFavorite(rec.str("id")) })
                    DropdownMenuItem(text = { Text("수정") }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("삭제", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
fun EditDialog(rec: Map<String, Any?>, vm: AppViewModel, onClose: () -> Unit) {
    var issuer by remember { mutableStateOf(rec.str("issuer")) }
    var label by remember { mutableStateOf(rec.str("label")) }
    var counter by remember { mutableStateOf(rec.long("counter").toString()) }
    val isHotp = rec.str("type") == "hotp"
    AlertDialog(
        onDismissRequest = onClose, title = { Text("계정 수정") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(issuer, { issuer = it }, "서비스 이름")
                Field(label, { label = it }, "계정 이름")
                if (isHotp) Field(counter, { counter = it }, "카운터 (서비스와 어긋났을 때만 바꾸세요)", noSpaces = true)
            }
        },
        confirmButton = {
            TextButton({
                val f = linkedMapOf<String, Any?>("issuer" to issuer, "label" to label); if (isHotp) f["counter"] = counter
                vm.editAccount(rec.str("id"), f) { onClose() }
            }) { Text("저장") }
        },
        dismissButton = { TextButton(onClose) { Text("취소") } },
    )
}

// ---------------- 추가 ----------------
@Composable
fun Choice(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (o in options) if (o == selected) Button({ onSelect(o) }) { Text(o) } else OutlinedButton({ onSelect(o) }) { Text(o) }
    }
}

@Composable
fun AddTab(vm: AppViewModel) {
    var text by remember { mutableStateOf("") }
    var issuer by rememberSaveable { mutableStateOf("") }
    var label by rememberSaveable { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var type by rememberSaveable { mutableStateOf("TOTP") }
    var algo by rememberSaveable { mutableStateOf("SHA1") }
    var digits by rememberSaveable { mutableStateOf("6") }
    var period by rememberSaveable { mutableStateOf("30") }
    var counter by rememberSaveable { mutableStateOf("0") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("계정 추가", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Section("QR 코드 스캔") {
            Hint("서비스의 2단계 인증 설정 화면에 나오는 QR 코드를 카메라로 비춥니다. Google Authenticator의 \"계정 내보내기\" QR도 읽습니다.")
            Button({ vm.scan() }, Modifier.fillMaxWidth()) { Text("QR 스캔 시작") }
        }
        Section("주소 붙여넣기") {
            Hint("otpauth:// 로 시작하는 주소나 Google Authenticator 내보내기 주소(otpauth-migration://)를 붙여넣으세요. 여러 줄도 한꺼번에 됩니다.")
            Field(text, { text = it }, "주소", singleLine = false, noSpaces = true)
            Button({ vm.addText(text) { text = "" } }, Modifier.fillMaxWidth(), enabled = text.isNotBlank()) { Text("추가") }
        }
        Section("비밀키 직접 입력") {
            Field(issuer, { issuer = it }, "서비스 이름 (예: GitHub)")
            Field(label, { label = it }, "계정 이름 (예: me@example.com)")
            Field(secret, { secret = it }, "비밀키 (Base32)", noSpaces = true)
            Hint("Base32 문자(A~Z, 2~7)로 16자 이상 입력하세요. 아무 문자열이나 쓰는 일반 비밀번호와는 다릅니다. 테스트용: JBSWY3DPEHPK3PXP")
            Hint("주의: 0·1·8·9 는 Base32 에 없는 문자라 쓸 수 없습니다. Google·GitHub 등이 알려준 비밀키는 이미 올바른 문자로만 되어 있으니, 복사해 그대로 붙여넣는 것이 가장 확실합니다.")
            TextButton({ advanced = !advanced }) { Text(if (advanced) "고급 설정 접기" else "고급 설정 (방식·알고리즘·자릿수)") }
            if (advanced) {
                Hint("방식"); Choice(listOf("TOTP", "HOTP"), type) { type = it }
                Hint("알고리즘"); Choice(listOf("SHA1", "SHA256", "SHA512"), algo) { algo = it }
                Field(digits, { digits = it }, "자릿수 (6~10)", noSpaces = true)
                if (type == "TOTP") Field(period, { period = it }, "주기(초)", noSpaces = true) else Field(counter, { counter = it }, "카운터", noSpaces = true)
            }
            Button({
                val f = linkedMapOf<String, Any?>("issuer" to issuer, "label" to label, "secret" to secret, "type" to type.lowercase(), "algorithm" to algo, "digits" to digits, "period" to period, "counter" to counter)
                vm.addManual(f) { issuer = ""; label = ""; secret = ""; vm.tab = 0 }
            }, Modifier.fillMaxWidth(), enabled = label.isNotBlank() && secret.isNotBlank()) { Text("추가") }
            Hint("비밀키와 QR은 다른 사람에게 보내거나 공개된 곳에 올리지 마세요.")
        }
    }
}

// ---------------- 클라우드 ----------------
@Composable
fun CloudTab(vm: AppViewModel) {
    var showAdopt by remember { mutableStateOf(false) }
    val on = vm.cloudEnabled
    val otherVault = on && vm.cloudStatus == "other-vault"
    val statusText = when {
        !on -> "꺼져 있음 (이 휴대폰 안에만 저장 중)"
        vm.cloudStatus == "syncing" -> "동기화하는 중..."
        vm.cloudStatus == "ok" -> "동기화됨"
        vm.cloudStatus == "needs-login" -> "구글 로그인이 필요합니다"
        vm.cloudStatus == "other-vault" -> "클라우드에 다른 보관소가 있습니다"
        vm.cloudStatus == "error" -> "오류"
        else -> "대기 중"
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("클라우드 연결", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Hint("구글 드라이브로 PC와 휴대폰이 같은 OTP 목록을 쓰게 합니다. 연결하면 이후 동기화는 자동으로 이뤄집니다.")
        Section("연결하기") {
            Text("상태: $statusText" + if (on && vm.cloudMessage.isNotEmpty()) "\n${vm.cloudMessage}" else "", fontWeight = FontWeight.SemiBold)
            if (on) Hint("마지막 동기화: ${fmtTime(vm.lastSync)}")
            if (otherVault) Hint("클라우드에 이미 다른 보관소가 있습니다. 아래 버튼을 눌러 그 보관소의 마스터 비밀번호를 입력하면 두 보관소가 합쳐지고, 이 휴대폰의 비밀번호도 그 비밀번호로 바뀝니다.")
            Button({ if (otherVault) showAdopt = true else if (on) vm.syncNow(true) else vm.cloudConnect() }, Modifier.fillMaxWidth()) {
                Text(when { otherVault -> "클라우드 보관소와 합치기"; on -> "지금 동기화"; else -> "구글 드라이브 연결" })
            }
            if (on) {
                OutlinedButton({ vm.cloudCheck() }, Modifier.fillMaxWidth()) { Text("클라우드에 저장된 내용 확인") }
                if (vm.cloudCheckText.isNotEmpty()) Hint(vm.cloudCheckText)
                TextButton({ vm.cloudDisconnect() }, Modifier.fillMaxWidth()) { Text("연결 해제") }
            }
        }
        Section("동기화 방법") {
            Hint("같은 구글 계정으로 연결한 PC와 휴대폰은 같은 목록을 봅니다. 한쪽에서 바꾸면 다른 쪽에도 반영돼요.")
            Hint("1단계 · PC에서 연결: 왼쪽 메뉴의 '클라우드 연결' → '구글 드라이브 연결'을 누르고 구글 계정을 고릅니다.")
            Hint("2단계 · PC에서 확인: 상태가 '동기화됨'이면 PC의 계정이 드라이브에 올라간 것입니다. PC에서 계정을 추가해도 자동으로 올라갑니다.")
            Hint("3단계 · 휴대폰에서 연결: 이 화면의 '구글 드라이브 연결'을 누르고, PC에서 쓴 것과 같은 구글 계정을 고릅니다.")
            Hint("4단계 · 비밀번호 입력: '클라우드 보관소의 마스터 비밀번호'를 물어보면 PC의 마스터 비밀번호를 입력합니다. 이제 휴대폰 비밀번호도 그 비밀번호로 맞춰집니다.")
            Hint("5단계 · 확인: 잠시 뒤 '계정' 탭을 보면 PC에서 추가한 계정이 보입니다. 안 보이면 '지금 동기화'를 누르세요.")
            Hint("이후에는 각 기기에서 계정을 추가하거나 지우면 서로 자동으로 반영됩니다. 앱을 열 때, 저장했을 때, 5분마다 한 번씩 맞춰집니다.")
            Hint("반대로 휴대폰에서 먼저 연결해도 됩니다. 순서가 바뀌어도 같은 구글 계정이면 목록은 하나로 합쳐집니다.")
        }
        Section("안 될 때") {
            Hint("'구글 로그인이 필요합니다'가 뜨면 '지금 동기화'를 눌러 다시 로그인하세요.")
            Hint("'클라우드에 다른 보관소가 있습니다'가 뜨면 PC 보관소의 마스터 비밀번호를 입력하고 '합치기'를 누르세요. 양쪽 계정이 하나로 합쳐지고, 비밀번호는 PC 쪽으로 맞춰집니다.")
            Hint("비밀번호를 바꾼 기기가 있으면, 다른 기기에서는 다음 동기화 때 새 비밀번호를 한 번 입력해야 합니다.")
            Hint("한쪽에서 지운 계정은 다른 쪽에서도 지워집니다. 동기화는 백업을 대신하지 못하니, 중요한 계정은 가끔 백업 파일도 만들어 두세요.")
        }
        Section("클라우드 연결이 뭔가요?") {
            Hint("내 OTP 목록을 구글 드라이브에 암호로 잠가서 보관해 두고, PC와 휴대폰이 같은 목록을 쓰게 해 줍니다. 한쪽에서 계정을 추가하거나 지우면 다른 기기에도 반영돼요.")
            Hint("드라이브에는 암호로 잠긴 파일 하나만 올라가고, 마스터 비밀번호는 어디에도 올라가지 않아서 구글도 내용을 볼 수 없습니다. 이 앱은 내 드라이브의 다른 파일은 볼 수 없고, 이 앱 전용 숨김 폴더만 씁니다.")
            Hint("다만 구글 계정이 해킹되면 암호화된 파일을 가져가 비밀번호를 계속 대입해 볼 수 있어요. 마스터 비밀번호는 길게(12자 이상 권장) 정하고 다른 곳에는 쓰지 마세요.")
            Hint("\"백업\"은 지금 모습을 파일로 내려받는 것이고, 클라우드 연결은 기기들의 목록을 계속 맞춰 두는 동기화입니다. 동기화는 백업을 대신하지 못해요. 한 기기에서 지운 계정은 다른 기기에서도 지워지니, 가끔 백업 파일도 만들어 두세요.")
        }
    }
    if (showAdopt) {
        var pw by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdopt = false },
            title = { Text("클라우드 보관소와 합치기") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Hint("클라우드 보관소의 마스터 비밀번호를 입력하세요. 이 휴대폰의 계정은 합쳐지고, 비밀번호는 클라우드 보관소의 비밀번호로 바뀝니다.")
                    Field(pw, { pw = it }, "클라우드 보관소의 마스터 비밀번호", password = true)
                }
            },
            confirmButton = { TextButton({ vm.cloudAdopt(pw); pw = ""; showAdopt = false }) { Text("합치기") } },
            dismissButton = { TextButton({ showAdopt = false }) { Text("취소") } },
        )
    }
}

// ---------------- 설정 ----------------
@Composable
fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onClick() }, verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick); Text(label)
    }
}

@Composable
fun SettingsTab(vm: AppViewModel) {
    var showPw by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showLicenses by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("설정", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Section("잠금") {
            Hint("앱을 떠났다가 돌아왔을 때, 아래 시간이 지났으면 다시 잠급니다.")
            for ((label, min) in listOf("떠나면 바로" to 0, "1분" to 1, "5분" to 5, "15분" to 15, "30분" to 30)) RadioRow(label, vm.autoLockMin == min) { vm.setAutoLock(min) }
        }
        Section("지문으로 잠금 해제") {
            Hint(if (vm.platform.biometricAvailable()) "정한 기간 동안은 마스터 비밀번호 대신 지문(또는 얼굴)으로 엽니다. 암호 키는 안드로이드 키스토어에 지문 인증을 해야만 꺼낼 수 있게 보관되고, 기기에 새 지문이 등록되면 자동으로 꺼집니다. 기간이 지나면 비밀번호를 다시 입력해야 합니다."
                else "이 기기에서 쓸 수 있는 지문·생체 인증이 없습니다. 기기 설정에서 지문을 등록하면 쓸 수 있어요.")
            if (vm.platform.biometricAvailable()) {
                for ((label, d) in listOf("사용 안 함" to 0, "1일" to 1, "7일" to 7, "30일" to 30)) RadioRow(label, vm.biometricDays == d) { vm.setBiometricDays(d) }
            }
        }
        Section("백업 파일") {
            Hint("백업은 지금 모습을 이 휴대폰에 파일로 저장하는 기능이에요. 클라우드 연결과는 별개라서, 클라우드를 켜 두어도 이 파일은 휴대폰에만 저장됩니다. 구글 드라이브나 PC에도 두려면 저장한 파일을 직접 옮기세요.")
            Hint("마지막 백업: ${fmtTime(vm.lastBackup)}")
            Button({ vm.exportBackup() }, Modifier.fillMaxWidth()) { Text("암호화 백업 내보내기") }
            OutlinedButton({ vm.pickBackup(false) }, Modifier.fillMaxWidth()) { Text("백업 가져오기 (지금 계정에 합침)") }
        }
        Section("보안") {
            Button({ showPw = true }, Modifier.fillMaxWidth()) { Text("마스터 비밀번호 변경") }
            OutlinedButton({ showDelete = true }, Modifier.fillMaxWidth()) { Text("보관소 영구 삭제", color = MaterialTheme.colorScheme.error) }
            Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(8.dp)).padding(12.dp)) {
                Text(
                    "중요: 마스터 비밀번호를 잃어버리면 복구할 수 없습니다. 개발자도 모르고, 구글 드라이브 동기화를 해도 비밀번호를 모르면 앱에 로그인할 수 없습니다. 마스터 비밀번호는 잃어버리지 않게 안전한 곳에 따로 기록해 두세요.",
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
            Text("왜 마스터 비밀번호가 중요한가요?", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            Hint("보관소는 마스터 비밀번호로 만든 키로 암호화됩니다. 개발자도 이 비밀번호를 모르고, 서버에도 저장되지 않습니다.")
            Hint("구글 로그인은 암호화된 파일을 옮길 뿐 열쇠가 아닙니다. 구글 계정으로 로그인해도 비밀번호 없이는 보관소를 열 수 없고, 구글 계정이 털려도 비밀번호 없이는 OTP를 볼 수 없습니다.")
            Hint("비밀번호를 잃으면 복구할 방법이 없습니다. 그래서 안전한 곳에 따로 기록해 두는 것이 중요합니다.")
            Hint("화면 캡처와 최근 앱 미리보기에는 OTP 번호가 보이지 않게 막아 두었습니다. 복사한 번호는 30초 뒤 클립보드에서 지워집니다.")
        }
        Section("정보") {
            Hint("OTP Vault 0.12.1 · MIT 라이선스 · 외부 서버 없음: 클라우드 연결을 켜지 않는 한 어떤 데이터도 인터넷으로 보내지 않습니다. (켜면 암호화된 보관소만 내 구글 드라이브로)")
            val uriHandler = LocalUriHandler.current
            TextButton({ uriHandler.openUri(PRIVACY_POLICY_URL) }) { Text("개인정보처리방침") }
            Text("© 2026 Donian. All rights reserved.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton({ showLicenses = true }) { Text("오픈소스 라이선스") }
        }
    }
    if (showPw) ChangePasswordDialog(vm) { showPw = false }
    if (showDelete) DeleteVaultDialog(vm) { showDelete = false }
    if (showLicenses) LicensesDialog { showLicenses = false }
}

// 앱에 포함된 오픈소스 라이브러리와 라이선스 전문
@Composable
private fun LicensesDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var fullText by remember { mutableStateOf<Pair<String, String>?>(null) }
    fun rawText(resId: Int): String = context.resources.openRawResource(resId).bufferedReader().use { it.readText() }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("오픈소스 라이선스") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LicenseRow("OTP Vault (이 앱)", "© 2026 Donian-kor · MIT License") { fullText = "MIT License" to rawText(R.raw.mit) }
                LicenseRow("AndroidX · Jetpack Compose", "© The Android Open Source Project · Apache License 2.0") { fullText = "Apache License 2.0" to rawText(R.raw.apache_2_0) }
                LicenseRow("Kotlin · kotlinx.coroutines", "© JetBrains s.r.o. and contributors · Apache License 2.0") { fullText = "Apache License 2.0" to rawText(R.raw.apache_2_0) }
                LicenseRow("OkHttp", "© Square, Inc. · Apache License 2.0") { fullText = "Apache License 2.0" to rawText(R.raw.apache_2_0) }
                Column {
                    Text("Google Play Services (로그인·QR 스캐너)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                    Text("Google 이용약관이 적용됩니다.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton({ uriHandler.openUri("https://policies.google.com/terms") }) { Text("Google 약관 보기") }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("닫기") } },
    )
    fullText?.let { (title, body) ->
        AlertDialog(
            onDismissRequest = { fullText = null },
            title = { Text(title) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(body, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton({ fullText = null }) { Text("닫기") } },
        )
    }
}

@Composable
private fun LicenseRow(name: String, desc: String, onFullText: () -> Unit) {
    Column {
        Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onFullText) { Text("전문 보기") }
    }
}

@Composable
fun ChangePasswordDialog(vm: AppViewModel, onClose: () -> Unit) {
    var cur by remember { mutableStateOf("") }; var n1 by remember { mutableStateOf("") }; var n2 by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose, title = { Text("마스터 비밀번호 변경") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint("새 비밀번호는 10자 이상이어야 합니다.")
                if (vm.cloudEnabled) {
                    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer, RoundedCornerShape(8.dp)).padding(12.dp)) {
                        Text(
                            "중요: 클라우드 보관소의 비밀번호는 마지막으로 비밀번호를 바꾼 기기의 비밀번호와 동일합니다. 지금 바꾸면 클라우드 보관소도 이 비밀번호로 교체되며, 다른 기기(PC·휴대폰)는 다음 동기화 때 이 새 비밀번호를 한 번 입력해야 열립니다. 기존 백업은 바뀐 비밀번호로 불러올 수 없으니, 비밀번호가 변경되었으니 백업도 새로 바뀐 비밀번호로 만드세요. 다른 기기에서 쓰는 비밀번호를 모른다면 바꾸지 마세요.",
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
                Field(cur, { cur = it }, "현재 비밀번호", password = true); Field(n1, { n1 = it }, "새 비밀번호", password = true); Field(n2, { n2 = it }, "새 비밀번호 확인", password = true)
            }
        },
        confirmButton = { TextButton({ vm.changePassword(cur, n1, n2) { onClose() } }) { Text("변경") } },
        dismissButton = { TextButton(onClose) { Text("취소") } },
    )
}

@Composable
fun DeleteVaultDialog(vm: AppViewModel, onClose: () -> Unit) {
    var sure by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose, title = { Text("보관소를 영구 삭제할까요?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Hint("이 휴대폰의 모든 계정이 지워지고 되돌릴 수 없습니다. 백업 파일이나 클라우드에 있는 사본은 지워지지 않습니다. 계속하려면 \"삭제\"를 입력하세요.")
                Field(sure, { sure = it }, "삭제")
            }
        },
        confirmButton = { TextButton({ vm.deleteVault(); onClose() }, enabled = sure.trim() == "삭제") { Text("삭제", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClose) { Text("취소") } },
    )
}
