import { chromium } from "playwright-core";
import fs from "node:fs";
import http from "node:http";
import path from "node:path";

const TMP = path.join(process.env.TEMP || ".", "bmax-reference-videos");
const OUT = path.resolve("evidence", "references");
const browser = await chromium.launch({
  executablePath: "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  headless: true,
  args: ["--use-gl=swiftshader", "--autoplay-policy=no-user-gesture-required"],
});

const server = http.createServer((req, res) => {
  const id = (req.url || "").replace("/", "").replace(".mp4", "");
  const file = path.join(TMP, `${id}.mp4`);
  if (!fs.existsSync(file)) { res.writeHead(404); res.end(); return; }
  const buffer = fs.readFileSync(file);
  res.writeHead(200, { "content-type": "video/mp4", "content-length": buffer.length });
  res.end(buffer);
});
await new Promise((resolve) => server.listen(4174, resolve));

const context = await browser.newContext({ viewport: { width: 540, height: 960 } });
for (const id of ["v63", "v64"]) {
  const page = await context.newPage();
  await page.setContent(`<!doctype html><html><head><style>html,body{margin:0;background:#000;height:100%;display:grid;place-items:center}video{width:540px;height:960px;object-fit:cover}</style></head><body><video id="v" src="http://localhost:4174/${id}.mp4" muted playsinline autoplay></video></body></html>`);
  await page.waitForFunction(() => {
    const v = document.querySelector("video");
    return v && v.readyState >= 2 && v.duration > 1;
  }, { timeout: 20000 });
  await page.evaluate(() => document.querySelector("video").play());
  for (let i = 0; i < 6; i++) {
    await page.waitForTimeout(i === 0 ? 400 : 850);
    const time = await page.evaluate(() => document.querySelector("video").currentTime);
    await page.locator("video").screenshot({ path: path.join(OUT, `${id}-play-${i + 1}.png`) });
    console.log(id, i + 1, time.toFixed(2));
  }
  await page.close();
}
server.close();
await browser.close();
