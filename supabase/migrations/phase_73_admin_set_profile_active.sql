-- ============================================================================================
-- PHASE 73 - AKTIVASI/NONAKTIVASI AKUN DARI PANEL ADMIN
-- --------------------------------------------------------------------------------------------
-- Latar belakang:
--   Aplikasi Android memanggil RPC `admin_set_profile_active(p_user_id uuid, p_active boolean)`
--   untuk tombol Nonaktifkan/Aktifkan pada menu Pengguna / Biller. Fungsi ini sebelumnya hanya
--   ada di server dan tidak tercatat di repo, sehingga lingkungan Supabase baru tidak dapat
--   mereproduksi fitur tersebut.
--
-- Sifat perubahan:
--   * ADITIF: hanya membuat/mengganti satu RPC.
--   * Hanya menulis `public.profiles.active`; TIDAK mengubah data pelanggan, tagihan,
--     pembayaran, formula RPTAG, maupun `auth.users`.
--   * `SECURITY DEFINER` dengan search_path tetap; eksekusi hanya untuk role authenticated.
--   * Guard sama dengan kebijakan panel: hanya ADMIN/SUPER_ADMIN aktif, bukan akun sendiri,
--     bukan SUPER_ADMIN bagi ADMIN biasa, dan admin aktif terakhir tidak boleh dinonaktifkan.
--
-- Catatan kompatibilitas klien:
--   RPC ini mengembalikan scalar JSON `true`/`false`. Klien membaca body mentah karena
--   `decodeSingle<Boolean>()` pada supabase-kt mengharapkan array dan pernah menghasilkan
--   error decoding meskipun update server sudah berhasil.
-- ============================================================================================

create or replace function public.admin_set_profile_active(
    p_user_id uuid,
    p_active boolean
) returns boolean
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
    v_uid           uuid := auth.uid();
    v_actor_role    text;
    v_target_role   text;
    v_target_active boolean;
begin
    if v_uid is null then
        raise exception 'AUTH_REQUIRED' using errcode = '42501';
    end if;
    if p_user_id is null then
        raise exception 'USER_REQUIRED' using errcode = '22023';
    end if;
    if p_active is null then
        raise exception 'ACTIVE_REQUIRED' using errcode = '22023';
    end if;

    -- Hanya akun ADMIN/SUPER_ADMIN yang masih aktif yang boleh mengubah status akun.
    select upper(coalesce(p.role::text, ''))
      into v_actor_role
      from public.profiles p
     where p.id = v_uid
       and p.active = true
     limit 1;

    if v_actor_role is null or v_actor_role not in ('ADMIN', 'SUPER_ADMIN') then
        raise exception 'FORBIDDEN_NOT_ADMIN' using errcode = '42501';
    end if;

    -- Sama dengan guard klien: akun sendiri tidak boleh diubah dari panel.
    if p_user_id = v_uid then
        raise exception 'CANNOT_CHANGE_SELF' using errcode = '42501';
    end if;

    select upper(coalesce(p.role::text, '')), p.active
      into v_target_role, v_target_active
      from public.profiles p
     where p.id = p_user_id
       for update;

    if not found then
        raise exception 'PROFILE_NOT_FOUND' using errcode = 'P0002';
    end if;

    -- ADMIN biasa tidak boleh menyentuh akun SUPER_ADMIN.
    if v_target_role = 'SUPER_ADMIN' and v_actor_role <> 'SUPER_ADMIN' then
        raise exception 'FORBIDDEN_SUPER_ADMIN' using errcode = '42501';
    end if;

    -- Idempoten: tidak perlu menulis bila status sudah sama.
    if v_target_active = p_active then
        return true;
    end if;

    -- Cegah lockout: jangan nonaktifkan admin aktif terakhir.
    if p_active = false and v_target_role in ('ADMIN', 'SUPER_ADMIN') then
        if not exists (
            select 1
              from public.profiles p
             where p.id <> p_user_id
               and p.active = true
               and upper(coalesce(p.role::text, '')) in ('ADMIN', 'SUPER_ADMIN')
        ) then
            raise exception 'LAST_ACTIVE_ADMIN' using errcode = '42501';
        end if;
    end if;

    update public.profiles
       set active = p_active
     where id = p_user_id;

    return true;
end $$;

comment on function public.admin_set_profile_active(uuid, boolean) is
    'ADMIN/SUPER_ADMIN-only activation or suspension of a profile. Changes only profiles.active; does not touch billing, customers, payments, or auth.users.';

revoke all on function public.admin_set_profile_active(uuid, boolean) from public, anon;
grant execute on function public.admin_set_profile_active(uuid, boolean) to authenticated;

-- PostgREST menyimpan cache skema; tanpa reload, RPC baru tetap terlihat 404.
notify pgrst, 'reload schema';

-- --------------------------------------------------------------------------------------------
-- VERIFIKASI (read-only)
-- --------------------------------------------------------------------------------------------
select
    'phase_73 verifikasi' as langkah,
    to_regprocedure('public.admin_set_profile_active(uuid,boolean)') as rpc_ada,
    has_function_privilege(
        'authenticated',
        'public.admin_set_profile_active(uuid,boolean)',
        'EXECUTE'
    ) as authenticated_boleh,
    has_function_privilege(
        'anon',
        'public.admin_set_profile_active(uuid,boolean)',
        'EXECUTE'
    ) as anon_boleh_harusnya_false;