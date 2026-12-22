import { chromium } from "playwright-core";
import path from "node:path";

const BASE = "http://localhost:3100";
const OUT = path.resolve("evidence", "themes");
const browser = await chromium.launch({
  executablePath: "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  headless: true,
  args: ["--use-gl=swiftshader", "--enable-webgl", "--ignore-gpu-blocklist"],
});

async function login(page) {
  await page.goto(`${BASE}/logout`, { waitUntil: "domcontentloaded" });
  await page.waitForURL("**/login");
  await page.getByRole("button", { name: /Admin Global/i }).click();
  await page.waitForURL("**/dashboard-admin");
  await page.waitForTimeout(1800);
}

async function switchTo(page, name) {
  await page.getByRole("button", { name: "Ganti tema" }).click();
  await page.getByText(name, { exact: true }).click();
  await page.waitForTimeout(700);
}

for (const [width, height, label] of [[390, 844, "mobile"], [834, 1112, "tablet"]]) {
  const context = await browser.newContext({ viewport: { width, height }, locale: "id-ID", timezoneId: "Asia/Jakarta" });
  const page = await context.newPage();
  await login(page);
  await page.screenshot({ path: path.join(OUT, `v63-${label === "mobile" ? "06" : "07"}-${label}-dashboard.png`), fullPage: false });
  await switchTo(page, "V64 Violet Light");
  await page.screenshot({ path: path.join(OUT, `v64-${label === "mobile" ? "06" : "07"}-${label}-dashboard.png`), fullPage: false });
  console.log("saved", label);
  await context.close();
}

await browser.close();
