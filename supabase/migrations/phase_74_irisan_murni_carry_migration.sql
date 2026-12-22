-- =============================================================================
-- PHASE 74 — PEMISAHAN IRISAN_MURNI DARI CARRY-OVER SATU BULAN
-- =============================================================================
-- STATUS: RANCANGAN. JANGAN DIJALANKAN OTOMATIS.
-- Jalankan manual dengan psql setelah sync dihentikan. Jangan biarkan
-- `supabase db push`/CI menjalankan file ini otomatis.
-- Gunakan `psql -v ON_ERROR_STOP=1 -f ...` agar error langsung menghentikan sesi.
--
-- Sumber audit (snapshot 15 Nov 2026, repeatable read; direkonsiliasi):
-- Snapshot rekonsiliasi: 2026-11-15 08:48:24 UTC.
-- PERINGATAN: cron job 14 (pln-status-engine-every-1m) masih aktif dan terus
-- menambah baris IRISAN lama. Hentikan job tersebut sebelum memakai snapshot
-- ini; jika tidak, preflight di bawah akan menolak dengan benar.
--   * 1.057 baris audit satu bulan + periode sebelumnya UNPAID.
--   * 1.056 di antaranya carry efektif untuk periode target 202611.
--   * 1 baris dikecualikan: raw MEI25 (bukan periode target), tetap diaudit.
--   * IRISAN murni berasal dari provider 2/3 bulan yang berakhir di target;
--     snapshot 08:48 UTC = 225, live 08:53 UTC = 224. Jumlah ini tidak dipatok.
--   * Split lama IRISAN/non-IRISAN dan jumlah review TIDAK dipatok: trigger
--     lama masih menyalin IRISAN setiap kali cron 14 berjalan. Snapshot
--     08:48 UTC: 197 IRISAN / 859 non-IRISAN / 3 review; 08:52 UTC:
--     206 / 850 / 3. Migrasi menormalisasi seluruh carry IRISAN saat freeze.
--
-- PRASYARAT WAJIB:
--   1. Hentikan sync PITU_PLN_STATUS dan pembayaran selama migrasi. Secara
--      khusus pause cron job 14 `pln-status-engine-every-1m`; preflight akan
--      menolak jika job itu masih aktif.
--   2. Pastikan snapshot ulang tetap 1.057 audit / 1.056 carry efektif /
--      1 excluded. Split IRISAN/non-IRISAN dan jumlah murni/review dicatat,
--      bukan dipatok. Jika angka stabil ini berubah, STOP.
--      Nilai ekspektasi di STEP 0 hanya boleh diubah setelah snapshot baru
--      disetujui; jangan menghapus assertion.
--   3. Backup database/schema sebelum menjalankan file ini.
--   4. Deploy migration ini SEBELUM engine versi yang menulis irisan_kind.
--      Engine versi lama tidak menulis irisan_kind, tetapi trigger baru akan
--      menolak kategori IRISAN tanpa kind yang sah pada baris baru.
--   5. Jangan aktifkan sync sampai validasi di bagian 7 lulus.
--
-- Urutan file:
--   STEP 0  preflight read-only
--   STEP 1  schema: irisan_kind
--   STEP 2  backup 1.057 baris audit (1.056 eligible + 1 excluded)
--   STEP 3  klasifikasi 1.056 carry + IRISAN murni + review
--   STEP 4  normalisasi seluruh baris IRISAN carry pada snapshot
--   STEP 5  trigger validasi-only
--   STEP 6  constraint + index + validasi
--   STEP 7  query verifikasi
--   STEP 8  rollback (file terpisah: phase_74_..._rollback.sql)
--
-- File ini TIDAK mengubah data sampai STEP 2 dan seterusnya dijalankan.
-- =============================================================================

-- =============================================================================
-- STEP 0 — PREFLIGHT READ-ONLY (jalankan dulu, tidak menulis)
-- =============================================================================
-- Angka harus sama dengan snapshot yang disetujui. Jika berbeda, sync masih
-- berjalan atau data berubah; jangan lanjut.

DO $preflight$
DECLARE
  v_audit_one_month bigint;
  v_carry bigint;
  v_carry_irisan bigint;
  v_carry_non_irisan bigint;
  v_excluded bigint;
  v_murni bigint;
  v_review bigint;
  v_cron_active boolean := false;
