-- Đặt lịch sao lưu hàng ngày lúc 02:00 giờ Việt Nam (19:00 UTC) gọi Edge Function daily-backup.
-- Thay THAY_BANG_KHOA_RIENG bằng đúng khóa trong code function (không commit khóa thật lên git).
create extension if not exists pg_cron;
create extension if not exists pg_net;

select cron.unschedule('ninorent-daily-backup') where exists (select 1 from cron.job where jobname = 'ninorent-daily-backup');
select cron.schedule(
  'ninorent-daily-backup',
  '0 19 * * *',
  $$ select net.http_post(
       url := 'https://dgkolxnsglsbqkavmawv.supabase.co/functions/v1/daily-backup',
       headers := '{"Content-Type":"application/json","x-backup-key":"THAY_BANG_KHOA_RIENG"}'::jsonb,
       body := '{}'::jsonb
     ) $$
);
