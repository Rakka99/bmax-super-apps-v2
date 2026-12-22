import { chromium } from "playwright-core";

const BASE = "http://localhost:3100";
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
await page.waitForTimeout(1200);

const initialTheme = await page.evaluate(() => document.documentElement.dataset.theme);
const card = page.locator("div.glass-card").filter({ hasText: "TOTAL PELANGGAN" }).first();
await card.hover();
await page.waitForTimeout(400);
const transform = await card.evaluate((element) => getComputedStyle(element).transform);
const countValue = await page.getByText("145.756", { exact: true }).first().innerText();

await page.getByRole("button", { name: "Ganti tema" }).click();
await page.getByText("V64 Violet Light", { exact: true }).click();
await page.waitForTimeout(500);
const switchedTheme = await page.evaluate(() => document.documentElement.dataset.theme);
await page.reload({ waitUntil: "domcontentloaded" });
await page.waitForTimeout(800);
const persistedTheme = await page.evaluate(() => document.documentElement.dataset.theme);

await page.goto(`${BASE}/customers`, { waitUntil: "domcontentloaded" });
await page.waitForTimeout(700);
await page.getByRole("button", { name: /Detail/i }).first().click();
await page.waitForTimeout(500);
const dialogText = await page.locator('[role="dialog"]').evaluate((element) => element.textContent || "");
const fieldChecks = ["RBM", "No Meter", "Gardu", "Tiang"].map((label) => ({ label, present: dialogText.includes(label) }));

await page.goto(`${BASE}/billings`, { waitUntil: "domcontentloaded" });
await page.waitForTimeout(700);
const tabPanel = await page.locator(".tab-panel").count();

console.log(JSON.stringify({ initialTheme, transform, countValue, switchedTheme, persistedTheme, fieldChecks, tabPanel }, null, 2));
await browser.close();
