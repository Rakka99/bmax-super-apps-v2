# BMAX YouTube Review Video Production Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `subagent-driven-development` or `executing-plans` to execute this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Produce a factual, privacy-safe, subtitle-led BMAX SuperApps review video for public YouTube.

**Architecture:** Keep all new deliverables in `bmax-video-review/final/`. Create reviewed script/storyboard and redacted image derivatives, then render a 1920×1080 canvas timeline in the browser and record MP4/H.264 with `MediaRecorder`. A small Node.js loopback server saves the completed file to a fixed path; it uses only built-in modules.

**Tech Stack:** PowerShell `System.Drawing`, HTML Canvas, browser `MediaRecorder`, Node.js built-in `http`, `fs`, and `node:test`.

**Spec:** `bmax-video-review/04-desain-video.md`

## Global Constraints

- Output: MP4, 1920×1080, 30 fps, 16:9, approximately 3–4 minutes.
- On-screen text and subtitles are in Indonesian; do not use the available English-only TTS for Indonesian narration.
- Treat screenshot values as dated examples, not current live metrics.
- Redact customer ID/name/reference and identifiable biller name/ID/photo in derivatives; never edit original screenshots.
- Do not change Android app code, publish the video, or overwrite existing drafts/assets.
- Do not make unverified legal, security, performance, or test-count claims.
- Do not install external tools or dependencies. The current browser reports support for `video/mp4;codecs=avc1`.
- The workspace is not a git repository; do not attempt to commit.
- Do not modify `backoffice-enterprise/`; its Next.js agent rules do not apply to this media output.

## Review Focus

1. **Personal data survives in a crop or mask** — inspect every redacted derivative and representative frames from every scene; confirm no IDPEL, customer name, biller ID/name, or identifiable profile photo is visible.
2. **Numbers are inaccurate or presented as current** — compare narration/captions to source screenshots; ensure periods and snapshot dates are stated where needed.
3. **Unsupported claims slip into the script** — check the final copy for claims of an official/legal receipt, guaranteed security, exact test totals, or a review score without current evidence.
4. **MP4/H.264 recording is unavailable or the scene assets fail to load** — run an 8-second browser smoke render and verify playback, codec, dimensions, and duration before the full render.
5. **The local save endpoint can write outside its fixed destination** — test that it binds only to `127.0.0.1`, rejects unknown routes/path traversal, enforces an upload-size limit, and refuses to overwrite an existing final file.

---

### Task 1: Prepare fact-checked script and storyboard

**Files:**
- Create: `bmax-video-review/final/01-naskah-final.md`
- Create: `bmax-video-review/final/02-storyboard-final.md`

**Interfaces:**
- Consumes: `bmax-video-review/01-naskah-narasi-ID.md`, `02-storyboard.md`, seven screenshot sources used in the final storyboard, and the clean BMAX logo. Exclude `release-232-launch.png` because it contains biller identity data.
- Produces: scene titles, Indonesian subtitle copy, timing, visual references, and a voiceover-ready script for the renderer in Task 3.

- [ ] **Step 1: Cross-check claims against the screenshots.** Keep dashboard values as a 20 Nov 2026 snapshot; describe regional numbers as period 202611; correct ranking to 875 paid and 403 unpaid out of 1,278, not 1,278 successful transactions; describe the monitoring capture as connected with no event yet shown; describe the receipt as a print/share flow without claiming legal status.
- [ ] **Step 2: Write the final script and 10-scene storyboard.** Target roughly 3–4 minutes, public YouTube viewers, balanced wording, readable subtitle chunks, and one practical limitation alongside the feature tour. Do not assign a 9/10 score or repeat unsupported security/test claims.
- [ ] **Step 3: Review every factual line against its source.** Expected: each metric has a screenshot and period/date context; all claims without evidence are removed or qualified; full personal identifiers are absent from text.

### Task 2: Create video-only redacted image assets

