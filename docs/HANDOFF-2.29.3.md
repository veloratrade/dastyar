# Velora — Handoff (2.29.3 implemented, 2026-12-20)

> خلاصه‌ی فارسی: ۲.۲۹.۳ (versionCode 86) رفتار را درست کرد و ظاهر ۲.۲۹.۲ را دست نزد (رندر CI با ۲.۲۹.۲ پیکسل‌به‌پیکسل یکی است).
> دکمه‌ها، یک گوی برای هر بیدار شدن، گوی انتخابی (پیش‌فرض نشان ولورا)، میکروفون (VOICE_RECOGNITION + بهره‌ی نرم‌افزاری + VAD نسبی)
> و رونویسی با زمینه انجام شد. چیدمان تازه‌ی تنظیمات فقط پیش‌نمایش است و منتظر تأیید کاربر. هیچ‌کدام روی SM-A266B آزموده نشده.
> قبل از هر چیز `skills/README.md` را بخوان.

## Current state
- Branch `hark-2.29`, PR #17 **open, do not merge** without the user's explicit approval.
- 2.29.3 / versionCode 86, signed with the existing key (CN=Dastyar, cert SHA-256 `6d59360321e62ec3795f7a647f38983d214ab694bbcff3d1ee1729f8b75d2cb4`) → installs over 2.29.2.
- Look: unchanged. CI renders of the six approved screens are pixel-identical to the 2.29.2 renders (MAE 0.00); vs the approved composites MAE main 3.7, listening 4.4, chat 8.1, rose 8.5, personalise 8.4 (same as 2.29.2).
- Local build/test on the aarch64 sandbox works (see README §5 "Pitfalls learned in 2.29.3"); renders still only from CI.

## Done in 2.29.3
### 1. Buttons (Robolectric: `ClickTargetsTest`, real `dispatchTouchEvent`; logic: `V2293Test`)
| element | expected | cause (2.29.2) | fix | test |
|---|---|---|---|---|
| every control above the input bar after a voice reply (gear, chats, cards, shortcuts) | works | orb stayed out for the whole session (≤ 2 min idle) and `VeloraOrbLayer.onTouchEvent` ate the first tap | orb returns to the header when a turn ends (`OrbPresence`); tap outside the orb ends the session **and** passes through (DOWN returns false) | `orbOut_tapOnControlEndsSessionAndStillReachesControl`, `orbReturnsToHeaderWhenTurnEnds` |
| orb tap while thinking | stop | no branch for "thinking" | `OrbTap`: speaking→stop speech, thinking+task→stop task, session→end, idle→start | `orbTapWhileThinkingDoesSomething` |
| music card while playing | open player / toggle | `music()` only acted when nothing played | `MusicTap.card`: own player→toggle, other app→open `prefs.musicApp` (fallback toggle), nothing→ask | `musicDiscAndCard`, `mainScreen_everyTarget…` |
| play disc, other app paused | resume it | `isMusicActive` false for paused players → "play a phone song" task | `KEYCODE_MEDIA_PLAY` to the last media session, after 700 ms fallback to the music task | `musicDiscAndCard` |
| round shortcuts (call/music/alarm/message) | (user decision) listen at once with a short question | prefilled half-sentence + keyboard | `AgentService.startVoiceAsk(ShortcutAsk)`: speaks «به کی زنگ بزنم؟»…, answer «علی» → «به علی زنگ بزن» | `shortcutQuestionsAndAnswers`, tap test |
| capsule outside the text field (wave, edges) | focus input | only x=400…790 was the EditText | whole capsule clickable → focus + keyboard | `mainScreen_everyTarget…` (focus asserted) |
| «گفت‌وگوی جدید» on empty chat | feedback | silently nothing | Toast «گفت‌وگو همین حالا خالی است» | (MainActivity; not unit-testable) |
| chat gear | (user decision) «شخصی‌سازی» | opened Settings | `openPersonalize()` | `chatScreen_everyTarget` (callback) |
| second chat photo | shows immediately | same path `chat_bg.jpg` → same `Look`, same cache key | unique `chat_bg_<ms>.jpg`, old deleted; EXIF rotation | `photoNamesAreUniqueAndOldOnesRecognised`, `exifOrientations` |
| personalisation back ‹ | ≥ 48 dp target | 80×100 units ≈ 30×38 dp | separate invisible hit view ≥ 48 dp to the screen edge (visual unchanged) | `personalize_backHitAreaAndTiles` |
| chat copy / speaker | ≥ 48 dp | icon + 20 px | hit ≥ 48 dp, split at the midpoint (no overlap; visual unchanged) | `chatScreen_everyTarget` |
| next-alarm card | open clock | `ACTION_SHOW_ALARMS` failure swallowed | fallback to Samsung/Google clock packages, Toast if none | (device) |
| voice without key | explain | silently opened Settings | Toast + Settings | — |

