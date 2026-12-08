package com.ninotek.ninorent.utils

import com.ninotek.ninorent.model.RentalOrder
import com.ninotek.ninorent.platform.PlatformContext
import com.ninotek.ninorent.platform.Prefs
import com.ninotek.ninorent.platform.currentTimeMillis
import com.ninotek.ninorent.platform.openPrefs

/** Gửi thông báo đẩy cho các đơn thuê quá hạn; mỗi đơn chỉ báo 1 lần mỗi ngày (không báo lặp khi mở app nhiều lần). */
object OverdueNotifier {
    const val PREFS_NAME = "ninorent_prefs"
    const val KEY_STORE_ID = "overdue_store_id"
    private const val KEY_NOTIFIED = "overdue_notified"
    private const val MAX_INDIVIDUAL = 3
    private const val SUMMARY_ID = 1999

    fun isOverdue(order: RentalOrder, now: Long): Boolean =
        order.status == "Quá hạn" || isOrderOverdue24h(order, now)

    /** Trả về số đơn quá hạn mới được báo. */
    fun notifyIfNeeded(context: PlatformContext, prefs: Prefs, orders: List<RentalOrder>): Int {
        val now = currentTimeMillis()
        val today = (now + 7 * 3_600_000L) / 86_400_000L // ngày theo giờ Việt Nam
        val overdue = orders.filter { isOverdue(it, now) }

        val old = prefs.getString(KEY_NOTIFIED, "").orEmpty().split(",").filter { it.isNotBlank() }
        // Chỉ giữ các khoá của hôm nay và còn quá hạn
        val overdueKeys = overdue.map { "${it.id}|$today" }.toSet()
        val alreadyToday = old.filter { it.endsWith("|$today") }.toSet()
        val fresh = overdue.filter { "${it.id}|$today" !in alreadyToday }

        if (fresh.isNotEmpty()) {
            if (fresh.size <= MAX_INDIVIDUAL) {
                fresh.forEach { order ->
                    NotificationHelper.sendOverdueNotification(
                        context = context,
                        title = "Đơn thuê quá hạn: ${order.id}",
                        message = "${order.equipmentName} - ${order.customerName} (${order.lesseePhone}) đã quá hạn trả. Hãy liên hệ khách!",
                        notificationId = 2000 + (order.id.hashCode() and 0x3FF)
                    )
                }
            } else {
                NotificationHelper.sendOverdueNotification(
                    context = context,
                    title = "Có ${overdue.size} đơn thuê quá hạn",
                    message = fresh.joinToString(", ") { it.id },
                    notificationId = SUMMARY_ID
                )
            }
        }
        prefs.edit().putString(KEY_NOTIFIED, (alreadyToday + overdueKeys).joinToString(",")).apply()
        return fresh.size
    }

    /** Dùng cho tác vụ nền: tự nạp đơn của cửa hàng đã lưu trên máy. */
    fun runInBackground(context: PlatformContext): Int {
        val prefs = context.openPrefs(PREFS_NAME)
        val storeId = prefs.getString(KEY_STORE_ID, null)?.takeIf { it.isNotBlank() } ?: return 0
        val orders = LocalDataStore.loadOrders(prefs, storeId) ?: return 0
        return notifyIfNeeded(context, prefs, orders)
    }
}
