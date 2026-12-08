package com.ninotek.ninorent.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ninotek.ninorent.utils.PhotoSync

/** Hiển thị ảnh; nếu là tham chiếu cloud `sb:` thì tự tải về máy trước, tránh ảnh bị vỡ/trống. */
@Composable
fun PhotoImage(
    model: String?,
    contentDescription: String?,
    contentScale: ContentScale,
    modifier: Modifier = Modifier
) {
    val resolved by produceState<String?>(
        initialValue = model?.takeUnless { PhotoSync.isRef(it) },
        model
    ) {
        value = if (PhotoSync.isRef(model)) PhotoSync.toLocalUri(model)?.takeUnless { PhotoSync.isRef(it) } else model
    }
    if (resolved.isNullOrBlank()) {
        Box(modifier.background(Color(0xFFEEEEEE)), contentAlignment = Alignment.Center) {
            Text(if (model.isNullOrBlank()) "Không có ảnh" else "Đang tải ảnh…", fontSize = 11.sp, color = Color.Gray)
        }
    } else {
        AsyncImage(model = resolved, contentDescription = contentDescription, contentScale = contentScale, modifier = modifier)
    }
}