### 2. One orb per wake
`VeloraUi.foreground` set in `MainActivity.onResume/onPause`. Overlay (`OrbStage`) is shown only when false — in every
path (`setVoice`, `onReply`, `sayFallback`, task done, wake `onWakeStart`). In-app wake fires `Listener.onWake()` so the
header emblem flies out at once. Handover: leaving mid-session shows the overlay in the current state, coming back calls
`Overlay.hideForApp()` (the old `hideAfter` refuses while a session runs — the original double-orb cause).

### 3. Orb personalisation
`OrbCatalog`: «نشان ولورا» (`emblem`, `vl_emblem_brand`) first and `DEFAULT`; users who already chose another orb keep it
(the pref is only written on selection). Emblem follows the app accent (VeloraLook recolour, no unscreen); other orbs keep
their own `OrbTint`. Centre orb: emblem at rest, cross-fades to the chosen orb for k∈[0.35, 0.75] while growing
(`VeloraOrbLayer.crossFade`); new CI render `main_listening_orb.png`. Picker moved to the «صدا و گوی» section (tint row hidden for the emblem).

### 4. Mic
Wake + command capture: `VOICE_RECOGNITION` first; `VOICE_COMMUNICATION` only when another app is audible and our own AEC
has no reference; platform NS/AGC only on VC. `setPreferredMicrophoneFieldDimension(-1)` (API 29+) on every `MicSession`.
Active mic (`getActiveMicrophones`) logged to «عیب‌یابی صدا» (`active mic: …`). `SoftAgc` before STT only (security/Vosk get raw PCM).
Turn VAD: `VadGate(relative = true)` → threshold = max(noise × 2.6 (≥ 8 dB), 150) instead of max(…, 320).
Tests: `softGain*`, `relativeVadHearsFarSpeechButNotSteadyNoise`, `wakeUsesVoiceRecognitionFirst`, `PlaybackTalkTest.micSources`.

### 5. Context-based reconstruction (no live transcript yet)
Main command turns call `ContextTranscriber.transcribeInContext` with the last 6 turns, the pending Velora question and a
vocabulary ≤ 100 (wake word, learned contact aliases, 45 starred/recent contact names, 30 app labels, current song queue; numbers/emails never sent).
Answer: JSON `{text, confidence, uncertain[]}`. `SttConfirm`: one short «منظورت «علی» بود؟» only when confidence < 0.5,
or a sensitive action (call/message/payment) with confidence < 0.8 and a guessed word; «آره» runs the held text, «نه» → «دوباره بگو».
The wake second-stage turn keeps the old plain transcription (it needs the literal name). Invalid JSON → plain text, no question.

**Provider seams (for the planned OpenAI swap — no large refactor done):**
- `SttContext` (prompt, parse, vocabulary, `SttConfirm`) is provider-neutral; implement `ContextTranscriber` for OpenAI
  (e.g. audio transcription + a JSON response) and use it in `AgentService.sttInContext` (one line: `(gemini as ContextTranscriber)`).
