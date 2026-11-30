package com.ninotek.ninorent.utils

import com.ninotek.ninorent.model.Customer
import com.ninotek.ninorent.model.Equipment
import com.ninotek.ninorent.model.RentalOrder
import com.ninotek.ninorent.platform.Prefs
import com.ninotek.ninorent.platform.logError
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Local-first: dữ liệu luôn được lưu trên máy trước, Supabase chỉ là bản sao đồng bộ.
 *  - [LocalDataStore]: lưu/đọc danh sách thiết bị, khách hàng, đơn thuê theo từng cửa hàng.
 *  - [PendingSync]: hàng đợi các thay đổi chưa đẩy lên được cloud (đang offline / project bị pause).
 *  - [mergeLocalFirst]: gộp dữ liệu cloud vào dữ liệu máy, không bao giờ xóa dữ liệu máy chỉ vì cloud rỗng.
 */
internal val localFirstJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    // Bắt buộc: các DTO có id mặc định = randomUuid(), nếu không encode thì khi đọc lại sẽ bị sinh id mới.
    encodeDefaults = true
}

// ---------------------------------------------------------------------------------------------
// Hàng đợi đồng bộ
// ---------------------------------------------------------------------------------------------

@Serializable
data class PendingOp(
    val seq: Long,
    val kind: String,
    val action: String,
    val id: String,
    /** upsert: JSON của DTO; status: trạng thái mới; delete: null. */
    val payload: String? = null
)

object PendingSync {
    const val KIND_CUSTOMER = "customer"
    const val KIND_EQUIPMENT = "equipment"
    const val KIND_ORDER = "order"

    const val ACTION_UPSERT = "upsert"
    const val ACTION_DELETE = "delete"
    const val ACTION_STATUS = "status"

    private const val PREF_KEY = "pending_sync_ops_v1"
    private const val MAX_OPS = 2000

    private val lock = Mutex()
    private val flushLock = Mutex()
    private var prefs: Prefs? = null
    private var memoryOps: List<PendingOp> = emptyList()

    /** Gọi một lần khi app khởi động (cần để lưu hàng đợi xuống máy). */
    fun init(prefs: Prefs) {
        this.prefs = prefs
        SyncedIds.init(prefs)
    }

    private fun readOps(): List<PendingOp> {
        val p = prefs ?: return memoryOps
        val raw = p.getString(PREF_KEY, null) ?: return emptyList()
        return try {
            localFirstJson.decodeFromString(ListSerializer(PendingOp.serializer()), raw)
        } catch (e: Exception) {
            logError("PendingSync", "Không đọc được hàng đợi đồng bộ: ${e.message}", e)
            emptyList()
        }
    }

    private fun writeOps(ops: List<PendingOp>) {
        val p = prefs
        if (p == null) {
            memoryOps = ops
            return
        }
        try {
            p.edit().putString(PREF_KEY, localFirstJson.encodeToString(ListSerializer(PendingOp.serializer()), ops)).apply()
        } catch (e: Exception) {
            logError("PendingSync", "Không ghi được hàng đợi đồng bộ: ${e.message}", e)
        }
    }

    private fun append(ops: List<PendingOp>, kind: String, action: String, id: String, payload: String?): List<PendingOp> {
        val nextSeq = (ops.maxOfOrNull { it.seq } ?: 0L) + 1L
        return (ops + PendingOp(nextSeq, kind, action, id, payload)).takeLast(MAX_OPS)
    }

    suspend fun enqueueUpsert(kind: String, id: String, payloadJson: String) = lock.withLock {
        val kept = readOps().filterNot { it.kind == kind && it.id == id && it.action == ACTION_UPSERT }
        writeOps(append(kept, kind, ACTION_UPSERT, id, payloadJson))
    }

    suspend fun enqueueDelete(kind: String, id: String) = lock.withLock {
        // Xóa thì các thay đổi cũ của cùng bản ghi không còn ý nghĩa.
        val kept = readOps().filterNot { it.kind == kind && it.id == id }
        writeOps(append(kept, kind, ACTION_DELETE, id, null))
    }

    suspend fun enqueueStatus(id: String, status: String) = lock.withLock {
        val kept = readOps().filterNot { it.kind == KIND_ORDER && it.id == id && it.action == ACTION_STATUS }
        writeOps(append(kept, KIND_ORDER, ACTION_STATUS, id, status))
    }

    suspend fun count(): Int = lock.withLock { readOps().size }

