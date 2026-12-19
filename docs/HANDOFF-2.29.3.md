# Velora — Handoff for next agent (after 2.29.2, 2026-12-20)

> خلاصه‌ی فارسی: نسخه‌ی 2.29.2 از نظر ظاهر تأیید شد. کاربر روی گوشی تست کرد و این مشکلات را گزارش داد: بعضی دکمه‌ها کار نمی‌کنند، دو گوی هم‌زمان ظاهر می‌شوند، میکروفون صدا را ضعیف می‌شنود، گوی شخصی‌سازی‌شده‌ی قبلی باید جای گوی وسط را بگیرد، و همه‌ی تنظیمات و منوی سه‌خط باید مرتب و حرفه‌ای شوند. کار بررسی نیمه‌کاره متوقف شد؛ از همین فایل ادامه بده. قبل از هر چیز `skills/README.md` را بخوان.

## Current state
- Branch `hark-2.29`, PR #17 **open, do not merge** without the user's explicit approval.
- Last commit: `3773c9f` (2.29.2, versionCode 85). APK signed CN=Dastyar (cert SHA-256 `6d59360321e62ec3795f7a647f38983d214ab694bbcff3d1ee1729f8b75d2cb4`, same as 2.29.1 → installs over it).
- Test device: Samsung SM-A266B.
- User verdict on 2.29.2: the look is approved ("عالیه"). Keep the visual design; fix behaviour.
- An audit of the issues below was started and **stopped by the user before it finished** — no code changes were made for any of these yet. Only draft settings previews exist (see §5).

## Mandatory workflow (user's rules)
1. Read `skills/README.md` and the design skills in `skills/` first.
2. Investigate → report → composite preview → **user approval** → implement → CI render compare (≥2 rounds) → tests → bump version → signed APK (CN=Dastyar) → send. Never ship an APK before approval of visuals.
3. Separate branch/PR; never merge without approval.
4. Mockups are pixel specs; logos/watermarks transparent; hollow gold-ring mic; photo-real art, never cartoonish; Vazirmatn; main screen fits one screen, no scroll.

## Open issues (priority order)

### 1. Some buttons don't work (device)
User didn't say which. Audit every tappable on `VeloraMainScreen`, `VeloraChatScreen`, `PersonalizePage`: gear, chat icon, emblem, 4 cards (weather tap/long-press), play disc, now-playing, next-alarm, 4 round buttons (call/music/alarm/message), mic, send/IME action, chat ≡, chat gear, copy, speaker, personalization controls incl. photo picker.
Suspects: art/background ImageViews or the blurred orb snapshot layer intercepting touches (z-order, clickable), absolute fit-solver layout offsetting hit areas after scaling, handlers not re-wired vs 2.28.2/2.29.1 (`git diff 71d0fd1..HEAD`), Android 14/15 intent/permission changes. Write Robolectric click tests per element asserting the expected intent/action. Deliver a table: element → expected → actual → cause → fix.

### 2. Two orbs appear on wake
On wake both the new header-emblem orb AND the old personalized/overlay orb show. Find both triggers (wake-word callback, voice-session start, floating overlay service, MainActivity listeners).
**Decided behaviour:** exactly one orb per wake. In-app: header emblem stays at rest and on wake morphs/grows to centre as the **user's chosen (personalized) orb style**; returns to header when done. App in background: only the old floating overlay orb.

### 3. Orb personalization integration
The app already had orb customization (styles/colours). Find its prefs keys/renderers. The new centre orb must use the chosen style. Add the gold Velora emblem orb as the **default** and as one of the options. Place orb settings under «صدا و گوی».

### 4. Mic hears poorly — must speak into the top/earpiece end
Likely the audio source selects the top mic (e.g. VOICE_COMMUNICATION/CAMCORDER) or no gain. Check AudioRecord setup in voice + wake-word paths: source (prefer VOICE_RECOGNITION), mono, sample rate/channel, AGC/NoiseSuppressor/AEC, `setPreferredDevice` (builtin bottom mic), MODE_IN_COMMUNICATION/speakerphone side effects, software gain/normalization (~-20 dBFS + limiter), VAD thresholds. Compare to 2.28.2.

### 5. Settings + ≡ menu reorganization (professional)
Inventory every setting and ≡ item (title, what it does, pref key, functional/stub/broken). Group into sections, e.g.: حساب و هوش مصنوعی، صدا و گوی، ظاهر و شخصی‌سازی، دسترسی‌ها، اعلان‌ها و زنگ، حریم خصوصی، درباره. Each item: one-line Persian description of what it does + status badge (فعال / غیرفعال / نیاز به دسترسی), so the user understands what is and isn't done. Black/gold glass style, fits one screen per page.
Draft (unapproved) previews: `design/settings-preview/settings_main*.png`, `drawer_menu*.png`, script `settings_preview.py`. Verify against the real inventory before showing the user.

### 6. ChatGPT-like voice (user's goal)
- Hears from any direction/distance: far-field capture as in §4.
- When a word is unclear, reconstruct it from context instead of failing: Gemini transcription/understanding prompt that uses conversation history + app context to correct mis-heard Persian words; ask a short confirmation only if still ambiguous.
- Feasibility of streaming/live transcription (e.g. Gemini Live API) to show word-by-word heard text under the orb (currently text appears only after each turn).

## Known caveats from 2.29.2
- Mixed FA/EN bubbles order slightly differently from the design (standard bidi).
- Orb background blur is a snapshot taken at open.
- First use of a non-gold accent recolours images (~1 s), then cached.
- Never verified on device before this feedback: insets, keyboard, wake word, music toggle, photo picker.
