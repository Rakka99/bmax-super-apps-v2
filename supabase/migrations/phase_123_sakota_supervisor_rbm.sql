-- =============================================================================
-- PHASE 123 - SAKOTA / DAYA BESAR MASUK SCOPE SHARED SUPERVISOR
-- =============================================================================
-- RBM SAKOTA (segment DAYA BESAR), SAKOTAG, SAKOTAB = scope Supervisor-only.
-- * Biller tidak bisa melihat/menagih lewat RLS & RPC yang memakai helper.
-- * Worker auto-billing (edge pln-status-engine) juga mengecualikan prefix ini.
-- * sweep_dead_retry_queue memakai helper yang sama, bukan hardcode.
-- Perubahan fungsi saja; tidak ada DDL tabel/data pelanggan di migrasi ini.
-- =============================================================================

CREATE OR REPLACE FUNCTION public.is_shared_supervisor_rbm(p_rbm_code text)
RETURNS boolean
LANGUAGE sql
IMMUTABLE
SET search_path TO ''
AS $function$
  select upper(trim(coalesce(p_rbm_code,''))) like 'SAKOTA%';
$function$;

CREATE OR REPLACE FUNCTION public.sweep_dead_retry_queue(p_period text, p_paid_limit integer DEFAULT 100, p_requeue_limit integer DEFAULT 6, p_max_auto_requeue integer DEFAULT 2, p_min_age_minutes integer DEFAULT 30, p_spread_seconds integer DEFAULT 60, p_requeue_enabled boolean DEFAULT false, p_error_types text[] DEFAULT ARRAY['PROVIDER_HTTP_429'::text, 'HTTP_429'::text, 'PROVIDER_HTTP_500'::text, 'PROVIDER_HTTP_502'::text, 'PROVIDER_HTTP_503'::text, 'PROVIDER_HTTP_504'::text, 'PROVIDER_HTTP_520'::text, 'HTTP_5XX'::text, 'HTTP_520'::text, 'REQUEST_TIMEOUT'::text, 'PROVIDER_TIMEOUT'::text])
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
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
        and not public.is_shared_supervisor_rbm(c.rbm_code)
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
