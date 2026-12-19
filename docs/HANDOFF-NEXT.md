# Velora — Handoff for the next agent (after 2.29.3, 2026-12-20)

> **خلاصه‌ی فارسی:** نسخه‌ی ۲.۲۹.۳ (versionCode 86) ساخته و امضا شد و به کاربر داده شد؛ هنوز روی گوشی تست نشده.
> کاربر طرح تازه‌ی تنظیمات و منوی سه‌خط (پیش‌نمایش v2 با عددهای توخالی) را **تأیید کرد** (۲۰ دسامبر ۲۰۲۶).
> کار بعدی به ترتیب: ۱) گرفتن نتیجه‌ی تست کاربر روی SM-A266B و رفع اشکال‌ها، ۲) پیاده‌سازی تنظیمات طبق پیش‌نمایش تأییدشده،
> ۳) پیاده‌سازی مشخصات «حافظه، گفتگوی طبیعی و تلفظ فارسی» (`docs/specs/memory-conversation-persian-speech.md`).
> این نسخه «نسخه‌ی شخصی» کاربر است (برای سایت خودش). نسخه‌ی فروشگاهی (کافه‌بازار/مایکت) بعداً و جدا ساخته می‌شود.
> قبل از هر کاری `skills/README.md` و `docs/HANDOFF-2.29.3.md` را کامل بخوان. بدون تأیید صریح کاربر هرگز merge نکن.

## Where things are
| what | where |
|---|---|
| Agent guide, user's UI rules, workflow, tools, pitfalls | `skills/README.md` |
| What 2.29.3 changed, untested items, provider seams | `docs/HANDOFF-2.29.3.md` |
| Read-only audit before 2.29.3 (causes per button, orb, mic, settings inventory, voice) | `docs/reports/audit-2.29.3.md` |
| Harsh market/critic review + 3-phase release plan | `docs/reports/critic-review-release.md` |
| **Approved** settings + ≡ drawer design (v2, 10 pages) | `design/settings-preview/*.png`, generator `settings_preview.py`, before/after `compare_main.png` |
| Next-version spec from the user (memory, natural Persian, pronunciation) | `docs/specs/memory-conversation-persian-speech.md` |

## Current state
- Branch `hark-2.29`, PR #17 **open — never merge without the user's explicit approval.**
- 2.29.3 / versionCode 86 built from `b79f406`, signed CN=Dastyar (cert SHA-256 `6d59360321e62ec3795f7a647f38983d214ab694bbcff3d1ee1729f8b75d2cb4`), 721 unit tests green, CI renders identical to 2.29.2.
- Delivered to the user 2026-12-20. **No device test yet** — the untested list is in `HANDOFF-2.29.3.md`.

## Decisions the user made (2026-12-20) — treat as rules
1. **Market:** this build is the user's personal sideload build (for his own website). If they decide to publish, build a *separate* store build that complies with Cafe Bazaar and Myket rules (see critic review: no self-ADB/WRITE_SECURE_SETTINGS, no VPN/proxy text, privacy policy + consent, fewer permissions, target SDK). Google Play later, if ever.
2. **AI engine:** Gemini is for testing only. For a public release the user wants OpenAI (ChatGPT). Keep new AI logic behind provider-neutral interfaces (`SttContext` / `ContextTranscriber` pattern). Note: Iran is not on OpenAI's API supported-countries list (checked 2026-12-20) — legal review needed before a public release.
3. **Shortcut buttons** (call/music/alarm/message): tap = start listening with a short question. **Chat gear** = «شخصی‌سازی».
4. **Orb:** gold Velora emblem is the default and one option; its colour follows the app accent; other orbs keep their tint.
5. **Settings:** 8 sections incl. «تماس و پیام». Design = approved v2 previews: grouped inset lists, real controls (gold switches, value + chevron, sliders, swatches), status summary card with «بررسی», search, count/attention badges **hollow** (thin amber ring, dark centre, Persian digit in amber, 24 dp), «نیاز به دسترسی» chip hollow with «فعال‌سازی ›».
6. **Parked (user said «فعلاً نه»):** background SMS via `SmsManager` without opening the SMS app; Telegram via TDLib login; WhatsApp only via notification direct-reply. Do not build unless the user asks.

## Next tasks (in order)
### A. Device feedback on 2.29.3
Ask the user for results on the SM-A266B (and the «عیب‌یابی صدا» log). Fix what fails, one round per CI push, report honestly.

### B. Implement the approved settings + ≡ drawer (v2)
- Match `design/settings-preview/*.png` as the pixel spec (README §2 rule 1). Same inventory: 8 sections, 55 items, the one-line Persian descriptions in the script.
- Real states from the app (prefs, permission checks, accessibility, roles), not the sample states in the previews.
- Search must actually filter the 55 items.
- Known rough spots to improve during implementation: «صدا و گوی» rows are tight (~52 dp) to fit 12 items on one screen; drawer has empty space above the version line.
- Every page fits one screen with 3-button nav; ≥ 11 sp; Vazirmatn; RTL; Persian digits.
- Workflow: implement → CI `screens` job renders the new pages (add them to `ScreenRenderTest`) → compare with the approved PNGs at least two rounds (`compare_render.py`) → tests → bump version → signed APK (same key) → report.

### C. Next-version spec: memory, natural conversation, Persian speech
Implement `docs/specs/memory-conversation-persian-speech.md`. Investigate first, report a plan, get the user's approval, then build. Key points:
- Structured long-term memory (facts / preferences / temporary / assumptions / outdated), updated on explicit corrections, never invented.
- Natural spoken Persian, short sentences, no robotic stock phrases; handle interruptions and incomplete sentences.
- TTS pipeline: separate display text from normalized speech text; context-based pronunciation (diacritics only where needed); user-corrected pronunciation dictionary persisted; no Arabic-style pronunciation of Persian words.
- Resolve references to earlier conversations («همون پروژه قبلی», «مثل دفعه قبل») from memory/history; ask one short question only when missing.
- Never claim an action succeeded unless it did.
- Keep it provider-neutral (OpenAI later).

### D. Still open from 2.29.3
- Live word-by-word transcript under the orb (Gemini Live input transcription) — not started.
- A/B mic test on the device (which physical mic, levels at 0.3/1/2 m, false wakes from TV).
- Optional notification listener for exact "who is playing" on the music card.

## Rules recap
Investigate → report → visual preview → user approval → implement → CI render compare ≥ 2 rounds → all tests → version bump → APK signed CN=Dastyar → commit/push → update `skills/README.md` + handoff. Be honest about what is untested or differs. Stuck > 2 times on one problem → stop and report.
