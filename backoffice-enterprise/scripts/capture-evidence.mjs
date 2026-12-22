import { chromium } from "playwright-core";
import fs from "node:fs/promises";
import path from "node:path";

const BASE = process.env.BASE_URL || "http://localhost:3100";
const OUT = path.resolve("evidence");
const CHROME = "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe";

const browser = await chromium.launch({
  executablePath: CHROME,
  headless: true,
  args: ["--use-gl=swiftshader", "--enable-webgl", "--ignore-gpu-blocklist", "--disable-dev-shm-usage"],
});

async function newPage(width, height) {
  const context = await browser.newContext({
    viewport: { width, height },
    deviceScaleFactor: 1,
    locale: "id-ID",
    timezoneId: "Asia/Jakarta",
    reducedMotion: "no-preference",
  });
  const page = await context.newPage();
  page.on("pageerror", (error) => console.log("PAGEERROR:", error.message.slice(0, 160)));
  return { context, page };
}

async function login(page, role) {
  await page.goto(`${BASE}/logout`, { waitUntil: "domcontentloaded" });
  await page.waitForURL("**/login", { timeout: 15000 });
  await page.getByRole("button", { name: new RegExp(role, "i") }).click();
  await page.waitForURL("**/dashboard-admin", { timeout: 20000 }).catch(async () => {
    await page.waitForURL("**/dashboard-supervisor", { timeout: 20000 }).catch(async () => {
      await page.waitForURL("**/customers", { timeout: 20000 });
    });
  });
  await page.waitForTimeout(1400);
}

async function shot(page, name) {
  await page.waitForTimeout(1200);
  const target = path.join(OUT, name);
  await page.screenshot({ path: target, fullPage: false });
  const stat = await fs.stat(target);
  console.log(`SAVED ${name} ${stat.size} bytes`);
}

await fs.mkdir(OUT, { recursive: true });

// Desktop login
{
  const { context, page } = await newPage(1440, 960);
  await page.goto(`${BASE}/login`, { waitUntil: "domcontentloaded" });
  await page.waitForTimeout(900);
  await shot(page, "desktop-01-login.png");
  await context.close();
}

// Desktop admin pages
{
  const { context, page } = await newPage(1440, 960);
  await login(page, "Admin Global");
  await shot(page, "desktop-02-dashboard-admin.png");

  await page.goto(`${BASE}/database`, { waitUntil: "domcontentloaded" });
  await page.waitForTimeout(1500);
  await shot(page, "desktop-03-database.png");

  await page.goto(`${BASE}/vps`, { waitUntil: "domcontentloaded" });
  await page.waitForTimeout(1600);
  await shot(page, "desktop-04-vps.png");

  await page.goto(`${BASE}/pitucode-sync`, { waitUntil: "domcontentloaded" });
  await page.waitForTimeout(1400);
  await shot(page, "desktop-05-pitucode.png");

  await page.goto(`${BASE}/customers`, { waitUntil: "domcontentloaded" });
  await page.waitForTimeout(1200);
  await shot(page, "desktop-07-customers.png");

  await page.goto(`${BASE}/roles`, { waitUntil: "domcontentloaded" });
  await page.waitForTimeout(900);
  await page.getByText("Permission Matrix").scrollIntoViewIfNeeded();
  await shot(page, "desktop-08-roles.png");

  await page.goto(`${BASE}/field-mapping`, { waitUntil: "domcontentloaded" });
  await page.waitForTimeout(1800);
  await page.getByText("Monitoring GPS").scrollIntoViewIfNeeded();
  await shot(page, "desktop-06-field-mapping.png");
  await context.close();
}

// Desktop supervisor
{
  const { context, page } = await newPage(1440, 960);
  await login(page, "Supervisor");
  await shot(page, "desktop-09-dashboard-supervisor.png");
  await page.goto(`${BASE}/reports`, { waitUntil: "domcontentloaded" });
  await page.waitForTimeout(1400);
  await shot(page, "desktop-10-reports.png");
  await context.close();
}

// Tablet admin
{
  const { context, page } = await newPage(834, 1112);
  await login(page, "Admin Global");
  await shot(page, "tablet-01-dashboard-admin.png");
  await page.goto(`${BASE}/customers`, { waitUntil: "domcontentloaded" });
  await page.waitForTimeout(1000);
  await shot(page, "tablet-02-customers.png");
  await context.close();
}

// Mobile admin
{
  const { context, page } = await newPage(390, 844);
  await login(page, "Admin Global");
  await shot(page, "mobile-01-dashboard-admin.png");
  await page.goto(`${BASE}/customers`, { waitUntil: "domcontentloaded" });
  await page.waitForTimeout(1000);
  await shot(page, "mobile-02-customers.png");
  await page.goto(`${BASE}/field-mapping`, { waitUntil: "domcontentloaded" });
  await page.waitForTimeout(1800);
  await page.getByText("Monitoring GPS").scrollIntoViewIfNeeded();
  await shot(page, "mobile-03-field-mapping.png");
  await context.close();
}

await browser.close();
console.log("DONE");
