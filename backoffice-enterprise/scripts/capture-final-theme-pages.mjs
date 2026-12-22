import { chromium } from "playwright-core";
import path from "node:path";

const browser = await chromium.launch({
  executablePath: "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  headless: true,
  args: ["--use-gl=swiftshader", "--enable-webgl", "--ignore-gpu-blocklist"],
});
const context = await browser.newContext({ viewport: { width: 1440, height: 960 }, locale: "id-ID", timezoneId: "Asia/Jakarta" });
const page = await context.newPage();
await page.goto("http://localhost:3100/logout", { waitUntil: "domcontentloaded" });
await page.waitForURL("**/login");
await page.getByRole("button", { name: /Admin Global/i }).click();
await page.waitForURL("**/dashboard-admin");
await page.waitForTimeout(1000);
await page.goto("http://localhost:3100/billers", { waitUntil: "domcontentloaded" });
await page.waitForTimeout(1200);
await page.screenshot({ path: path.resolve("evidence/themes/v63-08-billman.png"), fullPage: false });
await page.getByRole("button", { name: "Ganti tema" }).click();
await page.getByText("V64 Violet Light", { exact: true }).click();
await page.waitForTimeout(600);
await page.goto("http://localhost:3100/dashboard-supervisor", { waitUntil: "domcontentloaded" });
await page.waitForTimeout(1400);
await page.screenshot({ path: path.resolve("evidence/themes/v64-08-supervisor.png"), fullPage: false });
console.log("done");
await browser.close();
