-- Khôi phục dữ liệu từ file sao lưu (gọi Edge Function restore-backup). Thay THAY_BANG_KHOA_RIENG bằng khóa thật.
-- BƯỚC 1: XEM TRƯỚC (không ghi gì). Sửa tên file/ store_id nếu cần.
select net.http_post(
  url := 'https://dgkolxnsglsbqkavmawv.supabase.co/functions/v1/restore-backup',
  headers := '{"Content-Type":"application/json","x-backup-key":"THAY_BANG_KHOA_RIENG"}'::jsonb,
  body := '{"file":"2026-12-08.json","tables":["customers","equipment","rental_orders"],"mode":"missing","dry_run":true}'::jsonb,
  timeout_milliseconds := 60000
);
-- Xem kết quả:
-- select status_code, content from net._http_response order by id desc limit 1;

-- BƯỚC 2: khôi phục thật: đổi "dry_run" thành false. mode "missing" = chỉ thêm dòng đang thiếu; "overwrite" = ghi đè dòng trùng id.
-- Thêm "store_id":"SHOP_xxx" để chỉ khôi phục một cửa hàng.
