package com.ninotek.ninorent.utils

import com.ninotek.ninorent.platform.logDebug
import com.ninotek.ninorent.platform.logError
import com.ninotek.ninorent.platform.randomUuid
import com.ninotek.ninorent.platform.Keep
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.vector.ImageVector
import com.ninotek.ninorent.model.BankAccountInfo
import com.ninotek.ninorent.model.CartItem
import com.ninotek.ninorent.model.Customer
import com.ninotek.ninorent.model.Equipment
import com.ninotek.ninorent.model.LessorInfo
import com.ninotek.ninorent.model.RentalOrder
import com.ninotek.ninorent.model.UserAccount
import com.ninotek.ninorent.model.UserRole
import com.ninotek.ninorent.model.defaultBankAccountInfo
import com.ninotek.ninorent.model.defaultLessorInfo
import com.ninotek.ninorent.model.parseUserRole
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.storage.Storage
import io.github.jan.supabase.gotrue.Auth
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.filter.*
import io.github.jan.supabase.serializer.KotlinXSerializer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

fun normalizeStoreIdFromPhone(phoneOrStoreId: String): String {
    val trimmed = phoneOrStoreId.trim().replace(" ", "")
    if (trimmed.isBlank()) return ""

    if (trimmed == "0901992349" || trimmed.endsWith("0901992349")) {
        return "SHOP_0901992349"
    }

    if (trimmed.startsWith("SHOP_", ignoreCase = true)) {
        val suffix = trimmed.substring(5)
        if (suffix == "0901992349" || suffix.endsWith("0901992349")) {
            return "SHOP_0901992349"
        }
        if (suffix.startsWith("0")) {
            return "SHOP_" + suffix
        } else if (suffix.length == 9 && suffix.all { it.isDigit() }) {
            return "SHOP_0" + suffix
        }
        return "SHOP_" + suffix
    }

    val cleanPhone = trimmed.removePrefix("+84")
    return when {
        cleanPhone.startsWith("0") -> "SHOP_$cleanPhone"
        cleanPhone.length == 9 && cleanPhone.all { it.isDigit() } -> "SHOP_0$cleanPhone"
        else -> "SHOP_$cleanPhone"
    }
}

@Keep
@Serializable
data class StaffAccountDto(
    val id: String = randomUuid(),
    val full_name: String,
    val phone: String,
    val email: String,
    val password: String,
    val role: String,
    val staff_role_detail: String,
    val biometric_enabled: Boolean = false,
    @SerialName("store_id") val storeId: String? = null,
    @SerialName("created_at") val createdAt: String? = null
)

@Keep
@Serializable
data class CustomerDto(
    val id: String = randomUuid(),
    val name: String,
    val phone: String,
    val address: String,
    val customer_type: String = "Cá nhân",
    val cccd_number: String = "",
    val issue_date: String = "",
    val email: String = "",
    val id_card_front_photo_uri: String? = null,
    val id_card_back_photo_uri: String? = null,
    @SerialName("store_id") val storeId: String? = null
)

fun Customer.toDto() = CustomerDto(
    id = id.ifBlank { randomUuid() },
    name = name,
    phone = phone,
    address = address,
    customer_type = type,
    cccd_number = idNumber,
    issue_date = idIssueDate,
    email = email,
    id_card_front_photo_uri = idCardFrontPhotoUri,
    id_card_back_photo_uri = idCardBackPhotoUri,
    storeId = if (storeId.isNotBlank()) storeId else SupabaseManager.currentStoreId
)

fun CustomerDto.toDomain() = Customer(
    id = id.ifBlank { randomUuid() },
    name = name,
    phone = phone,
    address = address,
    type = customer_type,
    email = email,
    idNumber = cccd_number,
    idIssueDate = issue_date,
    idCardFrontPhotoUri = id_card_front_photo_uri,
    idCardBackPhotoUri = id_card_back_photo_uri,
    storeId = storeId ?: ""
)

object StringOrNumberSerializer : KSerializer<String> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("StringOrNumberSerializer", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: String) {
        encoder.encodeString(value)
    }

    override fun deserialize(decoder: Decoder): String {
        val jsonDecoder = decoder as? JsonDecoder
        if (jsonDecoder != null) {
            val element = jsonDecoder.decodeJsonElement()
            if (element is JsonPrimitive) {
                if (element is JsonNull || element.content == "null") return ""
                return element.content
            }
            return element.toString()
        }
        return decoder.decodeString()
    }
}

@Keep
@Serializable
data class EquipmentDto(
    val id: String = randomUuid(),
    val name: String = "",
    val category: String = "",
    val category_subtitle: String? = "",
    @Serializable(with = StringOrNumberSerializer::class) val daily_price: String = "",
    val status: String? = "Sẵn sàng",
    val serial_number: String? = "",
    @SerialName("store_id") val storeId: String? = null
)

fun getIconForCategory(category: String): ImageVector {
    return when (category.lowercase()) {
        "máy ảnh" -> Icons.Rounded.CameraAlt
        "máy quay" -> Icons.Rounded.Videocam
        "điện thoại" -> Icons.Rounded.Smartphone
        "laptop" -> Icons.Rounded.Computer
        else -> Icons.Rounded.Devices
    }
}

fun Equipment.toDto() = EquipmentDto(
    id = id.ifBlank { randomUuid() },
    name = name,
    category = category,
    category_subtitle = categorySubtitle,
    daily_price = parseCurrencyToLong(pricePerDay).toString(),
    status = status,
    serial_number = serialNumber,
    storeId = if (storeId.isNotBlank()) storeId else SupabaseManager.currentStoreId
)

