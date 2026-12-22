import test from "node:test";
import assert from "node:assert/strict";
import { classifyProviderBilling } from "./irisan-classification.ts";

test("consolidated 2 bulan menjadi IRISAN_MURNI, bukan carry", () => {
  const result = classifyProviderBilling("OKT26,NOV26", "202611", {
    priorUnpaid: true,
    status: "UNPAID",
    targetCategory: "PREVENTIF",
  });
  assert.deepEqual(result, {
    kind: "IRISAN_MURNI",
    category: "IRISAN",
    months: 2,
    providerPeriod: "202611",
  });
});

test("consolidated 3 bulan dengan label eksplisit menjadi IRISAN_MURNI", () => {
  const result = classifyProviderBilling("SEP 2026 - NOV 2026", "202611", {
    priorUnpaid: false,
    status: "UNPAID",
    targetCategory: "PREVENTIF",
  });
  assert.equal(result.kind, "IRISAN_MURNI");
  assert.equal(result.category, "IRISAN");
  assert.equal(result.months, 3);
});

test("consolidated lama yang tidak berakhir di periode target bukan IRISAN", () => {
  const result = classifyProviderBilling("SEP25,OKT25", "202611", {
    priorUnpaid: true,
    status: "UNPAID",
    targetCategory: "PREVENTIF",
  });
  assert.equal(result.kind, "NORMAL");
  assert.equal(result.category, "PREVENTIF");
  assert.equal(result.months, 2);
  assert.equal(result.providerPeriod, "202510");
});

test("satu bulan target + periode sebelumnya UNPAID menjadi IRISAN_CARRY", () => {
  const result = classifyProviderBilling("NOV26", "202611", {
    priorUnpaid: true,
    status: "UNPAID",
    targetCategory: "PREVENTIF",
  });
  assert.deepEqual(result, {
    kind: "IRISAN_CARRY",
    category: "PREVENTIF",
    months: 1,
    providerPeriod: "202611",
  });
});

test("satu bulan target + periode sebelumnya PAID tetap NORMAL/PREVENTIF", () => {
  const result = classifyProviderBilling("NOV26", "202611", {
    priorUnpaid: false,
    status: "UNPAID",
    targetCategory: "PREVENTIF",
  });
  assert.equal(result.kind, "NORMAL");
  assert.equal(result.category, "PREVENTIF");
});

test("baris PAID tidak boleh menjadi carry meskipun periode sebelumnya UNPAID", () => {
  const result = classifyProviderBilling("NOV26", "202611", {
    priorUnpaid: true,
    status: "PAID",
    targetCategory: "PREVENTIF",
  });
  assert.equal(result.kind, "NORMAL");
  assert.equal(result.category, "PREVENTIF");
});

test("satu bulan periode lama tetap KOREKTIF", () => {
  const result = classifyProviderBilling("OKT26", "202611", {
    priorUnpaid: true,
    status: "UNPAID",
    targetCategory: "PREVENTIF",
  });
  assert.equal(result.kind, "NORMAL");
  assert.equal(result.category, "KOREKTIF");
});

test("carry mengikuti kategori target KOREKTIF setelah jatuh tempo", () => {
  const result = classifyProviderBilling("NOV26", "202611", {
    priorUnpaid: true,
    status: "UNPAID",
    targetCategory: "KOREKTIF",
  });
  assert.equal(result.kind, "IRISAN_CARRY");
  assert.equal(result.category, "KOREKTIF");
});

test("label tidak dikenali tidak menghasilkan IRISAN", () => {
  const result = classifyProviderBilling("TAGIHAN BERJALAN", "202611", {
    priorUnpaid: true,
    status: "UNPAID",
    targetCategory: "PREVENTIF",
  });
  assert.equal(result.kind, "NORMAL");
  assert.equal(result.category, "PREVENTIF");
  assert.equal(result.months, null);
});