- Still Gemini-only: `GeminiClient.transcribe` (plain STT; dictation, name-only check, follow-ups), `generate`/`AgentRunner`
  (the agent loop + tool declarations in `Tools.kt`), `quickText`/`classifyYesNo`, `LiveTts` (Gemini Live TTS), `ModelQuota`/`ThinkingPolicy` (Gemini model names).

### 6. Settings reorganisation — previews only (user approval needed)
`design/settings-preview/settings_preview.py` → `settings_main.png`, `settings_<ai|voice|look|perm|call|bell|lock|info>.png`,
`drawer_menu.png` (copies in `/workspace/work/velora/settings-preview/`). 8 sections incl. «تماس و پیام», 55 items, each
with a one-line description and a badge (فعال / غیرفعال / نیاز به دسترسی; states are sample data). The script measures every
text and fails on overflow or < 11 sp. No settings UI was changed except moving the orb picker under «صدا و گوی».

### 7. Device bug added this round: «آهنگ (خود گوشی) بذار» on the lock screen → «نمی‌شه، گوشی قفله»
Cause — **suspected, not confirmed** (no device log was available): with «اجرای کارها در پس‌زمینه» off, `BackgroundPolicy.musicRoutes`
put `FOREGROUND_INTENT` first, so `playLocal` sent ACTION_VIEW to Samsung Music, which starts behind the keyguard and does not
play; `NOT_PLAYING` then told the model to *look at the screen and tap Play* — `read_screen`/`tap` are `Tier.UNLOCK`, so the
gate said «برای این کار قفل گوشی رو باز کن» and returned `LOCKED_RESULT` («گوشی قفل است…») → the model blamed the lock.
Also possible: missing READ_MEDIA_AUDIO → `HelperActivity.ensure` prompt invisible behind the keyguard (60 s silent wait, then no tracks).
`play_media` kind=music itself was OPEN (confirmed from code); a non-"music" audio kind would have been UNLOCK (now fixed too).
Fix: locked + local tracks ⇒ `IN_APP_PLAYER` only, regardless of the background setting; named player ⇒ MediaBrowser → in-app →
foreground only after `UnlockGate` with a spoken reason; online songs likewise; missing permission while locked ⇒ spoken unlock
request first; locked `NOT_PLAYING` text never sends the model to screen tools and says not to blame the lock; `LockTier`
treats every audio kind (music/audio/song/…) as OPEN; lock model-hint updated; route + gate decisions logged (`player` lines in
«عیب‌یابی صدا»). Tests: `LockedMusicTest`.

## Not tested on the Samsung SM-A266B (everything is CI/Robolectric/unit-tested only)
- Whether the reported "dead buttons" were exactly the orb-scrim lock (most likely, from code).
- Overlay handover when leaving/returning mid-session; the assistant-button path (`VoiceLaunchActivity`) orb count.
- Media-key resume of Spotify/YouTube Music; Samsung clock fallback; keyboard «ارسال» on Samsung keyboard.
- Which physical mic VOICE_RECOGNITION uses and real RMS at 0.3/1/2 m; whether `setPreferredMicrophoneFieldDimension` has any effect on One UI 7; whether the lower VAD floor (150) causes false starts with TV/echo.
- Context STT quality/latency on real Persian speech; the JSON mode with the user's chosen models; how often the confirmation fires.
- Lock-screen music: LocalPlayer start behind the keyguard (foreground-service start from the accessibility service), UnlockGate prompt.
- Shortcut question flow end-to-end (question → answer → action), EXIF on a real camera photo.

## Remaining
- Settings + ≡ menu implementation after the user approves the previews (8 sections, badges from live state).
- Live word-by-word transcript under the orb (Gemini Live `inputAudioTranscription`) — not started (user said not yet).
- A/B mic test on the device using «عیب‌یابی صدا» (`active mic`, `gain`, `turn` lines).
- Optional: MediaSessionManager (needs a notification-listener) to know which app is paused/playing for the music card.

## Original issue list after 2.29.2 device testing (kept for reference)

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