fun EquipmentDto.toDomain() = Equipment(
    id = id.ifBlank { randomUuid() },
    name = name,
    category = category,
    categorySubtitle = category_subtitle ?: "",
    pricePerDay = daily_price,
    status = status ?: "Sẵn sàng",
    icon = getIconForCategory(category),
    serialNumber = serial_number ?: "",
    storeId = storeId ?: ""
)

@Keep
@Serializable
data class CartItemDto(
    val id: String = randomUuid(),
    val equipment_name: String,
    val price_per_day: String,
    val serial_number: String = ""
)

fun CartItem.toDto() = CartItemDto(id.ifBlank { randomUuid() }, equipmentName, pricePerDay, serialNumber)
fun CartItemDto.toDomain() = CartItem(id.ifBlank { randomUuid() }, equipment_name, price_per_day, serial_number)

@Keep
@Serializable
data class RentalOrderContractJson(
    val serial_number: String = "",
    val discount_amount: String = "0",
    val price: String = "",
    val net_total: String = "",
    val equipment_items: List<CartItemDto> = emptyList(),
    val bank_name: String = "",
    val bank_account_number: String = "",
    val bank_account_holder: String = "",
    val lessor_name: String = "",
    val lessor_address: String = "",
    val lessor_representative: String = "",
    val lessor_phone: String = "",
    val lessee_name: String = "",
    val lessee_address: String = "",
    val lessee_phone: String = "",
    val lessee_id_number: String = "",
    val lessee_id_issue_date: String = "",
    val advance_payment_amount: String = "0",
    val collateral_cccd: Boolean = false,
    val collateral_gplx: Boolean = false,
    val collateral_asset_description: String = "",
    val collateral_cash_amount: String = "0",
    val id_card_front_photo_uri: String? = null,
    val id_card_back_photo_uri: String? = null,
    val contract_location: String = "Quy Nhơn",
    val contract_date: String = "",
    val date_range: String = ""
)

@Keep
@Serializable
data class RentalOrderDto(
    val id: String = randomUuid(),
    val order_code: String = "",
    val customer_name: String = "",
    val customer_phone: String = "",
    val equipment_summary: String = "",
    @Serializable(with = StringOrNumberSerializer::class) val total_amount: String = "",
    @Serializable(with = StringOrNumberSerializer::class) val advance_payment: String = "0",
    val status: String = "Đang thuê",
    val start_date: String = "",
    val end_date: String = "",
    val contract_json: String = "{}",
    @SerialName("store_id") val storeId: String? = null
)

private val jsonFormat = Json { ignoreUnknownKeys = true }

fun RentalOrder.toDto(): RentalOrderDto {
    val dates = dateRange.split("-").map { it.trim() }
    val startDate = dates.getOrElse(0) { "" }
    val endDate = dates.getOrElse(1) { "" }

    val contractObj = RentalOrderContractJson(
        serial_number = serialNumber,
        discount_amount = discountAmount,
        price = price,
        net_total = netTotal,
        equipment_items = equipmentItems.map { it.toDto() },
        bank_name = bankName,
        bank_account_number = bankAccountNumber,
        bank_account_holder = bankAccountHolder,
        lessor_name = lessorName,
        lessor_address = lessorAddress,
        lessor_representative = lessorRepresentative,
        lessor_phone = lessorPhone,
        lessee_name = lesseeName,
        lessee_address = lesseeAddress,
        lessee_phone = lesseePhone,
        lessee_id_number = lesseeIdNumber,
        lessee_id_issue_date = lesseeIdIssueDate,
        advance_payment_amount = advancePaymentAmount,
        collateral_cccd = collateralCccd,
        collateral_gplx = collateralGplx,
        collateral_asset_description = collateralAssetDescription,
        collateral_cash_amount = collateralCashAmount,
        id_card_front_photo_uri = idCardFrontPhotoUri,
        id_card_back_photo_uri = idCardBackPhotoUri,
        contract_location = contractLocation,
        contract_date = contractDate,
        date_range = dateRange
    )
    val contractJsonStr = try {
        jsonFormat.encodeToString(contractObj)
    } catch (e: Exception) {
        "{}"
    }

    val totalAmtStr = parseCurrencyToLong(netTotal.ifBlank { price }).toString()
    val advPayStr = parseCurrencyToLong(advancePaymentAmount).toString()
    val custName = customerName.ifBlank { lesseeName }
    val custPhone = lesseePhone

    val validId = id.ifBlank { randomUuid() }

    return RentalOrderDto(
        id = validId,
        order_code = validId,
        customer_name = custName,
        customer_phone = custPhone,
        equipment_summary = equipmentName,
        total_amount = totalAmtStr,
        advance_payment = advPayStr,
        status = status,
        start_date = startDate,
        end_date = endDate,
        contract_json = contractJsonStr,
        storeId = if (storeId.isNotBlank()) storeId else SupabaseManager.currentStoreId
    )
}

