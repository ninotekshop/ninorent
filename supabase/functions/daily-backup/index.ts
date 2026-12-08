// Edge Function "daily-backup": mỗi ngày xuất dữ liệu các bảng thành 1 file JSON vào bucket riêng tư "backups".
// Gọi bởi pg_cron (xem supabase/backup_cron.sql) kèm header x-backup-key. Giữ 30 bản gần nhất.
import { createClient } from "npm:@supabase/supabase-js@2";

const BACKUP_KEY = "THAY_BANG_KHOA_RIENG"; // khóa bí mật (đặt giống trong lệnh cron); bản đã deploy dùng khóa thật
const BUCKET = "backups";
const KEEP = 30;
const TABLES = ["customers", "equipment", "rental_orders", "store_settings", "staff_accounts"];

const admin = createClient(
  Deno.env.get("SUPABASE_URL")!,
  Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
  { auth: { persistSession: false, autoRefreshToken: false } },
);

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

async function dumpTable(table: string): Promise<Record<string, unknown>[]> {
  const rows: Record<string, unknown>[] = [];
  const page = 1000;
  for (let from = 0; ; from += page) {
    const { data, error } = await admin.from(table).select("*").range(from, from + page - 1);
    if (error) throw new Error(`${table}: ${error.message}`);
    rows.push(...(data ?? []));
    if (!data || data.length < page) break;
  }
  return rows;
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ ok: false, error: "Method not allowed" }, 405);
  if (req.headers.get("x-backup-key") !== BACKUP_KEY) return json({ ok: false, error: "Forbidden" }, 403);

  try {
    const { data: buckets } = await admin.storage.listBuckets();
    if (!buckets?.some((b) => b.name === BUCKET)) {
      const { error } = await admin.storage.createBucket(BUCKET, { public: false });
      if (error) throw new Error(`createBucket: ${error.message}`);
    }

    const dump: Record<string, unknown> = { created_at: new Date().toISOString() };
    const counts: Record<string, number> = {};
    for (const t of TABLES) {
      let rows = await dumpTable(t);
      if (t === "staff_accounts") rows = rows.map((r) => ({ ...r, password: null })); // không lưu mật khẩu
      dump[t] = rows;
      counts[t] = rows.length;
    }

    // Ngày theo giờ Việt Nam
    const day = new Date(Date.now() + 7 * 3600 * 1000).toISOString().slice(0, 10);
    const body = new Blob([JSON.stringify(dump)], { type: "application/json" });
    const { error: upErr } = await admin.storage.from(BUCKET).upload(`${day}.json`, body, { upsert: true, contentType: "application/json" });
    if (upErr) throw new Error(`upload: ${upErr.message}`);

    // Giữ KEEP bản gần nhất
    const { data: files } = await admin.storage.from(BUCKET).list("", { limit: 1000 });
    const names = (files ?? []).map((f) => f.name).filter((n) => /^\d{4}-\d{2}-\d{2}\.json$/.test(n)).sort();
    const old = names.slice(0, Math.max(0, names.length - KEEP));
    if (old.length) await admin.storage.from(BUCKET).remove(old);

    return json({ ok: true, file: `${day}.json`, counts, removed: old.length });
  } catch (e) {
    return json({ ok: false, error: e instanceof Error ? e.message : "Lỗi máy chủ" }, 500);
  }
});
