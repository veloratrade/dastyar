# Velora 2.32.4 (vc94): fixes from the first 2.32.3 device logs, speech-marker guard, context-aware greetings, style mirroring, gradual learning

Source: two logs from the owner's SM-A266B (Android 17, SDK 37), 2026-12-20 15:03–15:06 (full «عیب‌یابی صدا», 471 lines, and the short app log).
Tests: `app/src/test/java/ir/dastyar/agent/Device2324Test.kt`, `Speech2324Test.kt`. UI untouched (no layout/asset change).

**Nothing here was tested on the phone.** Items marked *hypothesis* are best explanations from the log, not proven.

## 1. First STT after wake: 10 s timeout, no second model (15:03:21–33)
- Evidence: `stt 11405ms … path=gemini error`, «پاسخی در 10 ثانیه نیامد», `wake→first audio 19249ms`. App had started at 15:03:06 (boot).
- Cause: the hedge *did* exist (≈2.4 s by audio length), but both requests went through the single shared OkHttp client. With HTTP/2 both
  are multiplexed on the **same pooled connection**; a dead/half-open connection after idle/boot swallows both (no error until the
  10 s deadline). Also no log line said whether the second request was sent.
- Fix (`GeminiClient.transcribeHedged`, `SttPolicy`): the second request now uses `FRESH_HTTP` (own connection pool → new TCP/TLS);
  cold start (< 3 latency samples) hedges at 1.5 s (`SttPolicy.hedgeAfter`); with only one usable model the same model is re-sent on the
  fresh connection (`SttPolicy.hedgePlan`); after a full timeout the shared pool is evicted so the next turn starts fresh.
  New log line: `stt: no answer from X after Nms → second request Y (fresh connection)`.
- Test: `stt_coldStartHedgesEarly_andAlwaysHasASecondRequest`. *Hypothesis* (dead pooled connection) — the 15:03:51 `Socket closed` on
  the Live socket shows the network was flaky right then.

## 2. In-app player «شروع نکرد» in ~100 ms (15:05:48)
- Evidence: `start #0 via codec` at .714, `NOT_PLAYING: پخش‌کننده‌ی داخلی ولورا پخش را شروع نکرد` at .818, no `first buffer`, no
  `start failed`, no `start wait … ended`. In `awaitStarted` only two exits are silent: `PAUSED` (i.e. `userPaused`) and `IDLE`.
- Cause (*hypothesis*): `userPaused` is set by `pause()`, which the focus listener calls on **AUDIOFOCUS_LOSS**. So another audio-focus
  holder took permanent focus right after the start, and the start was judged a failure. The focus listener logged nothing, so the
  log cannot name who.
- Fix (`LocalPlayer`): every focus change is logged (`audio focus change LOSS (playing=…, Nms after start)`), a failed focus request is
  logged, `awaitStarted` logs why it returns false, and a focus loss right after the start gets **one** re-request + resume before failing.

## 3. Spotify on the locked phone (15:05:36–43) and «بهرام» NOT_FOUND (15:05:25)
- Evidence: `online music: locked=true target=com.spotify.music routes=FOREGROUND_INTENT` → unlock screen → `not unlocked` → NOT_PLAYING.
  The unlock wait itself is fine (user barged in over the prompt; it ended when the keyguard request was cancelled).
- Fix: when the named online app needs an unlock that does not happen, Velora now looks for the same song on the phone and plays it with
  the in-app player (music is allowed on lock, strict mode included), telling the model to say it played from the phone, not Spotify
  (`LockedMusic.onlineFellBackToLocal`). If nothing matches, the NOT_PLAYING text says the song is not on the phone either and offers local music.
- Matching: MediaStore search now also checks `ALBUM` (title/artist/file name before), adds «بهرام»→Bahram and a few more artists to
  `ArtistNames`, and an Arabic-letter variant (ي/ك). Whether «بهرام» exists among the user's 143 tracks is unknown.
- Test: `artistVariants_includeLatinAndArabicLetters`.

