-- Đồng bộ logo cửa hàng: thêm cột lưu tham chiếu tới ảnh trên Storage (bucket id-cards, thư mục = store_id).
-- Chạy file này TRƯỚC khi dùng bản app có đồng bộ logo.
alter table public.store_settings add column if not exists lessor_logo_uri text;
