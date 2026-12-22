import { describe, expect, it } from "vitest";
import {
  pickInquiryBilling,
  resolveInquiryAmount,
  resolveInquiryPaymentStatus,
  type InquiryBillingCandidate,
} from "./live-inquiry";

function billing(
  overrides: Partial<InquiryBillingCandidate> = {},
): InquiryBillingCandidate {
  return {
    customerId: "customer-1",
    period: "202612",
    status: "UNPAID",
    totalAmount: 120_000,
    updatedAt: "2026-12-14T10:00:00Z",
    ...overrides,
  };
}

describe("pickInquiryBilling", () => {
  it("mengutamakan billing dengan periode audit yang sama", () => {
    const picked = pickInquiryBilling(
      [
        billing({ period: "202612", status: "UNPAID" }),
        billing({
          period: "202611",
          status: "PAID",
          updatedAt: "2026-12-14T12:00:00Z",
        }),
      ],
      "202611",
    );

    expect(picked?.period).toBe("202611");
  });

  it("memakai billing terbaru saat audit tidak membawa periode", () => {
    const picked = pickInquiryBilling(
      [
        billing({
          period: "202610",
          status: "PAID",
          updatedAt: "2026-10-31T10:00:00Z",
        }),
        billing({
          period: "202612",
          status: "UNPAID",
          updatedAt: "2026-12-14T10:00:00Z",
        }),
      ],
      "",
    );

    expect(picked?.period).toBe("202612");
  });

  it("memakai versi billing yang paling baru diperbarui pada periode yang sama", () => {
    const picked = pickInquiryBilling(
      [
        billing({ updatedAt: "2026-12-13T10:00:00Z", status: "UNPAID" }),
        billing({ updatedAt: "2026-12-14T11:00:00Z", status: "PAID" }),
      ],
      "202612",
    );

    expect(picked?.status).toBe("PAID");
  });
});

describe("resolveInquiryPaymentStatus", () => {
  it("mengikuti billing PAID", () => {
    expect(resolveInquiryPaymentStatus("PAID", "VALID")).toBe("PAID");
  });

  it("mengikuti billing UNPAID walau audit berstatus PAID", () => {
    expect(resolveInquiryPaymentStatus("UNPAID", "PAID")).toBe("UNPAID");
  });

  it("memakai fallback audit bila billing tidak tersedia", () => {
    expect(resolveInquiryPaymentStatus(null, "PAID_NO_AMOUNT")).toBe("PAID");
    expect(resolveInquiryPaymentStatus(null, "VALID")).toBe("UNKNOWN");
  });
});

describe("resolveInquiryAmount", () => {
  it("memakai nominal provider bila tersedia", () => {
    expect(resolveInquiryAmount(80_000, 95_000)).toBe(80_000);
  });

  it("memakai nominal billing bila provider kosong", () => {
    expect(resolveInquiryAmount(0, 95_000)).toBe(95_000);
  });

  it("mengembalikan 0 bila keduanya kosong", () => {
    expect(resolveInquiryAmount(0, 0)).toBe(0);
  });
});