fun RentalOrderDto.toDomain(): RentalOrder {
    val contractObj = try {
        jsonFormat.decodeFromString<RentalOrderContractJson>(contract_json)
    } catch (e: Exception) {
        RentalOrderContractJson()
    }

    val itemsList = contractObj.equipment_items.map { it.toDomain() }
    val computedDateRange = when {
        contractObj.date_range.isNotBlank() -> contractObj.date_range
        start_date.isNotBlank() && end_date.isNotBlank() -> "$start_date - $end_date"
        else -> start_date
    }

    val validId = id.ifBlank { order_code.ifBlank { randomUuid() } }

    return RentalOrder(
        id = validId,
        equipmentName = equipment_summary,
        dateRange = computedDateRange,
        price = contractObj.price.ifBlank { total_amount },
        status = status,
        customerName = customer_name.ifBlank { contractObj.lessee_name },
        serialNumber = contractObj.serial_number,
        discountAmount = contractObj.discount_amount,
        netTotal = total_amount.ifBlank { contractObj.net_total },
        equipmentItems = itemsList,
        bankName = contractObj.bank_name.ifBlank { "MB Bank" },
        bankAccountNumber = contractObj.bank_account_number.ifBlank { "0987654321" },
        bankAccountHolder = contractObj.bank_account_holder.ifBlank { "CÔNG TY TNHH NINOTEK" },
        lessorName = contractObj.lessor_name.ifBlank { "Công ty TNHH Công nghệ & Dịch vụ NINOTEK" },
        lessorAddress = contractObj.lessor_address.ifBlank { "125/2 Hai Bà Trưng, Phường Quy Nhơn, Tỉnh Gia Lai" },
        lessorRepresentative = contractObj.lessor_representative.ifBlank { "Ông Lê Trung Hiếu - Giám Đốc" },
        lessorPhone = contractObj.lessor_phone.ifBlank { "0901992349" },
        lesseeName = contractObj.lessee_name.ifBlank { customer_name },
        lesseeAddress = contractObj.lessee_address,
        lesseePhone = customer_phone.ifBlank { contractObj.lessee_phone },
        lesseeIdNumber = contractObj.lessee_id_number,
        lesseeIdIssueDate = contractObj.lessee_id_issue_date,
        advancePaymentAmount = advance_payment.ifBlank { contractObj.advance_payment_amount },
        collateralCccd = contractObj.collateral_cccd,
        collateralGplx = contractObj.collateral_gplx,
        collateralAssetDescription = contractObj.collateral_asset_description,
        collateralCashAmount = contractObj.collateral_cash_amount,
        idCardFrontPhotoUri = contractObj.id_card_front_photo_uri,
        idCardBackPhotoUri = contractObj.id_card_back_photo_uri,
        contractLocation = contractObj.contract_location,
        contractDate = contractObj.contract_date,
        storeId = storeId ?: ""
    )
}

@Keep
@Serializable
data class StoreSettingsDto(
    val id: String = "default_settings",
    val lessor_company: String = "",
    val lessor_representative: String = "",
    val lessor_address: String = "",
    val lessor_phone: String = "",
    val bank_name: String = "",
    val bank_account_number: String = "",
    val bank_account_holder: String = "",
    @SerialName("store_id") val storeId: String? = null,
    @SerialName("created_at") val createdAt: String? = null
)

@Keep
@Serializable
data class RegisteredStoreInfo(
    val storeId: String,
    val storeName: String,
    val ownerName: String,
    val ownerPhone: String,
    val ownerEmail: String,
    val registrationDate: String = ""
)

@Keep
@Serializable
data class SyncSummary(
    val staffSyncedCount: Int,
    val customersSyncedCount: Int,
    val equipmentSyncedCount: Int,
    val rentalOrdersSyncedCount: Int,
    val storeSettingsSynced: Boolean = false
) {
    val totalSynced: Int
        get() = staffSyncedCount + customersSyncedCount + equipmentSyncedCount + rentalOrdersSyncedCount + (if (storeSettingsSynced) 1 else 0)
}

object SupabaseManager {
    private const val FETCH_PAGE_SIZE = 500
    private const val FETCH_MAX_PAGES = 40

    private var _currentStoreId: String? = null
    var currentStoreId: String?
        get() = _currentStoreId
        set(value) {
            _currentStoreId = value?.let { normalizeStoreIdFromPhone(it) }
        }

    private const val DEFAULT_SUPABASE_URL = "https://dgkolxnsglsbqkavmawv.supabase.co"
    private const val DEFAULT_SUPABASE_ANON_KEY = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6ImRna29seG5zZ2xzYnFrYXZtYXd2Iiwicm9sZSI6ImFub24iLCJpYXQiOjE3ODkyMjc0NjYsImV4cCI6MjEwNDgwMzQ2Nn0.zY3Gfx503_mY48JwEPmlYgrBlAtFQI_KmHXnlFdyxq8"

    val client: SupabaseClient? by lazy {
        try {
            createSupabaseClient(
                supabaseUrl = DEFAULT_SUPABASE_URL,
                supabaseKey = DEFAULT_SUPABASE_ANON_KEY
            ) {
                install(Postgrest)
                install(Auth)
                install(Storage)
                defaultSerializer = KotlinXSerializer(Json {
                    ignoreUnknownKeys = true
                    coerceInputValues = true
                })
            }
        } catch (e: Throwable) {
            logError("SupabaseManager", "Failed to create Supabase client: ${e.message}", e)
            null
        }
    }

    suspend fun fetchStaffAccounts(): List<StaffAccountDto>? {
        val storeId = currentStoreId
        return try {
            val response = client?.postgrest
                ?.from("staff_accounts")
                ?.select {
                    if (!storeId.isNullOrBlank()) {
                        filter {
                            eq("store_id", storeId)
                        }
                    }
                }
                ?.decodeList<StaffAccountDto>()
            logDebug("SupabaseManager", "fetchStaffAccounts: successfully fetched ${response?.size ?: 0} staff accounts for storeId=$storeId")
            response
        } catch (e: Exception) {
            logError("SupabaseManager", "Failed to fetch staff accounts from Supabase: ${e.message}", e)
            null
        }
    }

