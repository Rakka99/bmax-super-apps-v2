-- ============================================================================
-- Phase 127 — Perbaikan get_inquiry_realtime_health() (hilangkan false-positive)
-- ----------------------------------------------------------------------------
-- Masalah sebelumnya:
--   healthy = true hanya karena latest_inquiry_at < 5 menit, padahal seluruh
--   inquiry gagal (success_5m = 0, errors_5m > 0). Selain itu success_5m
--   menghitung semua HTTP 2xx, termasuk ERROR/REJECTED dengan HTTP 200.
--
-- Perbaikan:
--   * success_5m = hanya validation_status sukses (VALID / PAID / PAID_NO_AMOUNT),
--     provider_status bukan ERROR, dan HTTP 2xx.
--   * errors_5m  = semua baris non-sukses (ERROR / REJECTED, provider ERROR,
--     atau HTTP >= 400).
--   * healthy    = ada aktivitas dalam 5 menit terakhir, minimal 1 sukses,
--     dan rasio sukses >= 90% dari inquiries_5m.
--
-- Signature dan hak akses fungsi dipertahankan (CREATE OR REPLACE).
-- ============================================================================

create or replace function public.get_inquiry_realtime_health()
returns table(
  server_time timestamp with time zone,
  active_period text,
  latest_inquiry_at timestamp with time zone,
  inquiries_5m bigint,
  success_5m bigint,
  errors_5m bigint,
  healthy boolean
)
language sql
stable
set search_path to 'public'
as $function$
  with params as (
    select
      now() as ts,
      to_char(current_date, 'YYYYMM') as period,
      now() - interval '5 minutes' as since
  ),
  s as (
    select
      max(a.last_queried_at) as latest_inquiry_at,
      count(*) filter (where a.last_queried_at >= p.since) as inquiries_5m,
      count(*) filter (
        where a.last_queried_at >= p.since
          and a.validation_status in ('VALID', 'PAID', 'PAID_NO_AMOUNT')
          and coalesce(a.provider_status, '') <> 'ERROR'
          and coalesce(a.provider_http_status, 200) between 200 and 299
      ) as success_5m,
      count(*) filter (
        where a.last_queried_at >= p.since
          and (
            a.validation_status not in ('VALID', 'PAID', 'PAID_NO_AMOUNT')
            or coalesce(a.provider_status, '') = 'ERROR'
            or coalesce(a.provider_http_status, 0) >= 400
          )
      ) as errors_5m
    from public.pitu_inquiry_audit a
    cross join params p
    where a.period = p.period
  )
  select
    p.ts,
    p.period,
    s.latest_inquiry_at,
    s.inquiries_5m,
    s.success_5m,
    s.errors_5m,
    (
      s.latest_inquiry_at >= p.since
      and s.inquiries_5m > 0
      and s.success_5m > 0
      and s.success_5m::numeric / nullif(s.inquiries_5m, 0) >= 0.9
    ) as healthy
  from s
  cross join params p;
$function$;
