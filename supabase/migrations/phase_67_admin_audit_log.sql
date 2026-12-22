-- ============================================================================================
-- PHASE 67 - AUDIT LOG ADMIN (PERSISTENSI AKSI KRITIS PANEL ADMIN)
-- --------------------------------------------------------------------------------------------
-- Latar belakang (temuan audit kode & skema, 10 Okt 2026):
--   * Aplikasi Android sudah menulis aksi admin ke `public.audit_logs` dari sisi server
--     (RPC `submit_pdil`, `review_pdil_change`, Edge Function `admin-password-reset`),
--     tetapi panel admin V2 hanya menyimpan audit di buffer sesi (hilang saat aplikasi
--     ditutup) dan TIDAK ada cara membacanya kembali dari server.
--   * Di repo ini `public.audit_logs` TIDAK PERNAH dibuat oleh migrasi mana pun — hanya
--     dirujuk (phase_12, phase_2, Edge Function). Artinya lingkungan baru tidak
--     reproduksibel dan pembacaan audit tidak mungkin dilakukan klien.
--
-- YANG DILAKUKAN (semua idempoten, aman dijalankan berulang):
--   LANGKAH 1  Pastikan tabel `public.audit_logs` ada + indeks baca (no-op bila sudah ada).
--   LANGKAH 2  Jadikan log APPEND-ONLY: cabut UPDATE/DELETE dari anon/authenticated
--              (§15: log tidak boleh diubah oleh pihak yang sedang diaudit).
--   LANGKAH 3  RPC `admin_log_audit(...)` — SECURITY DEFINER, hanya ADMIN/SUPERVISOR aktif,
--              HANYA menulis kolom yang sudah dipakai produksi (tanpa kolom baru).
--   LANGKAH 4  RPC `admin_list_audit_logs(...)` — SECURITY DEFINER, hanya ADMIN/SUPERVISOR,
--              read-only + paginasi server-side, `module`/`result` diekstrak dari `details`
--              JSON sehingga TIDAK memerlukan kolom baru pada tabel produksi.
--   LANGKAH 5  GRANT minimal (revoke dari public/anon) + NOTIFY pgrst reload schema.
--
-- TIDAK DIUBAH: tabel/kolom produksi selain `audit_logs` (tidak ada ALTER TABLE), RLS tabel
-- operasional, formula tagihan, status PAID/UNPAID, workflow inquiry/sinkronisasi, dan seluruh
-- alur Biller. Tidak ada UPDATE/DELETE data; tidak ada DROP.
--
-- CATATAN KEAMANAN: klien TIDAK pernah mengirim password/token ke RPC ini. Nilai yang dicatat
-- hanya jenis aksi, modul, identitas objek, dan hasil (§15, §18).
-- ============================================================================================

-- ---------------------------------------------------------------------------
-- LANGKAH 1 — pastikan tabel audit ada (no-op di produksi yang sudah punya)
-- ---------------------------------------------------------------------------
create table if not exists public.audit_logs (
    id          uuid primary key default gen_random_uuid(),
    action      text not null,
    user_id     uuid,
    entity      text,
    entity_id   text,
    details     text,
    biller_id   text,
    ulp_id      text,
    created_at  timestamptz not null default now()
);

create index if not exists audit_logs_entity_idx  on public.audit_logs (entity, entity_id, created_at desc);
create index if not exists audit_logs_created_idx on public.audit_logs (created_at desc);
create index if not exists audit_logs_action_idx  on public.audit_logs (action, created_at desc);

-- ---------------------------------------------------------------------------
-- LANGKAH 2 — append-only: log tidak dapat diubah/dihapus lewat API
-- (INSERT tetap diizinkan seperti sebelumnya supaya fungsi server yang sudah ada tidak rusak.)
-- ---------------------------------------------------------------------------
revoke update, delete on public.audit_logs from anon;
revoke update, delete on public.audit_logs from authenticated;

-- ---------------------------------------------------------------------------
-- LANGKAH 3 — RPC tulis audit aksi admin
-- ---------------------------------------------------------------------------
create or replace function public.admin_log_audit(
    p_action    text,
    p_module    text default '',
    p_entity    text default '',
    p_entity_id text default '',
    p_details   text default '',
    p_result    text default 'OK'
) returns boolean
language plpgsql
security definer
set search_path = public
as $$
declare
    v_uid  uuid := auth.uid();
    v_role text;