    suspend fun registerAccount(account: StaffAccountDto) {
        val supabaseClient = client ?: throw Exception("Supabase client chưa được khởi tạo")
        val storeIdToAttach = if (!account.storeId.isNullOrBlank()) account.storeId else currentStoreId
        val validAccount = if (account.id.isBlank()) {
            account.copy(id = randomUuid(), storeId = storeIdToAttach)
        } else {
            account.copy(storeId = storeIdToAttach)
        }
        try {
            logDebug("SupabaseManager", "registerAccount: upserting account for phone=${validAccount.phone}, email=${validAccount.email}, storeId=${validAccount.storeId}")
            supabaseClient.postgrest
                .from("staff_accounts")
                .upsert(validAccount)
            logDebug("SupabaseManager", "registerAccount: successfully upserted account for phone=${validAccount.phone}")
        } catch (e: Exception) {
            logError("SupabaseManager", "Failed to register/upsert account on Supabase for phone=${account.phone}: ${e.message}", e)
            throw Exception("Lỗi lưu tài khoản lên Supabase: ${e.message ?: e.message}. Vui lòng kiểm tra kết nối hoặc cấu hình RLS trên Supabase!")
        }
    }

    suspend fun checkAccountExists(phone: String, email: String): Boolean {
        return try {
            val accounts = fetchStaffAccounts()
            accounts?.any { it.phone == phone || it.email.equals(email, ignoreCase = true) } ?: false
        } catch (e: Exception) {
            false
        }
    }

    suspend fun insertStaffAccount(account: StaffAccountDto): Boolean {
        return try {
            registerAccount(account)
            true
        } catch (e: Exception) {
            logError("SupabaseManager", "insertStaffAccount caught exception for phone=${account.phone}: ${e.message}", e)
            false
        }
    }

    suspend fun deleteStaffAccountByPhone(phone: String): Boolean {
        return try {
            logDebug("SupabaseManager", "deleteStaffAccountByPhone: deleting staff account for phone=$phone")
            client?.postgrest
                ?.from("staff_accounts")
                ?.delete {
                    filter {
                        eq("phone", phone)
                    }
                }
            logDebug("SupabaseManager", "deleteStaffAccountByPhone: successfully deleted staff account for phone=$phone")
            true
        } catch (e: Exception) {
            logError("SupabaseManager", "Failed to delete staff account for phone=$phone: ${e.message}", e)
            false
        }
    }

    suspend fun updateBiometricStatus(phone: String, enabled: Boolean): Boolean {
        return try {
            logDebug("SupabaseManager", "updateBiometricStatus: updating biometric_enabled=$enabled for phone=$phone")
            client?.postgrest
                ?.from("staff_accounts")
                ?.update(
                    mapOf("biometric_enabled" to enabled)
                ) {
                    filter {
                        eq("phone", phone)
                    }
                }
            logDebug("SupabaseManager", "updateBiometricStatus: successfully updated biometric status for phone=$phone")
            true
        } catch (e: Exception) {
            logError("SupabaseManager", "Failed to update biometric status for phone=$phone: ${e.message}", e)
            false
        }
    }

    // --- Customers ---
    private suspend fun fetchCustomersByStoreId(storeIdFilter: String): List<CustomerDto>? {
        val c = client ?: return null
        val all = mutableListOf<CustomerDto>()
        return try {
            for (page in 0 until FETCH_MAX_PAGES) {
                val from = (page * FETCH_PAGE_SIZE).toLong()
                val to = from + FETCH_PAGE_SIZE - 1
                val batch = c.postgrest.from("customers").select {
                    filter { eq("store_id", storeIdFilter) }
                    order(column = "id", order = Order.ASCENDING)
                    range(from, to)
                }.decodeList<CustomerDto>()
                all.addAll(batch)
                if (batch.size < FETCH_PAGE_SIZE) break
            }
            all
        } catch (e: Exception) {
            logError("SupabaseManager", "fetchCustomersByStoreId failed for storeId=$storeIdFilter: ${e.message}", e)
            null
        }
    }

    /**
     * Chỉ trả dữ liệu của đúng cửa hàng đang đăng nhập. Trả null khi không kết nối được hoặc chưa biết cửa hàng,
     * trả danh sách rỗng khi cửa hàng chưa có dữ liệu. Không bao giờ lấy dữ liệu của cửa hàng khác.
     */
    suspend fun fetchCustomers(overrideStoreId: String? = null): List<Customer>? {
        val target = overrideStoreId ?: currentStoreId ?: return null
        val normalized = normalizeStoreIdFromPhone(target)
        var dtos = fetchCustomersByStoreId(target)
        if (dtos != null && dtos.isEmpty() && normalized.isNotBlank() && normalized != target) {
            dtos = fetchCustomersByStoreId(normalized) ?: return null
        }
        return dtos?.map { it.toDomain() }
    }

    private suspend fun upsertRemote(table: String, dto: CustomerDto): Boolean {
        val c = client ?: return false
        return try {
            // Ảnh CCCD: tải file lên Storage, trên cloud chỉ lưu tham chiếu "sb:<đường dẫn>".
            c.postgrest.from(table).upsert(PhotoSync.prepare(dto))
            SyncedIds.mark(PendingSync.KIND_CUSTOMER, dto.id)
            true
        } catch (e: Exception) {
            logError("SupabaseManager", "upsert $table failed: ${e.message}", e)
            false
        }
    }

    private suspend fun upsertRemote(table: String, dto: EquipmentDto): Boolean {
        val c = client ?: return false
        return try {
            c.postgrest.from(table).upsert(dto)
            SyncedIds.mark(PendingSync.KIND_EQUIPMENT, dto.id)
            true
        } catch (e: Exception) {
            logError("SupabaseManager", "upsert $table failed: ${e.message}", e)
            false
        }
    }

