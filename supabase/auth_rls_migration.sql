-- ============================================================================
-- NinoRent: chuyển sang Supabase Auth + RLS theo store_id
-- THỨ TỰ: (1) deploy Edge Function account-admin  (2) cài app bản mới  (3) chạy file này.
-- Chạy file này SAU CÙNG vì từ lúc này anon key không còn đọc/ghi được dữ liệu nữa.
-- Thay thế supabase/storage_id_cards.sql (chính sách Storage ở đây theo store_id).
-- ============================================================================

-- 1. Cột liên kết tài khoản Auth + cờ master (chỉ sửa được từ Dashboard/Edge Function)
alter table public.staff_accounts add column if not exists auth_uid uuid unique references auth.users(id) on delete set null;
alter table public.staff_accounts add column if not exists is_master boolean not null default false;
alter table public.staff_accounts alter column password drop not null;

-- 2. Điền store_id còn thiếu cho tài khoản cũ & đánh dấu master
update public.staff_accounts
   set store_id = 'SHOP_' || case when phone like '0%' then phone else '0' || phone end
 where (store_id is null or store_id = '') and upper(role) = 'OWNER';
update public.staff_accounts
   set store_id = 'SHOP_0901992349', is_master = true
 where phone like '%0901992349';

-- Kiểm tra: các dòng dữ liệu không có store_id sẽ KHÔNG còn hiển thị sau khi bật RLS.
-- select 'customers' t, count(*) from public.customers where store_id is null or store_id = ''
-- union all select 'equipment', count(*) from public.equipment where store_id is null or store_id = ''
-- union all select 'rental_orders', count(*) from public.rental_orders where store_id is null or store_id = '';

-- 3. Hàm hỗ trợ cho RLS
create or replace function public.current_store_id() returns text
language sql stable security definer set search_path = public as $$
  select store_id from public.staff_accounts where auth_uid = auth.uid() limit 1
$$;
create or replace function public.is_master() returns boolean
language sql stable security definer set search_path = public as $$
  select coalesce((select bool_or(is_master) from public.staff_accounts where auth_uid = auth.uid()), false)
$$;
revoke all on function public.current_store_id() from public, anon;
revoke all on function public.is_master() from public, anon;
grant execute on function public.current_store_id() to authenticated;
grant execute on function public.is_master() to authenticated;

-- 4. Gỡ mọi chính sách cũ ("Allow all") và bật RLS
do $$
declare r record;
begin
  for r in select policyname, tablename from pg_policies
           where schemaname = 'public'
             and tablename in ('customers','equipment','rental_orders','store_settings','staff_accounts')
  loop
    execute format('drop policy %I on public.%I', r.policyname, r.tablename);
  end loop;
end $$;

alter table public.customers      enable row level security;
alter table public.equipment      enable row level security;
alter table public.rental_orders  enable row level security;
alter table public.store_settings enable row level security;
alter table public.staff_accounts enable row level security;

revoke all on public.customers, public.equipment, public.rental_orders,
              public.store_settings, public.staff_accounts from anon;

-- 5. Dữ liệu cửa hàng: chỉ thấy/sửa dữ liệu của cửa hàng mình (master thấy tất cả)
create policy customers_store on public.customers for all to authenticated
  using (store_id = public.current_store_id() or public.is_master())
  with check (store_id = public.current_store_id() or public.is_master());
create policy equipment_store on public.equipment for all to authenticated
  using (store_id = public.current_store_id() or public.is_master())
  with check (store_id = public.current_store_id() or public.is_master());
create policy rental_orders_store on public.rental_orders for all to authenticated
  using (store_id = public.current_store_id() or public.is_master())
  with check (store_id = public.current_store_id() or public.is_master());
create policy store_settings_store on public.store_settings for all to authenticated
  using (store_id = public.current_store_id() or public.is_master())
  with check (store_id = public.current_store_id() or public.is_master());
-- Lưu ý: nếu store_settings có khóa chính chỉ là cột id (app dùng id = 'default_settings' cho mọi cửa hàng)
-- thì mỗi cửa hàng sẽ ghi đè lên nhau; khi đó nên đổi khóa chính thành (id, store_id).

-- 6. Tài khoản: đọc theo cửa hàng, KHÔNG đọc cột password; ghi chỉ qua Edge Function (service role),
--    riêng biometric_enabled thì người dùng tự bật/tắt cho chính mình.
revoke all on public.staff_accounts from authenticated;
grant select (id, full_name, phone, email, role, staff_role_detail, biometric_enabled, store_id, created_at, auth_uid, is_master)
  on public.staff_accounts to authenticated;
grant update (biometric_enabled) on public.staff_accounts to authenticated;
create policy staff_select on public.staff_accounts for select to authenticated
  using (store_id = public.current_store_id() or public.is_master());
create policy staff_self_biometric on public.staff_accounts for update to authenticated
  using (auth_uid = auth.uid()) with check (auth_uid = auth.uid());

-- 7. Storage: ảnh CCCD theo thư mục store_id
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values ('id-cards', 'id-cards', false, 10485760, array['image/jpeg','image/png','image/webp'])
on conflict (id) do nothing;
drop policy if exists "id_cards_select" on storage.objects;
drop policy if exists "id_cards_insert" on storage.objects;
drop policy if exists "id_cards_update" on storage.objects;
create policy id_cards_select on storage.objects for select to authenticated
  using (bucket_id = 'id-cards' and ((storage.foldername(name))[1] = public.current_store_id() or public.is_master()));
create policy id_cards_insert on storage.objects for insert to authenticated
  with check (bucket_id = 'id-cards' and ((storage.foldername(name))[1] = public.current_store_id() or public.is_master()));
create policy id_cards_update on storage.objects for update to authenticated
  using (bucket_id = 'id-cards' and ((storage.foldername(name))[1] = public.current_store_id() or public.is_master()))
  with check (bucket_id = 'id-cards' and ((storage.foldername(name))[1] = public.current_store_id() or public.is_master()));
