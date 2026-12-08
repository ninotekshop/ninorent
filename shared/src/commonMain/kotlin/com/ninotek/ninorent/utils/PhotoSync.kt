package com.ninotek.ninorent.utils

import com.ninotek.ninorent.model.Customer
import com.ninotek.ninorent.model.RentalOrder
import com.ninotek.ninorent.platform.PlatformContext
import com.ninotek.ninorent.platform.Prefs
import com.ninotek.ninorent.platform.appContext
import com.ninotek.ninorent.platform.localPhotoUri
import com.ninotek.ninorent.platform.logError
import com.ninotek.ninorent.platform.openPrefs
import com.ninotek.ninorent.platform.readUriBytes
import com.ninotek.ninorent.platform.savePhotoFile
import io.github.jan.supabase.storage.storage
import kotlinx.serialization.json.Json

/**
 * Đồng bộ ảnh CCCD qua Supabase Storage.
 *
 * - Trên máy: ảnh là file trong bộ nhớ riêng của app, model giữ URI `file:...`.
 * - Trên cloud: cột `id_card_*_photo_uri` (và `contract_json`) chỉ lưu tham chiếu `sb:<store_id>/<tên file>`.
 *   Tên file giống hệt tên file trên máy nên máy gốc không cần tải lại.
 * - Cài lại app: gặp tham chiếu `sb:` thì tải file về và đổi sang URI cục bộ.
 */
object PhotoSync {
    const val BUCKET = "id-cards"
    const val REF_PREFIX = "sb:"
    private const val UPLOADED_KEY = "uploaded_photos_v1"

    private var ctx: PlatformContext? = null
    private var prefs: Prefs? = null
    private val json = Json { ignoreUnknownKeys = true }

    fun init(context: PlatformContext) {
        val app = context.appContext()
        ctx = app
        prefs = app.openPrefs("ninorent_prefs")
    }

    fun isRef(uri: String?): Boolean = uri != null && uri.startsWith(REF_PREFIX)

    private fun uploadedNames(): MutableSet<String> =
        (prefs?.getString(UPLOADED_KEY, null) ?: "").split('\n').filter { it.isNotBlank() }.toMutableSet()

    private fun markUploaded(name: String) {
        val p = prefs ?: return
        val set = uploadedNames()
        if (set.add(name)) p.edit().putString(UPLOADED_KEY, set.joinToString("\n")).apply()
    }

    /** Tên file dùng trên Storage (và để cache trên máy). */
    private fun fileNameOf(uri: String): String {
        val last = uri.substringBefore('?').substringAfterLast('/')
        return if (uri.startsWith("content:") || last.isBlank() || !last.contains('.')) {
            "photo_${uri.hashCode().toUInt()}.jpg"
        } else {
            last
        }
    }

    // ---------------------------------------------------------------- Lên cloud

    /**
     * Trả về giá trị để ghi lên cloud: URI cục bộ được tải lên Storage rồi đổi thành `sb:` ref.
     * Ném exception nếu tải lên lỗi (offline...) để bản ghi được đưa vào hàng đợi và thử lại sau.
     * File không đọc được (đã mất) thì giữ nguyên giá trị.
     */
    suspend fun toCloudRef(uri: String?, storeId: String): String? {
        if (uri.isNullOrBlank() || isRef(uri) || uri.startsWith("http")) return uri
        val context = ctx ?: return uri
        val name = fileNameOf(uri)
        val path = "$storeId/$name"
        if (name in uploadedNames()) return REF_PREFIX + path
        val bytes = readUriBytes(context, uri)
        if (bytes == null || bytes.isEmpty()) return uri
        val client = SupabaseManager.client ?: throw IllegalStateException("Supabase client chưa sẵn sàng")
        client.storage.from(BUCKET).upload(path, bytes, upsert = true)
        markUploaded(name)
        return REF_PREFIX + path
    }

    suspend fun prepare(dto: CustomerDto): CustomerDto {
        val store = dto.storeId?.takeIf { it.isNotBlank() } ?: SupabaseManager.currentStoreId ?: return dto
        return dto.copy(
            id_card_front_photo_uri = toCloudRef(dto.id_card_front_photo_uri, store),
            id_card_back_photo_uri = toCloudRef(dto.id_card_back_photo_uri, store)
        )
    }

    suspend fun prepare(dto: RentalOrderDto): RentalOrderDto {
        val store = dto.storeId?.takeIf { it.isNotBlank() } ?: SupabaseManager.currentStoreId ?: return dto
        val contract = try {
            json.decodeFromString<RentalOrderContractJson>(dto.contract_json)
        } catch (e: Exception) {
            return dto
        }
        if (contract.id_card_front_photo_uri.isNullOrBlank() && contract.id_card_back_photo_uri.isNullOrBlank() &&
            contract.portrait_photo_uri.isNullOrBlank() && contract.equipment_photo_uri.isNullOrBlank()) return dto
        val updated = contract.copy(
            id_card_front_photo_uri = toCloudRef(contract.id_card_front_photo_uri, store),
            id_card_back_photo_uri = toCloudRef(contract.id_card_back_photo_uri, store),
            portrait_photo_uri = toCloudRef(contract.portrait_photo_uri, store),
            equipment_photo_uri = toCloudRef(contract.equipment_photo_uri, store)
        )
        return dto.copy(contract_json = json.encodeToString(updated))
    }

