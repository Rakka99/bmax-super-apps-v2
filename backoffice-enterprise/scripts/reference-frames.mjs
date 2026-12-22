import { chromium } from "playwright-core";
import fs from "node:fs";
import fsp from "node:fs/promises";
import http from "node:http";
import path from "node:path";

const CHROME = "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe";
const OUT = path.resolve("evidence", "references");
const TMP = path.join(process.env.TEMP || ".", "bmax-reference-videos");
await fsp.mkdir(OUT, { recursive: true });
await fsp.mkdir(TMP, { recursive: true });

const refs = [
  { id: "v63", url: "https://www.facebook.com/share/r/1Kovim87fY/" },
  { id: "v64", url: "https://www.facebook.com/share/r/18jujuDxMW/" },
];

const browser = await chromium.launch({
  executablePath: CHROME,
  headless: true,
  args: ["--use-gl=swiftshader", "--enable-webgl", "--ignore-gpu-blocklist", "--autoplay-policy=no-user-gesture-required"],
});

const context = await browser.newContext({ viewport: { width: 720, height: 1280 } });
const extractPage = await context.newPage();

for (const ref of refs) {
  await extractPage.goto(ref.url, { waitUntil: "domcontentloaded" });
  await extractPage.waitForTimeout(4500);
  const data = await extractPage.evaluate(() => {
    const html = document.documentElement.innerHTML;
    const grab = (key) => {
      const match = html.match(new RegExp('"' + key + '":"(https:[^"]+)"'));
      return match ? match[1].replace(/\\\//g, "/").replace(/\\u0025/g, "%").replace(/\\u0026/g, "&") : null;
    };
    return { hd: grab("browser_native_hd_url"), sd: grab("browser_native_sd_url"), title: document.title };
  });
  const videoUrl = data.hd || data.sd;
  console.log(ref.id, videoUrl ? "URL OK" : "NO URL");
  if (!videoUrl) continue;
  const response = await fetch(videoUrl, {
    headers: {
      "user-agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Safari/537.36",
      referer: "https://www.facebook.com/",
    },
  });
  console.log(ref.id, response.status, response.headers.get("content-type"));
  const buffer = Buffer.from(await response.arrayBuffer());
  const file = path.join(TMP, `${ref.id}.mp4`);
  fs.writeFileSync(file, buffer);
  console.log(ref.id, "saved", buffer.length);
}

const server = http.createServer((req, res) => {
  const id = (req.url || "").replace("/", "").replace(".mp4", "");
  const file = path.join(TMP, `${id}.mp4`);
  if (!fs.existsSync(file)) {
    res.writeHead(404);
    res.end();
    return;
  }
  const buffer = fs.readFileSync(file);
  res.writeHead(200, { "content-type": "video/mp4", "content-length": buffer.length, "accept-ranges": "none" });
  res.end(buffer);
});

await new Promise((resolve) => server.listen(4173, resolve));

for (const ref of refs) {
  const file = path.join(TMP, `${ref.id}.mp4`);
  if (!fs.existsSync(file)) continue;
  const page = await context.newPage();
  await page.setViewportSize({ width: 540, height: 960 });
  await page.setContent(`<!doctype html><html><head><style>html,body{margin:0;background:#000;height:100%;display:grid;place-items:center}video{width:540px;height:960px;object-fit:cover}</style></head><body><video id="v" src="http://localhost:4173/${ref.id}.mp4" muted playsinline></video></body></html>`);
  await page.waitForFunction(() => {
    const v = document.querySelector("video");
    return v && v.readyState >= 1 && Number.isFinite(v.duration);
  }, { timeout: 20000 });
  const duration = await page.evaluate(() => document.querySelector("video").duration);
  console.log(ref.id, "duration", duration);
  const times = [0.15, 1.0, 2.0, 3.0, 4.0, Math.max(0.2, duration - 0.25)];
  for (let i = 0; i < times.length; i++) {
    await page.evaluate((time) => new Promise((resolve) => {
      const v = document.querySelector("video");
      const done = () => { v.removeEventListener("seeked", done); resolve(); };
      v.addEventListener("seeked", done);
      v.currentTime = time;
    }), times[i]);
    await page.waitForTimeout(250);
    await page.locator("video").screenshot({ path: path.join(OUT, `${ref.id}-${i + 1}.png`) });
    console.log("frame", ref.id, i + 1);
  }
  await page.close();
}

server.close();
await browser.close();
console.log("DONE");
