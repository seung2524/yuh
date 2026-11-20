package com.tvaccountmanager

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 앱은 이메일(식별용)만 저장한다. 비밀번호·토큰은 저장하지 않는다. 세션은 WebView 쿠키로만 유지된다. */
data class Account(
    val email: String,
    val label: String = "",
    val loginState: String = "확인 안 됨",
    val checkedAt: Long = 0,
)

/** 대상 기기 판별 규칙. pattern 이 기기 이름에 (대소문자 무시) 포함되면 대상. */
data class DeviceRule(
    val pattern: String,
    val alias: String,
    val enabled: Boolean = true,
)

enum class TaskStatus(val label: String) {
    PENDING("대기"),
    RUNNING("진행 중"),
    SUCCESS("성공(검증됨)"),
    FAILED("실패"),
    NEEDS_CHECK("확인 필요"),
    NEEDS_USER("사용자 조치 필요"),
    SKIPPED("건너뜀"),
}

/** 계정 × 기기(세션) 1건 = 작업 1건 */
data class LogoutTask(
    val email: String,
    val deviceId: String,
    val deviceText: String,
    val ruleAlias: String,
    val sessions: Int = 1,
    val duplicate: Boolean = false,
    val status: TaskStatus = TaskStatus.PENDING,
    val message: String = "",
    val attempts: Int = 0,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val key get() = "$email|$deviceId"
}

data class AppData(
    val accounts: List<Account> = emptyList(),
    val rules: List<DeviceRule> = DEFAULT_RULES,
    val tasks: List<LogoutTask> = emptyList(),
    val aliases: Map<String, String> = emptyMap(), // task.key -> 사용자 별칭
    val logs: List<String> = emptyList(),
) {
    companion object {
        val DEFAULT_RULES = listOf(
            DeviceRule("MA4000", "MA4000 셋톱박스"),
            DeviceRule("KSTB6188", "KSTB6188 셋톱박스"),
        )
    }
}

class Store(context: Context) {
    private val file = File(context.filesDir, "data.json")

    fun load(): AppData = try {
        if (!file.exists()) AppData() else fromJson(JSONObject(file.readText()))
    } catch (e: Exception) {
        AppData(logs = listOf("저장 데이터 읽기 실패: ${e.message}"))
    }

    fun save(d: AppData) {
        val tmp = File(file.parentFile, "data.json.tmp")
        tmp.writeText(toJson(d).toString())
        tmp.renameTo(file)
    }

    private fun toJson(d: AppData) = JSONObject().apply {
        put("accounts", JSONArray(d.accounts.map {
            JSONObject().put("email", it.email).put("label", it.label)
                .put("loginState", it.loginState).put("checkedAt", it.checkedAt)
        }))
        put("rules", JSONArray(d.rules.map {
            JSONObject().put("pattern", it.pattern).put("alias", it.alias).put("enabled", it.enabled)
        }))
        put("tasks", JSONArray(d.tasks.map {
            JSONObject().put("email", it.email).put("deviceId", it.deviceId)
                .put("deviceText", it.deviceText).put("ruleAlias", it.ruleAlias)
                .put("sessions", it.sessions).put("duplicate", it.duplicate)
                .put("status", it.status.name).put("message", it.message)
                .put("attempts", it.attempts).put("updatedAt", it.updatedAt)
        }))
        put("aliases", JSONObject(d.aliases))
        put("logs", JSONArray(d.logs.takeLast(500)))
    }

    private fun fromJson(o: JSONObject): AppData {
        fun arr(name: String) = o.optJSONArray(name) ?: JSONArray()
        fun <T> JSONArray.map(f: (JSONObject) -> T) = (0 until length()).map { f(getJSONObject(it)) }
        val accounts = arr("accounts").map {
            Account(it.getString("email"), it.optString("label"), it.optString("loginState", "확인 안 됨"), it.optLong("checkedAt"))
        }
        val rules = if (o.has("rules")) arr("rules").map {
            DeviceRule(it.getString("pattern"), it.optString("alias"), it.optBoolean("enabled", true))
        } else AppData.DEFAULT_RULES
        val tasks = arr("tasks").map {
            LogoutTask(
                email = it.getString("email"), deviceId = it.getString("deviceId"),
                deviceText = it.optString("deviceText"), ruleAlias = it.optString("ruleAlias"),
                sessions = it.optInt("sessions", 1), duplicate = it.optBoolean("duplicate"),
                status = runCatching { TaskStatus.valueOf(it.optString("status")) }.getOrDefault(TaskStatus.PENDING)
                    .let { s -> if (s == TaskStatus.RUNNING) TaskStatus.NEEDS_CHECK else s }, // 앱 종료로 중단된 작업
                message = it.optString("message"), attempts = it.optInt("attempts"),
                updatedAt = it.optLong("updatedAt"),
            )
        }
        val aliasesObj = o.optJSONObject("aliases") ?: JSONObject()
        val aliases = aliasesObj.keys().asSequence().associateWith { aliasesObj.getString(it) }
        val logsArr = arr("logs")
        val logs = (0 until logsArr.length()).map { logsArr.getString(it) }
        return AppData(accounts, rules, tasks, aliases, logs)
    }
}
