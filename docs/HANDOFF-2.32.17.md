# Velora 2.32.17 (versionCode 107) — handoff / task list

Branch `fix/v2.32.17` (stacked on `fix/v2.32.16` = PR #27), **PR #48** to main (includes #27). **Never merge, tag or release without the owner's explicit approval for this version.**
Same keystore (CN=Dastyar, cert SHA-256 6d59360321e62ec3795f7a647f38983d214ab694bbcff3d1ee1729f8b75d2cb4). Rules §90–§97 in `Policy23217.kt` (+ `TurnIntent` in
`Policy2329.kt`, `ClipAudit` in `FastWake.kt`, `FooterPlace` use in `VeloraSettings.kt`), tests `Policy23217Test`, `SettingsFooterTest`.

Evidence: `docs/specs/evidence/device-2.32.16-log.txt` (owner's short app log 14:44–14:47, «line N»). Details + phone test: `docs/specs/device-2.32.16-fixes.md`.

Status legend: **done** = code + table test pushed and CI green · **proposal** = not implemented. Nothing here is device-tested.

## A. Fixes from the 2.32.16 log

| # | Task | Status | Rule | Evidence |
|---|---|---|---|---|
| A1 | §83 closed on the owner's own continuous speech | done | §90 `BackgroundClose` (CAM++ on the whole 3 s window must be below reject) | line 33, 45 |
| A2 | yes/no answer scored with Velora's own question inside → IGNORE → silent end | done | §91 `TtsOverlap` + `ClipAudit.forTurn(ownSpeechUntilMs)`; §92 `AnswerIgnored` | line 14–21 |
| A3 | play_media «does not match the transcript» for a Persian play request | done | §93 `TurnIntent` play vocabulary | line 16 |
| A4 | 7 s quick-model stall (same-model hedge at 2.8 s, 503) | done | §94 `QuickHedge` | line 10–15 |
| A5 | cloud STT 1.7–5.4 s while the live transcript runs | done (live final wins when safe; cloud = fallback) | §95 `LiveFirst` | line 18, 43, 59, 67 |
| A6 | ns=true on one capture, false elsewhere; weak mic | done | §96 `CaptureProfile`, `StreamGain` | line 30 vs 3/41/57/65/77 |

## B. Settings version text overlap (owner 14:50)

| # | Task | Status | Acceptance |
|---|---|---|---|
| B1 | Version footer overlapped the last cards on settings home / sections / ≡ drawer when content was taller than the screen | done (§97 `FooterPlace`) | `SettingsFooterTest`: 411×914, 411×780, 360×640, 320×568 dp, font scale 0.85–2.0 — footer top ≥ 6 dp below the content on every page (old code: −119 dp at 411×780, −259 dp at 360×640). CI renders `settings_main_small.png`, `settings_main_small_end.png`, `drawer_menu_small_end.png`. Pages that fit keep the approved spot. |

## C. Code review (whole codebase pass, 2026-12-21 15:00–16:30)
- Implemented only where confident: cloud-STT failure falls back to a final safe live transcript (§95); search results reserve the «و N مورد دیگر» line so it never touches the footer (§97).
- Reviewed and **not changed** (proposals, see report): fast beep with parallel owner check (535→~50 ms; a stranger would hear a beep), wake-hit check on the name only
  (with a 2.5 s window the REJECTED bar of 200 speech frames is almost never reached ⇒ the silent ignore would effectively switch off — same owner decision as the fast beep).
- `live transcript ready in Nms` is the websocket becoming ready, not the transcript (handoff 2.32.16 read it as "transcript ready"); new `[stt]` lines say which source won.

## D. Carried over
A12 (early voice check for non-owner *speech*), C4 (⌕ in the open chat header), locked-screen STT 8.5 s, Telegram silent stop, sensitive-tier FRR/FAR simulated,
heavy model 429/day, decisions in `docs/NEXT-STEPS.md`.

## Pending owner decisions
1. Fast beep (≈ 50 ms) before the wake owner check — strangers who say the name would hear a beep (their command is still ignored).
2. §90 with the owner lock **off**: no voice check exists, so background audio no longer ends a capture early (it ends at silence/30 s and the turn runs as before 2.32.16). Keep, or close on level alone when the lock is off?
3. §95: allow live-first also for the first command right after the wake word (needs the name check from the live text).
