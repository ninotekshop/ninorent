package com.ninotek.ninorent.model

import com.ninotek.ninorent.utils.PasswordVerifier
import com.ninotek.ninorent.platform.ioDispatcher
import com.ninotek.ninorent.platform.logDebug
import com.ninotek.ninorent.platform.logWarn
import com.ninotek.ninorent.platform.logError
import com.ninotek.ninorent.platform.runBlockingIO
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import com.ninotek.ninorent.platform.PlatformContext
import com.ninotek.ninorent.platform.openPrefs
import com.ninotek.ninorent.platform.randomUuid
import com.ninotek.ninorent.platform.Keep
import com.ninotek.ninorent.utils.AccountAuth
import com.ninotek.ninorent.utils.SignInOutcome
import com.ninotek.ninorent.utils.StaffAccountDto
import com.ninotek.ninorent.utils.SupabaseManager
import com.ninotek.ninorent.utils.normalizeStoreIdFromPhone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Keep
enum class UserRole(val displayName: String) {
    OWNER("Admin"),
    STAFF("Nhân viên")
}

fun parseUserRole(roleStr: String): UserRole {
    return try {
        when (roleStr.uppercase().trim()) {
            "OWNER", "ADMIN", "QUẢN TRỊ VIÊN" -> UserRole.OWNER
            "STAFF", "NHÂN VIÊN", "NHÂN VIÊN NGHIỆP VỤ" -> UserRole.STAFF
            else -> UserRole.valueOf(roleStr)
        }
    } catch (e: Exception) {
        UserRole.OWNER
    }
}

@Keep
data class UserAccount(
    val id: String = randomUuid(),
    val fullName: String,
    val phone: String,
    val email: String,
    val password: String,
    val biometricEnabled: Boolean = false,
    val role: UserRole = UserRole.OWNER,
    val staffRoleDetail: String = "Admin",
    val storeId: String = "",
    /** id người dùng Supabase Auth (rỗng với tài khoản chưa chuyển sang Auth). */
    val authUid: String = ""
)

object UserAccountStore {
    private const val PREF_NAME = "registered_users"
    private const val KEY_ACCOUNTS = "accounts_json"
    private const val KEY_CURRENT_SESSION = "current_session_identifier"

    private var _activeStoreId: String = ""
    var activeStoreId: String
        get() = _activeStoreId
        set(value) {
            _activeStoreId = if (value.isNotBlank()) normalizeStoreIdFromPhone(value) else ""
        }

    private fun isAccount0901992349(phone: String): Boolean {
        val clean = phone.trim().replace(" ", "")
        return clean == "0901992349" || clean.endsWith("0901992349")
    }

    private val accountsJson = Json { ignoreUnknownKeys = true }

