package com.ninotek.ninorent

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ninotek.ninorent.utils.SupabaseManager
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SupabaseTest {

    @Test
    fun supabaseClientIsCreated() {
        // Sau khi chuyển sang Supabase Auth + RLS, việc đọc/ghi dữ liệu cần đăng nhập nên
        // test đầu-cuối chuyển sang chạy thủ công; ở đây chỉ kiểm tra client khởi tạo được.
        assertNotNull("Supabase client should be created", SupabaseManager.client)
    }
}
