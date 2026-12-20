# Pronunciation audit, Velora 2.30.1 (2026-12-20)

> **خلاصه‌ی فارسی:** کل مسیر گفتار بازبینی شد: Live، صدای آفلاین گوشی، تأییدها، جمله‌های ثابت، پیام‌های خطا و راه‌اندازی.
> از ۲.۲۸ به بعد فقط دو موتور صدا وجود دارد: **Gemini Live** (اِعراب را برای تلفظ به کار می‌برد، پس اِعراب می‌ماند) و **صدای گوشی**
> (Google/Samsung/sherpa که اِعراب را جدا یا غلط می‌خوانند، پس برداشته می‌شود و فقط آن‌چه تلفظ را عوض می‌کند با املای آوایی می‌ماند:
> «حتماً» ← «حتمن»، «صفحه‌یِ/صفحهٔ» ← «صفحه‌ی»). متن نمایش هیچ‌وقت اِعراب نمی‌گیرد. درس اصلی همین نسخه: **یادداشت لحن هرگز
> نباید به شکل متنِ قابل خواندن به موتور گفتار برسد**.

## 1. Speaking paths audited

| path | where text comes from | what it now goes through |
|---|---|---|
| Model reply (`finish`, `ask_user`) | `AgentRunner` → `AgentService.onReply(text, speech, tone)` | `StageDirections.clean` (display + speech) → `scrubTextLaugh` → `Speaker.speak` |
| Every `Speaker.speak*` call (canned prompts, narrator, confirmations, reminders, music, files, voice ID, scheduler) | hard-coded spoken forms (mostly diacritised) | `StageDirections.clean` → `clean` → `SpeechPrep.prepare` (if «گفت‌وگوی طبیعی») → **per engine**: `Expressive.LIVE` = `Diacritics.forEngine(KEEP)` / `Expressive.PLAIN` = `forEngine(STRIP)` |
| Gemini Live | `LiveTts.speak` | turn = `LivePayload.turn(text)` (only the sentence, stripped again); tone once in `LivePayload.systemText` |
| Phone TTS fallback | `Speaker.speakSystemAndWait` | STRIP text; tone only via `setPitch/setSpeechRate` |
| «یه لحظه…» ack | cached Live PCM / `WorkNarrator.ACK` | same Live path (no tone) |
| Smart call (Live in a phone call) | `CallBridge.systemInstruction` (model generates its own speech) | added rule: never say tone/stage directions aloud |
| Gemini TTS / Edge | removed in 2.28 (only Live → phone voice) | n/a |

## 2. Errors found and fixed