BEGIN
  WITH one_month AS (
    SELECT b.id, b.category, upper(trim(a.provider_period_raw)) AS raw
    FROM public.billings b
    JOIN public.customers c ON c.id = b.customer_id
    JOIN LATERAL (
      SELECT provider_period_raw
      FROM public.pitu_inquiry_audit
      WHERE idpel = c.id_pelanggan AND period = b.period
      ORDER BY last_queried_at DESC NULLS LAST
      LIMIT 1
    ) a ON true
    JOIN public.billings p
      ON p.customer_id = b.customer_id AND p.period = '202610'
    WHERE b.period = '202611'
      AND b.status = 'UNPAID'
      AND upper(trim(a.provider_period_raw)) ~ '^[A-Z]{3}[0-9]{2}$'
      AND p.status = 'UNPAID'
  ), carry AS (
    SELECT * FROM one_month WHERE raw = 'NOV26'
  )
  SELECT
    (SELECT count(*) FROM one_month),
    (SELECT count(*) FROM carry),
    (SELECT count(*) FROM carry WHERE category = 'IRISAN'),
    (SELECT count(*) FROM carry WHERE category <> 'IRISAN'),
    (SELECT count(*) FROM one_month WHERE raw <> 'NOV26')
    INTO v_audit_one_month, v_carry, v_carry_irisan, v_carry_non_irisan, v_excluded;

  SELECT count(*)
    INTO v_murni
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  JOIN LATERAL (
    SELECT provider_period_raw
    FROM public.pitu_inquiry_audit
    WHERE idpel = c.id_pelanggan AND period = b.period
    ORDER BY last_queried_at DESC NULLS LAST
    LIMIT 1
  ) a ON true
  WHERE b.period = '202611'
    AND b.status = 'UNPAID'
    AND b.category = 'IRISAN'
    AND (upper(a.provider_period_raw) LIKE '%,%'
         OR upper(a.provider_period_raw) ~ '\( *[23] *BULAN *\)'
         OR upper(a.provider_period_raw) ~ '(^|[^0-9])[23][[:space:]]*BULAN'
         OR upper(a.provider_period_raw) LIKE '%SAMPAI%')
    AND upper(trim(a.provider_period_raw)) ~ '(^|,)[[:space:]]*NOV26[[:space:]]*$';

  SELECT count(*)
    INTO v_review
  FROM public.billings b
  WHERE b.period = '202611'
    AND b.status = 'UNPAID'
    AND b.category = 'IRISAN';
  v_review := v_review - v_murni - v_carry_irisan;

  RAISE NOTICE 'Preflight audit_one_month=% carry_efektif=% carry_IRISAN=% carry_non_IRISAN=% excluded=% murni=% review=%',
    v_audit_one_month, v_carry, v_carry_irisan, v_carry_non_irisan, v_excluded, v_murni, v_review;

  IF v_audit_one_month <> 1057 THEN
    RAISE EXCEPTION 'Preflight gagal: audit one-month=% (harus 1057). STOP.', v_audit_one_month;
  END IF;
  IF v_carry <> 1056 THEN
    RAISE EXCEPTION 'Preflight gagal: carry efektif=% (harus 1056). STOP; snapshot berubah.', v_carry;
  END IF;
  IF v_excluded <> 1 THEN
    RAISE EXCEPTION 'Preflight gagal: excluded non-target=% (harus 1). STOP; snapshot berubah.', v_excluded;
  END IF;
  -- Jumlah murni/review dapat berubah saat provider/cron masih bergerak;
  -- dicatat di NOTICE dan query verifikasi, bukan dijadikan blocker.
  -- Split IRISAN/non-IRISAN dan review sengaja tidak dipatok. Trigger lama
  -- masih menambah IRISAN selama cron aktif; yang penting total carry stabil.
  IF v_carry_irisan + v_carry_non_irisan <> v_carry THEN
    RAISE EXCEPTION 'Preflight gagal: split carry tidak menjumlah ke total (%; %)', v_carry_irisan, v_carry_non_irisan;
  END IF;

  -- Guard scheduler: memeriksa sync_jobs saja tidak cukup karena cron dapat
  -- memulai job baru di antara preflight dan UPDATE.
  IF to_regclass('cron.job') IS NOT NULL THEN
    EXECUTE
      'SELECT EXISTS (SELECT 1 FROM cron.job WHERE jobname = ''pln-status-engine-every-1m'' AND active)'
      INTO v_cron_active;
    IF v_cron_active THEN
      RAISE EXCEPTION 'Preflight gagal: cron pln-status-engine-every-1m masih aktif. Hentikan job dulu.';
    END IF;
  END IF;

  IF EXISTS (
    SELECT 1
    FROM public.sync_jobs
    WHERE job_type = 'PITU_PLN_STATUS'
      AND status = 'RUNNING'
  ) THEN
    RAISE EXCEPTION 'Preflight gagal: sync PITU masih RUNNING. Hentikan sync dulu.';
  END IF;
