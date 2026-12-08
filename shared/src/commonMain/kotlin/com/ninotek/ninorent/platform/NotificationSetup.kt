package com.ninotek.ninorent.platform

import androidx.compose.runtime.Composable

/** Xin quyền hiển thị thông báo (Android 13+). iOS: không làm gì. */
@Composable
expect fun RequestNotificationPermission()

/** Lên lịch kiểm tra đơn quá hạn định kỳ ở chế độ nền, kể cả khi app đã đóng (Android). */
expect fun scheduleOverdueChecks(context: PlatformContext)