    // ---------------------------------------------------------------- Về máy

    /** Đổi tham chiếu `sb:` thành URI cục bộ (tải về nếu máy chưa có). Lỗi thì giữ nguyên tham chiếu. */
    suspend fun toLocalUri(ref: String?): String? {
        if (ref == null || !isRef(ref)) return ref
        val context = ctx ?: return ref
        val path = ref.removePrefix(REF_PREFIX)
        val name = path.substringAfterLast('/')
        localPhotoUri(context, name)?.let {
            markUploaded(name)
            return it
        }
        return try {
            val client = SupabaseManager.client ?: return ref
            val bytes = client.storage.from(BUCKET).downloadAuthenticated(path)
            val saved = savePhotoFile(context, name, bytes)
            if (saved != null) markUploaded(name)
            saved ?: ref
        } catch (e: Exception) {
            logError("PhotoSync", "Không tải được ảnh $path: ${e.message}", e)
            ref
        }
    }

    /** Các khách có ảnh `sb:` chưa về máy → bản đã đổi sang URI cục bộ (chỉ gồm bản ghi có thay đổi), theo id. */
    suspend fun resolveCustomers(list: List<Customer>): Map<String, Customer> {
        val out = HashMap<String, Customer>()
        for (c in list) {
            if (!isRef(c.idCardFrontPhotoUri) && !isRef(c.idCardBackPhotoUri)) continue
            val front = toLocalUri(c.idCardFrontPhotoUri)
            val back = toLocalUri(c.idCardBackPhotoUri)
            if (front != c.idCardFrontPhotoUri || back != c.idCardBackPhotoUri) {
                out[c.id] = c.copy(idCardFrontPhotoUri = front, idCardBackPhotoUri = back)
            }
        }
        return out
    }

    suspend fun resolveOrders(list: List<RentalOrder>): Map<String, RentalOrder> {
        val out = HashMap<String, RentalOrder>()
        for (o in list) {
            if (!isRef(o.idCardFrontPhotoUri) && !isRef(o.idCardBackPhotoUri) && !isRef(o.portraitPhotoUri) && !isRef(o.equipmentPhotoUri)) continue
            val front = toLocalUri(o.idCardFrontPhotoUri)
            val back = toLocalUri(o.idCardBackPhotoUri)
            val portrait = toLocalUri(o.portraitPhotoUri)
            val equip = toLocalUri(o.equipmentPhotoUri)
            if (front != o.idCardFrontPhotoUri || back != o.idCardBackPhotoUri || portrait != o.portraitPhotoUri || equip != o.equipmentPhotoUri) {
                out[o.id] = o.copy(idCardFrontPhotoUri = front, idCardBackPhotoUri = back, portraitPhotoUri = portrait, equipmentPhotoUri = equip)
            }
        }
        return out
    }

    /** Áp kết quả vào danh sách hiện tại; chỉ thay trường vẫn còn là tham chiếu `sb:` (không đè thay đổi của người dùng). */
    fun applyCustomers(current: List<Customer>, resolved: Map<String, Customer>): List<Customer> =
        if (resolved.isEmpty()) current else current.map { cur ->
            val r = resolved[cur.id] ?: return@map cur
            cur.copy(
                idCardFrontPhotoUri = if (isRef(cur.idCardFrontPhotoUri)) r.idCardFrontPhotoUri else cur.idCardFrontPhotoUri,
                idCardBackPhotoUri = if (isRef(cur.idCardBackPhotoUri)) r.idCardBackPhotoUri else cur.idCardBackPhotoUri
            )
        }

    fun applyOrders(current: List<RentalOrder>, resolved: Map<String, RentalOrder>): List<RentalOrder> =
        if (resolved.isEmpty()) current else current.map { cur ->
            val r = resolved[cur.id] ?: return@map cur
            cur.copy(
                idCardFrontPhotoUri = if (isRef(cur.idCardFrontPhotoUri)) r.idCardFrontPhotoUri else cur.idCardFrontPhotoUri,
                idCardBackPhotoUri = if (isRef(cur.idCardBackPhotoUri)) r.idCardBackPhotoUri else cur.idCardBackPhotoUri,
                portraitPhotoUri = if (isRef(cur.portraitPhotoUri)) r.portraitPhotoUri else cur.portraitPhotoUri,
                equipmentPhotoUri = if (isRef(cur.equipmentPhotoUri)) r.equipmentPhotoUri else cur.equipmentPhotoUri
            )
        }
}
