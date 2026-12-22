import { chromium } from "playwright-core";
import { createRequire } from "node:module";
import fs from "node:fs/promises";
import path from "node:path";

const require = createRequire(import.meta.url);
const axePath = require.resolve("axe-core/axe.min.js");
const BASE = "http://localhost:3100";
const routes = [
  "/dashboard-admin",
  "/dashboard-supervisor",
  "/customers",
  "/billings",
  "/billers",
  "/field-mapping",
  "/invoices",
  "/reports",
  "/pitucode-sync",
  "/sync-queue",
  "/retry-queue",
  "/database",
  "/data-integrity",
  "/vps",
  "/docker",
  "/workers",
  "/redis",
  "/logs",
  "/performance",
  "/users",
  "/roles",
  "/settings",
  "/audit",
];

const browser = await chromium.launch({
  executablePath: "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  headless: true,
  args: ["--use-gl=swiftshader", "--enable-webgl", "--ignore-gpu-blocklist"],
});
const context = await browser.newContext({ viewport: { width: 1440, height: 960 }, locale: "id-ID", timezoneId: "Asia/Jakarta" });
const page = await context.newPage();

await page.goto(`${BASE}/logout`, { waitUntil: "domcontentloaded" });
await page.waitForURL("**/login");
await page.getByRole("button", { name: /Admin Global/i }).click();
await page.waitForURL("**/dashboard-admin");
await page.waitForTimeout(1000);

const report = [];
for (const theme of ["v63", "v64"]) {
  await page.evaluate((value) => {
    localStorage.setItem("bmax-theme", value);
    document.documentElement.dataset.theme = value;
  }, theme);

  for (const route of routes) {
    await page.goto(`${BASE}${route}`, { waitUntil: "domcontentloaded" });
    await page.waitForTimeout(1600);
    await page.addScriptTag({ path: axePath });
    const result = await page.evaluate(async () => {
      const output = await window.axe.run(document, {
        runOnly: { type: "rule", values: ["color-contrast"] },
      });
      return output.violations.map((violation) => ({
        id: violation.id,
        impact: violation.impact,
        nodes: violation.nodes.map((node) => ({
          target: node.target.join(" "),
          html: node.html.slice(0, 220),
          summary: node.failureSummary,
        })),
      }));
    });
    const count = result.reduce((sum, violation) => sum + violation.nodes.length, 0);
    report.push({ theme, route, count, violations: result });
    console.log(theme, route, count);
  }
}

await fs.mkdir("evidence", { recursive: true });
await fs.writeFile("evidence/contrast-audit.json", JSON.stringify(report, null, 2));
const summary = report.map(({ theme, route, count }) => ({ theme, route, count }));
console.log(JSON.stringify(summary, null, 2));
await browser.close();