begin
    if v_uid is null then
        raise exception 'AUTH_REQUIRED';
    end if;

    -- Hanya akun aktif ADMIN/SUPERVISOR yang boleh menulis audit panel (§18).
    select upper(coalesce(p.role::text, '')) into v_role
    from public.profiles p
    where p.id = v_uid and p.active = true
    limit 1;

    if v_role is null or v_role not in ('ADMIN', 'SUPERVISOR', 'SUPER_ADMIN') then
        raise exception 'FORBIDDEN_NOT_ADMIN';
    end if;

    if coalesce(btrim(p_action), '') = '' then
        raise exception 'ACTION_REQUIRED';
    end if;

    insert into public.audit_logs (action, user_id, entity, entity_id, details, biller_id, ulp_id)
    values (
        upper(left(btrim(p_action), 80)),
        v_uid,
        nullif(btrim(coalesce(p_entity, '')), ''),
        nullif(btrim(coalesce(p_entity_id, '')), ''),
        jsonb_build_object(
            'module', left(btrim(coalesce(p_module, '')), 40),
            'result', left(btrim(coalesce(p_result, 'OK')), 20),
            'note',   left(btrim(coalesce(p_details, '')), 500)
        )::text,
        public.current_profile_biller_id(),
        public.current_profile_ulp_id()
    );

    return true;
end $$;

-- ---------------------------------------------------------------------------
-- LANGKAH 4 — RPC baca riwayat audit (paginasi server-side §17)
-- ---------------------------------------------------------------------------
create or replace function public.admin_list_audit_logs(
    p_search text default '',
    p_limit  integer default 100,
    p_offset integer default 0
) returns table (
    id         text,
    action     text,
    module     text,
    actor_id   uuid,
    actor_name text,
    actor_role text,
    entity     text,
    entity_id  text,
    details    text,
    result     text,
    created_at timestamptz
)
language plpgsql
stable
security definer
set search_path = public
as $$
declare
    v_uid   uuid := auth.uid();
    v_role  text;
    v_q     text := btrim(coalesce(p_search, ''));
    v_lim   integer := least(greatest(coalesce(p_limit, 100), 1), 200);
    v_off   integer := greatest(coalesce(p_offset, 0), 0);
begin
    if v_uid is null then
        raise exception 'AUTH_REQUIRED';
    end if;

    select upper(coalesce(p.role::text, '')) into v_role
    from public.profiles p
    where p.id = v_uid and p.active = true
    limit 1;

    if v_role is null or v_role not in ('ADMIN', 'SUPERVISOR', 'SUPER_ADMIN') then
        raise exception 'FORBIDDEN_NOT_ADMIN';
    end if;

    return query
    select
        l.id::text,
        l.action,
        coalesce(nullif(case when left(btrim(coalesce(l.details, '')), 1) = '{'
                             then l.details::jsonb ->> 'module' else null end, ''), ''),
        l.user_id,
        pf.full_name,
        pf.role::text,
        l.entity,
        l.entity_id,
        coalesce(nullif(case when left(btrim(coalesce(l.details, '')), 1) = '{'
                             then l.details::jsonb ->> 'note' else null end, ''), l.details),
        coalesce(nullif(case when left(btrim(coalesce(l.details, '')), 1) = '{'
                             then l.details::jsonb ->> 'result' else null end, ''), 'OK'),
        l.created_at
    from public.audit_logs l
    left join public.profiles pf on pf.id = l.user_id
    where v_q = ''
       or l.action ilike '%' || v_q || '%'
       or coalesce(l.entity, '') ilike '%' || v_q || '%'
       or coalesce(l.entity_id, '') ilike '%' || v_q || '%'
       or coalesce(l.details, '') ilike '%' || v_q || '%'
       or coalesce(pf.full_name, '') ilike '%' || v_q || '%'
    order by l.created_at desc, l.id desc
    limit v_lim
    offset v_off;
end $$;

-- ---------------------------------------------------------------------------
-- LANGKAH 5 — hak akses minimal
-- ---------------------------------------------------------------------------
revoke all on function public.admin_log_audit(text, text, text, text, text, text) from public, anon;
grant execute on function public.admin_log_audit(text, text, text, text, text, text) to authenticated;

revoke all on function public.admin_list_audit_logs(text, integer, integer) from public, anon;
grant execute on function public.admin_list_audit_logs(text, integer, integer) to authenticated;

-- PostgREST menyimpan cache skema: tanpa reload, RPC baru tetap 404 (pola phase_64).
notify pgrst, 'reload schema';

-- ---------------------------------------------------------------------------
-- VERIFIKASI (read-only) — dijalankan otomatis setelah migrasi
-- ---------------------------------------------------------------------------
select
    'phase_67 verifikasi'                                        as langkah,
    to_regclass('public.audit_logs')                             as tabel_audit,
    to_regprocedure('public.admin_log_audit(text,text,text,text,text,text)')     as rpc_tulis_ada,
    to_regprocedure('public.admin_list_audit_logs(text,integer,integer)')        as rpc_baca_ada,
    has_table_privilege('authenticated'::regrole, 'public.audit_logs', 'UPDATE') as authenticated_boleh_update_harusnya_false,
    has_table_privilege('authenticated'::regrole, 'public.audit_logs', 'DELETE') as authenticated_boleh_delete_harusnya_false;
