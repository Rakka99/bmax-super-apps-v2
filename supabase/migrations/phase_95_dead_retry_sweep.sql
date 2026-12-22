-- =============================================================================
-- PHASE 95 — SAPUAN DEAD RETRY QUEUE
-- =============================================================================
-- Dua aksi, satu transaksi:
--   1. DEAD yang billing-nya sudah PAID -> DONE tanpa inquiry.
--   2. DEAD transien (429/timeout/5xx/520) -> PENDING, attempt_count=0,
--      dijadwalkan bertahap, dan dibatasi auto_requeue_count (default 2 kali).
--
-- Penolakan deterministik (consolidated, irisan carry, mismatch, HTTP 200
-- rescode 42) TIDAK ikut di-requeue karena jawabannya tidak berubah.
--
-- Additive migration. Tidak mengubah billing, klasifikasi, atau status PAID.
-- =============================================================================

begin;

alter table public.pitu_sync_retry_queue
  add column if not exists auto_requeue_count integer not null default 0;

do $$
begin
  if not exists (
    select 1 from pg_constraint
    where conname = 'pitu_sync_retry_queue_auto_requeue_count_check'
      and conrelid = 'public.pitu_sync_retry_queue'::regclass
  ) then
    alter table public.pitu_sync_retry_queue
      add constraint pitu_sync_retry_queue_auto_requeue_count_check
      check (auto_requeue_count >= 0);
  end if;
end $$;

comment on column public.pitu_sync_retry_queue.auto_requeue_count is
  'Berapa kali baris DEAD transien sudah di-requeue otomatis. Maksimum diatur env PLN_DEAD_TRANSIENT_REQUEUE_MAX.';

create index if not exists idx_pitu_retry_dead_transient
  on public.pitu_sync_retry_queue (period, status, last_error_type, updated_at)
  where status = 'DEAD';

create or replace function public.sweep_dead_retry_queue(
  p_period text,
  p_paid_limit integer default 100,
  p_requeue_limit integer default 6,
  p_max_auto_requeue integer default 2,
  p_min_age_minutes integer default 30,
  p_spread_seconds integer default 60,
  p_requeue_enabled boolean default false,
  p_error_types text[] default array[
    'PROVIDER_HTTP_429','HTTP_429',
    'PROVIDER_HTTP_500','PROVIDER_HTTP_502','PROVIDER_HTTP_503',
    'PROVIDER_HTTP_504','PROVIDER_HTTP_520',
    'HTTP_5XX','HTTP_520','REQUEST_TIMEOUT','PROVIDER_TIMEOUT'
  ]::text[]
)
returns jsonb
language plpgsql
security definer
set search_path = public, pg_temp
as $function$
declare
  v_paid integer := 0;
  v_requeued integer := 0;
  v_paid_limit integer;
  v_requeue_limit integer;
  v_max_auto integer;
  v_min_age integer;
  v_spread integer;
begin
  if p_period is null or btrim(p_period) = '' then
    return jsonb_build_object('paid_closed', 0, 'requeued', 0);
  end if;

  v_paid_limit := greatest(1, least(coalesce(p_paid_limit, 100), 1000));
  v_requeue_limit := greatest(1, least(coalesce(p_requeue_limit, 6), 100));
  v_max_auto := greatest(1, least(coalesce(p_max_auto_requeue, 2), 10));
  v_min_age := greatest(0, least(coalesce(p_min_age_minutes, 30), 10080));
  v_spread := greatest(0, least(coalesce(p_spread_seconds, 60), 3600));

  -- 1) Tutup DEAD yang billing-nya sudah PAID. Ini tidak menyentuh provider.
  with paid as (
    select r.id
    from public.pitu_sync_retry_queue r
    join public.billings b on b.id = r.billing_id
    where r.period = p_period
      and r.status = 'DEAD'
      and b.status = 'PAID'
    order by r.updated_at asc, r.id
    limit v_paid_limit
    for update of r skip locked
  )
  update public.pitu_sync_retry_queue r
  set status = 'DONE',
      locked_at = null,
      last_error_type = 'AUTO_CLOSED_BILLING_PAID',
      last_error_message = left(
        'auto-closed: billing PAID; previous=' || coalesce(r.last_error_type, '-') ||
        ' | ' || coalesce(r.last_error_message, ''), 2000),
      updated_at = now()
  from paid
  where r.id = paid.id;

  get diagnostics v_paid = row_count;

  -- 2) Requeue hanya bila pemanggil menyatakan provider sehat.
  if coalesce(p_requeue_enabled, false) then
    with candidates as (
      select r.id,
             r.auto_requeue_count,
             r.last_error_type,
             r.last_error_message,
             row_number() over (order by r.updated_at asc, r.id) as rn,
             count(*) over () as total
      from public.pitu_sync_retry_queue r
      join public.billings b on b.id = r.billing_id
      join public.customers c on c.id = r.customer_id
      where r.period = p_period
        and r.status = 'DEAD'
        and b.status = 'UNPAID'
        and c.status = 'ACTIVE'
        and upper(coalesce(c.rbm_code, '')) not in ('SAKOTAG', 'SAKOTAB')
        and r.last_error_type = any(coalesce(p_error_types, array[]::text[]))
        and r.auto_requeue_count < v_max_auto
        and r.updated_at <= now() - make_interval(mins => v_min_age)
      order by r.updated_at asc, r.id
      limit v_requeue_limit
    )
    update public.pitu_sync_retry_queue r
    set status = 'PENDING',
        attempt_count = 0,
        locked_at = null,
        next_retry_at = now() + make_interval(
          secs => ((c.rn - 1)::double precision * v_spread) / greatest(c.total, 1)
        ),
        auto_requeue_count = r.auto_requeue_count + 1,
        last_error_type = 'REQUEUE_TRANSIENT_AUTO',
        last_error_message = left(
          'auto-requeue ' || (r.auto_requeue_count + 1) || '/' || v_max_auto ||
          '; previous=' || coalesce(r.last_error_type, '-') ||
          ' | ' || coalesce(r.last_error_message, ''), 2000),
        updated_at = now()
    from candidates c
    where r.id = c.id
      and r.status = 'DEAD';

    get diagnostics v_requeued = row_count;
  end if;

  return jsonb_build_object('paid_closed', v_paid, 'requeued', v_requeued);
end;
$function$;

revoke all on function public.sweep_dead_retry_queue(
  text, integer, integer, integer, integer, integer, boolean, text[]
) from public, anon, authenticated;

grant execute on function public.sweep_dead_retry_queue(
  text, integer, integer, integer, integer, integer, boolean, text[]
) to service_role;

comment on function public.sweep_dead_retry_queue(
  text, integer, integer, integer, integer, integer, boolean, text[]
) is
  'Atomik: tutup DEAD yang billing PAID dan requeue DEAD transien dengan batas auto_requeue_count.';

commit;
