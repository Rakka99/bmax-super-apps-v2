-- Phase 25: production hardening / security verification contract.
-- No UI/schema redesign. The migration is intentionally lightweight because
-- the privileged reconciliation RPC was already deployed in Phase 24.
-- Keep execute permission explicit and prevent anonymous execution.
revoke execute on function public.execute_and_verify_billing_reconciliation(text) from public, anon;
grant execute on function public.execute_and_verify_billing_reconciliation(text) to authenticated;
