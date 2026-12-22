create or replace function public.verify_billing_reconciliation(p_period text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare v_uid uuid:=auth.uid(); v_role text; v_total bigint:=0; v_valid bigint:=0; v_orphan bigint:=0; v_exact bigint:=0; v_amb bigint:=0;
begin
 if v_uid is null then raise exception 'AUTH_REQUIRED'; end if;
 if p_period is null or p_period !~ '^\d{6}$' then raise exception 'INVALID_PERIOD'; end if;
 select upper(coalesce(role::text,'')) into v_role from public.profiles where id=v_uid and active=true limit 1;
 if v_role not in ('ADMIN','SUPERVISOR') then raise exception 'FORBIDDEN'; end if;
 select count(*) into v_total from public.billings b where b.period=p_period;
 select count(*) into v_valid from public.billings b join public.customers c on c.id=b.customer_id where b.period=p_period;
 v_orphan:=v_total-v_valid;
 select count(*) into v_exact from public.billings b join public.customers c on c.id_pelanggan=split_part(coalesce(b.external_reference,''),'-',1) where b.period=p_period and (b.customer_id is null or not exists(select 1 from public.customers cc where cc.id=b.customer_id));
 select count(*) into v_amb from (select split_part(coalesce(b.external_reference,''),'-',1) idpel from public.billings b where b.period=p_period and (b.customer_id is null or not exists(select 1 from public.customers cc where cc.id=b.customer_id)) group by 1 having (select count(*) from public.customers c where c.id_pelanggan=split_part(coalesce(b.external_reference,''),'-',1))<>1) x;
 return jsonb_build_object('success',true,'period',p_period,'total_billing',v_total,'valid_customer_relation',v_valid,'orphan_billing',v_orphan,'deterministic_exact_idpel',v_exact,'ambiguous_or_missing_idpel',v_amb,'zero_orphan',v_orphan=0,'verified_at',now());
end $$;
revoke all on function public.verify_billing_reconciliation(text) from public, anon;
grant execute on function public.verify_billing_reconciliation(text) to authenticated;
