package com.tvaccountmanager

import android.net.Uri
import android.webkit.WebView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

object GoogleUrls {
    private fun enc(s: String) = Uri.encode(s)
    fun deviceList(email: String) =
        "https://myaccount.google.com/device-activity?authuser=${enc(email)}&hl=en"
    fun deviceDetail(email: String, id: String) =
        "https://myaccount.google.com/device-activity/id/${enc(id)}?authuser=${enc(email)}&hl=en"
    fun accountHome(email: String) = "https://myaccount.google.com/?authuser=${enc(email)}&hl=en"
    /** Google 멀티 로그인 '계정 추가' 진입점. 로그인/2단계 인증은 사용자가 직접 수행. */
    fun addSession(email: String) =
        "https://accounts.google.com/AddSession?hl=ko&Email=${enc(email)}&continue=${enc(accountHome(email))}"
}

/** 메인 스레드에서 WebView 를 순차적으로 조작하는 얇은 드라이버. */
class WebDriver(private val web: WebView, private val script: String) {
    private var loaded: CompletableDeferred<String>? = null

    fun onPageFinished(url: String) {
        loaded?.complete(url)
    }

    suspend fun load(url: String, timeoutMs: Long = 30_000) {
        val d = CompletableDeferred<String>()
        loaded = d
        web.loadUrl(url)
        withTimeoutOrNull(timeoutMs) { d.await() }
        delay(1200) // SPA 초기 렌더링 여유
    }

    suspend fun reload() {
        load(web.url ?: return)
    }

    /** expr 는 __tam 객체를 사용하는 JS 식. 결과는 JSON 으로 받는다. */
    suspend fun eval(expr: String): Any? = suspendCancellableCoroutine { cont ->
        val js = "$script\n;(function(){try{return JSON.stringify($expr)}catch(e){return JSON.stringify({__error:String(e)})}})()"
        web.evaluateJavascript(js) { raw ->
            val parsed = runCatching {
                val s = JSONTokener(raw ?: "null").nextValue()
                if (s is String) JSONTokener(s).nextValue() else null
            }.getOrNull()
            if (cont.isActive) cont.resume(parsed)
        }
    }

    suspend fun obj(expr: String): JSONObject? = eval(expr) as? JSONObject
    suspend fun bool(expr: String): Boolean = eval(expr) == true

    suspend fun <T : Any> waitFor(timeoutMs: Long, pollMs: Long = 500, f: suspend () -> T?): T? =
        withTimeoutOrNull(timeoutMs) {
            while (true) {
                f()?.let { return@withTimeoutOrNull it }
                delay(pollMs)
            }
            @Suppress("UNREACHABLE_CODE") null
        }
}

data class FoundDevice(val id: String, val text: String, val sessions: Int, val signedOut: Boolean)

/** 사용자에게 제어권을 넘겨야 하는 상황 */
class NeedUserException(val reason: String) : Exception(reason)

/**
 * Google 기기 활동 페이지 자동화. 모든 판정은 페이지를 다시 읽어 확인한 결과로만 내린다.
 * askUser: 브라우저 화면을 사용자에게 보여주고, 사용자가 '계속'(true) 또는 '건너뛰기'(false) 할 때까지 대기.
 */
