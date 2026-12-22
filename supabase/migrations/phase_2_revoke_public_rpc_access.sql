-- Applied to Supabase Bmax-Super-Apps on 2026-09-03.
-- Remove PUBLIC/anon execution from privileged RPCs.
revoke execute on function public.get_dashboard_stats() from public;
revoke execute on function public.get_dashboard_stats(text, text) from public;
revoke execute on function public.get_nearby_customers(double precision, double precision, double precision) from public;
revoke execute on function public.create_billing_payment(uuid, numeric, text, text) from public;
revoke execute on function public.get_billing_dashboard(text) from public;
revoke execute on function public.import_billing_rows(text, jsonb, text, date, text, text, text) from public;
revoke execute on function public.reset_biller_password(uuid, text) from public;
revoke execute on function public.resolve_biller_login(text) from public;
grant execute on function public.get_dashboard_stats() to authenticated;
grant execute on function public.get_dashboard_stats(text, text) to authenticated;
grant execute on function public.get_nearby_customers(double precision, double precision, double precision) to authenticated;
grant execute on function public.create_billing_payment(uuid, numeric, text, text) to authenticated;
grant execute on function public.get_billing_dashboard(text) to authenticated;
grant execute on function public.import_billing_rows(text, jsonb, text, date, text, text, text) to authenticated;
grant execute on function public.reset_biller_password(uuid, text) to authenticated;
grant execute on function public.resolve_biller_login(text) to authenticated;