    private suspend fun upsertRemote(table: String, dto: RentalOrderDto): Boolean {
        val c = client ?: return false
        return try {
            c.postgrest.from(table).upsert(PhotoSync.prepare(dto))
            SyncedIds.mark(PendingSync.KIND_ORDER, dto.id)
            true
        } catch (e: Exception) {
            logError("SupabaseManager", "upsert $table failed: ${e.message}", e)
            false
        }
    }

    private suspend fun deleteRemote(table: String, id: String): Boolean {
        val c = client ?: return false
        return try {
            c.postgrest.from(table).delete { filter { eq("id", id) } }
            when (table) {
                "customers" -> SyncedIds.unmark(PendingSync.KIND_CUSTOMER, id)
                "equipment" -> SyncedIds.unmark(PendingSync.KIND_EQUIPMENT, id)
                "rental_orders" -> SyncedIds.unmark(PendingSync.KIND_ORDER, id)
            }
            true
        } catch (e: Exception) {
            logError("SupabaseManager", "delete $table/$id failed: ${e.message}", e)
            false
        }
    }

    private suspend fun updateOrderStatusRemote(id: String, status: String): Boolean {
        val c = client ?: return false
        return try {
            c.postgrest.from("rental_orders").update(mapOf("status" to status)) { filter { eq("id", id) } }
            true
        } catch (e: Exception) {
            logError("SupabaseManager", "update order status $id failed: ${e.message}", e)
            false
        }
    }

    /**
     * Local-first: ghi lên cloud; nếu thất bại (offline, project bị pause...) thì đưa vào hàng đợi
     * [PendingSync] để tự đồng bộ lại sau. Dữ liệu đã nằm trên máy nên thao tác của người dùng không bị mất.
     */
    suspend fun insertCustomer(customer: Customer): Boolean {
        val dto = customer.toDto().let { if (it.storeId.isNullOrBlank()) it.copy(storeId = currentStoreId) else it }
        val ok = upsertRemote("customers", dto)
        if (!ok) PendingSync.enqueueUpsert(PendingSync.KIND_CUSTOMER, dto.id, localFirstJson.encodeToString(dto))
        return ok
    }

    suspend fun deleteCustomer(id: String): Boolean {
        val ok = deleteRemote("customers", id)
        if (!ok) PendingSync.enqueueDelete(PendingSync.KIND_CUSTOMER, id)
        return ok
    }

    // --- Equipment ---
    private suspend fun fetchEquipmentByStoreId(storeIdFilter: String): List<EquipmentDto>? {
        val c = client ?: return null
        val all = mutableListOf<EquipmentDto>()
        return try {
            for (page in 0 until FETCH_MAX_PAGES) {
                val from = (page * FETCH_PAGE_SIZE).toLong()
                val to = from + FETCH_PAGE_SIZE - 1
                val batch = c.postgrest.from("equipment").select {
                    filter { eq("store_id", storeIdFilter) }
                    order(column = "id", order = Order.ASCENDING)
                    range(from, to)
                }.decodeList<EquipmentDto>()
                all.addAll(batch)
                if (batch.size < FETCH_PAGE_SIZE) break
            }
            all
        } catch (e: Exception) {
            logError("SupabaseManager", "fetchEquipmentByStoreId failed for storeId=$storeIdFilter: ${e.message}", e)
            null
        }
    }

    suspend fun fetchEquipment(overrideStoreId: String? = null): List<Equipment>? {
        val target = overrideStoreId ?: currentStoreId ?: return null
        val normalized = normalizeStoreIdFromPhone(target)
        var dtos = fetchEquipmentByStoreId(target)
        if (dtos != null && dtos.isEmpty() && normalized.isNotBlank() && normalized != target) {
            dtos = fetchEquipmentByStoreId(normalized) ?: return null
        }
        logDebug("SupabaseManager", "fetchEquipment: storeId=$target returned ${dtos?.size ?: "null (lỗi/offline)"} items")
        return dtos?.map { it.toDomain() }
    }

    suspend fun insertEquipment(equipment: Equipment): Boolean {
        val dto = equipment.toDto().let { if (it.storeId.isNullOrBlank()) it.copy(storeId = currentStoreId) else it }
        val ok = upsertRemote("equipment", dto)
        if (!ok) PendingSync.enqueueUpsert(PendingSync.KIND_EQUIPMENT, dto.id, localFirstJson.encodeToString(dto))
        return ok
    }

    suspend fun updateEquipment(equipment: Equipment): Boolean = insertEquipment(equipment)

    suspend fun deleteEquipment(id: String): Boolean {
        val ok = deleteRemote("equipment", id)
        if (!ok) PendingSync.enqueueDelete(PendingSync.KIND_EQUIPMENT, id)
        return ok
    }

    // --- Rental Orders ---
    private suspend fun fetchRentalOrdersByStoreId(storeIdFilter: String): List<RentalOrderDto>? {
        val c = client ?: return null
        val all = mutableListOf<RentalOrderDto>()
        return try {
            for (page in 0 until FETCH_MAX_PAGES) {
                val from = (page * FETCH_PAGE_SIZE).toLong()
                val to = from + FETCH_PAGE_SIZE - 1
                val batch = c.postgrest.from("rental_orders").select {
                    filter { eq("store_id", storeIdFilter) }
                    order(column = "id", order = Order.ASCENDING)
                    range(from, to)
                }.decodeList<RentalOrderDto>()
                all.addAll(batch)
                if (batch.size < FETCH_PAGE_SIZE) break
            }
            all
        } catch (e: Exception) {
            logError("SupabaseManager", "fetchRentalOrdersByStoreId failed for storeId=$storeIdFilter: ${e.message}", e)
            null
        }
    }