END
$preflight$;

-- =============================================================================
-- STEP 1 — SCHEMA: IRISAN KIND
-- =============================================================================
-- category tetap hanya PREVENTIF/KOREKTIF/IRISAN. Kind adalah metadata baru.
-- IRISAN_REVIEW hanya untuk baris lama yang belum dapat dibuktikan murni/carry;
-- engine tidak boleh menulis nilai ini.
ALTER TABLE public.billings
  ADD COLUMN IF NOT EXISTS irisan_kind text NOT NULL DEFAULT 'NORMAL';

ALTER TABLE public.billings
  DROP CONSTRAINT IF EXISTS billings_irisan_kind_check;
ALTER TABLE public.billings
  ADD CONSTRAINT billings_irisan_kind_check
  CHECK (irisan_kind IN ('NORMAL', 'IRISAN_MURNI', 'IRISAN_CARRY', 'IRISAN_REVIEW'));

CREATE INDEX IF NOT EXISTS billings_period_irisan_kind_idx
  ON public.billings (period, irisan_kind)
  WHERE status = 'UNPAID';

COMMENT ON COLUMN public.billings.irisan_kind IS
  'IRISAN_MURNI = provider 2/3 bulan; IRISAN_CARRY = 1 bulan + prev UNPAID; NORMAL = lainnya; IRISAN_REVIEW = legacy tanpa bukti.';

-- =============================================================================
-- STEP 2 — BACKUP 1.057 BARIS
-- =============================================================================
-- Backup harus dibuat sebelum normalisasi. Jangan truncate/drop tabel ini
-- sampai satu siklus pembayaran selesai.
CREATE TABLE IF NOT EXISTS public.billing_irisan_carry_backup_20261115 AS
SELECT
  b.id                    AS billing_id,
  b.customer_id,
  b.period,
  b.status,
  b.category              AS old_category,
  b.penalty               AS old_penalty,
  b.amount                AS old_amount,
  b.admin_bank            AS old_admin_bank,
  b.total_amount          AS old_total_amount,
  b.irisan_kind            AS old_irisan_kind,
  c.id_pelanggan,
  a.provider_period_raw,
  (upper(trim(a.provider_period_raw)) = 'NOV26') AS carry_eligible,
  CASE
    WHEN upper(trim(a.provider_period_raw)) = 'NOV26' THEN NULL
    ELSE 'NON_TARGET_ONE_MONTH'
  END                     AS exclusion_reason,
  p.category              AS prev_category,
  p.status                AS prev_status,
  p.penalty               AS prev_penalty,
  'PENDING'::text         AS classified_kind,
  NULL::text              AS new_category,
  NULL::numeric           AS new_penalty,
  now()                   AS captured_at,
  NULL::timestamptz       AS applied_at
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
JOIN LATERAL (
  SELECT provider_period_raw
  FROM public.pitu_inquiry_audit
  WHERE idpel = c.id_pelanggan AND period = b.period
  ORDER BY last_queried_at DESC NULLS LAST
  LIMIT 1
) a ON true
JOIN public.billings p
  ON p.customer_id = b.customer_id AND p.period = '202610'
WHERE b.period = '202611'
  AND b.status = 'UNPAID'
  AND upper(trim(a.provider_period_raw)) ~ '^[A-Z]{3}[0-9]{2}$'
  AND p.status = 'UNPAID';

ALTER TABLE public.billing_irisan_carry_backup_20261115
  DROP CONSTRAINT IF EXISTS billing_irisan_carry_backup_20261115_pkey;
