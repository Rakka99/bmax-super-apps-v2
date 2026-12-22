-- =============================================================================
-- PHASE 74 — TRIGGER CONTRACT TESTS (ROLLBACK ONLY)
-- =============================================================================
-- Prasyarat: function phase 74 `public.enforce_irisan_aktif_billing()` sudah
-- terpasang (migration phase_74 STEP 5). File ini TIDAK menjalankan migration.
--
-- Cara pakai:
--   psql -v ON_ERROR_STOP=1 -f scripts/phase_74_trigger_rollback_tests.sql
--
-- Sifat:
--   * Hanya memakai temporary table; tidak menulis ke public.billings.
--   * Seluruh transaksi diakhiri ROLLBACK.
--   * Tidak ada COMMIT.
-- =============================================================================

BEGIN;

DO $precondition$
BEGIN
  IF to_regprocedure('public.enforce_irisan_aktif_billing()') IS NULL THEN
    RAISE EXCEPTION
      'Phase 74 trigger belum terpasang. Jalankan test ini hanya setelah STEP 5 migration.';
  END IF;

  -- Marker versi validation-only. Ini mencegah test lulus terhadap trigger lama
  -- yang masih menulis category/penalty.
  IF pg_get_functiondef('public.enforce_irisan_aktif_billing()'::regprocedure)
       NOT LIKE '%Trigger tidak pernah menyentuh NEW.penalty%' THEN
    RAISE EXCEPTION
      'Function trigger bukan versi phase 74 validation-only. Test dibatalkan.';
  END IF;
END
$precondition$;

CREATE TEMP TABLE phase74_trigger_billing_test (
  id uuid PRIMARY KEY,
  period text NOT NULL,
  status text NOT NULL,
  category text NOT NULL,
  irisan_kind text NOT NULL,
  penalty numeric NOT NULL DEFAULT 0
) ON COMMIT DROP;

CREATE TRIGGER phase74_trigger_test
BEFORE INSERT OR UPDATE ON phase74_trigger_billing_test
FOR EACH ROW
EXECUTE FUNCTION public.enforce_irisan_aktif_billing();

CREATE TEMP TABLE phase74_trigger_results (
  case_no text,
  scenario text,
  expected text,
  actual text,
  status text
) ON COMMIT DROP;

INSERT INTO phase74_trigger_billing_test (id, period, status, category, irisan_kind, penalty)
VALUES
  ('00000000-0000-4000-8000-000000000001', '202611', 'UNPAID', 'PREVENTIF', 'NORMAL', 123),
  ('00000000-0000-4000-8000-000000000002', '202611', 'UNPAID', 'IRISAN',    'IRISAN_MURNI', 100),
  ('00000000-0000-4000-8000-000000000003', '202611', 'UNPAID', 'IRISAN',    'IRISAN_REVIEW', 0),
  ('00000000-0000-4000-8000-000000000004', '202611', 'UNPAID', 'PREVENTIF', 'IRISAN_CARRY', 0),
  ('00000000-0000-4000-8000-000000000005', '202611', 'PAID',   'IRISAN',    'IRISAN_MURNI', 0),
  ('00000000-0000-4000-8000-000000000006', '202610', 'UNPAID', 'IRISAN',    'NORMAL', 0);

DO $tests$
DECLARE
  v_err text;
  v_state text;
  v_value numeric;
  v_status text;