    private fun JsonObject.str(key: String, default: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: default

    fun getRegisteredAccounts(context: PlatformContext): List<UserAccount> {
        val prefs = context.openPrefs(PREF_NAME)
        val jsonStr = prefs.getString(KEY_ACCOUNTS, null) ?: return emptyList()
        val list = mutableListOf<UserAccount>()
        try {
            val jsonArray = accountsJson.parseToJsonElement(jsonStr).jsonArray
            for (element in jsonArray) {
                val obj = element.jsonObject
                val roleStr = obj.str("role", "OWNER")
                val role = parseUserRole(roleStr)
                val rawId = obj.str("id", "")
                val id = if (rawId.isBlank()) randomUuid() else rawId
                val detailStr = obj.str("staffRoleDetail", "")
                val phone = obj.str("phone", "")
                val rawStoreId = obj.str("storeId", "")
                val storeId = if (isAccount0901992349(phone)) "SHOP_0901992349" else rawStoreId
                list.add(
                    UserAccount(
                        id = id,
                        fullName = obj.str("fullName", ""),
                        phone = phone,
                        email = obj.str("email", ""),
                        password = obj.str("password", ""),
                        biometricEnabled = (obj["biometricEnabled"] as? JsonPrimitive)?.booleanOrNull ?: false,
                        role = role,
                        staffRoleDetail = if (detailStr.isBlank()) role.displayName else detailStr,
                        storeId = storeId,
                        authUid = obj.str("authUid", "")
                    )
                )
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return list
    }

    private fun saveAccounts(context: PlatformContext, accounts: List<UserAccount>) {
        val prefs = context.openPrefs(PREF_NAME)
        val jsonArray = buildJsonArray {
            for (acc in accounts) {
                val validId = acc.id.ifBlank { randomUuid() }
                add(buildJsonObject {
                    put("id", validId)
                    put("fullName", acc.fullName)
                    put("phone", acc.phone)
                    put("email", acc.email)
                    put("password", "") // mật khẩu do Supabase Auth quản lý, không lưu trên máy
                    put("biometricEnabled", acc.biometricEnabled)
                    put("role", acc.role.name)
                    put("staffRoleDetail", acc.staffRoleDetail)
                    put("storeId", acc.storeId)
                    put("authUid", acc.authUid)
                })
            }
        }
        prefs.edit().putString(KEY_ACCOUNTS, jsonArray.toString()).apply()
    }

    /** Lỗi gần nhất của lần đăng nhập (vd. mất mạng) để màn hình đăng nhập hiển thị đúng thông báo. */
    var lastLoginError: String? = null

    private fun toDomain(dto: StaffAccountDto): UserAccount {
        val role = parseUserRole(dto.role)
        val storeId = if (isAccount0901992349(dto.phone)) "SHOP_0901992349" else (dto.storeId ?: "")
        return UserAccount(
            id = dto.id.ifBlank { randomUuid() },
            fullName = dto.full_name,
            phone = dto.phone,
            email = dto.email,
            password = "",
            biometricEnabled = dto.biometric_enabled,
            role = role,
            staffRoleDetail = dto.staff_role_detail.ifBlank { role.displayName },
            storeId = storeId,
            authUid = dto.auth_uid ?: ""
        )
    }

    /** Lưu bản sao tài khoản lấy từ cloud (không có mật khẩu) để hiển thị. Không ghi gì lên cloud. */
    fun cacheRemoteAccounts(context: PlatformContext, dtos: List<StaffAccountDto>) {
        val merged = LinkedHashMap<String, UserAccount>()
        for (dto in dtos) {
            val acc = toDomain(dto)
            merged[acc.phone] = acc
        }
        for (acc in getRegisteredAccounts(context)) {
            if (!merged.containsKey(acc.phone)) merged[acc.phone] = acc.copy(password = "")
        }
        saveAccounts(context, merged.values.toList())
    }

    /**
     * Tạo tài khoản qua Edge Function. Chưa đăng nhập: đăng ký cửa hàng mới (chủ cửa hàng).
     * Đã đăng nhập: chủ cửa hàng tạo tài khoản nhân viên trong cửa hàng của mình.
     */
    suspend fun registerAccount(context: PlatformContext, account: UserAccount) {
        val session = getCurrentSession(context)
        val action = if (session != null) "create_staff" else "register_owner"
        val result = AccountAuth.call(
            action,
            mapOf(
                "full_name" to account.fullName,
                "phone" to account.phone,
                "email" to account.email,
                "password" to account.password,
                "role" to account.role.name
            )
        )
        if (!result.ok) {
            logError("UserAccountStore", "registerAccount($action) failed for phone=${account.phone}: ${result.error}")
            throw Exception(result.error ?: "Không thể tạo tài khoản. Vui lòng kiểm tra kết nối và thử lại.")
        }
        val storeId = result.str("store_id")?.takeIf { it.isNotBlank() } ?: normalizeStoreIdFromPhone(account.storeId.ifBlank { account.phone })
        val created = account.copy(
            id = account.id.ifBlank { randomUuid() },
            password = "",
            storeId = storeId,
            staffRoleDetail = account.staffRoleDetail.ifBlank { account.role.displayName },
            authUid = result.str("auth_uid") ?: ""
        )
        val accounts = getRegisteredAccounts(context).toMutableList()
        accounts.removeAll { it.phone == created.phone || it.email.equals(created.email, ignoreCase = true) }
        accounts.add(created)
        saveAccounts(context, accounts)
        logDebug("UserAccountStore", "registerAccount: created account phone=${created.phone}, storeId=${created.storeId}")
    }

    /** Sửa tài khoản (qua Edge Function). Mật khẩu để trống = giữ nguyên. */
    suspend fun updateAccount(context: PlatformContext, updatedAccount: UserAccount, oldPhone: String? = null) {
        val accounts = getRegisteredAccounts(context).toMutableList()
        val validAccountId = updatedAccount.id.ifBlank { randomUuid() }
        val effectiveStoreId = if (isAccount0901992349(updatedAccount.phone)) "SHOP_0901992349" else updatedAccount.storeId
        val accountWithId = updatedAccount.copy(
            id = validAccountId,
            password = "",
            staffRoleDetail = updatedAccount.role.displayName,
            storeId = effectiveStoreId
        )

        val result = AccountAuth.call(
            "update_staff",
            mapOf(
                "target_phone" to (oldPhone?.takeIf { it.isNotBlank() } ?: updatedAccount.phone),
                "full_name" to updatedAccount.fullName,
                "phone" to updatedAccount.phone,
                "email" to updatedAccount.email,
                "role" to updatedAccount.role.name,
                "password" to updatedAccount.password.takeIf { it.isNotBlank() }
            )
        )
        if (!result.ok) {
            logError("UserAccountStore", "updateAccount failed for phone=${updatedAccount.phone}: ${result.error}")
            throw Exception(result.error ?: "Không thể cập nhật tài khoản. Vui lòng kiểm tra kết nối và thử lại.")
        }

        accounts.removeAll { it.id == accountWithId.id || it.phone == accountWithId.phone || (!oldPhone.isNullOrBlank() && it.phone == oldPhone) }
        accounts.add(accountWithId)
        saveAccounts(context, accounts)

        val currentSession = getCurrentSession(context)
        if (currentSession != null && (!oldPhone.isNullOrBlank() && (currentSession.phone == oldPhone || currentSession.id == accountWithId.id))) {
            setCurrentSession(context, accountWithId)
        }
        logDebug("UserAccountStore", "updateAccount: updated account phone=${accountWithId.phone}")
    }

    fun deleteAccountByPhone(context: PlatformContext, phone: String) {
        val cleanPhone = phone.replace(" ", "")
        val currentSession = getCurrentSession(context)
        if (isAccount0901992349(cleanPhone) || (currentSession != null && (currentSession.phone == phone || (currentSession.phone.isNotBlank() && cleanPhone == currentSession.phone.replace(" ", ""))))) {
            logWarn("UserAccountStore", "Blocked deleteAccountByPhone for active logged-in user or master admin: $phone")
            return
        }
        val accounts = getRegisteredAccounts(context).toMutableList()
        accounts.removeAll { it.phone == phone }
        saveAccounts(context, accounts)
        context.openPrefs(PREF_NAME).edit().remove(offlineVerifierKey(phone)).apply()
        logDebug("UserAccountStore", "deleteAccountByPhone: deleted local account for phone=$phone")
    }

    fun validateCredentials(context: PlatformContext, identifier: String, password: String): UserAccount? {
        val trimmedIdentifier = identifier.trim()
        lastLoginError = null
        val outcome = try {
            runBlockingIO { AccountAuth.signIn(trimmedIdentifier, password) }
        } catch (e: Exception) {
            logError("UserAccountStore", "validateCredentials: sign-in error: ${e.message}", e)
            lastLoginError = "Không đăng nhập được: ${e.message ?: "lỗi không xác định"}"
            return null
        }
        return when (outcome) {
            is SignInOutcome.Success -> {
                val acc = toDomain(outcome.account)
                val finalAcc = when {
                    isAccount0901992349(acc.phone) -> acc.copy(storeId = "SHOP_0901992349")
                    acc.role == UserRole.OWNER -> acc.copy(storeId = normalizeStoreIdFromPhone(acc.storeId.ifBlank { acc.phone }))
                    acc.storeId.isNotBlank() -> acc.copy(storeId = normalizeStoreIdFromPhone(acc.storeId))
                    else -> acc
                }
                val local = getRegisteredAccounts(context).filterNot {
                    it.phone == finalAcc.phone || it.email.equals(finalAcc.email, ignoreCase = true)
                }
                saveAccounts(context, local + finalAcc)
                saveOfflineVerifier(context, finalAcc.phone, password)
                setCurrentSession(context, finalAcc)
                logDebug("UserAccountStore", "validateCredentials: signed in phone=${finalAcc.phone}, storeId=${finalAcc.storeId}")
                finalAcc
            }
            is SignInOutcome.InvalidCredentials -> null
            is SignInOutcome.NetworkError -> {
                val offlineAcc = tryOfflineLogin(context, trimmedIdentifier, password)
                if (offlineAcc != null) return offlineAcc
                lastLoginError = "Không có kết nối tới máy chủ. Vui lòng kiểm tra mạng rồi đăng nhập lại." +
                    (outcome.message.takeIf { it.isNotBlank() }?.let { " [${it.take(160)}]" } ?: "")
                null
            }
        }
    }

    private fun offlineVerifierKey(phone: String) = "offline_verifier_$phone"

    private fun saveOfflineVerifier(context: PlatformContext, phone: String, password: String) {
        try {
            context.openPrefs(PREF_NAME).edit().putString(offlineVerifierKey(phone), PasswordVerifier.create(password)).apply()
        } catch (e: Exception) {
            logError("UserAccountStore", "saveOfflineVerifier failed: ${e.message}", e)
        }
    }

    /** Không có mạng: cho vào nếu tài khoản đã từng đăng nhập online trên máy này và mật khẩu khớp dấu kiểm đã lưu. */
    private fun tryOfflineLogin(context: PlatformContext, identifier: String, password: String): UserAccount? {
        val account = getRegisteredAccounts(context).find {
            it.phone == identifier || it.email.equals(identifier, ignoreCase = true) ||
                (isAccount0901992349(identifier) && isAccount0901992349(it.phone))
        } ?: return null
        val stored = context.openPrefs(PREF_NAME).getString(offlineVerifierKey(account.phone), null)
        if (!PasswordVerifier.verify(password, stored)) return null
        setCurrentSession(context, account)
        logDebug("UserAccountStore", "validateCredentials: offline sign-in phone=${account.phone}")
        return account
    }

    fun isAccountRegistered(context: PlatformContext, identifier: String): Boolean {
        val result = try {
            runBlockingIO { AccountAuth.call("lookup", mapOf("identifier" to identifier.trim())) }
        } catch (e: Exception) {
            return false
        }
        return result.ok
    }

    /** Mật khẩu do Supabase Auth quản lý nên không đặt lại được từ máy; chủ cửa hàng/quản trị dùng Edge Function. */
    fun updatePassword(context: PlatformContext, identifier: String, newPassword: String): Boolean = false

    /**
     * Đăng nhập lại bằng vân tay: chỉ được khi phiên Supabase Auth đã lưu trên máy đúng là của tài khoản này
     * (để không dùng nhầm danh tính của người khác trên cùng máy).
     */
    fun resumeBiometricSession(context: PlatformContext, account: UserAccount): Boolean {
        val uid = try {
            runBlockingIO { AccountAuth.currentUid() }
        } catch (e: Exception) {
            null
        }
        if (uid == null || account.authUid.isBlank() || uid != account.authUid) return false
        setCurrentSession(context, account)
        return true
    }

    fun setBiometricEnabled(context: PlatformContext, userIdentifier: String, enabled: Boolean) {
        val accounts = getRegisteredAccounts(context).toMutableList()
        var updated = false
        var targetPhone: String? = null
        for (i in accounts.indices) {
            val acc = accounts[i]
            if (acc.phone == userIdentifier || acc.email.equals(userIdentifier, ignoreCase = true) || (isAccount0901992349(userIdentifier) && isAccount0901992349(acc.phone))) {
                accounts[i] = acc.copy(biometricEnabled = enabled)
                targetPhone = acc.phone
                updated = true
            }
        }
        if (updated) {
            saveAccounts(context, accounts)
            if (targetPhone != null) {
                CoroutineScope(ioDispatcher).launch {
                    try {
                        SupabaseManager.updateBiometricStatus(targetPhone, enabled)
                        logDebug("UserAccountStore", "Successfully pushed biometricEnabled=$enabled to Supabase for phone=$targetPhone")
                    } catch (e: Exception) {
                        logError("UserAccountStore", "Failed to push biometric status to Supabase for phone=$targetPhone: ${e.message}", e)
                    }
                }
            }
        }
    }

    fun getBiometricAccount(context: PlatformContext): UserAccount? {
        val accounts = getRegisteredAccounts(context)
        return accounts.find { it.biometricEnabled }
    }

    fun setCurrentSession(context: PlatformContext, account: UserAccount?) {
        val prefs = context.openPrefs(PREF_NAME)
        prefs.edit().putString(KEY_CURRENT_SESSION, account?.phone ?: account?.email).apply()
        if (account != null) {
            val effectiveStoreId = if (isAccount0901992349(account.phone)) {
                "SHOP_0901992349"
            } else if (account.storeId.isNotBlank()) {
                normalizeStoreIdFromPhone(account.storeId)
            } else if (account.role == UserRole.OWNER) {
                normalizeStoreIdFromPhone(account.phone)
            } else ""
            activeStoreId = effectiveStoreId
            SupabaseManager.currentStoreId = effectiveStoreId
        } else {
            activeStoreId = ""
            SupabaseManager.currentStoreId = null
        }
    }

    fun getCurrentSession(context: PlatformContext): UserAccount? {
        val prefs = context.openPrefs(PREF_NAME)
        val identifier = prefs.getString(KEY_CURRENT_SESSION, null) ?: return null
        val accounts = getRegisteredAccounts(context)
        val account = accounts.find { it.phone == identifier || it.email.equals(identifier, ignoreCase = true) || (isAccount0901992349(identifier) && isAccount0901992349(it.phone)) }
        if (account != null) {
            val effectiveStoreId = if (isAccount0901992349(account.phone) || isAccount0901992349(identifier)) {
                "SHOP_0901992349"
            } else if (account.storeId.isNotBlank()) {
                normalizeStoreIdFromPhone(account.storeId)
            } else if (account.role == UserRole.OWNER) {
                normalizeStoreIdFromPhone(account.phone)
            } else ""
            val updatedAccount = account.copy(storeId = effectiveStoreId)
            activeStoreId = effectiveStoreId
            SupabaseManager.currentStoreId = effectiveStoreId
            return updatedAccount
        }
        return null
    }

    fun isMasterAdmin(account: UserAccount?): Boolean {
        if (account == null) return false
        return isAccount0901992349(account.phone)
    }

    fun getStaffAccountsForActiveStore(context: PlatformContext): List<UserAccount> {
        val currentSession = getCurrentSession(context)
        val sessionStoreId = currentSession?.storeId?.ifBlank {
            if (currentSession.role == UserRole.OWNER) normalizeStoreIdFromPhone(currentSession.phone) else activeStoreId
        } ?: activeStoreId

        val allAccounts = getRegisteredAccounts(context)
        return allAccounts.filter { acc ->
            if (isAccount0901992349(acc.phone)) return@filter false

            val accStoreId = if (acc.storeId.isNotBlank()) normalizeStoreIdFromPhone(acc.storeId)
            else if (acc.role == UserRole.OWNER) normalizeStoreIdFromPhone(acc.phone)
            else ""

            sessionStoreId.isBlank() || accStoreId == sessionStoreId
        }
    }

    fun purgeLocalStoreData(context: PlatformContext, storeId: String, ownerPhone: String = "") {
        val cleanOwnerPhone = ownerPhone.replace(" ", "")
        if (storeId == "SHOP_0901992349" || cleanOwnerPhone == "0901992349" || cleanOwnerPhone.endsWith("0901992349")) {
            logWarn("UserAccountStore", "Blocked purgeLocalStoreData for Master Admin store $storeId / $ownerPhone")
            return
        }
        val accounts = getRegisteredAccounts(context).toMutableList()
        val normStoreId = normalizeStoreIdFromPhone(storeId)
        accounts.removeAll { acc ->
            val cleanAccPhone = acc.phone.replace(" ", "")
            val accStoreId = if (acc.storeId.isNotBlank()) normalizeStoreIdFromPhone(acc.storeId)
            else if (acc.role == UserRole.OWNER) normalizeStoreIdFromPhone(acc.phone)
            else ""

            accStoreId == storeId || accStoreId == normStoreId || (cleanOwnerPhone.isNotBlank() && cleanAccPhone == cleanOwnerPhone)
        }
        saveAccounts(context, accounts)

        val currentSession = getCurrentSession(context)
        if (currentSession != null) {
            val sessionStoreId = if (currentSession.storeId.isNotBlank()) normalizeStoreIdFromPhone(currentSession.storeId)
            else if (currentSession.role == UserRole.OWNER) normalizeStoreIdFromPhone(currentSession.phone) else ""
            if (sessionStoreId == storeId || sessionStoreId == normStoreId || (cleanOwnerPhone.isNotBlank() && currentSession.phone.replace(" ", "") == cleanOwnerPhone)) {
                setCurrentSession(context, null)
            }
        }
        logDebug("UserAccountStore", "purgeLocalStoreData: purged local store data for storeId=$storeId, ownerPhone=$ownerPhone")
    }
}