ALTER TABLE public.billing_irisan_carry_backup_20261115
  ADD CONSTRAINT billing_irisan_carry_backup_20261115_pkey PRIMARY KEY (billing_id);

CREATE INDEX IF NOT EXISTS billing_irisan_carry_backup_20261115_biller_idx
  ON public.billing_irisan_carry_backup_20261115 (billing_id);

DO $backup_check$
DECLARE
  v_count bigint;
  v_eligible bigint;
  v_excluded bigint;
BEGIN
  SELECT count(*),
         count(*) FILTER (WHERE carry_eligible),
         count(*) FILTER (WHERE NOT carry_eligible)
    INTO v_count, v_eligible, v_excluded
  FROM public.billing_irisan_carry_backup_20261115;

  RAISE NOTICE 'Backup audit rows=% eligible=% excluded=%', v_count, v_eligible, v_excluded;
  IF v_count <> 1057 THEN
    RAISE EXCEPTION 'Backup harus 1057 baris, ditemukan %. STOP.', v_count;
  END IF;
  IF v_eligible <> 1056 OR v_excluded <> 1 THEN
    RAISE EXCEPTION 'Backup eligible/excluded tidak sesuai: eligible=%, excluded=%', v_eligible, v_excluded;
  END IF;
END
$backup_check$;

-- Simpan semua nilai baru untuk audit dan rollback.
COMMENT ON TABLE public.billing_irisan_carry_backup_20261115 IS
  'Immutable backup 1.057 baris audit sebelum phase 74 (1.056 eligible + 1 excluded). Jangan dihapus sebelum rekonsiliasi selesai.';

-- =============================================================================
-- STEP 3 — KLASIFIKASI
-- =============================================================================
-- Trigger lama WAJIB dimatikan sebelum UPDATE pertama di STEP 3. Trigger lama
-- bereaksi terhadap UPDATE apa pun dan akan menyalin kategori/denda bila masih
-- aktif. STEP 3-6 berada dalam satu transaksi.
BEGIN;

ALTER TABLE public.billings
  DISABLE TRIGGER trg_billings_irisan_guard;

-- 3A. Baris IRISAN murni dari provider 2/3 bulan yang berakhir di periode
--     target. Snapshot audit mencatat 225 baris UNPAID; jumlah live dapat
--     bergeser. Baris PAID periode yang sama juga diberi kind agar demosi
--     PAID -> UNPAID tidak menabrak trigger. Konsolidasi lama tidak MURNI.
UPDATE public.billings b
SET irisan_kind = 'IRISAN_MURNI'
FROM public.customers c
JOIN LATERAL (
  SELECT provider_period_raw
  FROM public.pitu_inquiry_audit
  WHERE idpel = c.id_pelanggan AND period = '202611'
  ORDER BY last_queried_at DESC NULLS LAST
  LIMIT 1
) a ON true
WHERE b.customer_id = c.id
  AND b.period = '202611'
  AND b.category = 'IRISAN'
  AND NOT EXISTS (
    SELECT 1
    FROM public.billing_irisan_carry_backup_20261115 x
    WHERE x.billing_id = b.id
  )
  AND (
    upper(a.provider_period_raw) LIKE '%,%'
    OR upper(a.provider_period_raw) ~ '\( *[23] *BULAN *\)'
    OR upper(a.provider_period_raw) ~ '(^|[^0-9])[23][[:space:]]*BULAN'
    OR upper(a.provider_period_raw) LIKE '%SAMPAI%'
  )
  AND upper(trim(a.provider_period_raw)) ~ '(^|,)[[:space:]]*NOV26[[:space:]]*$';

-- 3B. Sisa kategori IRISAN yang tidak dapat dibuktikan murni/carry.
--     Jangan dipaksa menjadi MURNI; masukkan ke review agar trigger tidak
--     menganggapnya bukti provider 2/3 bulan.
UPDATE public.billings b
SET irisan_kind = 'IRISAN_REVIEW'
WHERE b.period = '202611'
  AND b.category = 'IRISAN'
  AND b.irisan_kind = 'NORMAL'
  AND NOT EXISTS (
    SELECT 1
    FROM public.billing_irisan_carry_backup_20261115 x
    WHERE x.billing_id = b.id
  );