BEGIN
  -- T01: normal valid; trigger tidak boleh mengubah penalty.
  v_err := NULL;
  BEGIN
    UPDATE phase74_trigger_billing_test
       SET penalty = 456
     WHERE id = '00000000-0000-4000-8000-000000000001';
  EXCEPTION WHEN others THEN
    v_err := SQLERRM;
  END;
  SELECT penalty INTO v_value FROM phase74_trigger_billing_test
   WHERE id = '00000000-0000-4000-8000-000000000001';
  INSERT INTO phase74_trigger_results VALUES (
    'T01', 'NORMAL/PREVENTIF valid',
    'tidak ada error; penalty tetap 456',
    format('error=%s penalty=%s', coalesce(v_err, 'NONE'), v_value),
    CASE WHEN v_err IS NULL AND v_value = 456 THEN 'PASS' ELSE 'FAIL' END
  );

  -- T02: IRISAN_MURNI valid; trigger tidak boleh mengubah penalty.
  v_err := NULL;
  BEGIN
    UPDATE phase74_trigger_billing_test
       SET penalty = 200
     WHERE id = '00000000-0000-4000-8000-000000000002';
  EXCEPTION WHEN others THEN
    v_err := SQLERRM;
  END;
  SELECT penalty INTO v_value FROM phase74_trigger_billing_test
   WHERE id = '00000000-0000-4000-8000-000000000002';
  INSERT INTO phase74_trigger_results VALUES (
    'T02', 'IRISAN_MURNI valid',
    'tidak ada error; penalty tetap 200',
    format('error=%s penalty=%s', coalesce(v_err, 'NONE'), v_value),
    CASE WHEN v_err IS NULL AND v_value = 200 THEN 'PASS' ELSE 'FAIL' END
  );

  -- T03: IRISAN_REVIEW valid untuk legacy.
  v_err := NULL;
  BEGIN
    UPDATE phase74_trigger_billing_test
       SET penalty = 50
     WHERE id = '00000000-0000-4000-8000-000000000003';
  EXCEPTION WHEN others THEN
    v_err := SQLERRM;
  END;
  SELECT penalty INTO v_value FROM phase74_trigger_billing_test
   WHERE id = '00000000-0000-4000-8000-000000000003';
  INSERT INTO phase74_trigger_results VALUES (
    'T03', 'IRISAN_REVIEW valid',
    'tidak ada error; penalty tetap 50',
    format('error=%s penalty=%s', coalesce(v_err, 'NONE'), v_value),
    CASE WHEN v_err IS NULL AND v_value = 50 THEN 'PASS' ELSE 'FAIL' END
  );

  -- T04: IRISAN_CARRY valid hanya dengan kategori normal.
  v_err := NULL;
  BEGIN
    UPDATE phase74_trigger_billing_test
       SET penalty = 0
     WHERE id = '00000000-0000-4000-8000-000000000004';
  EXCEPTION WHEN others THEN
    v_err := SQLERRM;
  END;
  INSERT INTO phase74_trigger_results VALUES (
    'T04', 'IRISAN_CARRY + PREVENTIF valid',
    'tidak ada error',
    coalesce(v_err, 'NONE'),
    CASE WHEN v_err IS NULL THEN 'PASS' ELSE 'FAIL' END
  );

  -- T05: IRISAN + NORMAL ditolak.
  v_err := NULL;
  v_state := NULL;
  BEGIN
    UPDATE phase74_trigger_billing_test
       SET category = 'IRISAN', irisan_kind = 'NORMAL'
     WHERE id = '00000000-0000-4000-8000-000000000001';
  EXCEPTION WHEN others THEN
    v_err := SQLERRM;
    GET STACKED DIAGNOSTICS v_state = RETURNED_SQLSTATE;
  END;
  INSERT INTO phase74_trigger_results VALUES (
    'T05', 'IRISAN + NORMAL ditolak',
    'SQLSTATE 23514; tidak ada perubahan',
    format('sqlstate=%s error=%s', coalesce(v_state, 'NONE'), coalesce(v_err, 'NONE')),
    CASE WHEN v_state = '23514' THEN 'PASS' ELSE 'FAIL' END
  );

  -- T06: IRISAN + IRISAN_CARRY ditolak.
  v_err := NULL;
  v_state := NULL;
  BEGIN
    UPDATE phase74_trigger_billing_test
       SET category = 'IRISAN', irisan_kind = 'IRISAN_CARRY'
     WHERE id = '00000000-0000-4000-8000-000000000004';
  EXCEPTION WHEN others THEN
    v_err := SQLERRM;
    GET STACKED DIAGNOSTICS v_state = RETURNED_SQLSTATE;
  END;
  INSERT INTO phase74_trigger_results VALUES (
    'T06', 'IRISAN + IRISAN_CARRY ditolak',
    'SQLSTATE 23514; tidak ada perubahan',
    format('sqlstate=%s error=%s', coalesce(v_state, 'NONE'), coalesce(v_err, 'NONE')),
    CASE WHEN v_state = '23514' THEN 'PASS' ELSE 'FAIL' END
  );

  -- T07: IRISAN_MURNI dengan kategori PREVENTIF ditolak.
  v_err := NULL;
  v_state := NULL;
  BEGIN
    UPDATE phase74_trigger_billing_test
       SET irisan_kind = 'IRISAN_MURNI'
     WHERE id = '00000000-0000-4000-8000-000000000001';
  EXCEPTION WHEN others THEN
    v_err := SQLERRM;
    GET STACKED DIAGNOSTICS v_state = RETURNED_SQLSTATE;
  END;
  INSERT INTO phase74_trigger_results VALUES (
    'T07', 'IRISAN_MURNI + PREVENTIF ditolak',
    'SQLSTATE 23514; tidak ada perubahan',
    format('sqlstate=%s error=%s', coalesce(v_state, 'NONE'), coalesce(v_err, 'NONE')),
    CASE WHEN v_state = '23514' THEN 'PASS' ELSE 'FAIL' END
  );

  -- T08: PAID tetap harus konsisten, tidak boleh lolos sebagai IRISAN/NORMAL.
  v_err := NULL;
  v_state := NULL;
  BEGIN
    UPDATE phase74_trigger_billing_test
       SET status = 'PAID', category = 'IRISAN', irisan_kind = 'NORMAL'
     WHERE id = '00000000-0000-4000-8000-000000000001';
  EXCEPTION WHEN others THEN
    v_err := SQLERRM;
    GET STACKED DIAGNOSTICS v_state = RETURNED_SQLSTATE;
  END;
  SELECT status INTO v_status FROM phase74_trigger_billing_test
   WHERE id = '00000000-0000-4000-8000-000000000001';
  INSERT INTO phase74_trigger_results VALUES (
    'T08', 'PAID + IRISAN + NORMAL ditolak',
    'SQLSTATE 23514; status tetap UNPAID',
    format('sqlstate=%s status=%s', coalesce(v_state, 'NONE'), v_status),
    CASE WHEN v_state = '23514' AND v_status = 'UNPAID' THEN 'PASS' ELSE 'FAIL' END
  );

  -- T09: PAID yang valid (IRISAN_MURNI) tidak boleh diubah penalty-nya.
  v_err := NULL;
  BEGIN
    UPDATE phase74_trigger_billing_test
       SET penalty = 77
     WHERE id = '00000000-0000-4000-8000-000000000005';
  EXCEPTION WHEN others THEN
    v_err := SQLERRM;
  END;
  SELECT penalty INTO v_value FROM phase74_trigger_billing_test
   WHERE id = '00000000-0000-4000-8000-000000000005';
  INSERT INTO phase74_trigger_results VALUES (
    'T09', 'PAID + IRISAN_MURNI valid',
    'tidak ada error; penalty tetap 77',
    format('error=%s penalty=%s', coalesce(v_err, 'NONE'), v_value),
    CASE WHEN v_err IS NULL AND v_value = 77 THEN 'PASS' ELSE 'FAIL' END
  );

  -- T10: periode historis tidak diatur oleh guard.
  v_err := NULL;
  BEGIN
    UPDATE phase74_trigger_billing_test
       SET category = 'PREVENTIF'
     WHERE id = '00000000-0000-4000-8000-000000000006';
  EXCEPTION WHEN others THEN
    v_err := SQLERRM;
  END;
  INSERT INTO phase74_trigger_results VALUES (
    'T10', 'periode historis dikecualikan',
    'tidak ada error',
    coalesce(v_err, 'NONE'),
    CASE WHEN v_err IS NULL THEN 'PASS' ELSE 'FAIL' END
  );

  -- T11: INSERT dengan kombinasi terlarang juga harus ditolak.
  v_err := NULL;
  v_state := NULL;
  BEGIN
    INSERT INTO phase74_trigger_billing_test (id, period, status, category, irisan_kind, penalty)
    VALUES ('00000000-0000-4000-8000-000000000011', '202611', 'UNPAID', 'IRISAN', 'IRISAN_CARRY', 0);
  EXCEPTION WHEN others THEN
    v_err := SQLERRM;
    GET STACKED DIAGNOSTICS v_state = RETURNED_SQLSTATE;
  END;
  INSERT INTO phase74_trigger_results VALUES (
    'T11', 'INSERT IRISAN + IRISAN_CARRY ditolak',
    'SQLSTATE 23514; baris tidak masuk',
    format('sqlstate=%s error=%s', coalesce(v_state, 'NONE'), coalesce(v_err, 'NONE')),
    CASE WHEN v_state = '23514' THEN 'PASS' ELSE 'FAIL' END
  );
END
$tests$;

DO $assert_all$
DECLARE
  v_fail bigint;
BEGIN
  SELECT count(*) INTO v_fail
  FROM phase74_trigger_results
  WHERE status <> 'PASS';

  IF v_fail > 0 THEN
    RAISE EXCEPTION 'Phase 74 trigger tests gagal: % case', v_fail;
  END IF;
END
$assert_all$;

SELECT case_no, scenario, expected, actual, status
FROM phase74_trigger_results
ORDER BY case_no;

-- Wajib: tidak ada COMMIT. Test hanya boleh meninggalkan nol perubahan permanen.
ROLLBACK;
