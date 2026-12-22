-- Phase 32: Android integration contract for the canonical authenticated user context.
-- The production database already provides get_current_user_context().
-- This migration only verifies its presence and preserves authenticated-only execution.

DO $$
BEGIN
    IF to_regprocedure('public.get_current_user_context()') IS NULL THEN
        RAISE EXCEPTION 'Missing required RPC: public.get_current_user_context()';
    END IF;
END
$$;

REVOKE ALL ON FUNCTION public.get_current_user_context() FROM PUBLIC;
REVOKE ALL ON FUNCTION public.get_current_user_context() FROM anon;
GRANT EXECUTE ON FUNCTION public.get_current_user_context() TO authenticated;