## 4. Follow-up over own music: ERLE 0 dB, voiced 100 ms, empty STT (15:04:46–49)
- Evidence: capture started 0.7 s after a new song's first buffer; `speech onset at 640ms … rms=194` with thr=150; at the end
  `ERLE≈0.0dB delay=0.0ms transfers=0 warm=false`. The delay normally locks ~1 s after the capture starts (15:04:02.8, 15:04:52.4).
- Cause: before the own NLMS AEC converges, the residual music sits just above the music-calibrated threshold → a fake onset → the
  player paused (“paused for listening”) → nothing left to hear → empty transcript, rejected.
- Fix: `AecWarmup.onsetAllowed` — while own playback is on and the AEC has not converged (`OwnAecTap.converged`: delay locked, warm filter
  or ERLE ≥ 3 dB), an onset needs ≥ 2.5 × threshold (real speech in this log: 600–1100). Logged once: `onset held: own AEC not converged yet`.
- Test: `aecWarmup_holdsOnsetOnMusicEcho`.

## 5. Stale `hit→…` timing lines (15:04:28, 15:04:37)
- `hit→listening 15600ms` and `hit→greeting audio 23854ms` were measured from the 15:04:13 wake hit after the first command had already run.
- Fix: `StageTiming.commandHeard()` closes the hit window when the first real command of the wake is accepted (called in `AgentService`);
  a bare-name wake still measures its greeting. Tests: `timing_hitLinesStopAfterFirstCommand`, `timing_bareNameWakeStillMeasuresGreeting`.

## 6. «task starts restricted» for the owner (15:04:45, 15:05:25)
- Not a bug for music: `restricted` = **phone locked** (`VoiceTrust.restricted(locked, …)`), even with `speaker=VERIFIED` (15:05:25).
  Audio playback and media control are allowed on lock in strict mode, and the 15:04:45 song did play.
- Small fix: a short owner turn that the owner lock accepted («not clearly another voice») is no longer recorded as `REJECTED` in the
  task's evidence (`VoiceTrust.ownerSessionEvidence` → UNSURE); contact calls on the locked phone still need VERIFIED or an unlock.
  The log line now says `locked=… strict=…: audio playback/media control stay allowed`. Test: `ownerSession_shortClipIsNotRecordedAsRejected`.

## 7. Music stopped ~6–7 s after starting (15:05:13, 15:06:24)
- Evidence: both times the session had ended by «quiet end» right after the song started; ~6 s later the wake loop saw
  `other playback without echo reference` (= our echo reference stopped being written), then `playback stopped` and `own player
  stopped`. **No player log at all**: no song end, no codec error, no next track. So the CodecSong was neither finished nor failed — its
  AudioTrack stopped consuming (write blocked) or the player was paused by a focus loss (which was not logged before).
- Cause (*hypothesis, not proven*): Android 17 “background audio hardening” (all apps, any targetSdk) silences playback/focus of an app
  with no visible activity and no suitable foreground service; the voice session's microphone FGS (`MicHoldService`) is stopped when the
  session ends. Source: https://developer.android.com/about/versions/17/changes/bg-audio . Against it: one earlier song kept playing ~8 s
  after its session ended (15:04:49→15:04:57), and the always-on WakeWordService is itself an FGS.
- Fix: new `PlayerService` (foreground service type `mediaPlayback`, manifest permission `FOREGROUND_SERVICE_MEDIA_PLAYBACK`), started
  by `LocalPlayer.play()` (during the session, while the app may start it) and stopped by `LocalPlayer.stop()`; it reuses the player's
  media notification (id 7003). A **stall watchdog** logs `playback stalled: position stuck …` when the position does not move for 2.5 s
  while “playing”, and rebuilds the AudioTrack from the same position once. Its start/refusal is logged (`media playback service …`).
- Test: `stallCheck_detectsStuckPosition`. The next device log decides between “hardening” (stall/refusal lines) and “focus”
  (`audio focus change LOSS`).

