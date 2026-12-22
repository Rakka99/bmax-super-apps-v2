import { chromium } from "playwright-core";
import fs from "node:fs/promises";
import path from "node:path";

const BASE = "http://localhost:3100";
const OUT = path.resolve("evidence", "themes");
await fs.mkdir(OUT, { recursive: true });
const browser = await chromium.launch({
  executablePath: "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  headless: true,
  args: ["--use-gl=swiftshader", "--enable-webgl", "--ignore-gpu-blocklist"],
});
const context = await browser.newContext({ viewport: { width: 1440, height: 960 }, locale: "id-ID", timezoneId: "Asia/Jakarta" });
const page = await context.newPage();
const errors = [];
page.on("pageerror", (error) => errors.push("pageerror: " + error.message.slice(0, 180)));
page.on("console", (message) => { if (message.type() === "error") errors.push("console: " + message.text().slice(0, 180)); });

async function shot(name) {
  await page.waitForTimeout(900);
  await page.screenshot({ path: path.join(OUT, name), fullPage: false });
  console.log("saved", name, await page.evaluate(() => document.documentElement.dataset.theme));
}

async function switchTheme(name) {
  await page.getByRole("button", { name: "Ganti tema" }).click();
  await page.getByText(name, { exact: true }).click();
  await page.waitForTimeout(700);
}

await page.goto(`${BASE}/login`, { waitUntil: "domcontentloaded" });
await page.waitForTimeout(600);
await shot("v63-01-login.png");

await page.getByRole("button", { name: /Admin Global/i }).click();
await page.waitForURL("**/dashboard-admin");
await page.waitForTimeout(1200);
await shot("v63-02-dashboard-admin.png");

await switchTheme("V64 Violet Light");
await shot("v64-02-dashboard-admin.png");

await page.goto(`${BASE}/settings`, { waitUntil: "domcontentloaded" });
await page.waitForTimeout(900);
await shot("v64-03-settings.png");

await page.goto(`${BASE}/database`, { waitUntil: "domcontentloaded" });
await page.waitForTimeout(900);
await shot("v64-04-database.png");

await page.goto(`${BASE}/dashboard-admin`, { waitUntil: "domcontentloaded" });
await page.waitForTimeout(900);
await switchTheme("V63 Warm Burgundy");
await shot("v63-03-dashboard-admin.png");

await page.goto(`${BASE}/reports`, { waitUntil: "domcontentloaded" });
await page.waitForTimeout(900);
await shot("v63-04-reports.png");

await page.goto(`${BASE}/login`, { waitUntil: "domcontentloaded" }).catch(() => {});
await page.waitForTimeout(800);
await shot("v63-05-login-after-login.png");

console.log(JSON.stringify({ errors }, null, 2));
await browser.close();