**Files:**
- Create: `bmax-video-review/final/sanitize-assets.ps1`
- Create: `bmax-video-review/final/sanitize-assets.test.ps1`
- Create: `bmax-video-review/final/assets-safe/dashboard.png`
- Create: `bmax-video-review/final/assets-safe/target-saldo.png`
- Create: `bmax-video-review/final/assets-safe/ranking.png`
- Create: `bmax-video-review/final/assets-safe/wilayah.png`
- Create: `bmax-video-review/final/assets-safe/monitoring.png`
- Create: `bmax-video-review/final/assets-safe/receipt.png`
- Create: `bmax-video-review/final/assets-safe/admin.png`
- Create: `bmax-video-review/final/assets-safe/logo.png`

**Interfaces:**
- Consumes: seven original root screenshots plus `design/assets/bmax-logo.png`; uses Windows `System.Drawing`.
- Produces: standalone derivative PNGs for video use. Originals remain byte-for-byte unchanged.

- [ ] **Step 1: Write the sanitizer integration test first.** Run the sanitizer against the seven source screenshots and clean logo using a unique temporary output directory; assert all eight derivatives exist, the intended mask/crop pixels are opaque, and source hashes remain unchanged.
- [ ] **Step 2: Run the test and confirm it fails because the sanitizer is missing.**

  Run: `pwsh -NoProfile -File bmax-video-review/final/sanitize-assets.test.ps1`  
  Expected: FAIL with the sanitizer-missing message.

- [ ] **Step 3: Write the sanitizer.** Copy the seven screenshots actually used by the final storyboard plus the clean BMAX logo into `assets-safe/`; crop the dashboard to omit the biller profile header; cover the biller name in the Target Saldo chart, profile initials in monitoring/admin, biller name/ID and the contradictory “1.278 Sukses” label on ranking (replace the latter with “1.278 total”), and customer ID/name/reference/stand-meter values plus the unverified “sah” statement on the receipt. Exclude `release-232-launch.png` because it contains biller identity data.
- [ ] **Step 4: Create the final video assets.**

  Run: `pwsh -NoProfile -File bmax-video-review/final/sanitize-assets.ps1`  
  Expected: all eight output PNGs are created; no source image is modified.

- [ ] **Step 5: Verify the assets.** Run `pwsh -NoProfile -File bmax-video-review/final/sanitize-assets.test.ps1`, compare source hashes before/after, open every output image, and check its dimensions and masked regions. Expected: no identifying fields remain visible; aggregate UI and metrics remain readable.

### Task 3: Build the browser renderer and constrained local save server

**Files:**
- Create: `bmax-video-review/final/render-video.html`
- Create: `bmax-video-review/final/render-video.mjs`
- Create: `bmax-video-review/final/render-timeline.mjs`
- Create: `bmax-video-review/final/render-timeline.test.mjs`
- Create: `bmax-video-review/final/render-server.mjs`
- Create: `bmax-video-review/final/render-server.test.mjs`

**Interfaces:**
- Server exports `createRenderServer({ workspaceRoot, outputDir, maxUploadBytes }) -> http.Server`.
- `GET /render`, `GET /render-video.mjs`, and `GET /render-timeline.mjs` serve only the renderer; `GET /assets-safe/<allowlisted-name>` serves only sanitized PNGs.
- `POST /save/smoke` writes only `test-render.mp4`; `POST /save/final` writes only `BMAX-SuperApps-Review-YouTube.mp4`.
- Renderer posts a `video/mp4` Blob to the fixed save endpoint; it never supplies a filesystem path.
- Timeline exports `SCENES`, `TOTAL_DURATION_SECONDS`, `getSceneAtTime(seconds)`, and `getCaptionAtTime(scene, secondsWithinScene)` for the browser renderer and Node tests.

