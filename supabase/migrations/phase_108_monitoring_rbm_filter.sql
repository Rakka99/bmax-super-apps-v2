-- Phase 100: filter RBM pada Monitoring tanpa menarik seluruh baris billing.
-- Mengembalikan daftar biller unik yang punya tagihan pada periode tertentu
-- dengan kode RBM yang cocok. SECURITY INVOKER agar RLS billings tetap aktif.

create index if not exists billings_rbm_code_trgm_idx
  on public.billings using gin (rbm_code gin_trgm_ops);

create or replace function public.monitoring_biller_ids_for_rbm(
  p_period text,
  p_rbm text
)
returns table (biller_id text)
language sql
stable
security invoker
set search_path = public
as $$
  select distinct b.biller_id
  from public.billings b
  cross join (
    select btrim(
      replace(
        replace(
          replace(coalesce(p_rbm, ''), '%', ''),
          '_', ''
        ),
        chr(92), ''
      )
    ) as needle
  ) n
  where b.period = p_period
    and n.needle <> ''
    and b.biller_id is not null
    and b.rbm_code ilike '%' || n.needle || '%'
  order by b.biller_id
$$;

revoke all on function public.monitoring_biller_ids_for_rbm(text, text) from public;
grant execute on function public.monitoring_biller_ids_for_rbm(text, text) to authenticated;
grant execute on function public.monitoring_biller_ids_for_rbm(text, text) to service_role;