| # | where | error | fix |
|---|---|---|---|
| 1 | `Natural.kt` `Expressive.LIVE` (2.30.0, line 111) + `Speaker.kt:236` | Every non-neutral sentence went to Live as `⟦<tone note>⟧ text`; the model read it aloud («با لحن گرم و صمیمی گفته شود»). | Per-turn note removed entirely (`Tone.liveNote` deleted); tone guidance once in the system instruction; `StageDirections` sanitizer on display + speech; Live output transcription checked and logged. |
| 2 | `schedule/TimeExprFa.kt:538` | «${weekday}ِ هفته‌ی بعد» put a kasra on the silent final ه («جمعهِ»): read as a stray vowel / wrong. | `Ezafe.attach(weekdaySpoken(d))` → «جُمعه‌یِ هَفته‌یِ بَعد»; spoken weekdays diacritised. |
| 3 | `schedule/TimeExprFa.kt:552` | «ساعتِ ${words(h)}ِ صبح» → «سهِ»، «نهِ»، «دوِ»، «یازدهِ» (kasra on silent ه / on long vowel و). | `Ezafe.attach(words(h))` → «سه‌یِ»، «دویِ»، «نهِ»/«یازدهِ» (pronounced h keeps kasra). |
| 4 | `RequestRoute.kt:154` (today's date) | «${words(day)}ِ ${month}ه» → «سهِ مهره» (stray kasra; «مهر» could be read «مُهر»). | `Ezafe.attach` + diacritised months/weekdays → «اِمروز جُمعه سه‌یِ مِهره». |
| 5 | `TurnFallback.kt:49,55` | «جِمینای» vs «جِمِنای» elsewhere (two pronunciations of Gemini). | unified to «جِمِنای». |
| 6 | `AgentService.kt:749` | «باشه، هر وقت کار داشتی صدام کن.» spoken undiacritised; «صدام» is a homograph of the name «صَدّام». | «باشه، هَر وَقت کار داشتی صِدام کُن.» + lexicon «صدام/صدات» → «صِدام/صِدات» for model replies. |
| 7 | `Speaker.kt` voice-change notice | «صدام یه لحظه قطع شد…» undiacritised + used the display text (`$t`), not the spoken form. | diacritised, uses the spoken form, rendered for the phone engine. |
| 8 | all canned spoken strings → phone TTS | diacritised strings (e.g. «مُنتَظِرِ جَوابِتَم») were sent with marks to Google/Samsung/sherpa engines, which voice tanween/sukun inconsistently or spell marks. | `Diacritics.forEngine(STRIP)` for the phone engine (tanween → «ن», «ه‌یِ/هٔ» → «ه‌ی»). |
| 9 | any text | orphan marks (after a space, digit, `${…}` interpolation, tatweel «ـ»), double vowel marks, vowel marks on medial «ا» could be read as separate characters by Live. | `Diacritics.repair` on every spoken string (both engines); `PronunciationAuditTest.everyHardCodedSpokenStringIsClean` scans every diacritised literal in `src/main` (CI fails on a new one). |
| 10 | model replies (undiacritised) | no ezafe: «ساعت هفت»، «اسم مامانت»، «صفحه اول» read without -e/-ye. | `SpeechPrep.ezafe`: ezafe after 30 frequent head nouns, only when the next word is not a verb/particle/predicate (spoken text only). |
| 11 | model replies | ambiguous homographs without context rules. | lexicon extended: کره (کُره/کَره)، دور (دَور)، شست (شَست/شُست)، کرد (کُرد)، برد (بُرد)، خرد (خُرد/خِرَد)، علم (عِلم/عَلَم)، کشت (کِشت)، مهر (+مُهر)، پر (+پُر)، بخیر (بِخِیر)، صدام/صدات. Existing: کشتی، شکر، کرم، گل، پر، سم، بعد، ملک، مهر، ولورا. |
| 12 | brain prompt (`NaturalTalk.promptBlock`) | asked for tone in a field but never forbade writing stage directions in `text`/`speech`. | explicit rule: never write «(با خنده)»، «با لحن … گفته شود»، «[لحن: …]»، «*لبخند*» in text or speech. |

Reviewed and left as is (correct): the ~200 other diacritised spoken literals (confirmations «بِفرِستَمِش؟»، «زَنگ بِزَنَم؟»؛ narrator «دارَم … می‌کُنَم»؛
errors «اینتِرنِت وَصل نیست…»؛ scheduler «ساعَتِ چَند؟»، «یادِت می‌اَندازَم»؛ «مَحَلِّ کار» with tashdid; final -e marked as «دوبارِه»/«آرِه»).
Onboarding/settings strings are display-only (not spoken) except the voice test sentence «سَلام! مَن وِلورا هَستَم…» (correct).

## 3. Engine policy (tested)
- **KEEP (Gemini Live):** marks kept after `repair`; Live's system instruction says marks are pronunciation hints and must never be read as characters.
- **STRIP (phone TTS):** all marks removed after phonetic respelling of what changes the sound (tanween, ezafe after silent ه). Tests: `PronunciationAuditTest.keepModeForLiveStripModeForPhone`, `LivePayloadTest.phoneVoiceNeverGetsTheTag`.
- User pronunciation dictionary (`PronunciationLearn`) still wins in `SpeechPrep`; on the phone engine its marks are stripped (known limit).

## 4. Not verifiable here
Actual audio. Whether `gemini-4-live` accepts `outputAudioTranscription` (if a model rejects it, Velora reconnects that model without it, so voice is unaffected), and how Samsung/Google/sherpa voices read «حتمن» and «ه‌ی» must be heard on the SM-A266B.