    suspend fun fetchRentalOrders(overrideStoreId: String? = null): List<RentalOrder>? {
        val target = overrideStoreId ?: currentStoreId ?: return null
        val normalized = normalizeStoreIdFromPhone(target)
        var dtos = fetchRentalOrdersByStoreId(target)
        if (dtos != null && dtos.isEmpty() && normalized.isNotBlank() && normalized != target) {
            dtos = fetchRentalOrdersByStoreId(normalized) ?: return null
        }
        return dtos?.map { it.toDomain() }
    }

    suspend fun insertRentalOrder(order: RentalOrder): Boolean {
        val dto = order.toDto().let { if (it.storeId.isNullOrBlank()) it.copy(storeId = currentStoreId) else it }
        val ok = upsertRemote("rental_orders", dto)
        if (!ok) PendingSync.enqueueUpsert(PendingSync.KIND_ORDER, dto.id, localFirstJson.encodeToString(dto))
        return ok
    }

    suspend fun deleteRentalOrder(id: String): Boolean {
        val ok = deleteRemote("rental_orders", id)
        if (!ok) PendingSync.enqueueDelete(PendingSync.KIND_ORDER, id)
        return ok
    }

    suspend fun updateRentalOrderStatus(id: String, status: String): Boolean {
        val ok = updateOrderStatusRemote(id, status)
        if (!ok) PendingSync.enqueueStatus(id, status)
        return ok
    }

    suspend fun updateRentalOrderExtension(order: RentalOrder): Boolean = insertRentalOrder(order)

    /** Đẩy các thay đổi đang chờ lên cloud. Trả về số thay đổi còn lại (0 = đã đồng bộ hết). */
    suspend fun flushPending(): Int {
        if (client == null) return PendingSync.count()
        return PendingSync.flush { op ->
            when (op.kind) {
                PendingSync.KIND_CUSTOMER -> when (op.action) {
                    PendingSync.ACTION_DELETE -> deleteRemote("customers", op.id)
                    else -> op.payload?.let { upsertRemote("customers", localFirstJson.decodeFromString<CustomerDto>(it)) } ?: true
                }
                PendingSync.KIND_EQUIPMENT -> when (op.action) {
                    PendingSync.ACTION_DELETE -> deleteRemote("equipment", op.id)
                    else -> op.payload?.let { upsertRemote("equipment", localFirstJson.decodeFromString<EquipmentDto>(it)) } ?: true
                }
                PendingSync.KIND_ORDER -> when (op.action) {
                    PendingSync.ACTION_DELETE -> deleteRemote("rental_orders", op.id)
                    PendingSync.ACTION_STATUS -> op.payload?.let { updateOrderStatusRemote(op.id, it) } ?: true
                    else -> op.payload?.let { upsertRemote("rental_orders", localFirstJson.decodeFromString<RentalOrderDto>(it)) } ?: true
                }
                else -> true // loại không biết: bỏ qua để không kẹt hàng đợi
            }
        }
    }

    // --- Store Settings ---
    suspend fun fetchStoreSettings(): StoreSettingsDto? {
        val storeId = currentStoreId
        if (storeId.isNullOrBlank()) return null
        return try {
            val response = client?.postgrest
                ?.from("store_settings")
                ?.select {
                    filter { eq("store_id", storeId) }
                }
                ?.decodeList<StoreSettingsDto>()
                ?.firstOrNull()
            logDebug("SupabaseManager", "fetchStoreSettings: successfully fetched store settings for storeId=$storeId")
            response
        } catch (e: Exception) {
            logError("SupabaseManager", "Failed to fetch store settings from Supabase: ${e.message}", e)
            null
        }
    }

    suspend fun upsertStoreSettings(settings: StoreSettingsDto): Boolean {
        val supabaseClient = client ?: return false
        val finalSettings = if (settings.storeId.isNullOrBlank()) settings.copy(storeId = currentStoreId) else settings
        return try {
            supabaseClient.postgrest
                .from("store_settings")
                .upsert(finalSettings)
            logDebug("SupabaseManager", "upsertStoreSettings: successfully upserted store settings for storeId=${finalSettings.storeId}")
            true
        } catch (e: Exception) {
            logError("SupabaseManager", "Failed to upsert store settings on Supabase: ${e.message}", e)
            false
        }
    }

    suspend fun upsertStoreSettings(lessorInfo: LessorInfo, bankAccountInfo: BankAccountInfo): Boolean {
        val settingsToPush = StoreSettingsDto(
            id = "default_settings",
            lessor_company = lessorInfo.name,
            lessor_representative = lessorInfo.representative,
            lessor_address = lessorInfo.address,
            lessor_phone = lessorInfo.phone,
            bank_name = bankAccountInfo.bankName,
            bank_account_number = bankAccountInfo.accountNumber,
            bank_account_holder = bankAccountInfo.accountHolderName,
            storeId = currentStoreId
        )
        return upsertStoreSettings(settingsToPush)
    }

