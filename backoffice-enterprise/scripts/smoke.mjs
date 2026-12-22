import { chromium } from "playwright-core";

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
const problems = [];
page.on("pageerror", (error) => problems.push({ type: "pageerror", message: error.message.slice(0, 200) }));
page.on("console", (message) => {
  if (message.type() === "error") problems.push({ type: "console", message: message.text().slice(0, 200) });
});

await page.goto(`${BASE}/logout`, { waitUntil: "domcontentloaded" });
await page.waitForURL("**/login");
await page.getByRole("button", { name: /Admin Global/i }).click();
await page.waitForURL("**/dashboard-admin");
await page.waitForTimeout(900);

const results = [];
for (const route of routes) {
  problems.length = 0;
  const response = await page.goto(`${BASE}${route}`, { waitUntil: "domcontentloaded" });
  await page.waitForTimeout(route === "/field-mapping" || route === "/dashboard-supervisor" ? 1600 : 500);
  const title = await page.locator("h1").first().innerText().catch(() => "(no h1)");
  const body = await page.locator("body").innerText();
  const disconnected = body.includes("This page couldn’t load") || body.includes("Application error");
  results.push({ route, status: response?.status() ?? null, title, disconnected, problems: [...problems] });
}

console.log(JSON.stringify(results, null, 2));
await browser.close();