## 8. Other log items
- `Socket closed` on the Live greeting prefetch (15:03:51): the audio (2210 ms) was cached anyway → a greeting could be cached half-cut
  forever. Now only audio of a cleanly completed turn is cached (`LiveTts.lastComplete`); otherwise `not cached (incomplete audio)`.
- STT `chars=0 confidence=0` turns (15:04:49, 15:06:09): 15:04:49 is item 4. 15:06:09 is a 280 ms voiced blip right after Velora's reply
  (snr 9.7) — correctly ignored as noise, not a bug.

## 9. New: context-aware, varied greetings and replies (owner request for 2.32.4)
- `ContextGreeting.kt` (pure, provider-neutral): candidates from memory/context — last song (< 24 h, asks «دوباره «…» بذارم؟»), last
  person (< 3 h), last topic (< 6 h), «سلام {name}! چه خبر؟» after ≥ 6 h of silence, time-of-day lines with the user's name from
  memory facts (`nameFrom`: «اسمم …», «اسم کاربر …», «منو … صدا کن»). Each is one short sentence; no «شب بخیر» (it is a goodbye).
- Latency unchanged: audio is pre-generated silently with the existing `Speaker.prefetchQuick` cache (after every session, +4 s, and at
  start), only cached lines are picked at wake time, otherwise the generic `WakeGreeting` lines (fallback, offline). The last 3 greetings
  are not repeated; calls within 60 s get the short generic «جانم؟/بله؟». A question greeting passes `ContextGreeting.answerHint` to the
  model on the next turn (yes → do it). Old contextual audio files are pruned after 3 days (`Speaker.pruneQuick`).
- Fixed local lines now vary without repeating the previous one (`Vary`): «هستی؟/صدامو داری؟/سلام», «… رو باز کردم», goodbye, and the
  «یه لحظه…» ack (alternatives are cached like greetings). The model prompt (`NaturalTalk.promptBlock`) asks not to repeat its own recent
  openings and to use at most one natural memory reference; memory/context already go to every model turn (`MemoryStore.systemBlock`).
- All of it only with «گفت‌وگوی طبیعی» on (greetings also need memory on); off = 2.32.3 behaviour.
- Tests: `contextGreeting_picksMostRelevantCachedLine`, `contextGreeting_noImmediateRepeats`, `contextGreeting_fallsBackToGenericWhenNothingCached`,
  `contextGreeting_nameFromMemoryFacts`, `vary_neverRepeatsLastAndKeepsOldBehaviourWhenOff`.
- Not done: local alarm/song confirmations are not spoken by a fixed local line in this build (song confirmations end the session quietly),
  so there was nothing to vary there.

## 10. Markers/notes read aloud (owner bug report on 2.32.3, high priority)
- Re-read every path that becomes audio: `Speaker.speakImpl` (Live + phone TTS), `speakQuick` (cached greetings/acks, incl. contextual
  ones), `prefetchQuick`, `speakSystemAndWait` (phone TTS), `LivePayload.turn` (the Live text turn), `Expressive.LIVE/PLAIN`, the
  local canned lines (`Vary`, `WakeGreeting`, `ContextGreeting`), and the model reply (`onReply`). Gaps found:
  SSML/HTML tags with digits (`<break time="500ms"/>`) were treated as real content by `StageDirections.isDirection`; program notes
  for the model («(یادداشت برنامه: …)», added by `ReplyQuestion.hint` / the new `ContextGreeting.answerHint`) and tool-result
  instructions (`NOT_PLAYING: … هرگز نگو «…» … success=false`, `[تأییدشده]`) had no filter at all if the model echoed them;
  lone markers ⟦ ⟧ • | ` ~ ★ ✓, markdown `#`/bullets, arrows/geometric symbols and ZWJ emoji sequences.
