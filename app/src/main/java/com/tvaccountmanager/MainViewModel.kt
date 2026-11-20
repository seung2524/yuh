package com.tvaccountmanager

import android.app.Application
import android.webkit.CookieManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 사용자에게 브라우저 제어권을 넘긴 상태 */
data class Handoff(val message: String, val continueLabel: String = "계속", val canSkip: Boolean = true)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val _data = MutableStateFlow(store.load())
    val data: StateFlow<AppData> = _data.asStateFlow()

    val busy = MutableStateFlow<String?>(null)      // 실행 중인 작업 설명
    val showBrowser = MutableStateFlow(false)
    val handoff = MutableStateFlow<Handoff?>(null)
    val notice = MutableStateFlow<String?>(null)

    private var handoffResult: CompletableDeferred<Boolean>? = null
    private var job: Job? = null
    private var automation: DeviceActivityAutomation? = null

    fun attach(driver: WebDriver?) {
        automation = driver?.let { DeviceActivityAutomation(it, ::log, ::askUser) }
        if (driver == null) stop()
    }

    // ───────── 상태 갱신 ─────────
    private fun mutate(f: (AppData) -> AppData) {
        _data.update(f)
        store.save(_data.value)
    }

    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA)
    fun log(msg: String) = mutate { it.copy(logs = (it.logs + "${fmt.format(Date())}  $msg").takeLast(500)) }

    private fun setTask(key: String, f: (LogoutTask) -> LogoutTask) = mutate { d ->
        d.copy(tasks = d.tasks.map { if (it.key == key) f(it).copy(updatedAt = System.currentTimeMillis()) else it })
    }

    // ───────── 제어권 전환 ─────────
    private suspend fun askUser(message: String): Boolean {
        val r = CompletableDeferred<Boolean>()
        handoffResult = r
        handoff.value = Handoff(message)
        showBrowser.value = true
        return try { r.await() } finally {
            handoff.value = null
            handoffResult = null
            showBrowser.value = false
        }
    }

    fun resolveHandoff(ok: Boolean) { handoffResult?.complete(ok) }

    // ───────── 계정 ─────────
    fun addAccount(email: String, label: String) {
        val e = email.trim().lowercase()
        if (!e.contains("@")) { notice.value = "올바른 이메일을 입력하세요"; return }
        if (_data.value.accounts.any { it.email == e }) { notice.value = "이미 추가된 계정입니다"; return }
        mutate { it.copy(accounts = it.accounts + Account(e, label.trim())) }
        log("계정 추가: $e")
    }

    fun removeAccount(email: String) {
        mutate { d -> d.copy(accounts = d.accounts.filterNot { it.email == email }, tasks = d.tasks.filterNot { it.email == email }) }
        log("계정 삭제(앱 목록에서): $email — Google 웹 세션 쿠키는 '모든 세션 쿠키 삭제'로 제거")
    }

    fun clearAllCookies() {
        CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() }
        mutate { d -> d.copy(accounts = d.accounts.map { it.copy(loginState = "로그인 필요") }) }
        log("앱 내 브라우저의 모든 Google 세션 쿠키 삭제")
    }

    /** 사용자가 직접 로그인. 앱은 비밀번호를 보거나 저장하지 않는다. */
    fun login(email: String, loader: (String) -> Unit) = launchJob("$email 로그인") {
        loader(GoogleUrls.addSession(email))
        val blockedBefore = automation?.currentPageBlocked() == true
        val ok = askUserLogin(email)
        if (blockedBefore || automation?.currentPageBlocked() == true) {
            mutate { d -> d.copy(accounts = d.accounts.map { if (it.email == email) it.copy(loginState = "앱 내 로그인 차단됨") else it }) }
            log("$email: Google 이 앱 내 브라우저 로그인을 차단함 → Chrome 수동 모드 필요")
            notice.value = "Google 이 앱 내 브라우저 로그인을 차단했습니다. 'Chrome에서 열기' 수동 모드를 사용하세요."
            return@launchJob
        }
        if (ok) checkLoginInternal(email)
    }

    private suspend fun askUserLogin(email: String): Boolean {
        val r = CompletableDeferred<Boolean>()
        handoffResult = r
        handoff.value = Handoff("$email 계정으로 직접 로그인하세요 (2단계 인증 포함).\n완료 후 '로그인 완료'를 누르면 앱이 로그인 상태를 확인합니다.", "로그인 완료", canSkip = true)
        showBrowser.value = true
        return try { r.await() } finally {
            handoff.value = null; handoffResult = null; showBrowser.value = false
        }
    }

    fun checkLogin(email: String) = launchJob("$email 로그인 확인") { checkLoginInternal(email) }

    private suspend fun checkLoginInternal(email: String) {
        val a = automation ?: return
        val state = a.checkLogin(email)
        mutate { d -> d.copy(accounts = d.accounts.map { if (it.email == email) it.copy(loginState = state, checkedAt = System.currentTimeMillis()) else it }) }
        log("$email: $state")
        if (state.contains("차단")) {
            notice.value = "Google 이 앱 내 브라우저 로그인을 차단했습니다. 이 계정은 'Chrome에서 열기' 수동 모드로 처리하세요."
        }
    }

    // ───────── 기기 규칙 / 별칭 ─────────
    fun upsertRule(old: DeviceRule?, new: DeviceRule) = mutate { d ->
        d.copy(rules = if (old == null) d.rules + new else d.rules.map { if (it == old) new else it })
    }
    fun deleteRule(r: DeviceRule) = mutate { d -> d.copy(rules = d.rules - r) }
    fun setAlias(key: String, alias: String) = mutate { d ->
        d.copy(aliases = if (alias.isBlank()) d.aliases - key else d.aliases + (key to alias.trim()))
    }

    // ───────── 스캔 ─────────
    fun scanAll() = launchJob("전체 스캔") {
        for (acc in _data.value.accounts) scanAccount(acc.email)
    }

    private suspend fun scanAccount(email: String) {
        val a = automation ?: return
        busy.value = "$email 기기 목록 스캔"
        val found = try {
            a.scan(email)
        } catch (e: NeedUserException) {
            log("$email 스캔 중단: ${e.reason}"); return
        } catch (e: Exception) {
            log("$email 스캔 실패: ${e.message}"); return
        }
        val rules = _data.value.rules.filter { it.enabled && it.pattern.isNotBlank() }
        val matched = found.mapNotNull { f ->
            rules.firstOrNull { f.text.contains(it.pattern, ignoreCase = true) }?.let { f to it }
        }
        log("$email: 기기 ${found.size}개 발견, 대상 ${matched.size}개 (활성 ${matched.count { !it.first.signedOut }})")
        if (found.isEmpty()) log("$email: 기기 링크를 하나도 찾지 못함 — 페이지 구조 변경 또는 로딩 실패 가능")

        val perRule = matched.filter { !it.first.signedOut }.groupingBy { it.second.pattern }.eachCount()
        mutate { d ->
            val existing = d.tasks.associateBy { it.key }.toMutableMap()
            for ((f, rule) in matched) {
                val key = "$email|${f.id}"
                val dup = f.sessions > 1 || (perRule[rule.pattern] ?: 0) > 1
                val old = existing[key]
                existing[key] = when {
                    old == null -> LogoutTask(
                        email, f.id, f.text, rule.alias, f.sessions, dup,
                        status = if (f.signedOut) TaskStatus.SUCCESS else TaskStatus.PENDING,
                        message = if (f.signedOut) "스캔 시 이미 '로그아웃됨'으로 표시" else "스캔으로 발견",
                    )
                    // 성공했던 기기가 다시 활성 → 재로그인된 것이므로 다시 대기로
                    old.status == TaskStatus.SUCCESS && !f.signedOut ->
                        old.copy(status = TaskStatus.PENDING, message = "다시 로그인된 세션 발견", deviceText = f.text, sessions = f.sessions, duplicate = dup)
                    else -> old.copy(deviceText = f.text, sessions = f.sessions, duplicate = dup, ruleAlias = rule.alias)
                }
            }
            d.copy(tasks = existing.values.toList())
        }
    }

    // ───────── 로그아웃 ─────────
    private val retryable = setOf(TaskStatus.FAILED, TaskStatus.NEEDS_CHECK, TaskStatus.NEEDS_USER, TaskStatus.SKIPPED)

    fun logoutAll() = launchJob("전체 로그아웃") {
        runTasks { it.status == TaskStatus.PENDING || it.status in retryable }
    }

    fun retryFailed() = launchJob("실패 작업 재시도") { runTasks { it.status in retryable } }

    fun retryOne(key: String) = launchJob("작업 재시도") { runTasks { it.key == key } }

    /** Chrome 수동 처리 결과는 앱이 검증할 수 없으므로 '확인 필요'로만 기록 */
    fun markManual(key: String) {
        setTask(key) { it.copy(status = TaskStatus.NEEDS_CHECK, message = "Chrome에서 수동 처리 시도 — 앱 검증 전. '재시도'로 검증하세요.") }
    }

    private suspend fun runTasks(filter: (LogoutTask) -> Boolean) {
        val a = automation ?: return
        val targets = _data.value.tasks.filter(filter).sortedBy { it.email }
        if (targets.isEmpty()) { notice.value = "실행할 작업이 없습니다. 먼저 '전체 스캔'을 실행하세요."; return }
        log("작업 ${targets.size}건 실행 시작")
        for (t in targets) {
            busy.value = "${t.email} · ${displayName(t)}"
            setTask(t.key) { it.copy(status = TaskStatus.RUNNING, message = "", attempts = it.attempts + 1) }
            val (status, msg) = try {
                a.logout(t.email, t.deviceId)
            } catch (e: NeedUserException) {
                TaskStatus.NEEDS_USER to e.reason
            } catch (e: kotlinx.coroutines.CancellationException) {
                setTask(t.key) { it.copy(status = TaskStatus.NEEDS_CHECK, message = "중지됨 — 로그아웃 여부 미확인") }
                throw e
            } catch (e: Exception) {
                TaskStatus.FAILED to "오류: ${e.message}"
            }
            setTask(t.key) { it.copy(status = status, message = msg) }
            log("${t.email} / ${displayName(t)}: ${status.label} — $msg")
            delay(2000) // Google 서버에 부담을 주지 않도록 작업 간 간격
        }
        val s = _data.value.tasks.groupingBy { it.status }.eachCount()
        log("실행 완료: " + s.entries.joinToString { "${it.key.label} ${it.value}" })
    }

    fun displayName(t: LogoutTask) = _data.value.aliases[t.key] ?: t.ruleAlias.ifBlank { t.deviceText }

    fun clearTasks(onlySuccess: Boolean) = mutate { d ->
        d.copy(tasks = if (onlySuccess) d.tasks.filterNot { it.status == TaskStatus.SUCCESS } else emptyList())
    }

    // ───────── 공통 ─────────
    private fun launchJob(name: String, block: suspend () -> Unit) {
        if (job?.isActive == true) { notice.value = "다른 작업이 실행 중입니다"; return }
        if (automation == null) { notice.value = "브라우저가 준비되지 않았습니다"; return }
        job = viewModelScope.launch {
            busy.value = name
            try { block() } catch (e: kotlinx.coroutines.CancellationException) {
                log("$name 중지됨"); throw e
            } catch (e: Exception) {
                log("$name 오류: ${e.message}")
            } finally {
                busy.value = null
                CookieManager.getInstance().flush()
            }
        }
    }

    fun stop() {
        handoffResult?.complete(false)
        job?.cancel()
    }
}
