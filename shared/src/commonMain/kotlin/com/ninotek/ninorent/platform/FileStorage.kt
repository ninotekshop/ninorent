package com.ninotek.ninorent.platform

/** Đọc toàn bộ nội dung từ một URI/đường dẫn (file://, content://...). Trả null nếu không đọc được. */
expect fun readUriBytes(context: PlatformContext, uri: String): ByteArray?

/** Context an toàn để giữ lâu dài (Application context trên Android). */
expect fun PlatformContext.appContext(): PlatformContext

/** URI của file ảnh đã lưu trên máy theo tên file; null nếu file không tồn tại. */
expect fun localPhotoUri(context: PlatformContext, fileName: String): String?

/** Lưu ảnh vào bộ nhớ riêng của app (cùng nơi với ảnh chụp/chọn), trả về URI; null nếu lỗi. */
expect fun savePhotoFile(context: PlatformContext, fileName: String, bytes: ByteArray): String?