-- 3C. Hanya carry eligible yang masuk kind CARRY. Baris audit yang raw-nya
--     bukan periode target tidak boleh menjadi CARRY; jika masih IRISAN,
--     baris itu masuk REVIEW, bukan dipaksa normal tanpa bukti.
UPDATE public.billings b
SET irisan_kind = CASE
  WHEN x.carry_eligible THEN 'IRISAN_CARRY'
  WHEN b.category = 'IRISAN' THEN 'IRISAN_REVIEW'
  ELSE 'NORMAL'
END
FROM public.billing_irisan_carry_backup_20261115 x
WHERE b.id = x.billing_id
  AND b.period = '202611'
  AND b.status = 'UNPAID';

-- 3D. Catat hasil klasifikasi di backup (belum mengubah nominal).
UPDATE public.billing_irisan_carry_backup_20261115 x
SET classified_kind = b.irisan_kind
FROM public.billings b
WHERE b.id = x.billing_id;

-- Review queue: baris yang perlu dibuktikan manual sebelum dianggap murni.
CREATE TABLE IF NOT EXISTS public.billing_irisan_review_20261115 AS
SELECT
  b.id AS billing_id,
  b.customer_id,
  c.id_pelanggan,
  c.nama,
  b.biller_id,
  b.period,
  b.category,
  b.amount,
  b.penalty,
  a.provider_period_raw,
  p.category AS prev_category,
  p.status AS prev_status,
  p.penalty AS prev_penalty,
  now() AS captured_at
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
LEFT JOIN LATERAL (
  SELECT provider_period_raw
  FROM public.pitu_inquiry_audit
  WHERE idpel = c.id_pelanggan AND period = b.period
  ORDER BY last_queried_at DESC NULLS LAST
  LIMIT 1
) a ON true
LEFT JOIN public.billings p
  ON p.customer_id = b.customer_id AND p.period = '202610'
WHERE b.period = '202611'
  AND b.status = 'UNPAID'
  AND b.irisan_kind = 'IRISAN_REVIEW';

-- =============================================================================
-- STEP 4 — NORMALISASI SELURUH IRISAN CARRY PADA SNAPSHOT
-- =============================================================================
-- 4A. Normalisasi 1.056 carry eligible. Semua yang masih IRISAN berubah
--     kategori/denda; yang sudah PREVENTIF hanya mendapat kind CARRY dan
--     tetap denda 0. Satu baris audit non-target tidak dinormalisasi sebagai
--     carry. Jumlah IRISAN yang berubah dicatat di backup/postcheck.
UPDATE public.billings b
SET
  irisan_kind = 'IRISAN_CARRY',
  category = CASE
    WHEN coalesce(
      b.due_date,
      make_date(
        substring(b.period from 1 for 4)::int,
        substring(b.period from 5 for 2)::int,
        20
      )
    ) >= CURRENT_DATE THEN 'PREVENTIF'
    ELSE 'KOREKTIF'
  END,
  penalty = 0
FROM public.billing_irisan_carry_backup_20261115 x
WHERE b.id = x.billing_id
  AND x.carry_eligible
  AND b.period = '202611'
  AND b.status = 'UNPAID';

-- 4B. Simpan nilai baru untuk audit/rollback.
UPDATE public.billing_irisan_carry_backup_20261115 x
SET
  classified_kind = b.irisan_kind,
  new_category = b.category,
  new_penalty = b.penalty,
  applied_at = now()
FROM public.billings b
WHERE b.id = x.billing_id;

-- 4C. Pastikan tidak ada carry yang masih IRISAN.
DO $normalize_check$
DECLARE
  v_bad bigint;
BEGIN
  SELECT count(*) INTO v_bad
  FROM public.billings
  WHERE period = '202611'
    AND status = 'UNPAID'
    AND irisan_kind = 'IRISAN_CARRY'
    AND category = 'IRISAN';

  IF v_bad > 0 THEN
    RAISE EXCEPTION 'Masih ada % carry berkategori IRISAN. STOP.', v_bad;
  END IF;
END
$normalize_check$;

