// Edge Function "restore-backup": khôi phục dữ liệu từ file sao lưu trong bucket "backups".
// Gọi bằng POST kèm header x-backup-key (cùng khóa với daily-backup). Mặc định chỉ XEM TRƯỚC (dry_run=true).
// Body: { "file": "2026-12-08.json", "tables": ["customers","equipment","rental_orders"],
//         "store_id": "SHOP_...", "mode": "missing" | "overwrite", "dry_run": true }
//  - mode "missing" (mặc định): chỉ thêm các dòng đang thiếu, không đụng dữ liệu hiện có.
//  - mode "overwrite": ghi đè các dòng trùng id bằng bản trong file sao lưu.
// Không khôi phục staff_accounts (tài khoản gắn với Supabase Auth).
import { createClient } from "npm:@supabase/supabase-js@2";

const BACKUP_KEY = "THAY_BANG_KHOA_RIENG";
const BUCKET = "backups";
const ALLOWED = ["customers", "equipment", "rental_orders", "store_settings"];

const admin = createClient(
  Deno.env.get("SUPABASE_URL")!,
  Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,
  { auth: { persistSession: false, autoRefreshToken: false } },
);

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

type Row = Record<string, any>;

async function existingIds(table: string): Promise<Set<string>> {
  const ids = new Set<string>();
  const page = 1000;
  for (let from = 0; ; from += page) {
    const { data, error } = await admin.from(table).select("id").range(from, from + page - 1);
    if (error) throw new Error(`${table}: ${error.message}`);
    for (const r of data ?? []) ids.add(String(r.id));
    if (!data || data.length < page) break;
  }
  return ids;
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ ok: false, error: "Method not allowed" }, 405);
  if (req.headers.get("x-backup-key") !== BACKUP_KEY) return json({ ok: false, error: "Forbidden" }, 403);

  let b: Row;
  try { b = await req.json(); } catch { return json({ ok: false, error: "Dữ liệu không hợp lệ" }, 400); }

  const file = String(b.file ?? "");
  if (!/^\d{4}-\d{2}-\d{2}\.json$/.test(file)) return json({ ok: false, error: "Thiếu hoặc sai tên file (vd 2026-12-08.json)" }, 400);
  const tables: string[] = (Array.isArray(b.tables) && b.tables.length ? b.tables : ["customers", "equipment", "rental_orders"]).map(String);
  if (tables.some((t) => !ALLOWED.includes(t))) return json({ ok: false, error: `Chỉ khôi phục: ${ALLOWED.join(", ")}` }, 400);
  const overwrite = b.mode === "overwrite";
  const dryRun = b.dry_run !== false;
  const storeId = b.store_id ? String(b.store_id) : null;

  try {
    const { data: blob, error: dlErr } = await admin.storage.from(BUCKET).download(file);
    if (dlErr || !blob) throw new Error(`Không đọc được file ${file}: ${dlErr?.message ?? "không tồn tại"}`);
    const dump = JSON.parse(await blob.text());

    const report: Record<string, unknown> = {};
    for (const t of tables) {
      let rows: Row[] = Array.isArray(dump[t]) ? dump[t] : [];
      if (storeId) rows = rows.filter((r) => r.store_id === storeId);
      const have = await existingIds(t);
      const missing = rows.filter((r) => !have.has(String(r.id)));
      const todo = overwrite ? rows : missing;

      let written = 0;
      if (!dryRun) {
        for (let i = 0; i < todo.length; i += 500) {
          const chunk = todo.slice(i, i + 500);
          const { error } = await admin.from(t).upsert(chunk, { onConflict: "id", ignoreDuplicates: !overwrite });
          if (error) throw new Error(`${t}: ${error.message}`);
          written += chunk.length;
        }
      }
      report[t] = { in_file: rows.length, missing_now: missing.length, will_write: todo.length, written };
    }
    return json({ ok: true, dry_run: dryRun, mode: overwrite ? "overwrite" : "missing", file, store_id: storeId, report });
  } catch (e) {
    return json({ ok: false, error: e instanceof Error ? e.message : "Lỗi máy chủ" }, 500);
  }
});
