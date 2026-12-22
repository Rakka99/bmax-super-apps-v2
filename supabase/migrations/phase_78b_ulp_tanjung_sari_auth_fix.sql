-- =============================================================================
-- PHASE 78B — PERBAIKAN AUTH USERS 53517 (instance_id + token string kosong)
-- =============================================================================
-- Login GoTrue menolak invalid_credentials padahal bcrypt cocok: baris baru
-- memakai instance_id NULL, sedangkan konvensi self-host Supabase (dan semua
-- user lama) memakai 00000000-0000-0000-0000-000000000000. Disamakan juga
-- kolom token dgn preseden (string kosong, bukan NULL).
-- Idempoten: hanya menyentuh baris yang masih NULL.
-- =============================================================================

\set ON_ERROR_STOP on

update auth.users
set instance_id = '00000000-0000-0000-0000-000000000000',
    confirmation_token = coalesce(confirmation_token, ''),
    recovery_token = coalesce(recovery_token, ''),
    email_change = coalesce(email_change, ''),
    email_change_token_new = coalesce(email_change_token_new, '')
where email like '53517.%@bmax.local'
  and (instance_id is null
       or confirmation_token is null or recovery_token is null
       or email_change is null or email_change_token_new is null);

-- verifikasi
select 'V1' as bagian, count(*) as belum_fix
from auth.users
where email like '53517.%@bmax.local'
  and (instance_id is null or confirmation_token is null
       or recovery_token is null or email_change is null
       or email_change_token_new is null);

select 'V2' as bagian, count(*) as total_53517, count(*) filter (where instance_id = '00000000-0000-0000-0000-000000000000') as instance_ok
from auth.users where email like '53517.%@bmax.local';
