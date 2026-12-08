-- Bucket riêng tư cho ảnh CCCD (app lưu tham chiếu "sb:<store_id>/<tên file>" trong cột *_photo_uri).
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('id-cards', 'id-cards', false, 10485760, array['image/jpeg','image/png','image/webp'])
on conflict (id) do nothing;

-- Hiện app dùng anon key nên cấp quyền cho anon giống các bảng đang để "Allow all".
-- Khi chuyển sang Supabase Auth, thay bằng chính sách theo store_id trong đường dẫn file.
drop policy if exists "id_cards_select" on storage.objects;
drop policy if exists "id_cards_insert" on storage.objects;
drop policy if exists "id_cards_update" on storage.objects;
create policy "id_cards_select" on storage.objects for select to anon, authenticated using (bucket_id = 'id-cards');
create policy "id_cards_insert" on storage.objects for insert to anon, authenticated with check (bucket_id = 'id-cards');
create policy "id_cards_update" on storage.objects for update to anon, authenticated using (bucket_id = 'id-cards') with check (bucket_id = 'id-cards');
