import { chromium } from "playwright-core";
import path from "node:path";

const OUT = path.resolve("..", "backoffice", "evidence", "deploy-20261206");
const browser = await chromium.launch({
  executablePath: "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  headless: true,
  args: ["--use-gl=swiftshader"],
});
const context = await browser.newContext({ viewport: { width: 1440, height: 960 }, locale: "id-ID", timezoneId: "Asia/Jakarta" });
const page = await context.newPage();
const errors = [];
page.on("pageerror", (error) => errors.push(error.message.slice(0, 180)));
page.on("console", (message) => { if (message.type() === "error") errors.push(message.text().slice(0, 180)); });

await page.goto("https://backoffice.bmax.web.id/login", { waitUntil: "domcontentloaded" });
await page.waitForTimeout(1000);
await page.screenshot({ path: path.join(OUT, "live-login-v63.png") });
console.log("v63", await page.evaluate(() => ({ theme: document.documentElement.dataset.theme, title: document.title })));

await page.evaluate(() => localStorage.setItem("bmax-backoffice-theme", "v64"));
await page.reload({ waitUntil: "domcontentloaded" });
await page.waitForTimeout(1000);
await page.screenshot({ path: path.join(OUT, "live-login-v64.png") });
console.log("v64", await page.evaluate(() => ({ theme: document.documentElement.dataset.theme, title: document.title })));
console.log(JSON.stringify({ errors }, null, 2));
await browser.close();