class DeviceActivityAutomation(
    private val d: WebDriver,
    private val log: (String) -> Unit,
    private val askUser: suspend (String) -> Boolean,
) {
    private suspend fun pageState() = d.obj("__tam.pageState()")

    /** 로그인/본인확인 페이지로 튕겼으면 사용자에게 넘기고, 사용자가 끝내면 target 을 다시 연다. */
    private suspend fun ensureNotOnSignIn(target: String, why: String) {
        repeat(3) {
            val st = pageState() ?: return
            if (!st.optBoolean("onSignInPage")) return
            if (st.optBoolean("blocked")) {
                throw NeedUserException("Google 이 이 앱 내 브라우저에서의 로그인을 차단했습니다. 'Chrome에서 열기' 수동 모드를 사용하세요.")
            }
            log("$why: Google 로그인/본인 확인 필요 → 사용자에게 제어권 전환")
            if (!askUser("$why\nGoogle 로그인 또는 본인 확인(비밀번호·2단계 인증)을 직접 완료한 뒤 '계속'을 누르세요.")) {
                throw NeedUserException("사용자가 본인 확인을 건너뜀")
            }
            d.load(target)
        }
        if (pageState()?.optBoolean("onSignInPage") == true) throw NeedUserException("본인 확인이 완료되지 않음")
    }

    private suspend fun requireAccount(email: String) {
        if (!d.bool("__tam.hasEmail(${JSONObject.quote(email)})")) {
            // authuser 가 로그인되지 않은 계정이면 Google 은 다른(기본) 계정으로 폴백할 수 있다 → 절대 진행 금지
            throw NeedUserException("페이지가 $email 계정으로 열리지 않았습니다. 이 계정에 로그인되어 있는지 확인하세요.")
        }
    }

    /** 현재 화면이 Google 의 '안전하지 않은 브라우저' 로그인 차단 페이지인가 */
    suspend fun currentPageBlocked(): Boolean = pageState()?.optBoolean("blocked") == true

    suspend fun checkLogin(email: String): String {
        d.load(GoogleUrls.accountHome(email))
        val st = pageState() ?: return "페이지 읽기 실패"
        if (st.optBoolean("blocked")) return "앱 내 로그인 차단됨"
        if (st.optBoolean("onSignInPage")) return "로그인 필요"
        return if (d.bool("__tam.hasEmail(${JSONObject.quote(email)})")) "로그인됨" else "다른 계정으로 열림(로그인 필요)"
    }

    suspend fun scan(email: String): List<FoundDevice> {
        val url = GoogleUrls.deviceList(email)
        d.load(url)
        ensureNotOnSignIn(url, "$email 기기 목록 열기")
        requireAccount(email)
        // 목록이 비동기로 렌더링되므로 링크가 나타날 때까지 대기 (없을 수도 있음)
        val res = d.waitFor(15_000) { d.obj("__tam.scan()")?.takeIf { it.optInt("count") > 0 } }
            ?: d.obj("__tam.scan()")
            ?: throw IllegalStateException("기기 목록을 읽지 못함")
        val arr = res.getJSONArray("devices")
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            FoundDevice(o.getString("id"), o.optString("text"), o.optInt("sessions", 1), o.optBoolean("signedOut"))
        }
    }

    /** 기기 1건 로그아웃 + 검증. 반환: (상태, 메시지) */
    suspend fun logout(email: String, deviceId: String): Pair<TaskStatus, String> {
        val url = GoogleUrls.deviceDetail(email, deviceId)
        d.load(url)
        ensureNotOnSignIn(url, "$email 기기 상세 열기")
        requireAccount(email)
        d.waitFor(10_000) { d.obj("__tam.detail()")?.takeIf { it.optInt("signOutButtons") > 0 || it.optBoolean("signedOutText") } }

        var clicks = 0
        for (round in 1..6) { // 상세 페이지에 세션이 여러 개면 버튼이 여러 개
            val det = d.obj("__tam.detail()") ?: break
            if (det.optInt("signOutButtons") == 0) break
            if (!d.bool("__tam.clickSignOut()")) break
            log("$email/$deviceId: 'Sign out' 클릭 (#$round)")
            val confirmed = d.waitFor(6_000) { if (d.bool("__tam.confirmDialog()")) true else null } ?: false
            if (!confirmed) {
                // 다이얼로그가 안 뜨고 바로 본인 확인으로 갔을 수 있음
                if (pageState()?.optBoolean("onSignInPage") == true) {
                    ensureNotOnSignIn(url, "$email 로그아웃 전 본인 확인")
                    continue
                }
                return TaskStatus.NEEDS_CHECK to "확인 다이얼로그를 찾지 못함. 브라우저 화면에서 직접 확인하세요."
            }
            clicks++
            log("$email/$deviceId: 확인 다이얼로그 'Sign out' 클릭")
            delay(3000)
            if (pageState()?.optBoolean("onSignInPage") == true) {
                ensureNotOnSignIn(url, "$email 로그아웃 본인 확인")
            } else {
                d.load(url)
            }
            delay(1500)
        }

        // ── 검증: 상세 페이지와 목록 페이지를 다시 읽어 판단 ──
        d.load(url)
        ensureNotOnSignIn(url, "$email 검증")
        val det = d.waitFor(8_000) { d.obj("__tam.detail()") } ?: return TaskStatus.NEEDS_CHECK to "검증용 상세 페이지 읽기 실패"
        val buttonsLeft = det.optInt("signOutButtons")
        val list = runCatching { scan(email) }.getOrNull()
            ?: return TaskStatus.NEEDS_CHECK to "검증용 기기 목록 읽기 실패 (클릭 $clicks 회)"
        val entry = list.firstOrNull { it.id == deviceId }

        return when {
            buttonsLeft > 0 ->
                TaskStatus.FAILED to "로그아웃 버튼이 여전히 존재 (클릭 $clicks 회)"
            list.isEmpty() ->
                TaskStatus.NEEDS_CHECK to "기기 목록이 비어 있어 검증 불가 (클릭 $clicks 회)"
            entry != null && entry.signedOut ->
                TaskStatus.SUCCESS to "목록에서 '로그아웃됨'으로 표시됨을 확인 (클릭 $clicks 회)"
            entry == null && (clicks > 0 || det.optBoolean("signedOutText")) ->
                TaskStatus.SUCCESS to "로그아웃 후 활성 기기 목록에서 사라짐을 확인 (클릭 $clicks 회)"
            entry == null ->
                TaskStatus.NEEDS_CHECK to "목록에서 기기를 찾을 수 없지만 로그아웃 동작은 하지 않음 — 확인 필요"
            clicks == 0 ->
                TaskStatus.FAILED to "로그아웃 버튼을 찾지 못함. 페이지 구조가 바뀌었을 수 있음: ${det.optString("snippet").take(120)}"
            else ->
                TaskStatus.NEEDS_CHECK to "클릭은 했으나 목록에 아직 활성으로 표시됨 (반영 지연 가능). 잠시 후 재시도로 재검증하세요."
        }
    }
}