-- =============================================================================
-- STEP 5 — TRIGGER VALIDASI-ONLY
-- =============================================================================
-- Trigger tidak lagi mengubah kategori atau penalty. Ia hanya menolak
-- kombinasi yang tidak konsisten. Tidak ada lookup periode sebelumnya.
-- Contract test rollback-only: scripts/phase_74_trigger_rollback_tests.sql.
CREATE OR REPLACE FUNCTION public.enforce_irisan_aktif_billing()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $function$
BEGIN
  -- Periode historis tidak diatur oleh guard ini. Status PAID tidak
  -- membebaskan konsistensi category/kind: baris PAID yang masih IRISAN
  -- juga harus membawa kind MURNI/REVIEW agar tidak menjadi sticky.
  IF NEW.period IS NULL
     OR NEW.period !~ '^[0-9]{6}$'
     OR NEW.period < '202611'
  THEN
    RETURN NEW;
  END IF;

  -- IRISAN hanya boleh berasal dari bukti provider 2/3 bulan, atau baris
  -- legacy yang secara eksplisit ditandai REVIEW. Engine tidak menulis REVIEW.
  IF upper(coalesce(NEW.category, '')) = 'IRISAN'
     AND NEW.irisan_kind NOT IN ('IRISAN_MURNI', 'IRISAN_REVIEW') THEN
    RAISE EXCEPTION
      'Kategori IRISAN hanya untuk IRISAN_MURNI/IRISAN_REVIEW (billing %, period %)',
      NEW.id, NEW.period
      USING ERRCODE = '23514';
  END IF;

  IF NEW.irisan_kind IN ('IRISAN_MURNI', 'IRISAN_REVIEW')
     AND upper(coalesce(NEW.category, '')) <> 'IRISAN' THEN
    RAISE EXCEPTION
      '% wajib berkategori IRISAN (billing %, period %)',
      NEW.irisan_kind, NEW.id, NEW.period
      USING ERRCODE = '23514';
  END IF;

  IF NEW.irisan_kind = 'IRISAN_CARRY'
     AND upper(coalesce(NEW.category, '')) = 'IRISAN' THEN
    RAISE EXCEPTION
      'IRISAN_CARRY tidak boleh berkategori IRISAN (billing %, period %)',
      NEW.id, NEW.period
      USING ERRCODE = '23514';
  END IF;

  -- Trigger tidak pernah menyentuh NEW.penalty.
  RETURN NEW;
END;
$function$;

ALTER TABLE public.billings
  ENABLE TRIGGER trg_billings_irisan_guard;

-- =============================================================================
-- STEP 6 — CONSTRAINT + INDEX + VALIDASI
-- =============================================================================
ALTER TABLE public.billings
  DROP CONSTRAINT IF EXISTS billings_irisan_carry_category_check;
ALTER TABLE public.billings
  ADD CONSTRAINT billings_irisan_carry_category_check
  CHECK (irisan_kind <> 'IRISAN_CARRY' OR category <> 'IRISAN')
  NOT VALID;

ALTER TABLE public.billings
  DROP CONSTRAINT IF EXISTS billings_irisan_murni_category_check;
ALTER TABLE public.billings
  ADD CONSTRAINT billings_irisan_murni_category_check
  CHECK (irisan_kind NOT IN ('IRISAN_MURNI', 'IRISAN_REVIEW') OR category = 'IRISAN')
  NOT VALID;

ALTER TABLE public.billings
  VALIDATE CONSTRAINT billings_irisan_carry_category_check;
ALTER TABLE public.billings
  VALIDATE CONSTRAINT billings_irisan_murni_category_check;

DO $post_check$
DECLARE
  v_backup bigint;
  v_carry bigint;
  v_carry_irisan bigint;
  v_carry_penalty bigint;
  v_old_irisan bigint;
  v_excluded bigint;
  v_old_penalty numeric;
  v_murni bigint;
  v_review bigint;
  v_bad_refs bigint;
  v_ref_count bigint;
  v_missing bigint;
  v_delta_amount numeric;
  v_delta_admin numeric;
  v_delta_penalty numeric;
