# Velora (دستیار) — guide for agents working on the UI

> **خلاصه‌ی فارسی:** این پوشه راهنمای ایجنت‌های بعدی است. ولورا یک دستیار صوتی فارسی برای اندروید است با ظاهر مشکی‌وطلایی.
> قانون‌های کاربر: ماکاپ = مشخصات دقیق پیکسلی؛ لوگو و واترمارک همیشه بُرش شفاف، بدون قاب؛ میکروفون حلقه‌ی طلایی توخالی؛
> هنر واقعی و عکس‌گونه، هرگز کارتونی؛ اُرب = خودِ نشان سربرگ (نسخه‌ی B) که هنگام بیدار شدن به وسط صفحه می‌آید و بزرگ می‌شود
> و بعد برمی‌گردد؛ کل صفحه بدون اسکرول در یک صفحه‌ی گوشی جا شود؛ فونت وزیرمتن و اعداد فارسی؛ شخصی‌سازی گفتگو به سبک تلگرام.
> روش کار: برش ماکاپ ← تصویر ترکیبی ← مقایسه‌ی کنار‌به‌کنار ← تأیید کاربر ← فقط بعد پیاده‌سازی ← رندر CI (حداقل دو دور)
> ← افزایش نسخه ← APK امضاشده (CN=Dastyar) که روی نسخه‌ی قبلی نصب شود. همیشه شاخه‌ی جدا و PR؛ بدون تأیید کاربر هرگز merge نکنید.

---

## 1. What Velora is

Velora (package `ir.dastyar.agent`, repo `veloratrade/dastyar`) is a Persian-language voice assistant for Android:
wake word / mic button → speech → Gemini → actions (calls, SMS/WhatsApp/Telegram, alarms, reminders, music, screenshots,
weather…) with spoken replies. The UI is black-and-gold "luxe": a main screen (header emblem, status, answer text,
gold result line, 4 info cards, 4 round shortcut buttons, input capsule with a hollow gold-ring mic) and a chat screen.

Current state of the UI code: Android **Views** (`LuxeHome.kt`, `LuxeViews.kt`, `OrbView.kt`…), no Jetpack Compose
dependency yet. The 2.29.2 redesign is at the *approved-preview* stage: assets and layout numbers exist
(`app/src/main/res/drawable-nodpi/vl_*`, `design/mockup-slicer/layout.json`, `fit.json`,
`design/personalize/personalize.json`) but are not yet wired into the app.

## 2. The user's UI rules (non-negotiable)

1. **The mockup is the pixel spec.** Match layout, order, sizes, spacing, glow, card art and fonts. Slice the art out
   of the mockup or generate photo-real assets in the same style. Hand-drawn vector approximations were rejected as
   "cartoonish".
2. **Logos, wordmarks and watermarks are transparent cut-outs** (soft glow kept, un-blended against the backdrop),
   never a boxed/rectangular image. Check edges on black at 2–4× brightness — faint boxes show up there.
3. **Mic = hollow gold ring** with a gold mic glyph (not a filled gold disc).
4. **Photo-real art, never cartoonish.**
5. **Orb = the header emblem itself, variant B** (`vl_emblem_brand`, cut from `branding/velora-logo.png`). On wake
   (button / mic / hotword) it flies from the header to the screen centre and grows into a large orb (breathing gold
   halo + sweeping arc, status «گوش می‌دم…», content behind blurred+dimmed, input bar stays live); when the interaction
   ends it shrinks back into the header. No separate orb view. Numbers and timing: `design/mockup-slicer/fit.json → orb`.
6. **The whole main screen fits on one phone screen without scrolling**, including the real status bar and the
   navigation bar (3-button nav is the worst case). Shrink proportionally (s ≤ 0.90 of mockup, floor 0.75), never crop;
   no text below 11 sp. Header «ولورا» sits top-right with no logo next to it. Chat: input bar always visible, list
   bottom-anchored. Model: `fit.json`, reference implementation: `design/mockup-slicer/fit.py → solve()`.
7. **Vazirmatn** (regular/medium/bold in `res/font`), RTL, **Persian digits**.
8. **Personalisation («شخصی‌سازی»)**, Telegram-style, mainly for chat: background = default gold art / 6 dark presets /
   own photo (blur + dim sliders); accent = Gold, Rose gold, Platinum, Emerald, Sapphire (applies to both screens:
   rims, icons, mic ring, orb); bubble glass opacity slider; live preview on top; reset to default; persisted in
   DataStore. Spec: `design/personalize/SPEC.md` + `personalize.json`.

