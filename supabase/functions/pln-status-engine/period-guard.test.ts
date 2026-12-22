import test from "node:test";
import assert from "node:assert/strict";
import {
  evaluateProviderPeriod,
  filterRetryQueueRowsByPeriod,
  isRetryQueuePeriod,
  parseProviderPeriodLabel,
  RETRY_QUEUE_PERIOD,
} from "./period-guard.ts";

test("NOV26 dinormalisasi ke periode 202611", () => {
  const info = parseProviderPeriodLabel("NOV26");
  assert.equal(info?.period, "202611");
  assert.equal(info?.months, 1);
  assert.equal(info?.isConsolidated, false);
});

test("daftar OKT26,NOV26 adalah consolidated dua bulan", () => {
  const info = parseProviderPeriodLabel("OKT26,NOV26");
  assert.equal(info?.period, "202611");
  assert.equal(info?.months, 2);
  assert.equal(info?.isConsolidated, true);
  assert.deepEqual(info?.periods, ["202610", "202611"]);
});

test("varian label tunggal tetap dikenali", () => {
  for (const label of [
    "NOV 26",
    "NOV-26",
    "NOV 2026",
    "NOVEMBER 2026",
    "NOV 2026 (1 Bulan)",
  ]) {
    const info = parseProviderPeriodLabel(label);
    assert.equal(info?.period, "202611", label);
    assert.equal(info?.months, 1, label);
  }

  for (const [label, period] of [
    ["202611", "202611"],
    ["2026-11", "202611"],
    ["11/2026", "202611"],
  ] as const) {
    assert.equal(parseProviderPeriodLabel(label)?.period, period, label);
  }
});

test("rentang tanpa penanda eksplisit dihitung inklusif", () => {
  const info = parseProviderPeriodLabel("JUL 2026 - SEP 2026");
  assert.equal(info?.period, "202609");
  assert.equal(info?.months, 3);
  assert.equal(info?.isConsolidated, true);
});

test("gate menerima satu periode yang cocok", () => {
  assert.deepEqual(evaluateProviderPeriod("NOV26", "202611"), {
    period: "202611",
    months: 1,
    reason: null,
  });
});

test("gate menerima consolidated 2/3 bulan yang berakhir di target", () => {
  assert.deepEqual(evaluateProviderPeriod("OKT26,NOV26", "202611"), {
    period: "202611",
    months: 2,
    reason: null,
  });
  assert.deepEqual(evaluateProviderPeriod("NOV 2026 (2 Bulan)", "202611"), {
    period: "202611",
    months: 2,
    reason: null,
  });
  assert.deepEqual(evaluateProviderPeriod("OKT 2026 - DES 2026 (3 Bulan)", "202612"), {
    period: "202612",
    months: 3,
    reason: null,
  });
});

test("gate menolak consolidated 4 bulan atau yang berakhir di periode lama", () => {
  assert.deepEqual(evaluateProviderPeriod("MEI 2026 - AGU 2026 (4 Bulan)", "202612"), {
    period: "202608",
    months: 4,
    reason: "PROVIDER_CONSOLIDATED_PERIOD",
  });
  assert.deepEqual(evaluateProviderPeriod("OKT 2026 - NOV 2026 (2 Bulan)", "202612"), {
    period: "202611",
    months: 2,
    reason: "PROVIDER_CONSOLIDATED_PERIOD",
  });
  assert.deepEqual(evaluateProviderPeriod("JUN 2026 - SEP 2026 (4 Bulan)", "202612"), {
    period: "202609",
    months: 4,
    reason: "PROVIDER_CONSOLIDATED_PERIOD",
  });
});

test("gate menolak periode yang tidak dikenali atau tidak cocok", () => {
  assert.deepEqual(evaluateProviderPeriod("TAGIHAN BERJALAN", "202611"), {
    period: null,
    months: null,
    reason: "PROVIDER_PERIOD_UNPARSED",
  });
  assert.deepEqual(evaluateProviderPeriod("2026-10", "202611"), {
    period: "202610",
    months: 1,
    reason: "PROVIDER_PERIOD_MISMATCH",
  });
});

test("retry queue mengizinkan periode bulan berjalan", () => {
  assert.match(RETRY_QUEUE_PERIOD, /^\d{6}$/);
  assert.equal(isRetryQueuePeriod(RETRY_QUEUE_PERIOD), true);
  assert.equal(isRetryQueuePeriod(` ${RETRY_QUEUE_PERIOD} `), true);

  for (const value of [
    "199901",
    "199902",
    "209912",
    "",
    null,
    undefined,
    Number(RETRY_QUEUE_PERIOD),
    [RETRY_QUEUE_PERIOD],
  ]) {
    assert.equal(isRetryQueuePeriod(value), false, String(value));
  }
});

test("filter retry queue membuang PENDING periode lain", () => {
  const rows: Array<{ id: string; period?: unknown; status?: string }> = [
    { id: "old-199901", period: "199901", status: "PENDING" },
    { id: "current-1", period: RETRY_QUEUE_PERIOD, status: "PENDING" },
    { id: "other-199902", period: "199902", status: "PENDING" },
    { id: "missing-period", status: "PENDING" },
    { id: "malformed", period: "2026-11", status: "PENDING" },
    { id: "current-2", period: RETRY_QUEUE_PERIOD, status: "PENDING" },
  ];

  assert.deepEqual(
    filterRetryQueueRowsByPeriod(rows).map((row) => row.id),
    ["current-1", "current-2"],
  );
});

test("filter retry queue tetap aman untuk hasil kosong", () => {
  assert.deepEqual(filterRetryQueueRowsByPeriod([]), []);
});
