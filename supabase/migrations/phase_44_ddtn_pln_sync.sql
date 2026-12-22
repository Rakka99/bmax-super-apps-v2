-- Phase 44: DDTN PLN Sync - Add synced_at and source columns to billings
-- This migration adds columns needed for DDTN integration tracking.
-- No destructive changes. Safe to run multiple times.

-- Add columns if they don't exist
DO $$
BEGIN
  -- Add synced_at column if missing
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns 
    WHERE table_schema = 'public' 
      AND table_name = 'billings' 
      AND column_name = 'synced_at'
  ) THEN
    ALTER TABLE public.billings ADD COLUMN synced_at TIMESTAMPTZ;
  END IF;

  -- Add source column if missing
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns 
    WHERE table_schema = 'public' 
      AND table_name = 'billings' 
      AND column_name = 'source'
  ) THEN
    ALTER TABLE public.billings ADD COLUMN source VARCHAR(50) DEFAULT 'MANUAL';
  END IF;
END
$$;

-- Add index for faster lookups by source and synced_at
CREATE INDEX IF NOT EXISTS idx_billings_source ON public.billings(source);
CREATE INDEX IF NOT EXISTS idx_billings_synced_at ON public.billings(synced_at);

-- Add comment to document the DDTN integration
COMMENT ON COLUMN public.billings.synced_at IS 'Timestamp when billing was last synchronized from external source (e.g., DDTN API)';
COMMENT ON COLUMN public.billings.source IS 'Source of billing data: MANUAL, ADMIN_SYNC, API (DDTN), PIPELINE';
