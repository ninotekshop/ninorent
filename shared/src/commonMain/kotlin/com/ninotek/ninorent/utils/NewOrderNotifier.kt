package com.ninotek.ninorent.utils

import com.ninotek.ninorent.platform.PlatformContext
import com.ninotek.ninorent.platform.Prefs

/**
 * Báo cho chủ shop khi nhân viên (máy khác) tạo đơn thuê mới.
 * So sánh danh sách đơn trên cloud với tập id "đã biết"; lần chạy đầu chỉ ghi nhận, không báo.
 */
object NewOrderNotifier {
    const val KEY_NOTIFY_ENABLED = "notify_new_orders_enabled"
    private const val MAX_INDIVIDUAL = 3
    private const val SUMMARY_ID = 2998

    private fun knownKey(storeId: String) = "known_order_ids_$storeId"

    private fun readKnown(prefs: Prefs, storeId: String): Set<String>? =
        prefs.getString(knownKey(storeId), null)?.split(",")?.filter { it.isNotBlank() }?.toSet()

    /** Đơn do chính máy này tạo: đánh dấu đã biết để không tự báo cho mình. */
    fun markKnown(prefs: Prefs, storeId: String, orderId: String) {
        if (storeId.isBlank()) return
        val known = readKnown(prefs, storeId) ?: return // chưa khởi tạo: lần chạy đầu sẽ ghi nhận
        prefs.edit().putString(knownKey(storeId), (known + orderId).joinToString(",")).apply()
    }

    /** Trả về số đơn mới đã báo, hoặc -1 nếu không lấy được dữ liệu cloud. */
    suspend fun check(context: PlatformContext, prefs: Prefs, storeId: String): Int {
        if (storeId.isBlank() || !prefs.getBoolean(KEY_NOTIFY_ENABLED, false)) return 0
        val remote = SupabaseManager.fetchRentalOrders(storeId) ?: return -1
        val known = readKnown(prefs, storeId)
        val fresh = if (known == null) emptyList() else remote.filter { it.id !in known }

        if (fresh.isNotEmpty()) {
            if (fresh.size <= MAX_INDIVIDUAL) {
                fresh.forEach { order ->
                    NotificationHelper.sendOverdueNotification(
                        context = context,
                        title = "Đơn thuê mới: ${order.id}",
                        message = "${order.equipmentName} - ${order.customerName} (${order.price}) vừa được tạo.",
                        notificationId = 3000 + (order.id.hashCode() and 0x3FF)
                    )
                }
            } else {
                NotificationHelper.sendOverdueNotification(
                    context = context,
                    title = "Có ${fresh.size} đơn thuê mới",
                    message = fresh.joinToString(", ") { it.id },
                    notificationId = SUMMARY_ID
                )
            }
        }
        prefs.edit().putString(knownKey(storeId), ((known ?: emptySet()) + remote.map { it.id }).joinToString(",")).apply()
        return fresh.size
    }
}