    suspend fun syncAllLocalData(
        staffAccounts: List<StaffAccountDto>,
        customers: List<Customer>,
        equipment: List<Equipment>,
        rentalOrders: List<RentalOrder>,
        lessorInfo: LessorInfo? = null,
        bankAccountInfo: BankAccountInfo? = null
    ): Result<SyncSummary> {
        return try {
            val supabaseClient = client ?: throw Exception("Supabase client chưa được khởi tạo")

            var staffCount = 0
            for (staff in staffAccounts) {
                try {
                    val storeIdToAttach = if (!staff.storeId.isNullOrBlank()) staff.storeId else currentStoreId
                    val validStaff = if (staff.id.isBlank()) staff.copy(id = randomUuid(), storeId = storeIdToAttach) else staff.copy(storeId = storeIdToAttach)
                    supabaseClient.postgrest
                        .from("staff_accounts")
                        .upsert(validStaff)
                    staffCount++
                } catch (e: Exception) {
                    logError("SupabaseManager", "Failed to sync staff ${staff.phone}: ${e.message}", e)
                }
            }

            var customerCount = 0
            for (cust in customers) {
                try {
                    val dto = cust.toDto()
                    val finalDto = if (dto.storeId.isNullOrBlank()) dto.copy(storeId = currentStoreId) else dto
                    if (!upsertRemote("customers", finalDto)) throw Exception("upsert customers thất bại")
                    customerCount++
                } catch (e: Exception) {
                    logError("SupabaseManager", "Failed to sync customer ${cust.id}: ${e.message}", e)
                }
            }

            var equipmentCount = 0
            for (eq in equipment) {
                try {
                    val dto = eq.toDto()
                    val finalDto = if (dto.storeId.isNullOrBlank()) dto.copy(storeId = currentStoreId) else dto
                    supabaseClient.postgrest
                        .from("equipment")
                        .upsert(finalDto)
                    equipmentCount++
                } catch (e: Exception) {
                    logError("SupabaseManager", "Failed to sync equipment ${eq.id}: ${e.message}", e)
                }
            }

            var orderCount = 0
            for (order in rentalOrders) {
                try {
                    val dto = order.toDto()
                    val finalDto = if (dto.storeId.isNullOrBlank()) dto.copy(storeId = currentStoreId) else dto
                    if (!upsertRemote("rental_orders", finalDto)) throw Exception("upsert rental_orders thất bại")
                    orderCount++
                } catch (e: Exception) {
                    logError("SupabaseManager", "Failed to sync order ${order.id}: ${e.message}", e)
                }
            }

            var storeSettingsSynced = false
            val storeSettingsToPush = StoreSettingsDto(
                id = "default_settings",
                lessor_company = lessorInfo?.name ?: defaultLessorInfo.name,
                lessor_representative = lessorInfo?.representative ?: defaultLessorInfo.representative,
                lessor_address = lessorInfo?.address ?: defaultLessorInfo.address,
                lessor_phone = lessorInfo?.phone ?: defaultLessorInfo.phone,
                bank_name = bankAccountInfo?.bankName ?: defaultBankAccountInfo.bankName,
                bank_account_number = bankAccountInfo?.accountNumber ?: defaultBankAccountInfo.accountNumber,
                bank_account_holder = bankAccountInfo?.accountHolderName ?: defaultBankAccountInfo.accountHolderName,
                storeId = currentStoreId
            )
            try {
                storeSettingsSynced = upsertStoreSettings(storeSettingsToPush)
                if (storeSettingsSynced) {
                    logDebug("SupabaseManager", "Successfully synced store settings to Supabase")
                } else {
                    logError("SupabaseManager", "Failed to sync store_settings: upsertStoreSettings returned false")
                }
            } catch (e: Exception) {
                logError("SupabaseManager", "Failed to sync store_settings: ${e.message}", e)
            }

            try {
                val fetchedSettings = fetchStoreSettings()
                if (fetchedSettings != null) {
                    logDebug("SupabaseManager", "Successfully fetched store settings during sync: $fetchedSettings")
                }
            } catch (e: Exception) {
                logError("SupabaseManager", "Failed to fetch store settings during sync: ${e.message}", e)
            }

            Result.success(SyncSummary(staffCount, customerCount, equipmentCount, orderCount, storeSettingsSynced))
        } catch (e: Exception) {
            logError("SupabaseManager", "syncAllLocalData failed: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun fetchAllStores(localAccounts: List<UserAccount> = emptyList()): List<RegisteredStoreInfo> {
        val resultList = mutableListOf<RegisteredStoreInfo>()
        val storeMap = mutableMapOf<String, RegisteredStoreInfo>()

        try {
            val remoteAccounts = client?.postgrest
                ?.from("staff_accounts")
                ?.select()
                ?.decodeList<StaffAccountDto>() ?: emptyList()

            val remoteSettings = client?.postgrest
                ?.from("store_settings")
                ?.select()
                ?.decodeList<StoreSettingsDto>() ?: emptyList()

            val settingsMap = remoteSettings.mapNotNull { s ->
                s.storeId?.let { it to s }
            }.toMap()

            val groupedAccounts = remoteAccounts.groupBy { dto ->
                if (!dto.storeId.isNullOrBlank()) normalizeStoreIdFromPhone(dto.storeId)
                else if (parseUserRole(dto.role) == UserRole.OWNER) normalizeStoreIdFromPhone(dto.phone)
                else ""
            }

            for ((storeId, accounts) in groupedAccounts) {
                if (storeId.isBlank()) continue
                val ownerAccount = accounts.find { parseUserRole(it.role) == UserRole.OWNER } ?: accounts.firstOrNull() ?: continue
                val settings = settingsMap[storeId]

                val storeName = settings?.lessor_company?.takeIf { it.isNotBlank() }
                    ?: settings?.lessor_representative?.takeIf { it.isNotBlank() }
                    ?: ownerAccount.full_name.takeIf { it.isNotBlank() }
                    ?: "Cửa hàng $storeId"

                val rawDate = ownerAccount.createdAt?.takeIf { it.isNotBlank() } ?: settings?.createdAt?.takeIf { it.isNotBlank() } ?: ""
                val formattedDate = formatRegistrationDate(rawDate)

                val storeInfo = RegisteredStoreInfo(
                    storeId = storeId,
                    storeName = storeName,
                    ownerName = ownerAccount.full_name,
                    ownerPhone = ownerAccount.phone,
                    ownerEmail = ownerAccount.email,
                    registrationDate = formattedDate
                )
                storeMap[storeId] = storeInfo
            }

            for (settings in remoteSettings) {
                val sId = settings.storeId ?: continue
                if (sId.isNotBlank() && !storeMap.containsKey(sId)) {
                    val rawDate = settings.createdAt ?: ""
                    storeMap[sId] = RegisteredStoreInfo(
                        storeId = sId,
                        storeName = settings.lessor_company.ifBlank { "Cửa hàng $sId" },
                        ownerName = settings.lessor_representative,
                        ownerPhone = settings.lessor_phone,
                        ownerEmail = "",
                        registrationDate = formatRegistrationDate(rawDate)
                    )
                }
            }
        } catch (e: Exception) {
            logError("SupabaseManager", "fetchAllStores remote fetch failed: ${e.message}", e)
        }

        for (acc in localAccounts) {
            val effStoreId = if (acc.storeId.isNotBlank()) normalizeStoreIdFromPhone(acc.storeId)
            else if (acc.role == UserRole.OWNER) normalizeStoreIdFromPhone(acc.phone)
            else ""

            if (effStoreId.isNotBlank() && !storeMap.containsKey(effStoreId)) {
                storeMap[effStoreId] = RegisteredStoreInfo(
                    storeId = effStoreId,
                    storeName = "Cửa hàng ${acc.fullName}",
                    ownerName = acc.fullName,
                    ownerPhone = acc.phone,
                    ownerEmail = acc.email,
                    registrationDate = "Hệ thống"
                )
            }
        }

        resultList.addAll(storeMap.values)
        logDebug("SupabaseManager", "fetchAllStores: found ${resultList.size} stores")
        return resultList
    }

    private fun formatRegistrationDate(rawDate: String): String {
        if (rawDate.isBlank()) return "Hệ thống"
        return try {
            if (rawDate.contains("T")) {
                val datePart = rawDate.split("T")[0]
                val parts = datePart.split("-")
                if (parts.size == 3) "${parts[2]}/${parts[1]}/${parts[0]}" else datePart
            } else rawDate
        } catch (_: Exception) {
            rawDate
        }
    }

    suspend fun purgeStoreData(storeId: String, ownerPhone: String? = null): Boolean {
        val cleanPhone = ownerPhone?.replace(" ", "") ?: if (storeId.startsWith("SHOP_")) storeId.removePrefix("SHOP_") else null
        if (storeId == "SHOP_0901992349" || cleanPhone == "0901992349" || cleanPhone?.endsWith("0901992349") == true) {
            logError("SupabaseManager", "purgeStoreData blocked: Cannot purge Master Admin store!")
            return false
        }
        val supabaseClient = client ?: return false
        val normalizedId = normalizeStoreIdFromPhone(storeId)
        val altId = if (normalizedId.startsWith("SHOP_0")) "SHOP_" + normalizedId.removePrefix("SHOP_0") else normalizedId
        val targetIds = listOf(storeId, normalizedId, altId).filter { it.isNotBlank() }.distinct()
        return try {
            logDebug("SupabaseManager", "purgeStoreData: purging storeIds=$targetIds, ownerPhone=$ownerPhone")
            for (sId in targetIds) {
                supabaseClient.postgrest.from("store_settings").delete { filter { eq("store_id", sId) } }
                supabaseClient.postgrest.from("staff_accounts").delete { filter { eq("store_id", sId) } }
                supabaseClient.postgrest.from("customers").delete { filter { eq("store_id", sId) } }
                supabaseClient.postgrest.from("equipment").delete { filter { eq("store_id", sId) } }
                supabaseClient.postgrest.from("rental_orders").delete { filter { eq("store_id", sId) } }
            }

            val cleanPhone = ownerPhone?.replace(" ", "") ?: if (storeId.startsWith("SHOP_")) storeId.removePrefix("SHOP_") else null
            if (!cleanPhone.isNullOrBlank()) {
                val fullPhoneWithZero = if (!cleanPhone.startsWith("0")) "0$cleanPhone" else cleanPhone
                val rawPhoneWithoutZero = cleanPhone.removePrefix("0")
                try {
                    supabaseClient.postgrest.from("staff_accounts").delete { filter { eq("phone", fullPhoneWithZero) } }
                    supabaseClient.postgrest.from("staff_accounts").delete { filter { eq("phone", rawPhoneWithoutZero) } }
                } catch (e: Exception) {
                    logError("SupabaseManager", "purgeStoreData phone delete warning: ${e.message}")
                }
            }
            logDebug("SupabaseManager", "purgeStoreData: successfully purged storeId=$storeId")
            true
        } catch (e: Exception) {
            logError("SupabaseManager", "purgeStoreData failed for storeId=$storeId: ${e.message}", e)
            false
        }
    }

    suspend fun resetStoreOwnerPassword(phone: String, newPassword: String): Boolean {
        val supabaseClient = client ?: return false
        val cleanPhone = phone.replace(" ", "")
        val fullPhoneWithZero = if (!cleanPhone.startsWith("0")) "0$cleanPhone" else cleanPhone
        val rawPhoneWithoutZero = cleanPhone.removePrefix("0")
        return try {
            supabaseClient.postgrest.from("staff_accounts").update(
                mapOf("password" to newPassword)
            ) { filter { eq("phone", fullPhoneWithZero) } }

            supabaseClient.postgrest.from("staff_accounts").update(
                mapOf("password" to newPassword)
            ) { filter { eq("phone", rawPhoneWithoutZero) } }

            logDebug("SupabaseManager", "resetStoreOwnerPassword: password reset for phone=$phone")
            true
        } catch (e: Exception) {
            logError("SupabaseManager", "resetStoreOwnerPassword failed for phone=$phone: ${e.message}", e)
            false
        }
    }
}
