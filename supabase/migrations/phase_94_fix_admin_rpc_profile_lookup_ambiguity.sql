-- =====================================================================================
-- PHASE 94 — FIX AMBIGUOUS profiles.id PADA RPC ADMIN
--
-- RPC yang mengembalikan kolom `id` (RETURNS TABLE ... id ...) membuat PL/pgSQL
-- memiliki variabel OUT bernama `id`. Query `select * into v_me from public.profiles
-- where id = auth.uid()` menjadi ambigu saat runtime:
--
--   column reference "id" is ambiguous
--   It could refer to either a PL/pgSQL variable or a table column.
--
-- Dampak: halaman Riwayat Cetak, GPS live, dan riwayat lokasi gagal memuat data.
-- Perbaikan: kualifikasikan kolom dengan nama tabel (`public.profiles.id`).
--
-- Migrasi ini idempoten: fungsi yang sudah benar tidak diubah.
-- =====================================================================================

begin;

do $$
declare
    r record;
    def text;
    new_def text;
begin
    for r in
        select oid
        from pg_proc
        where pronamespace = 'public'::regnamespace
          and proname in (
              'admin_biller_location_history',
              'admin_invoice_print_logs',
              'admin_live_biller_locations',
              'get_dashboard_stats'
          )
    loop
        def := pg_get_functiondef(r.oid);
        new_def := regexp_replace(
            def,
            '(from public\.profiles\s+where)\s+id\s*=\s*auth\.uid\(\)',
            '\1 public.profiles.id = auth.uid()',
            'g'
        );
        if new_def <> def then
            execute new_def;
        end if;
    end loop;
end $$;

commit;
