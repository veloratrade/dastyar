# Velora 2.30 — Plan: memory, natural conversation, Persian speech, expressive voice

Sources: `docs/specs/memory-conversation-persian-speech.md` (user spec #1) and `docs/specs/expressive-voice.md` (user spec #2, 2026-12-20).
Status: **implemented in 2.30.0 (vc 87)** the same night on the user's instruction (no separate approval round), behind the
settings switch «گفت‌وگوی طبیعی» (AI › رفتار دستیار, default **on**). Nothing below has been heard or tested on the phone yet.

## خلاصه‌ی فارسی
- **یک صدا، همیشه:** گوینده در شروع هر گفت‌وگو قفل می‌شود (مثل قبل) و هیچ لحن یا احساسی صدا را عوض نمی‌کند؛ فقط «حالت گفتن» عوض می‌شود.
- **احساس با توانایی واقعی موتور، نه نوشتن «هاها»:** مدل برای هر جواب یک `tone` (۱۲ حالت: گرم، شاد، خندان، همدل، اطمینان‌بخش، جدی، متعجب…) می‌دهد.
  نگهبان لحن (`ToneGuard`) آن را با حال کاربر جور می‌کند: هرگز خنده روی غم، ترس، درد یا خشم؛ خنده کم (حداکثر یک بار در هر ۴ جمله)
  و پیوسته (از جدی یک‌باره به خنده نمی‌پرد). برای Gemini Live یک «یادداشت کارگردانی» داخل ⟦ ⟧ اول متن می‌رود که دستورالعمل سیستم
  می‌گوید خوانده نشود و فقط حالت گفتن را تنظیم کند (خنده‌ی واقعی صوتی). «هاها/ههه/(خنده)/😂» از متن گفتاری پاک می‌شود. صدای آفلاین
  گوشی خنده ندارد؛ فقط زیر و بمی و سرعتش کمی با لحن تغییر می‌کند.
- **حافظه‌ی ساختاری:** هر مورد نوع دارد: واقعیت، ترجیح، موقت (با تاریخ انقضا)، حدس، قدیمی. اصلاح صریح کاربر («نه، اسمش سمانه‌ست»)
  نسخه‌ی قبلی را «قدیمی» می‌کند (پاک نمی‌کند تا اشتباه تکرار نشود). «همون پروژه قبلی/مثل دفعه قبل/یادت هست چی تصمیم گرفتیم؟» از
  تاریخچه پیدا می‌شود؛ اگر نبود، ولورا وانمود نمی‌کند و فقط یک سؤال کوتاه می‌پرسد.
- **گفت‌وگوی طبیعی:** جمله‌های کوتاه، بی «حتماً/متوجه شدم/چطور می‌تونم کمکت کنم؟»، فهم جمله‌ی نصفه و اصلاح وسط حرف، همدلی اول.
- **تلفظ فارسی:** متن نمایش و متن گفتاری جدا هستند. متن گفتاری: ی/ک عربی ← فارسی، عدد و ساعت و درصد به حروف، واژه‌های لاتین
  (WhatsApp ← واتس‌اَپ)، قیدهای تنوین‌دار (حتما ← حتماً)، چند هم‌نگاره با قاعده‌ی زمینه (کُشتی/کِشتی، شُکر/شِکَر، کِرِم/کَرَم…)
  و واژه‌نامه‌ی تلفظ کاربر. اِعراب فقط روی کلمه‌های دوپهلو. «ولورا رو وِلورا بخون» بی فراخوانی مدل در واژه‌نامه ذخیره می‌شود.
- **متن زنده زیر اُرب:** حرف کاربر کلمه‌به‌کلمه (فقط نمایش؛ فهم دستور همان مسیر قبلی).
- همه‌ی منطق بی‌وابستگی به ارائه‌دهنده است؛ برای OpenAI فقط «رندرکننده‌ی لحن» و «رونویس زنده» عوض می‌شوند.

## Technical plan (English)

### 1. Provider-neutral seams (new in 2.30)
| seam | file | Gemini (test-only) impl | OpenAI later |
|---|---|---|---|
| `Tone` + `ToneRenderer` | `Natural.kt` | `Expressive.LIVE` (⟦note⟧ prefix + `Expressive.LIVE_RULE` in Live system instruction) | Realtime/TTS `instructions` field built from `Tone.liveNote` (gpt-realtime and gpt-4o-mini-tts accept free-text delivery instructions) |
| `ToneGuard` (mood, rarity, continuity) | `Natural.kt` | — (pure) | same |
| `SpeechPrep` + `PronunciationDict` | `Natural.kt` | applied in `Speaker.spokenForm` before any engine | same |
| `PastReference` | `Natural.kt` | note appended to the user turn in `AgentRunner` | same |
| structured memory (`FactKind`, `UserFacts.add(kind, replaces, days)`, `FactCues.promptTyped/parseTyped`) | `Memory.kt` | extraction via `GeminiClient.quickText` | any text model (JSON array out) |
| `LiveTranscriber` | `LiveTranscript.kt` | `GeminiLiveTranscriber` (`gemini-3.5-transcribe-live`, TEXT, `interimInputTranscription`) | Realtime transcription session (`input_audio_transcription` deltas) |
| prompt rules | `NaturalTalk.promptBlock()` | appended to both system prompts in `Tools.kt` | same text |

### 2. Expressive voice — engine facts (checked 2026-12-20, ai.google.dev Live capabilities guide)
- `enable_affective_dialog` exists **only** on Gemini 2.5 Flash Live; it is *not supported* on `gemini-4-live` / 3.8 / 3.1 (Velora's chain). So emotion must come from instructions, not a flag.
- Live native-audio models follow delivery instructions in the system instruction and in the turn text; Velora's Live path is "read this text exactly", so the per-sentence direction is sent as a bracketed note the model is told never to read.
- One voice: `LiveTts` pins `voiceName` + model per conversation (`sessionVoice`, `sessionModel`); 2.30 adds nothing that changes them. The system-TTS fallback keeps its pinned offline voice and only changes pitch/rate (`Tone.pitch/rate`).
- Risk (untested): a Live model might read the ⟦…⟧ note aloud or ignore it. Mitigation: the switch «گفت‌وگوی طبیعی» turns the whole layer off; logs `tone <id>` per sentence in «کپی گزارش صدا».

### 3. Data flow per reply
`finish/ask_user(tone)` → `AgentService.onReply` → `NaturalTalk.trimStock` → `Expressive.scrubTextLaugh` (text laugh ⇒ AMUSED request) → `ToneGuard.decide(modelTone, userText)` → `Speaker.speak(text, tone)` → `SpeechPrep.prepare(display, userDict)` → Live: `Expressive.LIVE.render` | phone: `PLAIN` + pitch/rate. Display text in chat is unchanged.

### 4. Memory rules
- Kinds: FACT (user said), PREFERENCE, TEMPORARY (expires, default 7 days, purged in `systemBlock`), ASSUMPTION (model guess, marked unconfirmed), OUTDATED (kept ≤ 10, listed last as "no longer true").
- Corrections: `remember(fact, kind, replaces)` from the model, or the typed background extractor when `CorrectionCue` fires. Never invents: extractor prompt says so; the prompt forbids claiming memories not in the block; `PastReference.note([])` tells the model to ask one short question.
- Old JSON (`t`,`ts`) loads as FACT; a facts block with only FACTs renders exactly as before (existing tests unchanged).

### 5. Tests (JVM, run in CI before the APK)
`NaturalTalkTest` (14), `LiveTranscriptTest` (3), `SettingsModelTest`, `V2294Test`. Not testable off-device: how Live actually voices notes/laughter, Persian homograph quality by ear, live transcript latency/quality on the SM-A266B.

### 6. Next (2.31 candidates)
- Measure on device: does Live read the note? laughter quality? Tune `Tone.liveNote` wording or switch to a Gemini TTS style prompt for expressive sentences only (same voice name) if Live ignores notes.
- Pronunciation: grow the homograph list from the user's corrections (export from `pron_dict`), add Ezafe handling.
- Live transcript: if Persian quality is good, use its final text to skip the post-turn STT call (≈1 round-trip less latency).
- OpenAI: implement `ToneRenderer`/`LiveTranscriber`/`ContextTranscriber` for OpenAI; legal check (Iran not on OpenAI's supported list).