    /** (id đang chờ upsert, id đang chờ xóa) của một loại bản ghi. */
    suspend fun pendingIds(kind: String): Pair<Set<String>, Set<String>> = lock.withLock {
        val ops = readOps().filter { it.kind == kind }
        val upserts = ops.filter { it.action != ACTION_DELETE }.map { it.id }.toSet()
        val deletes = ops.filter { it.action == ACTION_DELETE }.map { it.id }.toSet()
        upserts to deletes
    }

    /**
     * Thử đẩy lần lượt các thay đổi đang chờ. Dừng ngay ở thay đổi đầu tiên thất bại (thường là do mất mạng)
     * để giữ đúng thứ tự. Trả về số thay đổi còn lại.
     */
    suspend fun flush(execute: suspend (PendingOp) -> Boolean): Int {
        if (!flushLock.tryLock()) return count()
        try {
            val snapshot = lock.withLock { readOps() }
            val done = mutableSetOf<Long>()
            for (op in snapshot) {
                val ok = try { execute(op) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false }
                if (!ok) break
                done.add(op.seq)
            }
            return lock.withLock {
                val remaining = readOps().filterNot { it.seq in done }
                if (done.isNotEmpty()) writeOps(remaining)
                remaining.size
            }
        } finally {
            flushLock.unlock()
        }
    }

    /** Chỉ dùng cho test. */
    suspend fun clearAll() = lock.withLock { writeOps(emptyList()) }
}

/**
 * Ghi nhớ các id đã từng đồng bộ thành công với cloud. Nhờ vậy khi một bản ghi có trên máy, từng đồng bộ,
 * nhưng cloud không còn nữa thì biết là nó đã bị xóa ở thiết bị khác (không đẩy lại lên cloud).
 */
object SyncedIds {
    private val lock = Mutex()
    private var prefs: Prefs? = null
    private val memory = mutableMapOf<String, Set<String>>()

    fun init(prefs: Prefs) {
        this.prefs = prefs
    }

    private fun key(kind: String) = "synced_ids_v1_$kind"

    private fun read(kind: String): Set<String> {
        val p = prefs ?: return memory[kind] ?: emptySet()
        val raw = p.getString(key(kind), null) ?: return emptySet()
        return try {
            localFirstJson.decodeFromString(ListSerializer(String.serializer()), raw).toSet()
        } catch (e: Exception) {
            logError("SyncedIds", "Không đọc được danh sách id đã đồng bộ: ${e.message}", e)
            emptySet()
        }
    }

    private fun write(kind: String, ids: Set<String>) {
        val p = prefs
        if (p == null) {
            memory[kind] = ids
            return
        }
        try {
            p.edit().putString(key(kind), localFirstJson.encodeToString(ListSerializer(String.serializer()), ids.toList())).apply()
        } catch (e: Exception) {
            logError("SyncedIds", "Không ghi được danh sách id đã đồng bộ: ${e.message}", e)
        }
    }

    suspend fun get(kind: String): Set<String> = lock.withLock { read(kind) }

    suspend fun mark(kind: String, id: String) = lock.withLock {
        val current = read(kind)
        if (id !in current) write(kind, current + id)
    }

    suspend fun unmark(kind: String, id: String) = lock.withLock {
        val current = read(kind)
        if (id in current) write(kind, current - id)
    }

    suspend fun replace(kind: String, ids: Set<String>) = lock.withLock { write(kind, ids) }
}

// ---------------------------------------------------------------------------------------------
// Lưu dữ liệu trên máy
// ---------------------------------------------------------------------------------------------

/** Thiết bị lưu cục bộ (Equipment có ImageVector nên không serialize trực tiếp được). */
@Serializable
data class LocalEquipment(
    val id: String,
    val name: String,
    val category: String,
    val categorySubtitle: String = "",
    val pricePerDay: String = "",
    val status: String = "Sẵn sàng",
    val serialNumber: String = "",
    val storeId: String = ""
)

fun Equipment.toLocal() = LocalEquipment(id, name, category, categorySubtitle, pricePerDay, status, serialNumber, storeId)

fun LocalEquipment.toEquipment() = Equipment(
    id = id,
    name = name,
    category = category,
    categorySubtitle = categorySubtitle,
    pricePerDay = pricePerDay,
    status = status,
    icon = getIconForCategory(category),
    serialNumber = serialNumber,
    storeId = storeId
)

object LocalDataStore {
    private fun key(kind: String, storeId: String) = "local_data_v1_${kind}_$storeId"