BEGIN
  SELECT count(*) INTO v_backup
  FROM public.billing_irisan_carry_backup_20261115;

  SELECT count(*),
         count(*) FILTER (WHERE category = 'IRISAN'),
         count(*) FILTER (WHERE penalty <> 0)
    INTO v_carry, v_carry_irisan, v_carry_penalty
  FROM public.billings
  WHERE period = '202611'
    AND status = 'UNPAID'
    AND irisan_kind = 'IRISAN_CARRY';

  SELECT count(*) INTO v_old_irisan
  FROM public.billing_irisan_carry_backup_20261115
  WHERE old_category = 'IRISAN';

  SELECT count(*) INTO v_excluded
  FROM public.billing_irisan_carry_backup_20261115
  WHERE NOT carry_eligible;

  SELECT coalesce(sum(old_penalty), 0) INTO v_old_penalty
  FROM public.billing_irisan_carry_backup_20261115
  WHERE carry_eligible;

  SELECT count(*) INTO v_murni
  FROM public.billings
  WHERE period = '202611'
    AND status = 'UNPAID'
    AND irisan_kind = 'IRISAN_MURNI';

  SELECT count(*) INTO v_review
  FROM public.billings
  WHERE period = '202611'
    AND status = 'UNPAID'
    AND irisan_kind = 'IRISAN_REVIEW';

  SELECT count(*) INTO v_missing
  FROM public.billing_irisan_carry_backup_20261115 x
  LEFT JOIN public.billings b ON b.id = x.billing_id
  WHERE b.id IS NULL;

  SELECT
    coalesce(sum(b.amount - x.old_amount), 0),
    coalesce(sum(b.admin_bank - x.old_admin_bank), 0),
    coalesce(sum(b.penalty - x.old_penalty), 0)
    INTO v_delta_amount, v_delta_admin, v_delta_penalty
  FROM public.billing_irisan_carry_backup_20261115 x
  JOIN public.billings b ON b.id = x.billing_id;

  RAISE NOTICE 'POST carry=% backup=% old_irisan=% excluded=% old_penalty=% carry_irisan=% carry_penalty_rows=% murni=% review=% missing=% delta_amount=% delta_admin=% delta_penalty=%',
    v_carry, v_backup, v_old_irisan, v_excluded, v_old_penalty, v_carry_irisan, v_carry_penalty, v_murni, v_review, v_missing,
    v_delta_amount, v_delta_admin, v_delta_penalty;

  IF v_backup <> 1057 OR v_carry <> 1056 THEN
    RAISE EXCEPTION 'Jumlah carry tidak sesuai: backup=% carry=%', v_backup, v_carry;
  END IF;
  IF v_carry_irisan <> 0 THEN
    RAISE EXCEPTION 'Masih ada % carry berkategori IRISAN', v_carry_irisan;
  END IF;
  IF v_excluded <> 1 THEN
    RAISE EXCEPTION 'Backup excluded non-target harus 1, ditemukan %', v_excluded;
  END IF;
  IF v_carry_penalty <> 0 THEN
    RAISE EXCEPTION 'Masih ada % carry dengan penalty bukan nol', v_carry_penalty;
  END IF;

  -- Empat nama acuan adalah kontrak bisnis: harus tetap IRISAN_MURNI.
  SELECT count(*),
         count(*) FILTER (WHERE b.irisan_kind <> 'IRISAN_MURNI')
    INTO v_ref_count, v_bad_refs
  FROM public.billings b
  JOIN public.customers c ON c.id = b.customer_id
  WHERE b.period = '202611'
    AND c.id_pelanggan IN (
      '535111187918', -- AMAD UMIN
      '535110978806', -- JATNA
      '535110562246', -- SANDY BUDIMAN P
      '535111196382'  -- WARYA
    );
  IF v_ref_count <> 4 THEN
    RAISE EXCEPTION 'Empat nama acuan tidak lengkap: ditemukan %', v_ref_count;
  END IF;
  IF v_bad_refs <> 0 THEN
    RAISE EXCEPTION '% dari empat nama acuan tidak IRISAN_MURNI', v_bad_refs;
  END IF;
  IF v_missing <> 0 THEN
    RAISE EXCEPTION '% baris backup tidak ditemukan di billings', v_missing;
  END IF;
  IF v_delta_amount <> 0 OR v_delta_admin <> 0 THEN
    RAISE EXCEPTION 'Amount/admin berubah: amount=%, admin=%', v_delta_amount, v_delta_admin;
  END IF;
  -- Semua denda lama pada 1.056 carry eligible harus hilang tepat sebesar
  -- total yang tercatat di backup; baris excluded tidak ikut dinormalisasi.
  IF v_delta_penalty <> -v_old_penalty THEN
    RAISE EXCEPTION 'Delta penalty carry harus -% , ditemukan %', v_old_penalty, v_delta_penalty;
  END IF;