## 3. The workflow that worked

1. **Slice the mockup** — `design/mockup-slicer/build_assets.py` cuts the mockup into transparent `vl_*` layers
   (backdrop with every element removed; each element un-blended against it; live values inpainted out of card art).
2. **Composite preview** — `compose.py` (both screens), `fit.py` (fit-to-screen inside a phone frame with status and
   nav bars, several screen sizes, listening state), `personalize.py`. Same assets, same numbers, same fonts as the app.
3. **Compare side by side with the mockup** (`out/preview/compare_*`), fix, repeat.
4. **User approval** of the previews. Nothing else starts before it.
5. **Only then implement** in the app (Views now; Compose if/when the user approves the migration), reading the same
   JSON numbers.
6. **CI render comparison, at least two rounds** — the `screens` job (Robolectric, native graphics) renders
   `out/main_screen.png` / `out/chat_screen.png`; compare against the approved composites; fix and re-run.
7. **Version bump** (`VERSION_CODE` / `VERSION_NAME`, default in `app/build.gradle.kts`).
8. **Signed APK** with the existing release key (CN=Dastyar) so it installs over the previous version — never a new key.
9. **Separate branch + PR** (e.g. `hark-2.29`, PR #17). **Never merge without the user's explicit approval.**

Always report honestly what was compromised; if you loop more than twice on one problem, stop and report.

## 4. Tools to install / load first

- Python 3 with `Pillow` (built with **libraqm** for correct Persian shaping — `ImageFont.Layout.RAQM`), `numpy`,
  `opencv-python-headless`. `pip install pillow numpy opencv-python-headless`; on Debian/Ubuntu `apt install libraqm0`.
- Fonts: Vazirmatn TTFs are in `app/src/main/res/font/` — use those, not system fonts.
- JDK 17, Android SDK; Robolectric 4.14.x (already a `testImplementation`). Paparazzi is **not** set up; Robolectric
  `@GraphicsMode(NATIVE)` renders on Linux x86_64 only.
- Skills to read first: `skills/mobile-ui-design-pack.md` (index + house rules), then `design/mobile-app-ui-design.md`,
  `design/ui-ux-pro-max.md`, `design/logo-design.md` (cut-outs, clear space), `design/canvas-design.md` (art assets),
  `design/m3-expressive.md` (if moving to Compose), `design/frontend-design.md`. Sources/licences: `design/SOURCES.md`.

## 5. Known pitfalls

- **Robolectric qualifier order.** Qualifiers must follow Android's resource order:
  `w411dp-h891dp-night-xxhdpi` works, `w411dp-h891dp-xxhdpi-night` fails to parse and the test errors out.
- **`continue-on-error: true` hid failures.** The old render step "passed" while producing nothing. The `screens`
  job now fails if the test fails or a PNG is missing (`if-no-files-found: error`). Never re-add `continue-on-error`
  to a check you rely on.
- **Small mockups are too low-res to slice.** The chat mockup (343 px wide) could not be sliced; its art was
  regenerated in the same style instead. Ask the user for the full-resolution export (≥ 1080 px wide) first.
- Backdrop leftovers: removing an element leaves faint ghosts/boxes (e.g. the box behind the header emblem). Inspect
  at 2–4× brightness; `fit.py → clean_backdrop()` shows the fix.
- Baked text in card art (card titles «هوا», «ساعت»…) scales with the card and cannot get the 11 sp floor — re-slice
  as live text if it must be larger.
- Browser/CI clocks run in other time zones; never trust a timestamp's zone without checking.
- `__pycache__` got committed once — keep it out (`.gitignore`).

## 6. Recommendations

- Keep **one source of numbers** (`layout.json`, `fit.json`, `personalize.json`) read by both the preview scripts and
  the app (load from `assets/` or generate a Kotlin `object` from them in Gradle) so previews and app cannot drift.
- Insets come from `WindowInsets` at runtime (edge-to-edge is enforced from targetSdk 35), never constants.
- Accent themes: recolour the gold `vl_*` bitmaps once per accent (ColorMatrix / RuntimeShader on API 33+) and cache;
  never recolour the user's own photo.
- Orb transition: one 0→1 animator lerping centre, diameter and scrim (FastOutSlowIn, 360 ms in / 320 ms out),
  reversible mid-flight.
- Add a pixel-diff (e.g. SSIM) between the CI render and the approved composite and post it as a PR artifact.
- Test sizes: 1080×2400@420 dpi, 1080×2160@480 dpi, 1080×1920@480 dpi (360×640 dp) with 3-button nav.
