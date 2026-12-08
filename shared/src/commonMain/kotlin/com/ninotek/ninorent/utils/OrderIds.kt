package com.ninotek.ninorent.utils

import com.ninotek.ninorent.model.RentalOrder

/** Mã đơn kế tiếp: số lớn nhất hiện có + 1 (vd. #DH0032), tránh trùng mã làm ghi đè đơn cũ. */
fun nextOrderId(orders: List<RentalOrder>): String {
    val max = orders.maxOfOrNull { o -> o.id.filter { it.isDigit() }.toIntOrNull() ?: 0 } ?: 0
    return "#DH" + (max + 1).toString().padStart(4, '0')
}