END
$post_check$;

COMMIT;

-- Segarkan schema cache PostgREST agar kolom irisan_kind langsung terlihat.
NOTIFY pgrst, 'reload schema';

-- =============================================================================
-- STEP 7 — VERIFIKASI MANUAL (read-only)
-- =============================================================================
-- 7A. Distribusi kind periode 202611.
SELECT irisan_kind, count(*) AS rows
FROM public.billings
WHERE period = '202611' AND status = 'UNPAID'
GROUP BY irisan_kind
ORDER BY irisan_kind;

-- 7B. Tidak boleh ada carry IRISAN / carry penalty > 0.
SELECT
  count(*) FILTER (WHERE category = 'IRISAN') AS carry_irisan,
  count(*) FILTER (WHERE penalty <> 0) AS carry_penalty_nonzero
FROM public.billings
WHERE period = '202611'
  AND status = 'UNPAID'
  AND irisan_kind = 'IRISAN_CARRY';

-- 7C. Empat nama acuan harus tetap IRISAN_MURNI.
SELECT b.id, c.id_pelanggan, c.nama, b.irisan_kind, b.category, b.penalty,
       a.provider_period_raw
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
LEFT JOIN LATERAL (
  SELECT provider_period_raw
  FROM public.pitu_inquiry_audit
  WHERE idpel = c.id_pelanggan AND period = b.period
  ORDER BY last_queried_at DESC NULLS LAST
  LIMIT 1
) a ON true
WHERE b.period = '202611'
  AND c.id_pelanggan IN (
    '535111187918', -- AMAD UMIN
    '535110978806', -- JATNA
    '535110562246', -- SANDY BUDIMAN P
    '535111196382'  -- WARYA
  )
ORDER BY c.id_pelanggan;

-- 7D. WARYA dengan prev PAID tidak boleh menjadi carry.
SELECT b.irisan_kind, b.category, b.penalty, a.provider_period_raw
FROM public.billings b
JOIN public.customers c ON c.id = b.customer_id
LEFT JOIN LATERAL (
  SELECT provider_period_raw
  FROM public.pitu_inquiry_audit
  WHERE idpel = c.id_pelanggan AND period = b.period
  ORDER BY last_queried_at DESC NULLS LAST
  LIMIT 1
) a ON true
WHERE b.period = '202611' AND c.id_pelanggan = '535111196253';

-- 7E. Ringkasan finansial: 1.057 baris audit, 1.056 eligible; jumlah IRISAN
--     yang berubah mengikuti snapshot saat freeze. Satu excluded tidak
--     dihitung carry.
SELECT
  count(*) AS rows,
  count(*) FILTER (WHERE x.carry_eligible) AS eligible_rows,
  count(*) FILTER (WHERE x.old_category = 'IRISAN') AS rows_old_irisan,
  sum(x.old_penalty) AS old_penalty,
  sum(x.new_penalty) AS new_penalty
FROM public.billing_irisan_carry_backup_20261115 x;

-- 7F. Review queue harus kosong untuk carry; isi hanya legacy yang tidak
--     dapat dibuktikan murni/carry.
SELECT count(*) AS review_rows
FROM public.billing_irisan_review_20261115;

-- =============================================================================
-- STEP 8 — CATATAN ROLLBACK
-- =============================================================================
-- Rollback lengkap ada di:
--   supabase/migrations/phase_74_irisan_murni_carry_rollback.sql
--
-- Ringkasan rollback:
--   1. Disable trigger.
--   2. Restore category/penalty dari billing_irisan_carry_backup_20261115.
--   3. Restore function trigger lama (menyalin IRISAN/penalty) HANYA jika
--      benar-benar ingin mengembalikan perilaku lama.
--   4. Drop constraint/index/kolom irisan_kind.
--   5. Jangan drop tabel backup.
--
-- Jangan jalankan rollback finansial tanpa disable trigger: trigger baru akan
-- menolak kategori IRISAN + kind CARRY.
-- =============================================================================
