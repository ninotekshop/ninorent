// Edge Function "account-admin": mọi thao tác tạo/sửa/xóa tài khoản đi qua đây (service role),
// app không còn ghi trực tiếp vào bảng staff_accounts và không còn mật khẩu plaintext.
// Triển khai: supabase functions deploy account-admin   (hoặc dán vào Dashboard > Edge Functions)
import { createClient } from "npm:@supabase/supabase-js@2";

const admin = createClient(
  Deno.env.get("SUPABASE_URL")!,
  Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
  { auth: { persistSession: false, autoRefreshToken: false } },
);

const MASTER_PHONE = "0901992349";
const MASTER_STORE = "SHOP_0901992349";
const EMAIL_DOMAIN = "ninorent.app";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
};
const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { ...cors, "Content-Type": "application/json" } });
const fail = (error: string, status = 400) => json({ ok: false, error }, status);

const digits = (s: string) => (s ?? "").replace(/\D/g, "");
const authEmail = (phone: string) => `${digits(phone)}@${EMAIL_DOMAIN}`;
const isMasterPhone = (phone: string) => (phone ?? "").replace(/\s/g, "").endsWith(MASTER_PHONE);

// Khớp với normalizeStoreIdFromPhone trong app.
function storeIdFromPhone(phone: string): string {
  const p = (phone ?? "").trim().replace(/\s/g, "");
  if (!p) return "";
  if (isMasterPhone(p)) return MASTER_STORE;
  const c = p.replace(/^\+84/, "");
  if (c.startsWith("0")) return `SHOP_${c}`;
  if (c.length === 9 && /^\d+$/.test(c)) return `SHOP_0${c}`;
  return `SHOP_${c}`;
}

type Row = Record<string, any>;

async function findAccount(identifier: string): Promise<Row | null> {
  const id = (identifier ?? "").trim();
  if (!id) return null;
  if (id.includes("@")) {
    const { data } = await admin.from("staff_accounts").select("*")
      .ilike("email", id.replace(/[\\%_]/g, "\\$&")).limit(1);
    return data?.[0] ?? null;
  }
  const d = digits(id);
  const variants = [...new Set([id, d, d.startsWith("0") ? d.slice(1) : "0" + d].filter(Boolean))];
  const { data } = await admin.from("staff_accounts").select("*").in("phone", variants).limit(1);
  return data?.[0] ?? null;
}