    private fun <T> load(prefs: Prefs, key: String, serializer: KSerializer<T>): List<T>? {
        val raw = prefs.getString(key, null) ?: return null
        return try {
            localFirstJson.decodeFromString(ListSerializer(serializer), raw)
        } catch (e: Exception) {
            logError("LocalDataStore", "Không đọc được $key: ${e.message}", e)
            null
        }
    }

    private fun <T> save(prefs: Prefs, key: String, serializer: KSerializer<T>, list: List<T>) {
        try {
            prefs.edit().putString(key, localFirstJson.encodeToString(ListSerializer(serializer), list)).apply()
        } catch (e: Exception) {
            logError("LocalDataStore", "Không ghi được $key: ${e.message}", e)
        }
    }

    fun loadCustomers(prefs: Prefs, storeId: String): List<Customer>? =
        load(prefs, key("customers", storeId), Customer.serializer())

    fun saveCustomers(prefs: Prefs, storeId: String, list: List<Customer>) =
        save(prefs, key("customers", storeId), Customer.serializer(), list)

    fun loadEquipment(prefs: Prefs, storeId: String): List<Equipment>? =
        load(prefs, key("equipment", storeId), LocalEquipment.serializer())?.map { it.toEquipment() }

    fun saveEquipment(prefs: Prefs, storeId: String, list: List<Equipment>) =
        save(prefs, key("equipment", storeId), LocalEquipment.serializer(), list.map { it.toLocal() })

    fun loadOrders(prefs: Prefs, storeId: String): List<RentalOrder>? =
        load(prefs, key("orders", storeId), RentalOrder.serializer())

    fun saveOrders(prefs: Prefs, storeId: String, list: List<RentalOrder>) =
        save(prefs, key("orders", storeId), RentalOrder.serializer(), list)

    fun clear(prefs: Prefs, storeId: String) {
        prefs.edit()
            .remove(key("customers", storeId))
            .remove(key("equipment", storeId))
            .remove(key("orders", storeId))
            .apply()
    }
}

// ---------------------------------------------------------------------------------------------
// Gộp dữ liệu cloud vào dữ liệu máy
// ---------------------------------------------------------------------------------------------

data class MergeResult<T>(
    /** Danh sách cuối cùng để hiển thị và lưu xuống máy. */
    val merged: List<T>,
    /** Bản ghi chỉ có trên máy, cloud chưa có: cần đẩy lên cloud. */
    val toPush: List<T>
)

/**
 * Quy tắc local-first:
 *  - [remote] == null (không kết nối được cloud): giữ nguyên dữ liệu máy.
 *  - Bản ghi đang chờ xóa trên cloud: bỏ.
 *  - Bản ghi đang chờ đẩy lên (thay đổi offline): giữ bản trên máy, không để cloud ghi đè.
 *  - Bản ghi khác có trên cả hai: lấy bản cloud (có thể do thiết bị khác sửa).
 *  - Bản ghi chỉ có trên máy: nếu từng đồng bộ ([syncedIds]) mà cloud không còn thì coi là đã bị xóa ở thiết bị khác và bỏ;
 *    nếu chưa từng đồng bộ thì giữ lại và đẩy lên cloud. Cloud rỗng KHÔNG làm mất bản ghi chưa từng đồng bộ.
 *  - Bản ghi chỉ có trên cloud: thêm vào.
 */
fun <T> mergeLocalFirst(
    local: List<T>,
    remote: List<T>?,
    pendingUpsertIds: Set<String>,
    pendingDeleteIds: Set<String>,
    syncedIds: Set<String> = emptySet(),
    idOf: (T) -> String
): MergeResult<T> {
    if (remote == null) return MergeResult(local.filterNot { idOf(it) in pendingDeleteIds }, emptyList())

    val localById = local.associateBy(idOf)
    val result = LinkedHashMap<String, T>()
    for (r in remote) {
        val id = idOf(r)
        if (id in pendingDeleteIds) continue
        result[id] = if (id in pendingUpsertIds) (localById[id] ?: r) else r
    }
    val toPush = mutableListOf<T>()
    for (l in local) {
        val id = idOf(l)
        if (id in pendingDeleteIds || result.containsKey(id)) continue
        // Đã từng đồng bộ, không có thay đổi đang chờ, mà cloud không còn: đã bị xóa ở thiết bị khác.
        if (id in syncedIds && id !in pendingUpsertIds) continue
        result[id] = l
        if (id !in pendingUpsertIds) toPush.add(l)
    }
    return MergeResult(result.values.toList(), toPush)
}
