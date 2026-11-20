package com.tvaccountmanager

import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: MainViewModel, webView: WebView, openInChrome: (String) -> Unit, loadInWebView: (String) -> Unit) {
    val data by vm.data.collectAsState()
    val busy by vm.busy.collectAsState()
    val showBrowser by vm.showBrowser.collectAsState()
    val handoff by vm.handoff.collectAsState()
    val notice by vm.notice.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    val snack = remember { SnackbarHostState() }

    LaunchedEffect(notice) {
        notice?.let { snack.showSnackbar(it); vm.notice.value = null }
    }
    BackHandler(enabled = showBrowser && handoff == null) { vm.showBrowser.value = false }

    MaterialTheme {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(if (showBrowser) "브라우저" else "TV Account Manager") },
                    actions = {
                        if (handoff == null) TextButton(onClick = { vm.showBrowser.value = !showBrowser }) {
                            Text(if (showBrowser) "닫기" else "브라우저 보기")
                        }
                    },
                )
            },
            bottomBar = {
                if (!showBrowser) NavigationBar {
                    listOf(
                        Triple("작업", Icons.Default.PlayArrow, 0),
                        Triple("계정", Icons.Default.Person, 1),
                        Triple("기기", Icons.Default.Settings, 2),
                        Triple("로그", Icons.AutoMirrored.Filled.List, 3),
                    ).forEach { (label, icon, i) ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, label) }, label = { Text(label) })
                    }
                }
            },
            snackbarHost = { SnackbarHost(snack) },
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                busy?.let {
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("실행 중: $it", Modifier.weight(1f), fontSize = 13.sp)
                            TextButton(onClick = vm::stop) { Text("중지") }
                        }
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                handoff?.let { h ->
                    Column(Modifier.fillMaxWidth().background(Color(0xFFFFF3CD)).padding(10.dp)) {
                        Text(h.message, fontSize = 14.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { vm.resolveHandoff(true) }) { Text(h.continueLabel) }
                            if (h.canSkip) OutlinedButton(onClick = { vm.resolveHandoff(false) }) { Text("건너뛰기") }
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    // WebView 는 항상 실제 크기로 배치(백그라운드 자동화 시에도 정상 렌더링), 평소엔 앱 화면이 위를 덮음
                    AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
                    if (!showBrowser) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                            when (tab) {
                                0 -> TasksScreen(vm, data, busy != null, openInChrome)
                                1 -> AccountsScreen(vm, data, openInChrome, loadInWebView)
                                2 -> RulesScreen(vm, data)
                                else -> LogScreen(data)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun statusColor(s: TaskStatus) = when (s) {
    TaskStatus.SUCCESS -> Color(0xFF1E8E3E)
    TaskStatus.FAILED -> Color(0xFFD93025)
    TaskStatus.NEEDS_CHECK, TaskStatus.NEEDS_USER -> Color(0xFFE37400)
    TaskStatus.RUNNING -> Color(0xFF1A73E8)
    else -> Color.Gray
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TasksScreen(vm: MainViewModel, data: AppData, busy: Boolean, openInChrome: (String) -> Unit) {
    var aliasFor by remember { mutableStateOf<LogoutTask?>(null) }
    val counts = data.tasks.groupingBy { it.status }.eachCount()
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Spacer(Modifier.padding(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::scanAll, enabled = !busy && data.accounts.isNotEmpty()) { Text("① 전체 스캔") }
                Button(onClick = vm::logoutAll, enabled = !busy && data.tasks.isNotEmpty()) { Text("② 전체 로그아웃") }
                OutlinedButton(onClick = vm::retryFailed, enabled = !busy) { Text("실패만 재시도") }
                TextButton(onClick = { vm.clearTasks(onlySuccess = true) }, enabled = !busy) { Text("성공 항목 정리") }
            }
            Text(
                "계정 ${data.accounts.size} · 작업 ${data.tasks.size} · " +
                    TaskStatus.entries.filter { (counts[it] ?: 0) > 0 }.joinToString(" · ") { "${it.label} ${counts[it]}" },
                fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp),
            )
            if (data.accounts.isEmpty()) Text("'계정' 탭에서 Google 계정을 추가하고 로그인하세요.")
        }
        data.tasks.groupBy { it.email }.toSortedMap().forEach { (email, tasks) ->
            item { Text(email, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp)) }
            items(tasks.sortedBy { it.deviceText }, key = { it.key }) { t ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(vm.displayName(t), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(t.status.label, color = statusColor(t.status), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                        Text(t.deviceText.take(120), fontSize = 12.sp, color = Color.Gray)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (t.duplicate) AssistChip(onClick = {}, label = { Text("중복 세션") })
                            if (t.sessions > 1) AssistChip(onClick = {}, label = { Text("세션 ${t.sessions}개") })
                        }
                        if (t.message.isNotBlank()) Text(t.message, fontSize = 12.sp)
                        Text("시도 ${t.attempts}회 · ID ${t.deviceId.take(12)}…", fontSize = 11.sp, color = Color.Gray)
                        Row {
                            TextButton(onClick = { vm.retryOne(t.key) }, enabled = !busy) { Text("실행/검증") }
                            TextButton(onClick = { aliasFor = t }) { Text("별칭") }
                            TextButton(onClick = {
                                openInChrome(GoogleUrls.deviceDetail(t.email, t.deviceId))
                                vm.markManual(t.key)
                            }) { Text("Chrome 수동") }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.padding(16.dp)) }
    }
    aliasFor?.let { t ->
        var text by remember(t.key) { mutableStateOf(data.aliases[t.key] ?: "") }
        AlertDialog(
            onDismissRequest = { aliasFor = null },
            title = { Text("기기 별칭") },
            text = { OutlinedTextField(text, { text = it }, label = { Text("예: 거실 셋톱박스") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.setAlias(t.key, text); aliasFor = null }) { Text("저장") } },
            dismissButton = { TextButton(onClick = { aliasFor = null }) { Text("취소") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccountsScreen(vm: MainViewModel, data: AppData, openInChrome: (String) -> Unit, load: (String) -> Unit) {
    var email by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("계정 추가", fontWeight = FontWeight.Bold)
                    Text("앱은 이메일 주소만 저장합니다. 비밀번호와 2단계 인증은 Google 로그인 화면에서 직접 입력하며 앱에 저장되지 않습니다.", fontSize = 12.sp)
                    OutlinedTextField(email, { email = it }, label = { Text("Google 이메일") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(label, { label = it }, label = { Text("메모 (선택)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(onClick = { vm.addAccount(email, label); email = ""; label = "" }) { Text("추가") }
                }
            }
        }
        items(data.accounts, key = { it.email }) { a ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Text(a.email, fontWeight = FontWeight.SemiBold)
                    if (a.label.isNotBlank()) Text(a.label, fontSize = 12.sp, color = Color.Gray)
                    Text("상태: ${a.loginState}", fontSize = 13.sp,
                        color = if (a.loginState == "로그인됨") Color(0xFF1E8E3E) else Color(0xFFE37400))
                    FlowRow {
                        TextButton(onClick = { vm.login(a.email, load) }) { Text("로그인") }
                        TextButton(onClick = { vm.checkLogin(a.email) }) { Text("상태 확인") }
                        TextButton(onClick = { openInChrome(GoogleUrls.deviceList(a.email)) }) { Text("Chrome에서 열기") }
                        TextButton(onClick = { confirmDelete = a.email }) { Text("삭제", color = Color(0xFFD93025)) }
                    }
                }
            }
        }
        item {
            OutlinedButton(onClick = { confirmClear = true }) { Text("앱 내 모든 Google 세션 쿠키 삭제") }
            Text("Google 웹은 계정별 개별 로그아웃을 지원하지 않으므로, 세션 제거는 전체 쿠키 삭제로만 가능합니다.", fontSize = 11.sp, color = Color.Gray)
        }
    }
    confirmDelete?.let { e ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("계정 삭제") },
            text = { Text("$e 와 관련 작업 기록을 앱에서 삭제합니다.") },
            confirmButton = { TextButton(onClick = { vm.removeAccount(e); confirmDelete = null }) { Text("삭제") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("취소") } },
        )
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("세션 쿠키 삭제") },
        text = { Text("앱 내 브라우저의 모든 Google 로그인이 해제됩니다. 계속할까요?") },
        confirmButton = { TextButton(onClick = { vm.clearAllCookies(); confirmClear = false }) { Text("삭제") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("취소") } },
    )
}

@Composable
private fun RulesScreen(vm: MainViewModel, data: AppData) {
    var editing by remember { mutableStateOf<DeviceRule?>(null) }
    var adding by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("대상 기기 규칙", fontWeight = FontWeight.Bold)
            Text("Google 기기 목록의 기기 이름에 패턴이 포함되면(대소문자 무시) 로그아웃 대상이 됩니다.", fontSize = 12.sp)
            Button(onClick = { adding = true }) { Text("규칙 추가") }
        }
        items(data.rules, key = { it.pattern + it.alias }) { r ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.alias.ifBlank { r.pattern }, fontWeight = FontWeight.SemiBold)
                        Text("패턴: ${r.pattern}", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                    Switch(r.enabled, { vm.upsertRule(r, r.copy(enabled = it)) })
                    TextButton(onClick = { editing = r }) { Text("편집") }
                    TextButton(onClick = { vm.deleteRule(r) }) { Text("삭제") }
                }
            }
        }
    }
    if (adding || editing != null) {
        val base = editing
        var pattern by remember(base) { mutableStateOf(base?.pattern ?: "") }
        var alias by remember(base) { mutableStateOf(base?.alias ?: "") }
        val close = { adding = false; editing = null }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(if (base == null) "규칙 추가" else "규칙 편집") },
            text = {
                Column {
                    OutlinedTextField(pattern, { pattern = it }, label = { Text("기기 이름 패턴 (예: MA4000)") }, singleLine = true)
                    OutlinedTextField(alias, { alias = it }, label = { Text("별칭") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (pattern.isNotBlank()) vm.upsertRule(base, DeviceRule(pattern.trim(), alias.trim(), base?.enabled ?: true))
                    close()
                }) { Text("저장") }
            },
            dismissButton = { TextButton(onClick = close) { Text("취소") } },
        )
    }
}

@Composable
private fun LogScreen(data: AppData) {
    LazyColumn(Modifier.fillMaxSize().padding(8.dp), reverseLayout = true) {
        items(data.logs.reversed()) { Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(vertical = 2.dp)) }
    }
}

