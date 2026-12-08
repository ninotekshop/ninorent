package com.ninotek.ninorent.utils

import com.ninotek.ninorent.platform.logError
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.gotrue.providers.builtin.Email
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Kết quả đăng nhập. */
sealed class SignInOutcome {
    data class Success(val account: StaffAccountDto) : SignInOutcome()
    /** Sai tài khoản hoặc mật khẩu. */
    object InvalidCredentials : SignInOutcome()
    /** Không gọi được máy chủ (mất mạng, project bị pause...). */
    data class NetworkError(val message: String) : SignInOutcome()
}

/** Kết quả gọi Edge Function account-admin. */
data class AccountCallResult(
    val ok: Boolean,
    val error: String?,
    val json: JsonObject?,
    val networkError: Boolean = false
) {
    fun str(key: String): String? = (json?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
}

/**
 * Đăng nhập bằng Supabase Auth. Tài khoản đăng nhập là email nội bộ `<SĐT>@ninorent.app`;
 * mọi thao tác tạo/sửa/xóa tài khoản đi qua Edge Function `account-admin` (xem supabase/functions).
 */
object AccountAuth {
    const val FUNCTION_NAME = "account-admin"

    /** Cột được phép đọc của staff_accounts (không có cột password). */
    val STAFF_COLUMNS: Columns = Columns.list(
        "id", "full_name", "phone", "email", "role", "staff_role_detail",
        "biometric_enabled", "store_id", "created_at", "auth_uid", "is_master"
    )

    private val http by lazy { HttpClient() }
    private val json = Json { ignoreUnknownKeys = true }

    /** Chờ Auth nạp phiên đã lưu rồi cho biết đang có phiên đăng nhập hay không. */
    suspend fun hasSession(): Boolean {
        val c = SupabaseManager.client ?: return false
        return try {
            c.auth.awaitInitialization()
            c.auth.currentSessionOrNull() != null
        } catch (e: Exception) {
            false
        }
    }

    /** id người dùng Auth của phiên hiện tại (null nếu chưa đăng nhập). */
    suspend fun currentUid(): String? {
        val c = SupabaseManager.client ?: return null
        return try {
            c.auth.awaitInitialization()
            c.auth.currentUserOrNull()?.id
        } catch (e: Exception) {
            null
        }
    }

    suspend fun call(action: String, fields: Map<String, String?> = emptyMap()): AccountCallResult {
        val c = SupabaseManager.client ?: return AccountCallResult(false, "Supabase chưa sẵn sàng", null, networkError = true)
        return try {
            val token = try {
                c.auth.awaitInitialization()
                c.auth.currentAccessTokenOrNull()
            } catch (e: Exception) {
                null
            } ?: SupabaseManager.SUPABASE_KEY
            val body = buildJsonObject {
                put("action", action)
                fields.forEach { (k, v) -> if (v != null) put(k, v) }
            }.toString()
            val response = http.post("${SupabaseManager.SUPABASE_URL}/functions/v1/$FUNCTION_NAME") {
                header("apikey", SupabaseManager.SUPABASE_KEY)
                header("Authorization", "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(body)
            }
            val text = response.bodyAsText()
            val obj = try {
                json.parseToJsonElement(text).jsonObject
            } catch (e: Exception) {
                return AccountCallResult(false, "Máy chủ trả về dữ liệu không hợp lệ", null)
            }
            val ok = (obj["ok"] as? JsonPrimitive)?.booleanOrNull == true
            val error = (obj["error"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            AccountCallResult(ok, error, obj)
        } catch (e: Exception) {
            logError("AccountAuth", "call($action) failed: ${e.message}", e)
            AccountCallResult(false, e.message ?: "Không kết nối được máy chủ", null, networkError = true)
        }
    }

    private suspend fun trySignIn(email: String, password: String): SignInOutcome {
        val c = SupabaseManager.client ?: return SignInOutcome.NetworkError("Supabase chưa sẵn sàng")
        return try {
            c.auth.signInWith(Email) {
                this.email = email
                this.password = password
            }
            val uid = c.auth.currentUserOrNull()?.id ?: return SignInOutcome.NetworkError("Không lấy được phiên đăng nhập")
            val row = c.postgrest.from("staff_accounts")
                .select(STAFF_COLUMNS) { filter { eq("auth_uid", uid) } }
                .decodeList<StaffAccountDto>()
                .firstOrNull()
            if (row == null) {
                try { c.auth.signOut() } catch (_: Exception) {}
                SignInOutcome.InvalidCredentials
            } else {
                SignInOutcome.Success(row)
            }
        } catch (e: Exception) {
            val msg = e.message ?: ""
            if (msg.contains("invalid", ignoreCase = true) &&
                (msg.contains("credentials", ignoreCase = true) || msg.contains("login", ignoreCase = true))
            ) {
                SignInOutcome.InvalidCredentials
            } else {
                logError("AccountAuth", "signIn failed: $msg", e)
                SignInOutcome.NetworkError("${e::class.simpleName}: $msg")
            }
        }
    }

    /** Đăng nhập bằng SĐT hoặc email + mật khẩu. Tài khoản cũ (mật khẩu plaintext) được tự chuyển sang Auth ở lần đầu. */
    suspend fun signIn(identifier: String, password: String): SignInOutcome {
        val lookup = call("lookup", mapOf("identifier" to identifier))
        if (lookup.networkError) return SignInOutcome.NetworkError(lookup.error ?: "")
        val email = lookup.str("auth_email") ?: return SignInOutcome.InvalidCredentials

        var outcome = trySignIn(email, password)
        if (outcome is SignInOutcome.InvalidCredentials) {
            val migrated = call("migrate", mapOf("identifier" to identifier, "password" to password))
            if (migrated.networkError) return SignInOutcome.NetworkError(migrated.error ?: "")
            if (migrated.ok) outcome = trySignIn(migrated.str("auth_email") ?: email, password)
        }
        return outcome
    }
}
