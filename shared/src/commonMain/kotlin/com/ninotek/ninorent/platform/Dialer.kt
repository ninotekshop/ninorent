package com.ninotek.ninorent.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler

/** Trả về hàm mở trình quay số của máy với số điện thoại cho trước (Android và iOS đều xử lý "tel:"). */
@Composable
fun rememberPhoneDialer(onError: () -> Unit = {}): (String) -> Unit {
    val uriHandler = LocalUriHandler.current
    return remember(uriHandler) {
        { phone: String ->
            val number = phone.filter { it.isDigit() || it == '+' }
            if (number.isNotEmpty()) {
                try {
                    uriHandler.openUri("tel:$number")
                } catch (e: Exception) {
                    onError()
                }
            }
        }
    }
}