- Fix: `SpeechGuard.forSpeech` (SpeechClean.kt) = one final sanitizer: program notes → tags → `StageDirections` → whole sentences that
  address the model (tool prefixes, «هرگز نگو», «ابزار دیگری», «کوتاه بگو:», `success=`, tool names) → emoji/markers/markdown. It now
  runs (a) at the top of `speakImpl` (logged `voice: not spoken (n): …`), (b) inside `Expressive.LIVE/PLAIN.render` (the last text step
  for both engines), (c) in `LivePayload.turn` (last step before the Live socket) and (d) on `tts.speak` itself. If nothing speakable
  remains, nothing is spoken. ZWNJ, digits, times and «» song titles are kept. The chat/orb text drops program notes, tags and
  tool-instruction sentences too (`SpeechGuard.forDisplay`).
- Cached audio: a line the guard would change is never played from the cache (old audio could contain a marker); contextual greeting
  items (song/person/topic) with emoji/markers are not used.
- Instructions vs speech: tone/reading rules stay only in the Live `systemInstruction` (setup); turns carry only the cleaned text.
  When `outputAudioTranscription` shows a leak (`⚠ Live spoke a stage direction aloud`), `LiveTts.leakSeen` turns on a stricter
  read-only line (`LivePayload.STRICT_FA`, with no example phrases that could themselves be read) and closes the spare connection so the
  next setup carries it.
- Tests (`Speech2324Test`): `guard_removesEveryMarkerKind`, `guard_isTheLastStepOfEveryEngine`, `cannedSpeechIsClean`,
  `sourceScan_everySpeechEntryPointIsGuarded` (reads Speaker.kt/LiveTts.kt/Natural.kt: every `tts.speak(` and `live.speak(` is guarded,
  no other file calls TextToSpeech directly), `leakDetection_findsSpokenToneWords`.
- Limit: Gemini Live itself can still say an unrequested word; we can only detect it from the transcript afterwards (now with a
  stronger instruction next time), not stop it mid-sentence.

## 11. Style mirroring («مثل خودم حرف بزن»)
- `StyleMirror.kt` → `StyleProfile`: EWMA of colloquial vs formal cues, words per turn, share of Latin words, politeness, the user's
  own slang words (from a fixed list, counted) and how he addresses Velora («سارا جون», «عزیزم»). Ready after 4 turns; one prompt line
  («سبک حرف زدن کاربر …؛ با همین سبک جواب بده») added to the memory block of every model turn, and a formal profile makes the context
  greetings formal (`ContextGreeting.Ctx.formal`). Only with «گفت‌وگوی طبیعی» on; off = neutral (not sent).
- Learns only from clean owner turns: `StyleMirror.mayLearn` = not guest, not replay, and typed, or voice VERIFIED, or voice lock off;
  never contaminated audio (`VoiceSecurityHub.lastClean` from `ClipAudit`) or UNSURE/REJECTED with the lock on.
- Stored in the existing encrypted memory store (EncryptedSharedPreferences, key `mem_style`), shown in «تنظیمات ← حافظه ولورا → آنچه
  ولورا الان به یاد دارد», cleared with «فراموش کردن گفت‌وگوها» or «پاک کردن همه‌ی حافظه».
- Not done: no separate per-item delete for the style line; slang is detected from a fixed word list, not open vocabulary.

## 12. Gradual learning
- `LearnCues`: besides «یادت باشه…» (always) and corrections («نه، منظورم…», always), Velora now also extracts from turns where the
  owner talks about himself/his people/preferences («خواهرم…», «دوست دارم…», «همیشه…») and defines his own words («وقتی میگم …»,
  «بهش میگم …»), at most once per 3 minutes (one light model call each), only from clean owner turns (`mayLearn`), only with
  «گفت‌وگوی طبیعی» on. Results go into the existing typed memory (`UserFacts`/`FactKind`): duplicates merge, corrections mark the old
  item OUTDATED, newest timestamp wins; secrets are refused; every item is listed and deletable in «تنظیمات ← حافظه ولورا» and is part of
  the memory block of later replies (and of the greeting name/context).
- Tests: `learnCues_kindsAndRateLimit`, `memory_learnCorrectDedupe`, `style_detectsColloquialFormalEnglishSlangAndAddress`,
  `style_andLearning_onlyFromCleanOwnerTurns`.