- [ ] **Step 1: Write server tests first.** Cover allowed renderer/assets routes, rejection of traversal and unknown routes, invalid MIME, upload-size limit, and refusal to overwrite a final output.
- [ ] **Step 2: Run the tests and confirm they fail.**

  Run: `node --test bmax-video-review/final/render-server.test.mjs`  
  Expected: FAIL because the server is not implemented.

- [ ] **Step 3: Implement the loopback server.** Use Node built-ins only; bind to `127.0.0.1:4177`; use an allowlist for static files; cap uploads at 200 MB; accept only `video/mp4`; write to the two fixed output names; reject traversal and existing final files.
- [ ] **Step 4: Run the server tests.**

  Run: `node --test bmax-video-review/final/render-server.test.mjs`  
  Expected: PASS for all route, MIME, size, and overwrite cases.

- [ ] **Step 5: Write timeline tests before implementing scene timing.** Test that there are 10 scenes totaling 220 seconds; timestamps 0, each scene boundary, and 219.99 resolve to the expected scene; out-of-range times return no scene; and caption lookup follows each segment's start/end boundaries.
- [ ] **Step 6: Run timeline tests and confirm they fail because the module is missing.**

  Run: `node --test bmax-video-review/final/render-timeline.test.mjs`  
  Expected: FAIL because `render-timeline.mjs` is not implemented.

- [ ] **Step 7: Implement the timeline module.** Export `SCENES`, `TOTAL_DURATION_SECONDS`, `getSceneAtTime(seconds)`, and `getCaptionAtTime(scene, secondsWithinScene)`; include exact safe asset names and the approved captions/timings.
- [ ] **Step 8: Run timeline and server tests.**

  Run: `node --test bmax-video-review/final/render-timeline.test.mjs bmax-video-review/final/render-server.test.mjs`  
  Expected: PASS for all timeline and server cases.

- [ ] **Step 9: Implement the 10-scene canvas renderer.** Use the sanitized assets, BMAX navy/blue/yellow palette, scene progress, Indonesian subtitles, and a clear Render/Stop control. Render at 1920×1080, 30 fps, 3–4 minutes. Check `MediaRecorder.isTypeSupported("video/mp4;codecs=avc1")` before starting and fail with a visible message if unsupported. Scroll the canvas into view before capture; pause the recorder and active timeline when the document becomes hidden, then resume without skipping scenes. The MP4 is silent unless an Indonesian voice track is supplied separately.

### Task 4: Smoke-render, render the full video, and verify delivery

**Files:**
- Create: `bmax-video-review/final/test-render.mp4`
- Create: `bmax-video-review/final/BMAX-SuperApps-Review-YouTube.mp4`

**Interfaces:**
- Consumes: final script/storyboard, sanitized assets, and the renderer/server from Tasks 1–3.
- Produces: an 8-second test MP4 followed by the full YouTube review MP4.

- [ ] **Step 1: Start the renderer server and open the page.**

  Run: `node bmax-video-review/final/render-server.mjs`  
  Open: `http://127.0.0.1:4177/render`

  Expected: renderer loads, all assets resolve, and the browser console has no errors.

- [ ] **Step 2: Render an 8-second accelerated smoke test across all 10 scenes.** Use it to verify scene changes and asset capture, not subtitle readability. Expected: `test-render.mp4` is saved, opens in the browser, and reports MP4/H.264, 1920×1080, and approximately 8 seconds.
- [ ] **Step 3: Render the full timeline.** Expected: `BMAX-SuperApps-Review-YouTube.mp4` is saved at the fixed path without overwriting an existing file.
- [ ] **Step 4: Inspect scene samples and metadata.** Seek to each scene; confirm subtitles, source images, date/period labels, privacy masks, 16:9 framing, 1080p dimensions, and 3–4 minute duration. Expected: no personal identifiers or unsupported claims are visible.
- [ ] **Step 5: Report the output path and audio limitation.** State clearly that the first render is subtitle-led/silent unless a user-provided Indonesian voice recording was supplied.