async function caller(req: Request): Promise<Row | null> {
  const token = (req.headers.get("Authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (!token) return null;
  const { data, error } = await admin.auth.getUser(token);
  if (error || !data.user) return null;
  const { data: row } = await admin.from("staff_accounts").select("*").eq("auth_uid", data.user.id).maybeSingle();
  return row ?? null;
}

const isOwnerOf = (c: Row | null, storeId: string) =>
  !!c && (c.is_master === true || (String(c.role).toUpperCase() === "OWNER" && c.store_id === storeId));

async function createAuthUser(phone: string, password: string): Promise<{ uid?: string; error?: string }> {
  const { data, error } = await admin.auth.admin.createUser({
    email: authEmail(phone),
    password,
    email_confirm: true,
  });
  if (error || !data.user) return { error: error?.message ?? "Không tạo được tài khoản đăng nhập" };
  return { uid: data.user.id };
}

function validNew(b: Row): string | null {
  if (!b.full_name?.trim()) return "Vui lòng nhập họ tên";
  if (digits(b.phone).length < 9) return "Số điện thoại không hợp lệ";
  if (!b.email?.includes("@")) return "Email không hợp lệ";
  if (!b.password || String(b.password).length < 6) return "Mật khẩu phải từ 6 ký tự trở lên";
  return null;
}

async function insertAccount(b: Row, role: string, storeId: string, isMaster: boolean) {
  const dupPhone = await findAccount(b.phone);
  if (dupPhone) return { error: "Số điện thoại này đã được đăng ký" };
  const dupEmail = await findAccount(b.email);
  if (dupEmail) return { error: "Email này đã được đăng ký" };

  const created = await createAuthUser(b.phone, b.password);
  if (!created.uid) return { error: created.error };

  const { error } = await admin.from("staff_accounts").insert({
    id: crypto.randomUUID(),
    full_name: b.full_name.trim(),
    phone: b.phone.trim(),
    email: b.email.trim(),
    password: null,
    role,
    staff_role_detail: role === "OWNER" ? "Admin" : "Nhân viên",
    biometric_enabled: false,
    store_id: storeId,
    auth_uid: created.uid,
    is_master: isMaster,
  });
  if (error) {
    await admin.auth.admin.deleteUser(created.uid);
    return { error: error.message };
  }
  return { uid: created.uid };
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return fail("Method not allowed", 405);

  let b: Row;
  try { b = await req.json(); } catch { return fail("Dữ liệu không hợp lệ"); }

  try {
    switch (b.action) {
      // Tìm email đăng nhập của một tài khoản theo SĐT hoặc email (chưa cần đăng nhập).
      case "lookup": {
        const row = await findAccount(b.identifier);
        if (!row) return fail("Không tìm thấy tài khoản", 404);
        return json({ ok: true, auth_email: authEmail(row.phone) });
      }

      // Tài khoản cũ (mật khẩu plaintext): đăng nhập lần đầu bằng mật khẩu cũ → tạo tài khoản Auth rồi xóa mật khẩu plaintext.
      case "migrate": {
        const row = await findAccount(b.identifier);
        if (!row || row.auth_uid || !row.password || row.password !== b.password) return fail("Không áp dụng", 404);
        const created = await createAuthUser(row.phone, b.password);
        if (!created.uid) return fail(created.error ?? "Không chuyển được tài khoản");
        const { error } = await admin.from("staff_accounts")
          .update({ auth_uid: created.uid, password: null })
          .eq("id", row.id);
        if (error) {
          await admin.auth.admin.deleteUser(created.uid);
          return fail(error.message);
        }
        return json({ ok: true, auth_email: authEmail(row.phone) });
      }

      // Đăng ký cửa hàng mới (chủ cửa hàng).
      case "register_owner": {
        const invalid = validNew(b);
        if (invalid) return fail(invalid);
        const master = isMasterPhone(b.phone);
        if (master) {
          const { count } = await admin.from("staff_accounts").select("id", { count: "exact", head: true }).eq("is_master", true);
          if ((count ?? 0) > 0) return fail("Số điện thoại này đã được đăng ký");
        }
        const storeId = storeIdFromPhone(b.phone);
        const { data: existingStore } = await admin.from("staff_accounts").select("id").eq("store_id", storeId).limit(1);
        if (existingStore?.length) return fail("Cửa hàng này đã tồn tại");
        const r = await insertAccount(b, "OWNER", storeId, master);
        if (r.error) return fail(r.error, 409);
        return json({ ok: true, auth_email: authEmail(b.phone), store_id: storeId, auth_uid: r.uid });
      }

      // Chủ cửa hàng tạo tài khoản nhân viên.
      case "create_staff": {
        const c = await caller(req);
        if (!c) return fail("Chưa đăng nhập", 401);
        const storeId = c.is_master === true && b.store_id ? String(b.store_id) : c.store_id;
        if (!isOwnerOf(c, storeId)) return fail("Bạn không có quyền tạo tài khoản", 403);
        const invalid = validNew(b);
        if (invalid) return fail(invalid);
        const role = String(b.role).toUpperCase() === "OWNER" ? "OWNER" : "STAFF";
        const r = await insertAccount(b, role, storeId, false);
        if (r.error) return fail(r.error, 409);
        return json({ ok: true, store_id: storeId, auth_uid: r.uid });
      }

      // Sửa thông tin / đổi SĐT / đặt lại mật khẩu của một tài khoản trong cửa hàng.
      case "update_staff":
      case "set_password": {
        const c = await caller(req);
        if (!c) return fail("Chưa đăng nhập", 401);
        const target = await findAccount(b.target_phone ?? b.phone);
        if (!target) return fail("Không tìm thấy tài khoản", 404);
        if (!isOwnerOf(c, target.store_id)) return fail("Bạn không có quyền sửa tài khoản này", 403);
        if (target.is_master === true && c.is_master !== true) return fail("Không thể sửa tài khoản quản trị hệ thống", 403);

        const newPhone = b.action === "update_staff" && b.phone ? String(b.phone).trim() : target.phone;
        const password = b.action === "set_password" ? b.new_password : b.password;
        if (password && String(password).length < 6) return fail("Mật khẩu phải từ 6 ký tự trở lên");

        if (newPhone !== target.phone) {
          const dup = await findAccount(newPhone);
          if (dup && dup.id !== target.id) return fail("Số điện thoại này đã được đăng ký", 409);
        }
        const update: Row = {};
        if (b.action === "update_staff") {
          if (b.full_name) update.full_name = String(b.full_name).trim();
          if (b.email) update.email = String(b.email).trim();
          update.phone = newPhone;
          if (b.role) {
            const role = String(b.role).toUpperCase() === "OWNER" ? "OWNER" : "STAFF";
            if (target.id === c.id && role !== String(target.role).toUpperCase()) return fail("Không thể tự đổi vai trò của chính mình");
            update.role = role;
            update.staff_role_detail = role === "OWNER" ? "Admin" : "Nhân viên";
          }
        }

        if (target.auth_uid) {
          const patch: Row = { email_confirm: true };
          if (newPhone !== target.phone) patch.email = authEmail(newPhone);
          if (password) patch.password = password;
          if (Object.keys(patch).length > 1) {
            const { error } = await admin.auth.admin.updateUserById(target.auth_uid, patch);
            if (error) return fail(error.message);
          }
        } else if (password) {
          const created = await createAuthUser(newPhone, password);
          if (!created.uid) return fail(created.error ?? "Không tạo được tài khoản đăng nhập");
          update.auth_uid = created.uid;
          update.password = null;
        }
        if (Object.keys(update).length) {
          const { error } = await admin.from("staff_accounts").update(update).eq("id", target.id);
          if (error) return fail(error.message);
        }
        return json({ ok: true });
      }

      case "delete_staff": {
        const c = await caller(req);
        if (!c) return fail("Chưa đăng nhập", 401);
        const target = await findAccount(b.phone);
        if (!target) return json({ ok: true });
        if (!isOwnerOf(c, target.store_id)) return fail("Bạn không có quyền xóa tài khoản này", 403);
        if (target.id === c.id) return fail("Không thể tự xóa tài khoản đang đăng nhập");
        if (target.is_master === true) return fail("Không thể xóa tài khoản quản trị hệ thống", 403);
        if (target.auth_uid) await admin.auth.admin.deleteUser(target.auth_uid);
        const { error } = await admin.from("staff_accounts").delete().eq("id", target.id);
        if (error) return fail(error.message);
        return json({ ok: true });
      }

      // Người dùng tự xóa tài khoản của mình (Apple 5.1.1(v)). Chủ cửa hàng: xóa cả dữ liệu cửa hàng và nhân viên.
      case "delete_self": {
        const c = await caller(req);
        if (!c) return fail("Chưa đăng nhập", 401);
        if (c.is_master === true) return fail("Không thể xóa tài khoản quản trị hệ thống", 403);
        if (String(c.role).toUpperCase() === "OWNER") {
          const sid = c.store_id;
          for (const t of ["rental_orders", "equipment", "customers", "store_settings"]) {
            await admin.from(t).delete().eq("store_id", sid);
          }
          try {
            const { data: files } = await admin.storage.from("id-cards").list(sid, { limit: 1000 });
            if (files?.length) await admin.storage.from("id-cards").remove(files.map((f) => `${sid}/${f.name}`));
          } catch (_) { /* bỏ qua lỗi dọn ảnh */ }
          const { data: rows } = await admin.from("staff_accounts").select("id, auth_uid").eq("store_id", sid);
          for (const r of rows ?? []) {
            await admin.from("staff_accounts").delete().eq("id", r.id);
            if (r.auth_uid) await admin.auth.admin.deleteUser(r.auth_uid);
          }
        } else {
          await admin.from("staff_accounts").delete().eq("id", c.id);
          if (c.auth_uid) await admin.auth.admin.deleteUser(c.auth_uid);
        }
        return json({ ok: true });
      }

      // Master admin: xóa toàn bộ tài khoản của một cửa hàng.
      case "purge_store": {
        const c = await caller(req);
        if (!c || c.is_master !== true) return fail("Chỉ quản trị hệ thống mới được thực hiện", 403);
        const storeId = String(b.store_id ?? "");
        if (!storeId || storeId === MASTER_STORE) return fail("Không thể xóa cửa hàng này", 403);
        const { data: rows } = await admin.from("staff_accounts").select("id, auth_uid, is_master").eq("store_id", storeId);
        for (const r of rows ?? []) {
          if (r.is_master) continue;
          if (r.auth_uid) await admin.auth.admin.deleteUser(r.auth_uid);
          await admin.from("staff_accounts").delete().eq("id", r.id);
        }
        return json({ ok: true });
      }

      default:
        return fail("Hành động không hợp lệ");
    }
  } catch (e) {
    return fail(e instanceof Error ? e.message : "Lỗi máy chủ", 500);
  }
});
