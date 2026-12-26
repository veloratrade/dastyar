# Velora policy rules (from 2.32.7)

> **قانون صاحب پروژه (اجباری):** رفتار با «قانون کلی و یک نقطه‌ی تصمیم» درست می‌شود، نه وصله‌ی تک‌جمله‌ای. هر استثنای تازه فقط با شاهد
> از لاگ و فقط داخل جدول قانون همین سند. تست‌ها جدولی‌اند (قانون × ورودی): `Policy2327Test`، `Policy2328Test`، `Policy2329Test` (۲.۳۲.۹: §7–§11)، `Policy23210Test` (§12–§17)، `Policy23211Test` (۲.۳۲.۱۱: §18–§27)، `Policy23212Test` (۲.۳۲.۱۲: §28–§35).

Each rule has exactly one decision function. Callers ask it; they do not re-implement it.

## 1. One voice gate — `OwnerGate.decide` (`OwnerLock.kt`)
Every voice input path goes through it when «فقط به صدای من جواب بده» is on: wake turn, follow-up turn, barge-in, speech during a task
(`decideDuringTask`), yes/no answers (`confirmAccepted` calls the same table), queued requests, guest pass.

Evidence class (`OwnerGate.evidence`):

| class | definition |
|---|---|
| VERIFIED | verdict VERIFIED on clean audio; **2.32.8:** or VERIFIED on the whole clip when the only contamination is Velora's own player (`ownPlaybackOnly`) |
| DIRTY | contaminated clip — decided **only from this capture** by `ClipAudit.forTurn` (Velora's speech, Velora's own music, another app's audible playback without reference; 2.32.8 removed the session-level `mediaFollowUp` flag) |
| SHORT | clean but < `SpeakerVerify.MIN_FRAMES` (80) speech frames, or no voiceprint |
| REJECTED | clean, verdict REJECTED, score < reject, ≥ `CLEAR_OTHER_FRAMES` (200) frames, and (2.32.8) not `mixedSpeakers` (clips ≥ 400 frames: neither speech half ≥ reject) |
| UNSURE | everything else (incl. a reject with 80–199 frames, and a mixed long reject) |

Decision table (after the guest rules, which are unchanged from 2.32.0):

| evidence | context | decision |
|---|---|---|
| VERIFIED | — | OWNER (act); marks the session *verified* |
| REJECTED | — | IGNORE, silent |
| SHORT | session already VERIFIED on a clean turn, speaker OWNER, score ≥ reject | OWNER (short follow-up such as «آره») |
| SHORT | first command of a new session whose bare-name wake clip, **scored on its own** on clean audio, was VERIFIED (`wakeNameVerified`), score ≥ reject (2.32.8) | OWNER |
| UNSURE / SHORT / DIRTY | during a task | IGNORE (cannot ask mid-task) |
| UNSURE / SHORT / DIRTY | already asked once (`retried`) | IGNORE |
| UNSURE / SHORT / DIRTY | otherwise | REPEAT: say once «صدات رو درست نشناختم؛ یه بار دیگه بگو.» and listen |
| engine unavailable (model/lib missing) | — | OPEN (lock cannot work; shown in «عیب‌یابی صدا» and the re-enrol prompt) |

Removed lenient branches (all were "unsure ⇒ owner"): session-start UNSURE accepted (the 2.32.6 bug, log 18:17:37), owner session "not clearly
another voice" accepted, contaminated ⇒ owner, wake-hit "continue" read as acceptance, name audio joined to the following command.

Inputs that never reach the gate (2.32.8): a transcript that is Velora's own words (§6, decided first) and a name-only turn (it executes
nothing; «جانم؟» and listen — like a bare-name wake). Neither uses up the one re-ask.

Trade-offs (documented, accepted by the owner's rule): the owner is sometimes asked to repeat; a barge-in while Velora talks is always asked
again (it cannot be scored); very short commands («بعدی») at the start of a session are asked again, and if still too short, ignored — say a full
sentence («آهنگ بعدی رو بذار»).

Log: every decision is in the short app log: `owner-lock: WHO (reason) score= frames= audio=ms clean=yes|no(why)` and in «عیب‌یابی صدا»
(`evidence=… sessionVerified=… retried`).

## 2. One rule for everything Velora says on its own — `SelfLine.vet` (`Policy2327.kt`)
Greetings, the continue-task offer, fallback lines, the re-ask line.

| rule | |
|---|---|
| R1 | no quote marks, markers, tags or program notes |
| R2 | a yes/no question only when confirming an action (`Purpose.CONFIRM`); otherwise a statement, an open question (چی/کی/کجا/چه/…) or a bare vocative («جانم؟»، «جانم علی؟») |
| R3 | no free text from memory/tools (topic, song title, pending-task text); only short names (`Slot.NAME`, ≤ 2 words) |
| R4 | short: greeting ≤ 5 words, confirm/offer ≤ 8, fallback ≤ 16 |

Failure: greeting → «جانم؟»; offer → not said; fallback/confirm → «ببخشید، نشد؛ یه بار دیگه بگو.». Context greetings are built from slots and
filtered by the same rule (`ContextGreeting.candidates`; `raw` is the unfiltered builder for tests). The 2.32.5/2.32.6 special cases (assistant name
is not a person, no emoji titles) stay in the builder; the rule decides what may be spoken.

## 3. One action-safety rule — `ActionSafety.decide` (`Device2326.kt`)
An action (`ActionSafety.isAction`) from uncertain input — contaminated clip (now including the wake turn on playback) or a phrase the context STT
marked uncertain — is re-transcribed plainly once; disagreement ⇒ one short confirmation. Speaker uncertainty never reaches this rule (rule 1
asks to repeat first). Next version: merge `SttConfirm` into this rule (see device-2.32.6-fixes.md §Next).

## 4. One negation/cancel rule — `CancelRule.decide` (`Policy2327.kt`)
Applied before any command detection: in the turn loop (before the shortcut template, local media, action safety, model), inside the local parsers
(`MediaCommands.parse/parseSong`, `FastIntent.parse` via `blocksLocal`, so typed and queued text are covered) and in `TaskInterrupt.precheck`
(speech during a task).

| input | result |
|---|---|
| guest-lock command («دیگه به اون جواب نده») | NONE (rule 1 handles it) |
| cancel phrase («بیخیال»، «ولش کن»، «کنسل»، «نه») while Velora waits for an answer | CANCEL |
| negated imperative (ن + verb stem: نذار/نزن/نکن/نفرست/نده/…) or «نمی‌خوام/لازم نیست», with ≤ 2 words after it and no positive imperative in the sentence | CANCEL |
| negation + a positive imperative anywhere (new request or dictated text: «آهنگ نذار، پادکست بذار»، «بهش بگو بهم زنگ نزن») | NEGATED |
| negation + a full clause after it («نذار گوشی قفل بشه امشب») | NEGATED |
| otherwise | NONE |

CANCEL ⇒ nothing executed, every pending question/action dropped (shortcut ask, transcript confirm, continue offer, reply question, model's open
question), Velora says «باشه.» (transcript confirm: «باشه، دوباره بگو.»); during a task ⇒ `TaskInterrupt.Decision.CANCEL` locally.
NEGATED ⇒ no local fast path; the model gets the sentence with a note not to do the negated thing.

A shortcut's intent is only a hint: the template («آهنگ X رو پخش کن») is used only when the answer is a bare value (`ShortcutAsk.isValue`:
≤ 4 words, no cancel/negation, no yes/no, no question word, no verb form such as «نمی‌دونم»); otherwise the sentence goes to the model as said,
with a note naming the question.

## Standing rule for agents
Prefer general rules over special cases; add a case only with evidence (a log line) and only inside the rule table of this document, with a row in
the table-driven test.

## 5. One rule for the length of quick spoken answers — `QuickSpeech.fit` (`Policy2328.kt`, 2.32.8)
Applied to the spoken text of every quick-route `finish` (the chat keeps the full text). Evidence: 2.32.7 log 19:20:59 / 19:21:39 (128-char list,
12.9 s, twice).

| spoken text | result |
|---|---|
| ≤ 14 words | unchanged |
| several sentences, > 14 words | whole sentences from the start while the total ≤ 14 (at least one) |
| first sentence > 14 words and a list (≥ 4 items split by «،»/«,») | first 3 items + «و چند کار دیگه.» |
| first sentence > 14 words, no list | that sentence only (no mid-clause cut) |

## 6. One self-echo rule — `SelfEcho.isEcho` (`SelfEcho.kt`, 2.32.8 order + thresholds)
Decided **first**, right after STT, for any clip recorded while Velora was speaking (normal turn and during a task), before the voice gate, the
cancel rule and every command detector. Reference: the sentence being spoken at the cut and the whole last reply.

| transcript | echo if (in-order share of Velora's words) |
|---|---|
| < 3 words | never (users really say «یه لحظه») |
| 3–7 words | ≥ 80 % |
| ≥ 8 words | ≥ 60 % (long echo transcripts mishear words; log 19:21:16 ≈ 70 %) |

Tokens match across ZWNJ and a shared prefix of ≥ 3 letters («برنامه ها» = «برنامه‌ها»). Echo ⇒ dropped silently, no re-ask, the cut reply is
replayed. The barge-in decision itself (`BargeVad` + `NearEndDetector`) uses a wide echo window until the echo delay is measured in that capture.

## 7. One final transcript — `FinalTranscript.decide` (`Policy2329.kt`, 2.32.9)
Evidence: 2.32.8 log 21:08:33 (screen «آهنگو قطع کن», executed «آهنگ‌تونو» ⇒ new song). Decided right after STT, before the cancel rule and every
detector, for every captured turn that had a live transcript. The chosen text is the one shown and the one handed to routing/model.

| live (shown) text of this capture | result |
|---|---|
| none / not final | transcript (no question) |
| same text as the transcript (normalised) | transcript |
| different words, same intent (`TurnIntent` wanted/negated + `CancelRule` kind) | transcript (shown in place of the live text) |
| different intent, ≤ 8 words | nothing executed; «منظورت «<shown>» بود؟»; «آره» ⇒ the shown text runs; «نه» ⇒ «باشه، دوباره بگو.» |
| different intent, longer | nothing executed; «مطمئن نیستم درست شنیده باشم؛ یه بار دیگه بگو.» |

Offline (Vosk) text used at wake time over music is shown before acting and may only be a short media command (never a song name).

## 8. Action must follow from the transcript — `ActionAgreement.decide` (`Policy2329.kt`, 2.32.9)
Applied in `AgentRunner` before every model tool call (quick and task). Intent families from `TurnIntent.of` (clause-based, negated clauses separate).

| tool / action | supported by transcript intent |
|---|---|
| media_control pause, stop | STOP, MUTE |
| media_control toggle | STOP, PLAY |
| media_control play, resume | PLAY |
| media_control next / previous | NEXT / PREV |
| media_control volume_up / volume_down | VOL_UP / VOL_DOWN |
| media_control mute / unmute | MUTE, VOL_DOWN, STOP / MUTE, VOL_UP, PLAY |
| media_control status | always (read-only) |
| play_media | PLAY, NEXT |
| open_url | OPEN |
| any other tool | not classified (own confirmations) |

Context: when the transcript itself has no intent and is not «نه», Velora's last question supplies it («آره», «شادمهر» to «چه آهنگی بذارم؟»); a model
`ask_user` answer and «ادامه بده» take the task's request. Mismatch (no intent, another intent, or negated) ⇒ nothing executed; one confirm question about
what the user said (else about the action); «آره» ⇒ a canonical request that agrees with itself.

## 9. Every spoken line is second person and verbatim — `PersonCheck`, `VerbatimCheck` (`Policy2329.kt`, 2.32.9)
- `SelfLine` R5: no first-person wording about the user's voice/words («صدامو نشناختم»). Test over every Persian literal in the source.
- Live instruction: the text is a line to the listener; keep pronouns/person; no filler.
- After every Live synthesis: output transcription vs text ⇒ OK / DEVIATED (person flip, "your"→"my", < 70 % words, many extra words, added filler) /
  UNKNOWN (no transcription). DEVIATED ⇒ logged, stricter instruction, never cached (background cache: one strict retry).

## 10. Waiting sounds — `WaitSpeech.decide` + `FillerRule.strip` (`Policy2329.kt`, 2.32.9; owner-approved)

| elapsed since the request | phone task (not a question) | question / chat |
|---|---|---|
| < 1.2 s | nothing | nothing |
| ≥ 1.2 s | one soft tone (orb animates) | one soft tone |
| ≥ 4 s | one «یه لحظه» (once per turn) | nothing more |

Blocked while Velora speaks, after the final answer started, in a call, or with spoken replies/narration off. No progress narration. `FillerRule.strip`
in `Speaker.speakImpl` (every spoken line) removes whole filler clauses («دارم فکر می‌کنم»، «بذار ببینم»، «صبر کن»، «یه لحظه»…), keeps content
(«فکر می‌کنم فردا بارون بیاد»); only WaitSpeech's own «یه لحظه» passes.

## 11. Confirmation answers — `ConfirmGate.decide` (`Policy2329.kt`, 2.32.9)

| evidence of the «آره/نه» clip | owner's verified task | other task | owner-only (guest) task |
|---|---|---|---|
| VERIFIED (even over Velora's sound) | accept | accept | accept (old rule) |
| clean, ≥ 80 frames, score < reject (clearly another voice) | ignore | ignore | ignore |
| score ≥ reject | accept (continuity) | ask again once | old strict rule |
| too short / no voiceprint / overlapped Velora's sound | ask again once («صدات واضح نبود؛ آره یا نه؟») | ask again once | ignore |

End line: «صدات رو مطمئن نشناختم؛ دکمه رو بزن.» when the voice was the reason, «جوابی نشنیدم؛ دکمه رو بزن.» only when nothing was captured.

## Additions to §1 and §5 (2.32.9)
- §1 `RepeatPlan.of`: own music over the command and the player is playing ⇒ pause + «آهنگ رو نگه داشتم؛ بگو.» (re-ask not used); empty transcript ⇒
  «نفهمیدم، دوباره بگو.» (re-ask not used); otherwise the voice re-ask. Adaptation also from ≥ 80-frame commands at ≥ accept + 0.10;
  `RuntimeVoiceHealth` suggests re-enrolment when the owner's real scores sit within 0.08 of accept. Thresholds never move.
- §5 `ActionReply.spoken`: a verified play_media/media_control result of the quick route is not spoken; other one-step results go through `QuickSpeech.fit`.

## 12. Listening over Velora's own playback — `OwnPlaybackListen.decide`, `WakeReopen.needed`, `VariantWake` (`Policy23210.kt`, 2.32.10)
Evidence: 2.32.9 log 22:14:13–22:15:15 (own-music echo after AEC as loud as normal speech ⇒ Vosk heard nothing; mic reopened on the same source).

| own player | detector (AEC output vs reference, over the song's own p90 baseline) | gain |
|---|---|---|
| not playing / other app | — | 1.0 (never ducks other apps) |
| playing, baseline not learned (~1.5 s) | — | 1.0 |
| playing | ≥ 4 of the last 6 blocks ≥ baseline + 6 dB | 0.18 (−15 dB) on the player **and** the AEC reference, at the index the speaker plays it |
| ducked < 4 s | not re-measured (AEC re-converging) | 0.18 |
| ducked ≥ 4 s, or the capture ended (watchdog 1.5 s) | — | 1.0 |

Wake mic is reopened only when the wanted source/effects really differ (`WakeReopen.needed`). Over own playback with live AEC, a 1–3-word
form within edit distance 2 of the name sharing its last two letters («لورا»، «ولی را») is a **weak** stage-1 hit (names < 4 letters never).
A weak variant hit always reaches the cloud name check: it is never strong (no bare fast path), the playback wake clip is never "other voice",
and the stage-2 shortcut «over music the check is skipped» does not apply (`VariantWake.musicRule`). After the cloud transcript:

| cloud transcript | result |
|---|---|
| contains the name | run |
| starts with a variant form followed by words | run the words after it (two recognisers heard a name form) |
| otherwise | normal stage-2 failure: ≤ 2 words ⇒ greeting + listen; longer ⇒ closed quietly |

## 13. SIM for a call — `SimRule.choose` (2.32.10)
Order: SIM named in this request («با سیم دو»، «از خط ایرانسلم»، «با همراهم»، «MTN») > last SIM used for this contact (only after the call
really started) > phone's default outgoing account > SIM remembered from Velora's question > single SIM > ask once «با کدوم سیم‌کارت؟».
The call goes out with `TelecomManager.placeCall` + `EXTRA_PHONE_ACCOUNT_HANDLE`. A dialer SIM chooser shown anyway is not a failure:
Velora taps the chosen SIM's option (carrier, else slot); never Cancel/Back. Unclear answer ⇒ «زنگ نزدم؛ بگو با سیم یک یا دو.»

## 14. Locked screen — `LockedPath.decide` (2.32.10)
| need | unlocked | locked |
|---|---|---|
| none / media | run | run |
| screen / sensitive | run | once «اول قفل گوشی رو باز کن.»; continue after unlock; still locked ⇒ «باشه؛ هر وقت قفل رو باز کردی دوباره بگو.» |

## 15. A task never ends silently; message slots first — `TaskEnd.decide`, `MessageSlots` (2.32.10)
- Task finished with no reply, no question and no user stop ⇒ one honest line (opened app / half-done / could not).
- Message request in a messenger with no recipient ⇒ «تو <app> به کی بفرستم؟»; no text ⇒ «به <name> چی بنویسم؟» — before the app opens;
  the answer completes the request; «نه/ولش کن» cancels. App names that are everyday words («بله») count only after «تو/توی/در/با».

## 16. Risk-tiered voice acceptance — `RiskTier.of`, `SensitiveBar`, `OwnerGate.forAction` (2.32.10)
Sensitive tools: place_call, smart_call, send_message, share_file, remember, forget, read_page, schedule/edit/cancel task, risky taps, opening
settings/messages/gallery/bank apps. **CAM++ engine only** (`SensitiveBar.applies`); Vosk keeps the 2.32.9 behaviour. Bar = owner's own clean
scores mean − 1 σ, clamped to [max(0.55, accept + 0.10), 0.65] (≥ 10 scores; else the floor).

| evidence | result |
|---|---|
| lock off / typed / low-risk tool | allow (low tier = normal turn acceptance) |
| max(this turn, best VERIFIED turn of this conversation ≤ 120 s) ≥ bar | allow |
| continuity: score of the mean vector of the previous verified clip of this conversation + this clip ≥ bar + 0.08 | allow |
| otherwise | one short «یه بار دیگه بگو.» (second utterance) |
| second: «نه/ولش کن» | cancelled |
| second: this turn ≥ accept, second ≥ accept, mean vector of both ≥ bar + 0.08 | allow |
| second: no vectors to combine | allow only if the second alone ≥ bar |
| anything else | not done (model told: voice not sure; unlock or type) |

Estimated (simulation, hypothesis — `evidence/sim-2.32.10-sensitive-tier.txt`): owner false reject 21 % single turn → 6.0 % after the
second utterance (4.4 % with continuity, asked again 1.8 %); similar voice 2.45 % (= single-turn level); unrelated voice 0.

## 17. Learning the owner's voice — `AdaptRule.decide` (2.32.10, CAM++ only)
Vectors only, never audio; enrolment anchors fixed; add only clean (no own playback/overlap), SNR ≥ 12 dB, ≥ 120 frames, verified continuity,
not a guest, score ≥ sensitive bar + 0.05 and agreeing with the anchors (≥ max(0.55, bar)); ≤ 6 per day; pool 12 (replace the weakest, else
the oldest); learned samples that disagree with the anchors are pruned. The voiceprint setting is written only when the pool really changed.
Vosk profiles keep the 2.32.9 `shouldAdapt`.

## 18. Tool outcome → spoken line — `ToolOutcome.of/finish` (`Policy23211.kt`, 2.32.11)
| tool result | spoken/finish |
|---|---|
| `VERIFIED …` | success; line = verified text up to the program's instructions |
| `REJECTED` | «باشه، انجامش ندادم.» |
| machine code (`SIM_UNANSWERED:`, `NOT_FOUND:` …), «خطا…», Persian negation inside | failed: the tool's own «به کاربر بگو «…»» line, else «انجام نشد.»; a model `finish(success=true)` is overridden unless its text is already an honest negation |
| anything else | success |

## 19. SIM answer — `SimAnswer.decide`
Old full phrase first (`SimPhrase`); then the number right after the last SIM noun (≤ 2 words); cancel words; a single number kind; a single carrier
name; otherwise Unclear ⇒ one short «سیم یک یا دو؟». «آره» alone is Unclear (no suggestion was offered).

## 20. Call / message confirmation — `CallConfirm.decide` (owner-approved 2026-12-21)
| contact match | voice ≥ sensitive bar (`voiceOkFor`) | SIM known | plan |
|---|---|---|---|
| EXACT / PICKED | yes | yes | call now (no question) |
| EXACT / PICKED | yes | no | one SIM question |
| FUZZY / NUMBER, or voice not ok | — | yes | one confirm («به سمانه؟» for a fuzzy contact) |
| FUZZY / NUMBER, or voice not ok | — | no | one combined question (confirm + SIM) |
`send_message` uses the same rule: EXACT/PICKED + `voiceOkFor("send_message")` ⇒ no «بفرستم؟», the text is shown on screen. Lock off ⇒ voice not ok (no voice was checked) ⇒ confirm stays. Guest ⇒ never direct.

## 21. Yes/no answers to any Velora question — `YesNoTurn.applies/lowRisk` → `ConfirmGate.decide`
A ≤ 3-word yes/no right after Velora asked anything is decided by §11 (`VoiceSecurityHub.confirmFromTurn`), not by the turn gate. Low-risk questions
(no call/message/share/delete/pay/install words) accept an UNSURE owner-session «آره»; sensitive ones ask «آره یا نه؟» once.

## 22. Clock words and corrections — `ClockWords`, `PhoneticName`
A bare leading number is a clock time only with a digit or a time qualifier («و نیم»، «صبح»، «شب» …). Sentence-initial «نه» followed by a non-time word
is a correction and is dropped. Contact names equal under Persian STT sound classes (س/ز/ص/ث/ذ/ض/ظ، ت/ط، ه/ح، ق/غ، ا/آ/ع، final ه) are a fuzzy candidate (§20 asks once).

## 23. One command clause — `CommandClause.of`
Several sentences in one turn (≥ 2 words before the last boundary): media commands are parsed from the last sentence only. «.» is a boundary only after a Persian letter.

## 24. Own-music duck hysteresis — `OwnPlaybackListen.decide` (`Policy23210.kt`)
Added rows before VOICE: released < 1500 ms ago ⇒ stay full (REARM); ERLE < 0 dB with voice hits ⇒ stay full (AEC_UNTRUSTED).

## 25. No thinking text — `WaitText`
Status text while waiting is empty (orb animation only); after 15 s «اینترنت کند است… N ثانیه». A source scan test forbids the old strings.

## 26. Wake confirmation — `WakeConfirm.decide/feedbackAtHit`
| stage-1 | cloud transcript has the name | result |
|---|---|---|
| strong (name in the final Vosk best guess) | — | beep/orb at the hit; greet or run |
| weak (partial, under playback, variant) | yes | greet or run (beep after confirmation) |
| weak | no / no transcript in 4.5 s | closed silently: no beep, orb, greeting |
| second-stage check switched off by the user | — | old behaviour |
The «over music the name is not needed» shortcut applies to strong hits only.

## 27. Identity — `Identity` (one block for every prompt and parser)
- Assistant name = the wake phrase **this user** configured (`prefs.wakePhrase`; blank ⇒ `WakeMatcher.DEFAULT_PHRASE`). No name is hard-coded anywhere in
  production code, prompts or fixed strings (test `noHardcodedExampleWakeNameInProductionCode`). The app brand `Identity.APP_NAME` also counts as self.
- Owner name = from this user's memory facts (`ContextGreeting.nameFrom`); unknown ⇒ asked once, saved with `remember`.
- The assistant's name in a sentence means the user is addressing it: removed from the command (`stripName`, single- and multi-word), never a call/message
  target (`isSelf` in `CallIntent` and `ActionExecutor`), never a song or third person.
- «اسمت چیه؟» / «اسم من چیه؟» answered locally (`Identity.question/answer`); smart-call disclosure and Live call prompt use the same name.


---
**2.32.12** — rules §28–§35 (`Policy23212.kt`, tests `Policy23212Test`). Evidence: `docs/specs/evidence/device-2.32.11-{full-diag,app-log}.txt` (line numbers below are from `device-2.32.11-full-diag.txt`).

## 28. One confirmation policy for every tool — `ConfirmPolicy.decide` (owner-approved 2026-12-21)
Every tool that used to ask («زنگ بزنم؟»، «بفرستم؟»، «بفرستمش؟») asks this one function: intent + target + parameters certain **and** voice ≥ the tool's
tier bar ⇒ run with no question. Anything uncertain or missing ⇒ **one** spoken combined question for exactly those gaps (`gaps`: TARGET, PARAMS, CHANNEL, VOICE).
- Calls (`CallConfirm.decide` maps onto it; only-SIM gap ⇒ the SIM question, never «زنگ بزنم؟»), SMS/WhatsApp (`CommActions.sendMessage`), smart call,
  share_file, and taps/typing in messenger apps (`ActionExecutor.confirm` with `MessageCertainty`: recipient + text from the user's own words in this task,
  the draft equals that text, the recipient's name is on the chat screen).
- Voice: `VoiceSecurityHub.voiceOkFor/voiceOkNow` = the §16 sensitive tier (`OwnerGate.forAction`) for this conversation; typed by the owner = yes.
- ~~Kept exceptions: PAYMENT, DELETE, INSTALL, SETTINGS_SECURITY always ask (`ALWAYS_ASK`)~~ — **removed in 2.32.13 (owner, 2026-12-21)**, see the 2.32.13 block below.
  A new number outside the contacts is not a certain target (one question). Owner lock off ⇒ no voice measured ⇒ one question (unchanged, pending decision).
- Prompts (`Tools.kt`) tell the model never to ask «بفرستم؟/زنگ بزنم؟» itself.
- Log: `[confirm] policy RUN|ASK_ONE risk=… gaps=…`, `[call] stage=plan …`, `[message] stage=plan …`.
- Evidence: lines 245–278 and 350–392 (Telegram «سلام، خوبی؟» to the named contact: three spoken confirmations, never sent).

## 29. Voice-only confirmation — `VoiceConfirm.decide` (owner, 2026-12-21)
No manual confirmation anywhere: the confirm chips on the floating card, the in-app bottom sheet (`confirmSheet`), the surfaced floating card and the
service's confirm notification to the activity are removed. The remaining §28 question is spoken and answered by voice (`listenYesNo`, ≤ `ATTEMPTS`);
no clear answer ⇒ not done, said at once; total wait ≤ `MAX_WAIT_MS` (30 s, was 90 s for a tap). Scheduled-task notification actions («زنگ بزن» after a
blocked scheduled call, «لغو کار») are not confirmations and stay.

## 30. Orb touch — `OrbTouch.decide` (owner-approved 2026-12-21)
In-app orb (the header logo that comes down when Velora is called): short tap ⇒ the orb goes back up as the logo, speech/task continue (`orbDocked`);
long press ≥ `LONG_MS` (550 ms) ⇒ orb dismissed and speech/task stopped, light haptic; palm (touchMajor > 120 dp or size > 0.45) and multi-touch ⇒ ignored.
A touch on the backdrop outside the orb no longer ends the conversation (it docked the orb only; the touch still reaches the control under it).
Tapping the header logo while docked brings the orb back. Voice «قطع کن» unchanged. Evidence: five `endVoiceSession(userStopped=true) … scrimTap` (lines 69, 149, 197, 204, 282).

## 31. A full command is never a «yes» — `AnswerKind.decide`
An answer to a yes/no question (continue offer, «درست شنیدم؟») that is itself a complete command (`ActionSafety.isAction`, `CallIntent`, `MessageSlots`)
is a new request unless it is the very action asked about. Evidence: lines 448/468–477 («به سمانه زنگ بزن» after «ادامه بدم؟» ⇒ «ادامه بده» ran, because «بزن» is a yes-word).

## 32. Voice evidence belongs to one conversation — `SessionEvidence.usable`
`VoiceSecurityHub.beginSession()` (every `startVoiceSession`) clears the session best score, session vectors and the sensitive-ALLOW memo. Evidence:
line 183 `place_call ALLOW (sensitive: 0.68 ≥ bar 0.65)` in a new conversation whose own turn scored 0.60 (line 170); 0.68 came from line 107 (previous conversation, ended at 149–150).

## 33. The asking model answers its own question — `ContinueModel.light`
A question asked by the quick route (or a light step) continues on the light model; the screen tools still escalate (`ModelRoute.staysLight`).
Evidence: line 126 (quick question) → 176/182 (answer went to the heavy task model, 6.2 s).

## 34. Contact from every transcript of the turn — `TurnNames.pick`
The executed transcript decides; if its name reaches no contact, the other transcripts of the same audio (final live transcript, plain re-transcription)
are tried; exactly one contact ⇒ used as **uncertain** (§28 one question «به سمانه؟»). A call whose two transcripts differ only in the name is not read back
(«درست شنیدم؟ «بچه ها یه دونه زنگ بزن»», line 57). Evidence: lines 105–126 (STT «بسام همونه» not found, live «به سمانه زنگ بزن» line 109).

## 35. Contact index once per change — `ContactCache.fresh`
Contacts read once per change (ContentObserver) or `TTL_MS`, prewarmed at session start; `ContactMatch.base`/`FaText.norm` no longer compile regexes per call.
`[call] resolve … read=…ms (cached) rank=…ms`. Evidence: place_call → resolve 2.7 s (lines 115→118) and 4.6 s (183→186) with 817 contacts; split between read and rank is a hypothesis until the new log line is seen.

### Unfinished task text — `PendingText.keep` (2.32.12)
A continued task («ادامه بده») that is interrupted again keeps the original unfinished task, not the words «ادامه بده» (lines 428 → 448/477).

### Diagnostics only (2.32.12)
- `LatencyMark`: the end of the user's command always starts the reply timer (`wake→first audio 15361ms`, line 63, included 4.96 s of the user's silence, line 39).
- `StageTiming.newSession`: no stale end-of-speech from the previous conversation (line 293: 10928 ms measured from line 264).
- Every conversation prewarms the STT connection (line 206–218: button session after 7 min idle ⇒ cold connection, 5.4 s STT for 1.1 s audio).


---
**2.32.13** — owner decisions 2026-12-21 + device log 2.32.12 (`evidence/device-2.32.12-app-log.txt`, 01:38–01:47). Code `Policy23212.kt` (§28 rewritten), `Policy23213.kt` (§36–§44), tests `Policy23213Test`.

## 28 (2.32.13 rewrite). One decision point, at most ONE question per action, identity-only for high risk — `ConfirmPolicy.decide/ask`
| input | decision | the one question |
|---|---|---|
| risk NONE (and not a card-transfer step) | RUN | — |
| the user already said yes to a question about this action in this task (`answeredOnce`, `ConfirmScope.markAnswered`) | RUN — never a second question | — |
| card-transfer step (`transfer`) | §36 | name check |
| target + params + channel certain **and** voice ≥ the tool's tier bar | RUN | — |
| anything uncertain, risk PAYMENT / DELETE / INSTALL / SETTINGS_SECURITY | ASK_ONE | IDENTITY only: «[X]، همینه؟» (X = what was found); a yes ⇒ done at once (no «حذفش کنم؟») |
| anything uncertain, other risks | ASK_ONE | the combined question for exactly the gaps (as 2.32.12) |
- `ALWAYS_ASK` removed: high-risk actions follow the general rule; voice tiers unchanged (`RiskTier`, `SensitiveBar`).
- High-risk target certainty on screen (`RiskTarget.certain`): every object word of the user's own request (verbs/fillers dropped) is on the screen.
- A yes is remembered per task and risk (`ConfirmScope.answered`); calls excluded (every call = one dial, `leftoverUses(CALL)=0`). A yes to the model's own `ask_user`
  (`approveFromQuestion`) counts too. Prompts (`Tools.kt`): at most one question, identity-only for high risk, nothing before the bank's name screen.

## 36. Card-to-card — one spoken name check — `CardTransfer.decide` (owner, 2026-12-21)
In a money-transfer task (`CardTransfer.isTask`: «کارت به کارت»، «انتقال وجه»، «واریز»، «پول بریز…») — or any PAYMENT tap while a holder name is on screen — every tap/tap_xy/swipe/submit is checked:
| holder name on this screen | name seen earlier in the task | tap label | full 16-digit card on screen | decision |
|---|---|---|---|---|
| — | — | back / edit / cancel | — | RUN |
| yes | — | anything else | — | NAME_CHECK |
| no | yes | final (انتقال/پرداخت/واریز, or PAYMENT detected) | — | NAME_CHECK |
| no | no | final | yes | REFUSE — not pressed; `NO_HOLDER_NAME` ⇒ «اسم صاحب کارت مقصد رو روی صفحه ندیدم؛ کارت به کارت نکردم.» |
| otherwise (menu tile, form «ادامه/استعلام/تایید») | | | | RUN (no question before the name screen) |
NAME_CHECK = the only question: «[اسم]، همینه؟ برای ایشون کارت به کارت کنم؟», voice only (§29), ≤ 30 s. Clear yes ⇒ the button is pressed and the remaining buttons of
the same transfer run without a question (§28 answeredOnce). No ⇒ «باشه، کارت به کارت نکردم.»; unclear/30 s ⇒ «جوابت رو نشنیدم؛ کارت به کارت نکردم.».
Holder name: `CardTransfer.holderName` (labels «نام دارنده کارت»/«صاحب کارت مقصد»/«گیرنده:»/«به نام …»/«Card holder:», name inline or in the next label).
Exists in code before 2.32.13: **no dedicated card-to-card tool** — transfers run through the generic screen agent (tap/type in the bank app) and `SafetyGuard` PAYMENT
words; this rule is therefore implemented at the single tap decision point (`ActionExecutor.confirm`) for every money transfer done on screen.
Known limit (hypothesis): an app whose final button is only «تایید» and that never shows the holder name would not be stopped by REFUSE (only «انتقال/پرداخت/واریز» are final words).

## 37. Yes/no answer — same-conversation owner evidence — `ConfirmEvidence.sessionVerified`
For `ConfirmGate`, «the task was started by a verified owner turn» is also true when this conversation (cleared by §32 `beginSession`) has a VERIFIED owner turn within
120 s or a sensitive-tier ALLOW (`VoiceSecurityHub.sessionOwnerEvidence`). Guest ⇒ false. The answer itself is still judged by `ConfirmGate` (clearly other ⇒ IGNORE,
below reject with too few frames ⇒ ASK_AGAIN). Evidence: 2.32.11 diag line 354 (ALLOW 0.73) → 365 (ASK_AGAIN at 0.42 ≥ reject 0.33).

## 38. Contact not found — local question — `MissingContact`
Local call path, NOT_FOUND ⇒ ««X» رو توی مخاطب‌ها پیدا نکردم؛ به چه اسمی سیو شده؟» without a model call; next turn: a name/number (fillers removed) ⇒ the same call with that name;
«نه/ولش کن» ⇒ «باشه، زنگ نزدم.»; another command ⇒ normal turn. Not found again ⇒ the model gets the result (no local loop). Evidence: 2.32.11 diag 118–126 (1.2 s model call).

## 39. Vosk n-best — third source for the contact name — `VoskNbest.texts`, `TurnNames.pick(…, vosk)`
Wake turn only (the wake recognizer has 7 alternatives per segment). Used only when the executed and the live/plain transcripts name no contact; one contact (or the only strong one)
⇒ used as uncertain ⇒ §28 one question. Different contacts ⇒ none.

## 40. One-time orb hint — `OrbHint`
First short tap on the orb (DOCK) ⇒ «لمس طولانی یعنی توقف.» once ever (`Prefs.orbHintSaid`), spoken between two turns (never before the first command, never over waiting user audio).

## 41. An answer is read from every transcript of that answer — `OneAnswer.pick`
SIM answer: the executed (cloud) transcript decides if clear; else exactly one clear answer among on-device and offline Vosk readings of the same audio ⇒ used; different ⇒ ask again
(«سیم یک یا دو؟», unchanged). Evidence: 2.32.12 app log lines 31 (17-char SIM question) → 39 (9-char answer) → 40 (15-char «سیمِ یِک یا دو؟») → 47 slot2 (character counts match `SimRule`/`SimAnswer` strings).

## 42. A call command is routed before the second transcription — `CallVerify`
«Uncertain phrase» + call command + clean audio ⇒ the plain re-transcription runs in parallel; the call rule waits ≤ 4 s for it while resolving the contact. Plain is not a call ⇒ contact uncertain
(one §28 question); plain is a call or did not arrive ⇒ unchanged. Contaminated audio or other commands ⇒ blocking as before. Evidence (hypothesis): 2.32.12 app log 28→29 (2 s gap).

## 43. Warm hedge connection — `HedgePool`
The second STT request keeps its own pool (independent of a dead main connection) but it lives 5 min (was 30 s) and both pools are prewarmed at every turn capture (throttled 20 s).
Evidence (hypothesis by timing): 2.32.12 app log 81–82 (hedge 31 s after the session prewarm at 60–62, second request 3.9 s) vs 4–5 (1.2 s) and 152–153 (1.7 s).

## 44. Target of a high-risk action — `RiskTarget`
Certain = all object words of the request on screen; the identity question names `RiskTarget.name(description, label)`.

### Also in 2.32.13
- `VerbatimCheck`: a heard word that is two expected words joined («چهکاری») or the reverse is not «not read» (2.32.12 app log line 95).
- `ConfirmGate.GIVE_UP_*` no longer says «دکمه رو بزن» (there are no buttons since §29).
- «ادامه بدم؟» offer and the orb hint are prerendered with the greetings (`prefetchGreetings`; 2.32.11 diag line 451: 2.3 s to first audio).

---

# 2.32.14 (vc104) — §45–§61

Source: first device test of 2.32.13 (SM-A266B, 2026-12-21 11:29–11:32) and owner requests (11:33–11:46). Pure decision functions in `Policy23214.kt`
(table tests `Policy23214Test`, 12 tests). Evidence: `docs/specs/evidence/device-2.32.13-full-diag.txt` ("diag N"), `device-2.32.13-app-log.txt`.
Details, proven vs hypothesis and phone test: `docs/specs/device-2.32.13-fixes.md`.

## 45. A tool's honest-failure guard applies only when the turn asked for that tool — `ClaimScope.applies`
`ClaimGuard` («model claimed a call/schedule without a tool result») runs only when the user's own request asked for a call (CALL) or a call/time/reminder (SCHEDULE).
A capability question («چیکار می‌تونی انجام بدی؟») keeps the model's real answer. Evidence: diag 66–79 (answer replaced by «زمان‌بندی نشد…»).

## 46. A tap during a conversation never ends it — `ScreenTap.backdrop`, `ScreenTap.shortcut`
Orb in the centre: a short tap on the backdrop only docks the orb and is consumed (never reaches the control under it). A shortcut button while a task runs or
Velora speaks only docks the orb. Stop = long press or «قطع کن» only. Evidence: diag 105–110 (backdrop tap reached the «زنگ» shortcut → `endVoiceSession(userStopped)` + new question).

## 47. A pending shortcut question never swallows a different full command — `ShortcutAnswer.decide`
An answer that is itself a full command of another kind (message/alarm/call/music) is a new request; the stale shortcut question is dropped. Evidence: diag 192
(«به سمانه پیام بده» became the ALARM shortcut answer).

## 48. The answer to «به X چی بنویسم؟» is the message body — `MessageBody.bind`
Message request without a body ⇒ local question «به X چی بنویسم؟» before opening any app (no model call). The next answer (or the answer to the same question asked
by the model via `ask_user`) becomes «[تو app] به X پیام بده که <answer>» and runs as a new complete task (§28: certain contact + voice ⇒ no «بفرستم؟»).
Cancel words or another full command ⇒ rule not applied. Evidence: diag 188–275 (body asked twice, message never sent).

## 49. Model chain under 5xx: stagger, cap, honest line — `ModelRace`
Task step only (`GeminiClient.race`): next model starts if the current one has not answered within 4 s (immediately when all earlier failed), first good answer wins,
the rest are cancelled; whole step ≤ 15 s; a 5xx-cooling model is tried only when no fresh model is running. All failed ⇒ «الان سرور جواب نمی‌ده؛ چند دقیقه دیگه
دوباره بگو.» (no technical error text). Evidence: diag 203–281 (three 503s, turn→first audio 32.7 s).

## 50. One spoken-text form for every TTS path — `SpokenText.normalize`
Live, phone TTS and prerendered lines: no harakat (tanvin «اً» ⇒ «ن», «ۀ» ⇒ «ه‌ی»), no quotes/brackets, «؛ … : – —» ⇒ «،». Cache names bumped (`ack14_`, `v14_`) so
audio rendered from marked text is never replayed. Owner report 11:33 («نشانه‌ها رو می‌خونه»); diag 304 (expected text carried diacritics).

## 51. A Live sentence is complete when its generation completed — `LiveEnd`
After `generationComplete` wait ≤ 1.5 s for `turnComplete`; complete = audio + no error + (turnComplete or generationComplete). A transcript without
`turnComplete` is UNKNOWN for the verbatim check, not DEVIATED. Prerendered line incomplete ⇒ one retry, else spoken live. Evidence: diag 302–306 (152 162 bytes =
3.2 s, «only 50%», «not cached»). Cause = hypothesis from code.

## 52. Waking fast — `PcmTrim.trim`, `WakeEarly.prewarm`
Every cached line is trimmed of leading/trailing silence (−45 dBFS, keep 40 ms lead / 150 ms tail) before saving and before playing (old files too).
A stable Vosk partial (2 checks) ending with the wake name only prewarms connections — no beep/orb/greeting; the final result + stage 2 still decide.
Evidence: diag 22, 30–31 («جانم؟» 2.3 s vs another cached line 1.2 s at diag 51), 33 (hit→listening 3051 ms).

## 53. Orb gallery: one circle size — `skills/tools/orb_normalize` (assets)
All 20 orb images re-cropped so the visible circle is 0.76 of the image side and centred (measured on the 2.32.13 assets, `measure.json`, before/after sheets).
Owner request (item 17).

## 54. Orb position follows the owner's speech — `OrbPlace.next`, `OrbPlace.event`
Wake / speech onset / tap on the header emblem ⇒ centre; end of the owner's speech (capture ended → «thinking»), short tap, idle ⇒ header. Velora speaking or
listening keeps the current place. Owner request 11:33. «Silent» = end of capture is an interpretation (hypothesis).

## 55. One place owns the status text of each state — `StatusText`
Orb in the centre ⇒ status under the orb; docked ⇒ the header status line. The second line under the orb is only the user's heard words or Velora's question (ends
with «؟»), never a second status. Thinking has no text (§25). Owner report 11:36 («دارم گوش می‌دم» + «گوش می‌دم»).

## 56. A new chat keeps memory; earlier chats stay readable — `ChatArchive`
«گفت‌وگوی جدید» = new visible thread. Old thread archived (≤ 20 threads × 80 messages, text only), turn history/summary/style/facts kept; only the recent turns sent
as real messages and the coreference context start fresh (`MemoryStore.startThread`). A past-reference request («یادته…») searches the archive (note ≤ 700 chars).
Owner request 11:37.

## 57. Home and chat headers (owner UI, 11:35/11:38) — `VeloraSpec.RECTS`, `VeloraChat`
Home: «ولورا» text removed; settings at the absolute LEFT, chat at the absolute RIGHT, both on the emblem's centre line (y 41–151, 24 px from each edge).
Chat header: gear removed (settings and personalisation via ≡). Symmetry (owner-approved irregularity fixes, 11:46): right subtitle rule mirrors the left
(148 px each); the four shortcuts have equal 50 px outer margins.

## 58. Short app log: truncated turn text (setting, off by default) — `TurnLog.line`
Settings › info «متن نوبت‌ها در گزارش»: each user/Velora turn ≤ 40 chars in the short log. Approved proposal (2) of 2.32.13.

## 59. Card holder name on screen during the name question — `Overlay.showQuestion`, `ActionExecutor.confirm(onScreen)`
While the §36 name question is spoken, the overlay card shows the same text (display only, no buttons; answer by voice, §29). Approved proposal (3) of 2.32.13.

## 60. Card-holder labels of common Iranian bank apps — `BankLabels.after`
One label table (generic + Mellat/Bale, Melli/BAM, Saman, Ap, 780) used by `CardTransfer.holderName`; «نام / به نام» right after a label is part of the label.
Bank-specific labels are a hypothesis until seen on the owner's phone. Approved proposal (4).

## 61. A parallel plain transcript for every short command — `ShortVerify`
Action or call command of ≤ 6 words (or an uncertain phrase) on clean audio ⇒ the context-free second transcription runs in parallel; it is checked (≤ 4 s) before
the first real action (local fast intent, first non-`say` tool call, local media). Mismatch (`ShortVerify.agree` false and `ActionSafety.afterVerify` = Confirm) ⇒
one question, nothing executed. Contaminated audio ⇒ blocking as before. Approved proposal (5).

---

# 2.32.15 (vc105) — §62–§76

Source: first device test of 2.32.14 (SM-A266B, 2026-12-21 12:32–12:43) and owner decisions (12:39–12:45). Pure decision functions in `Policy23215.kt`
(table tests `Policy23215Test`, 16 tests; Robolectric `OrbPickerLayoutTest`, 3 tests). Evidence: `docs/specs/evidence/device-2.32.14-full-diag.txt` ("diag N"),
`device-2.32.14-app-log.txt`, `device-2.32.14-app-log-2.txt`, `orb-picker-2.32.14.jpg`. Details, proven vs hypothesis and phone test: `docs/specs/device-2.32.14-fixes.md`.

## 62. Every TTS text is sanitized at the engine's own door — `SpokenSink`
`LiveTts.speak` and the phone TTS call `SpokenText.normalize` themselves (idempotent), so no caller can bypass §50. Logs print the spoken form
(`Overlay` question, prerender lines). The model prompt no longer asks for harakat (the removed «اعراب‌گذاری کامل» path, §73). Evidence: diag 26 (text sent to
Live was already clean; the marked text at diag 28/46/55/179 was the raw source printed in the log).

## 63. A Live transcript that is a prefix of the line, with audio long enough for the whole line, is not «not read» — `TranscriptLag.isLag`
`VerbatimCheck.check(expected, heard, audioMs)`: coverage < 70 % but the heard letters are an exact prefix of the expected letters and
55 ms × letters ≤ audio ≤ 230 ms × letters ⇒ UNKNOWN (cached / not retried). Another sentence (diag 26) or a stale one (diag 362) stays DEVIATED. Evidence: diag 43–60, 143.

## 64. One Live connection speaks one line — `LiveReuse`
A used connection is never kept as the spare (the Live session keeps turn history; diag 357–362 it spoke the previous line again). A fresh prewarmed
connection (uses = 0) is the only spare.

## 65. The parallel plain transcript of a call command — `CallVerify2.decide`
Plain = same command with near spelling (`ShortVerify.agree`) ⇒ KEEP (contact rule decides; diag 171 «سامانه/سمانه» no longer forces «به سمانه؟»).
Plain is not a call and agrees with the live transcript (and the primary does not) ⇒ USE_PLAIN: that sentence runs instead of a call (diag 303–324).
Otherwise not a call ⇒ UNCERTAIN (one question).

## 66. One spoken question, then silent listening ≤ 30 s — `ConfirmListen`
After the only question nothing else is spoken (no «صدات واضح نبود؛ آره یا نه؟», no «آره یا نه؟»); up to 4 captures within 30 s from the start of
listening; then the honest «no/unclear» ending. Evidence: diag 195–229.

## 67. The send tap uses the text Velora prepared — `SendDraft.text`
Field readable ⇒ its text; unreadable ⇒ the text `send_message` prepared in the same app; the button label is never the message. The prepared text's
approval therefore matches and no «پیامِ «ارسال پیامک» رو بفرستم؟» is asked (diag 434–495).

## 68. Prerendered lines: no endless retries — `PrerenderBudget`
A line not cached in 2 rounds is not rebuilt for 6 h in this app run (spoken live). Cache file names unchanged in 2.32.15 ⇒ no rebuild after install.

## 69. One line per turn with every stage — `TurnStages.line`
`turn stages: wake→listen · speech · end→stt · model (n steps) · end→first audio` after the first audio of each turn (approved proposal 2).

## 70. Models down: the last clause may still be local — `ModelDown.rerun`
Simple commands already run locally before any model. If all models fail with 5xx on step 1 and the last clause (`CommandClause`) is a local
command, that clause runs locally once (approved proposal 3).

## 71. Low-tier command on a short unsure voice runs — `ShortVoiceLow` (owner 12:44)
Timer/alarm + UNSURE/SHORT voice (no reject score) ⇒ run, no repeat; REJECTED ⇒ repeat as before. Low tier only.

## 72. No «ادامه بدم؟» after a deliberate stop — `ContinueOffer` (owner 12:44)
Long-press stop (floating orb or in-app orb) drops the pending task; other interruptions keep the offer.

## 73. «اعراب‌گذاری کامل» removed — `RemovedPrefs` (owner 12:44)
Setting item gone (56 items), `Prefs.diacritics` = false and the old key is deleted on first read.

## 74. Shortcut tap while Velora only listens docks the orb — `ShortcutWhileListening` (owner 12:44)

## 75. «گوی ولورا» picker — `OrbPickerSpec`, `OrbPicker`, `OrbArt.CIRCLE_FRAC` (owner UI request 12:40–12:45)
Full-height sheet with its own header (preview no longer under the dialog title), preview 150 dp with a soft halo, 4-column grid with equal cells (no
horizontal rows, no cut), one thumbnail size (art drawn so its visible circle = 56 dp using `OrbArt.CIRCLE_FRAC` / `EMBLEM_CIRCLE_FRAC`), selection = true
circle concentric with the orb/swatch (square frame = inner + 2 × (gap 4 + stroke 2) dp) + halo, check badge, 6 % scale animation 220 ms; swatches the
same. `skills/tools/orb_normalize/norm.py` reads `OrbArt.CIRCLE_FRAC` (approved proposal 1). Robolectric `OrbPickerLayoutTest` checks circles,
concentricity, equal cells, one start edge, preview below header, and the home header/shortcut symmetry (approved proposal 5). CI renders
`orb_picker_before.png` / `orb_picker_after.png` / `orb_picker_after_bottom.png`.

## 76. Hearing — `CaptureHold`, `Hangover`, `ShortCapture`, `NsChoice` (owner 12:44 «توی شنیدن صدا ضعیفه»)
After onset, «still speaking» uses noise × 1.6 (≥ 100) instead of the onset threshold (noise × 2.6); speech < 1 s ends only after 1 s of silence;
a turn capture with < 300 ms voiced listens 1.5 s more and joins the new speech; platform NS only when the previous turn's noise floor ≥ 120 rms
(quiet room ⇒ NS off). Voice security unchanged (same audio, same gate). Evidence: diag 343–351, 367–376; app-log-2 lines 19, 98.

# 2.32.16 (vc106) — §77–§89

Source: phone test of 2.32.15 (SM-A266B, 2026-12-21 13:10–13:38) — `docs/specs/evidence/device-2.32.15-full-diag.txt` ("diag N"),
`device-2.32.15-app-log.txt` ("line N") — and owner requests 13:45–13:48. Pure decisions in `Policy23216.kt` (`Policy23216Test`) and `ChatHistory.kt`
(`ChatHistoryTest`). Details, proven vs hypothesis and phone test: `docs/specs/device-2.32.15-fixes.md`; task list `docs/HANDOFF-2.32.16.md`.

## 77. The §76 lowered hold only in a quiet room and only near real speech — `HoldBridge`
Hold-level frames (noise × 1.6) count as «still speaking» only when the noise floor ≤ 200 rms and within 600 ms of the last onset-level frame.
Evidence: diag 68 (noise 1000), 84 (noise 233) kept captures open 7.7 / 8.2 s.

## 78. voicedMs = onset-level frames; the voice-check log prints the speech frames it saw — `VoicedCount`
The speaker check itself is unchanged (SpeechSpan, thresholds, MIN_FRAMES). Evidence: diag 70/72 «voiced=6900ms» vs «frames=0».

## 79. Name again mid-conversation → «جانم؟»/«بله؟» only — `MidName` (diag 61)
## 80. Greeting timing for that case from the turn's end of speech — `GreetTiming` (diag 62)
## 81. A listening window Velora opened (greeting / repeat) that hears nothing → «چیزی نشنیدم.»; a session that ends without a reply or cancelled is written to the short app log — `NothingHeard`
## 82. Wake feedback label says when the beep waited for the owner voice check — `FeedbackLabel` (diag 30–32)
## 83. Sustained background audio is not the owner speaking — `BackgroundAudio`, `BackgroundLine`
After onset, a 3 s window with ≥ 80 % of frames above floor × 1.6 and level depth p90/p10 < 3 ⇒ capture ends, no STT, no voice check, no REPEAT;
«صدای پس‌زمینه زیاده؛ نزدیک‌تر بگو.» once per conversation and listen again; the second time the conversation closes (logged). Evidence: diag 65–97 (song lyrics).
## 84. STT vocabulary warmed at capture start when the 5-min cache is stale — `VocabWarm` (diag 355–361: STT started 3.5 s after capture end)
## 85. Chat history like ChatGPT — `ChatThreads`, `ChatStore.history/openThread/renameThread/deleteThread`, `ChatHistoryActivity` (owner 13:45)
New chat = empty thread; previous chats in the ≡ drawer row «گفت‌وگوهای قبلی» (newest first, auto title = first user line ≤ 40 chars, date);
tap = open and continue (current chat archived first); long-press = rename / delete (one confirmation). Local, text only, ≤ 100 chats × 200 messages (§89). Recall (ChatArchive.search) spans all.
## 86. Search like Telegram — `FaSearch`, `RecentSearches` (owner 13:47–13:48)
⌕ in the history header → full bar (back, ×); instant results «گفت‌وگوها» then «پیام‌ها» with sender, date and highlighted snippet; Persian normalization
(ی/ي، ک/ك، space = ZWNJ = none، اعراب، tatweel، آ/أ/إ، Persian/Arabic digits) with offsets mapped back for highlighting; a message hit opens the chat with an in-chat bar
(↑ ↓, «۳ از ۱۲», ×) and the match highlighted in the bubble; 10 recent searches, clearable.
## 87. One «دوباره بگو» per conversation — `RepeatOnce` (diag 59–96)
The owner-lock REPEAT («صدات رو…، دوباره بگو») is said at most once per conversation; after it every unsure turn is IGNORE (GreetFlow keeps listening up to its
limit, then closes). Root cause: `repeatAsked` was cleared after every gate decision, so REPEAT → IGNORE → REPEAT looped (diag 74 → 88). Security unchanged:
an unsure turn never runs. Test `Policy23216Test.repeatOncePerConversation`.
## 88. A chat reopened from history continues with its own context — `ReopenedContext`, `ChatStore.reopened()`
While the visible chat was opened from history (until «گفت‌وگوی جدید»), the model's recent turns are that chat's last pairs with no age limit
(before: memory turns since the reopen, or the last 20 min with memory off ⇒ no context). Long-term memory/archive recall is shared by all chats as before.
## 89. History bounds and dates — `ChatArchive`, `ChatThreads.dateLabel`
≤ 100 chats × 200 messages (the current chat has the same cap); a chat's date = its last message (reopening and leaving without a message keeps its
place); date label: today → time, yesterday (day difference on the local calendar, safe across the new year), this Persian year → «۱۰ آذر», older → «۱۰ آذر ۱۴۰۴».


# 2.32.17 (vc107) — §90–§97

Source: owner's phone log of 2.32.16 (2026-12-21 14:44–14:47 Tehran) — `docs/specs/evidence/device-2.32.16-log.txt` ("line N"; short app log, no transcripts)
and owner request 14:50 (settings version text overlaps). Pure decisions in `Policy23217.kt` (`Policy23217Test`), settings footer `SettingsFooterTest`.
Details, proven vs hypothesis and phone test: `docs/specs/device-2.32.16-fixes.md`; task list `docs/HANDOFF-2.32.17.md`.

## 90. Background audio closes a capture only after a voice check says «not the owner» — `BackgroundClose` (line 33, 45)
§83's level test (≥ 80 % loud, p90/p10 < 3 in 3 s) now only *suggests* background. The capture keeps recording while a CAM++ check of the whole 3 s window
(`SherpaSpeaker.embedWhole`, no SpeechSpan frame picking — music has no "speech frames") runs on its own thread (≤ 1.5 s). Score < reject (and window ≥ 2 s)
⇒ close (§83 line, no STT/voice check/REPEAT); score ≥ reject ⇒ keep listening and do not check again in this capture; no result (lock off, Vosk engine,
model missing, timeout) ⇒ keep listening (never close on a guess). Security unchanged: the turn still goes through `OwnerGate`.

## 91. A capture that overlapped Velora's own speech is scored only after it — `TtsOverlap`, `ClipAudit.forTurn(ownSpeechUntilMs)` (line 14–20)
During a duplex capture, the intervals in which `speaker.isSpeaking` was true are sampled (20 ms); the part of the clip up to the end of the last one
(+ `ClipAudit.MARGIN_MS`) is excluded from the voice check. Too little left (< 80 clean frames) ⇒ contaminated (never "other voice"; `ConfirmGate` ⇒ ASK_AGAIN).
Not `ownPlaybackOnly` (that whole-clip exception is only for Velora's own music).

## 92. An ignored answer never ends the conversation silently — `AnswerIgnored` (line 20–21)
A yes/no answer that `ConfirmGate` did not accept (IGNORE, or a second ASK_AGAIN): first time ⇒ the question stays open and Velora listens again
(window ends with §81 «چیزی نشنیدم.» / «منتظر جوابتم.»); second time ⇒ «صدات رو مطمئن نشناختم؛ انجامش ندادم.» and close. Nothing runs either way.

## 93. Persian play requests — `TurnIntent` (play vocabulary) (line 16)
Play verbs with prefix only (ب/می + ذار/زار/خون + person/object suffix: بذارین، میذاری، بزارش، بخونه) so «خونه»/«ذاری» alone are not verbs; «می ذاری» (space
instead of ZWNJ) is joined; پلی‌کن/پخش‌کن without a space; گوش بدم / بشنوم / اجرا + a media noun. Media nouns add مداحی، نوحه، روضه، سرود، تلاوت، قرآن،
آلبوم، پلی‌لیست with suffixes (ها، های، رو، و، ی…; «ترکی» is not «ترک»). Negation (§4 CancelRule, `negImp`) is unchanged and still runs first.

## 94. The quick model is hedged early on a different model — `QuickHedge` (line 10–15)
Quick path: primary model, then — if no answer by p75(primary) + 200 ms clamped to 1.2–2.0 s, or at once if the primary fails early — the next model of
the quick chain that is not cooling, in parallel; first good answer wins, the other is cancelled; then the rest of the chain in order. No other model ⇒
the old same-model hedge (separate client). Step cap `ModelRace.STEP_CAP_MS`.

## 95. The live transcript is the turn's text when it is final and safe — `LiveFirst` (line 18, 43, 59, 67)
**2.32.19: superseded by §100** — the live text no longer cancels the cloud STT; `LiveFirst.decide` is kept only as the safety limits §100 applies to a fallback text.
For non-wake turns (no on-device STT running), cloud STT and the live transcript's final result race. A final live text wins and cancels the cloud call
unless: wake-name check turn, contaminated audio (barge-in, own playback, other app, media follow-up), Latin letters, or a command that needs exact
names/numbers (call, message, messengers, card/payment, delete, install, lock/password, any digit). A name-only live text is used (nothing runs). If the
cloud call fails first, a final safe live text is used instead of «نشنیدم». §7 `FinalTranscript` still runs on the chosen text.

## 96. One capture profile for every turn — `CaptureProfile`, `StreamGain` (line 30 vs 3/41/57/65/77)
Turn captures on VOICE_RECOGNITION/MIC: platform AEC on, NS off, AGC off (same as the wake loop); §76 `NsChoice` is no longer used. VOICE_COMMUNICATION keeps
its own processing. Loudness: `SoftAgc` before STT (unchanged) and `StreamGain` (−20 dBFS target, ≤ +18 dB, slow attack/release, soft limiter) only on the
copy fed to the live transcriber. The audio used for the voice check is never changed.

## 97. The settings footer (version line) never overlaps content — `FooterPlace` (owner 14:50)
Settings home, section pages and the ≡ drawer draw the footer at its fixed bottom spot unless the content reaches it; then the footer goes after the content
(gap 22 dp to its centre, drawer 30 dp + hairline) and the page scrolls. Search results reserve a line for «و N مورد دیگر». Pages that fit (the approved
411×914 renders) keep the same spot.

## 98. The personalization page is rebuilt only outside touch/measure/layout — `PersonalizePage.requestRebuild` (run 50823868427 / 50834188818)
Every rebuild after construction (slider/tile/accent `update`, width change in `onMeasure`, inset change) goes through `requestRebuild`: one rebuild on
the next main-looper tick, several requests = one rebuild. Cause: the «تیرگی شیشه‌ی حباب‌ها» slider called `rebuild()` (→ `removeAllViews`) from inside
its own touch dispatch; the next measure pass hit a null child → `NullPointerException` in `FrameLayout.onMeasure` (emulator API 30 and 34, both runs).
Looks identical (same views, same numbers). Test: `PersonalizeRebuildTest` (real DOWN/UP on the slider at 3 positions + a tile, then measure/layout).

## 99. A turn cut off by the service going away is never silent — `ServiceLoss` (run 50834188818 API 30)
`AgentService` hosts every turn; when it is destroyed (accessibility unbound by the system, the user, or a test's UiAutomation) its scope is cancelled.
Before: no reply, no error, no log (150 s of nothing after «fallback: starting …»). Now: if a turn is running and has not replied/asked yet ⇒ one honest
chat line «کار نیمه‌کاره ماند، چون «کنترل صفحه» قطع شد. دوباره بفرست.» (logged as `[turn] reply … (success=false)`; not spoken — the speaker is going away).
Otherwise nothing. Test: `Policy23218Test`.


# 2.32.19 (vc109) — §100

Source: emulator run 50882550865 API 30 (eos check) and the owner's decision 2026-12-22: correctness before speed («تأخیر مهم نیست»).
Pure decision in `Policy23219.kt` (`Policy23219Test`, table).

## 100. The cloud transcript is the turn's text; live/on-device text is only a fallback — `CloudWins` (replaces §95's cancel)
The cloud STT is never cancelled because another text arrived first (live transcript of §95, on-device recogniser). When it succeeds its text is the
turn's text, also when it differs from the live text (logged «live «…» ≠ cloud «…» → cloud wins (§100)»), also when it is empty («nothing heard»).
Only when the cloud STT **fails**: the final live text, else the on-device text, is used if it passes §95's limits (final, not the wake-name check
turn, audio not contaminated, no Latin letters, nothing that needs exact names/numbers) **and** has ≥ 3 words after the name is removed
(`CloudWins.MIN_WORDS`; «ساعت چنده؟» is 2 words, the wrong live text was «تا چندی»); a name-only live text is still «بله؟» (nothing runs);
on-device text also needs `SttPolicy.acceptOnDevice`. Otherwise no text ⇒ the existing STT-error path (honest, §18). Cost: every turn waits for
the cloud STT (≈ 1.5–5 s); accepted by the owner. §7 `FinalTranscript` and the Latin-alternative of 2.25.1 run as before.

## 101–102 (2.32.19, vc109) — see `Policy23219.kt`
§101 `BackgroundRecheck`: an unsure background voice check (between reject and accept) is measured again (up to 5×), never taken as «owner».
§102 `SttSecondOpinion`: a cloud transcript that no independent text of the same audio agrees with (similarity < 0.8) gets a second transcription
on another model; two agree ⇒ that text; three different texts ⇒ «مطمئن نشدم؛ دوباره بگو» (nothing runs).


# 2.32.20 (vc110) — §103–§104

Source: emulator runs 50910691295 and 50911991676, **API 30** (Intel HDA sound card, injected audio intact: `hal_late_inserts=0`), so these are
app errors, not emulator damage. Pure logic in `Policy23220.kt` (`Policy23220Test`, tables).

## 103. The script rule runs before the second opinion — `SttScriptFirst` (an order, one decision point)
Run 50910691295 (wake): Vosk «ساعت چنده» (right), cloud «Velora, touch and go» (Persian heard as English). §102 ran first, the second model wrote
«ولورا، صبح‌بخیر.», «three different texts» ⇒ the command was lost; the 2.25.1 script rule never got its turn. Now the cloud text first goes through
`SttScript.choose` (stray non-brand Latin ⇒ the Persian alternative: Vosk of the wake turn / on-device; otherwise one stricter re-ask), and §102
judges the **result**. In `AgentService` the script block moved in front of the §102 block; nothing else changed.

## 104. «Words after the name» use the wake spotter's locator — `WakeMatcher.lastNameEnd`
Run 50911991676 (wake): Vosk «و لورا تا چنده» (the name split into two tokens), cloud «Velora». Stage 1 joins 1–4 tokens and found the name;
`NameOnly.voskTailWords` matched one token at a time ⇒ «vosk after name: «»» ⇒ GREET ⇒ the command was dropped. There is now ONE locator for
where the name ends (`WakeMatcher.lastNameEnd`, joined tokens exactly like stage 1); `WakeMatcher.textAfterWake` and `NameOnly.voskTailWords`
both use it (the old per-token match is kept as a floor). With the tail found, the existing 2.32.6 rule re-transcribes the whole clip once.


# 2.32.21 (vc111) — §105

Source: emulator run 51005222657 **API 34** (speech_flat_lock1). Pure logic in `Policy23221.kt` (`Policy23221Test`, tables).

## 105. A long live transcript is §102 evidence even when it is not final — `LiveEvidence.forSecondOpinion`
Run 51005222657 API 34: 18.7 s of continuous speech; the live transcript held the whole text («امروز می‌خواستم درباره برنامه سفر آخر هفته با تو
صحبت کنم. باید بلیط قطار را بگی…») but was not final when the cloud text arrived; the cloud wrote only «مانیم و برمی‌گردیم.». §100 made the cloud text
the turn's text and §102 had no independent text (2.32.19 counted the live text only when final) ⇒ no second opinion ⇒ half a sentence ran.
Rule (one decision point): the live text is independent evidence for §102 when it is final **or** has ≥ `LONG_WORDS` (6) words after the
assistant's name is removed (punctuation is not a word). A short non-final live text (a cut-off start) still does not count. Evidence only:
the turn's text is still the cloud text or the §102 second opinion (§100/§102 unchanged). Log: «live text not final but long (N words) →
independent evidence for §102 (§105)».

## Emulator test hook (not a behaviour rule) — `SttDump.allowed`
Owner-approved for the emulator CI only: the WAV the wake turn sends to the cloud STT (and the raw PCM) is saved in app-private storage when
BOTH an emulator kernel (`ro.kernel.qemu=1` or `ro.boot.qemu=1`) AND `debug.velora.sttdump=1` (set only by `adb shell setprop` in
`ci/emulator/smoke.py`) are present. Never on a phone; the product rule «no audio stored» is unchanged there. Table test: `Policy23221Test.sttDumpOnlyOnEmulatorWithProperty`.

## Emulator CI judgement rules (owner decisions 2.32.21 A/B — not behaviour rules, no § number)
- **A**: on API ≠ 30 an end-of-speech-sensitive check (lock ON continuous speech, eos timing) whose capture ended «silence» with ≥ 10 HAL silence
  inserts is SKIPped with the counts as evidence, and counts only if the same check PASSed on API 30 in the same run (`ci/emulator/api30_gate.py`).
- **B**: wake TEXT is judged only on API 30. Evidence (run 51033414792, `stt_ab.py`): the clean synthetic name+command clip is misheard by the
  cloud STT with the name prompt (0/12) and without it (0/8); the name prompt is not the cause, so the app is unchanged. Wake HIT is still required.

# 2.32.22 (vc112) — §106–§107 (diagnostic log lines only, no behaviour change)

Source: emulator runs 51033414792 / 51045586795 **API 30** (two intermittent FAILs on unchanged app code: §91 echo, §90 lock ON).
Pure formatting in `Policy23222.kt` (`Policy23222Test`, tables). No decision point: every capture/source/focus decision is 2.32.21's.

## 106. Precapture logs the playback configurations behind «otherAudible» — `PlaybackLog.line`
At every `MediaFocus.prepareCapture` the first check (and, when focus was requested, the last check of the wait) logs one line:
«precapture playback (§106) first|after Nms: n=K {USAGE/CONTENT <player type> <state> piid=… dev=…; …} own: player=… speaking=… (tts=…, ended …ms ago)
musicActive=… → otherAudible=…». Player type/state/piid/device come from the public `AudioPlaybackConfiguration.toString()`. Why: run 51033414792
«other playback detected → still audible after 700ms» capped a lock-ON capture at 12 s although the only playback in logcat was the app's own;
which configuration tripped `OtherPlayback.detect` was not logged.

## 107. Turn capture logs its source order with the inputs — `SourceOrderLog.line`
After «capture start» one line: «order (§107): base=<rule order> dead=[<dead-source memory>] → <order used> (as chosen | reordered by the dead-source
memory)». Why: runs 51033414792 and 51045586795 logged «otherAudible=false … sources=VOICE_COMMUNICATION/…» — not the rule's order
(VOICE_RECOGNITION first); the only other input is `MicPolicy`'s dead-source memory, which was not logged. `MicPolicy.forTurn` = `ordered(baseForTurn(…))`
(pure refactor, `Policy23222Test.forTurnUnchanged`).

## Emulator CI fixture rule (2.32.22, owner task 1 — not a behaviour rule)
The wake clip is built in CI (`ci/emulator/wake_clip.py`, job `wake_fixture`) from the name render `clips/wake_owner.flac` + 0.25 s + the
command render `clips/cmd_clock_owner.flac` (read right 30/30), name taken from `WakeMatcher.DEFAULT_PHRASE` and checked against
`clips/manifest.json`. It is sent to the cloud STT (the app's two quick models × the app's wake prompt × 2) BEFORE any app is judged; one
decision (`verdict`): ≥ 3 valid answers and ≥ 75 % contain the command keyword ⇒ usable; otherwise the FIXTURE job is red (FAIL = unreadable,
UNVERIFIED = quota/5xx) and the app's wake text is SKIPped «fixture failed», never FAILed. `stt_ab.py` runs only on API 30, only after a wake-text
miss, after the last app turn of the audio phase, paced 3 s/call.

# 2.32.22 (vc112, same version — no vc112 APK has left CI) — §108 (owner decision of 2026-12-22)

## 108. A dead-source mark expires after 5 minutes — `DeadSourceExpiry.expired`
`MicPolicy.markDead(src)` (a source that delivered only digital zeros for 1 s: turn capture, wake loop, barge-in mic) now stores the time of the
mark (`SystemClock.elapsedRealtime`); a repeated mark refreshes it, `markWorking` clears it as before. One decision point:
`DeadSourceExpiry.expired(markedAt, now)` = `now − markedAt ≥ TTL_MS (300 000)` (or the clock went backwards). Expired marks are removed the next time
the order is read (`MicPolicy.ordered` / `deadList`), each with one log line «[mic] dead-source mark expired (§108): <SOURCE> after Ns (ttl 300s) → back
in its rule order, will be retried», so the source is tried again in the rule's position (§107 then logs «as chosen»).
Why time and not a capture count: digital zeros are a transient device state (another app holding the mic with priority, a call, Android silencing
a background capture, or on the emulator no injection stream), which ends with time, not with the number of our captures. The wake loop reopens its
sources every few seconds after a capture error (run 51079657034 API 30: «capture error … → retry in 4s» repeatedly), so a count would re-test a truly
dead source (1 s of silence each time) every few seconds; with time the cost is at most 1 s per 5 min. 5 min is longer than one conversation (no
mid-conversation flip-flop) and far shorter than the process lifetime. Evidence: run 51079657034 API 30, marks made at t=176 s/178 s (captures with no
injection stream) still reordered a turn at t=1653 s (§107 «reordered by the dead-source memory», VOICE_COMMUNICATION first with otherAudible=false).
Tests: `DeadSourceExpiryTest` (tables: decision, order + log through `MicPolicy`, log line). No UI change.

## Emulator CI timing rule (2.32.22 harness — not a behaviour rule): `ci/emulator/turn_wait.py`
After «capture end» the harness waits for the app to finish the turn («[app] speak:» / «[turn] reply «» / «ended without any reply» / «[session] ended»)
up to `reply_wait_cap_s` = 2 × `SttPolicy.deadlineMs(audio)` (read from the app source) + 4 s latin re-ask + 10 s reply margin — not a fixed 9 s.
The wake clip on API 30 gets a fresh injection stream after the drain barrier; wake PASS still needs HIT ≤ 10 s after the clip start, and a later
HIT is reported with `wake_delivery` (delivery lag vs app time). Table test: `turn_wait.py --selftest` (CI job wake_fixture).

## 109. The owner's voice ends the capture, not the room's energy (owner lock ON only) — `OwnerTrack.decide`
Phone 2.32.22 (SM-A266B, 2026-12-22 20:16–20:18, lock ON, CAM++ 8+12, accept 0.45 / reject 0.33): session 1 ran 16.3 s after the owner's command
(energy end-of-speech never fired while people around kept talking) until the owner long-pressed stop; session 2 §90 scored the last 3 s as a whole
(0.11) and threw the owner's turn away with the background line. Rule (only when `VoiceSecurityHub.ownerScorer()` exists: owner lock ON, enrolled,
CAM++ library + model ready; not over Velora's own playback; lock OFF = no change at all): every `HOP_MS` 500 ms the last `SEG_MS` 1500 ms of the
capture are scored (whole window, as §90) → OWNER (≥ accept) / ABSENT (< reject) / UNSURE. One decision point `OwnerTrack.decide(marks, level)`:
owner heard (≥ 1 OWNER window) and the last `GONE_WINDOWS` 3 windows ABSENT ⇒ OWNER_ENDED: the capture ends («capture end: owner finished (§109 …)»)
and only [first non-ABSENT window start if ≥ 3 ABSENT windows came first, else 0 … end of the last non-ABSENT window] goes to STT and the voice
check («owner part only (§109)»); §83 level «maybe background» + owner never heard + no OWNER window in the last 3 s + ABSENT ≥ 2 and > UNSURE ⇒
BACKGROUND (the §83 line as before); else CONTINUE. With the track on, the whole-window §90/§101 probe is not used (it is unchanged with the track off).
The energy end-of-speech (`EndOfSpeech`) is unchanged and still ends a clean turn first.
Evidence (synthetic, CAM++ = the app's model, profile from the 8 CI enrollment sentences, loo 0.83 ⇒ 0.45/0.33; scripts `/workspace/work/ev/*.py`
of the 2.32.23 round): 1.5 s windows — owner min 0.58; owner + other at −12/−6 dB min 0.51/0.52; other voices max 0.29 (amir) / 0.38 (gyro);
music max 0.19; مداحی max 0.21. 1.0 s windows overlap (owner 0.49 vs other 0.37) ⇒ 1.5 s. Owner + other at −3 dB: longest ABSENT run while the
owner spoke = 2 ⇒ 3 windows (equal level: 7 — not separable by any voice model; energy rules still apply). CI clip `cmd_bg_other_owner`: the 3rd
ABSENT window ends 2.1 s after the owner's last word, the cut keeps the whole command (+0.6 s). Hypothesis (needs the phone): the owner's real
1.5 s windows reach accept — if they only reach UNSURE the track never activates and the capture behaves as 2.32.22 (each window is logged).
Level (2.32.23, 58b9d46): a window counts as «owner gone» (`OwnerTrack.gone`) when it is not OWNER AND its level (p75 of 20 ms frame RMS)
≤ `LEVEL_FRAC` 0.71 (−3 dB) × the owner's level (median of the OWNER windows); OWNER_ENDED needs the last 3 windows gone; the kept part ends at the
last window that is not gone. Why: a mixed window can score «absent» while the owner speaks (run 51118257801 API 34); −6 dB (f09db69) held the
capture 7.2 s on API 30 (run 51133203104: other voice alone −27…−29 dBFS vs owner −23, and UNSURE windows reset the count). −3 dB is the
smallest drop from the mixture to the rest alone for any other voice not louder than the owner. Run 51147826301 API 30: end PASS (6220 ms, kept
0–4500) — the text failure there is §113.
Tests: `Policy23223Test.ownerTrack*`; CI check «§109 lock ON: owner command with another voice talking on …» (API 30/34).

## 110. Two texts of the same audio agree when they carry the same command, whatever script the app name is in — `SttAgree.agrees`
Phone 20:17:57: live «تلگراممو باز کن.», cloud «Telegram باز کن»; §102 compared letters only ⇒ «disagree» ⇒ second model «تلگرام موباز کو؟» was
taken ⇒ §7 asked «منظورت … بود؟» and nothing ran. One decision point `SttAgree.agrees(a, b, wake)` used by every §102 comparison: (a) letters
similar ≥ 0.8 after every known app name (`AppMatcher.KNOWN`) is written in one canonical Persian form, or (b) the same non-empty `TurnIntent`
about the same named app (app names ≥ 4 letters also inside a word: «تلگراممو»). `SttSecondOpinion.choose` keeps the first text whenever it
agrees with an independent text — a second opinion can never replace two agreeing texts. Tests: `Policy23223Test.sttAgree`,
`secondOpinionTelegramReplay`; the existing §102/§103/§105 tables are unchanged.

## 111. A mixed long clip is judged on the owner's part — `MixedOwner.decide`
Phone 20:18:20: 16.9 s, whole 0.27 REJECTED, halves 0.37/0.17 «mixed». When §8's halves say «mixed» (CAM++ only), the clean part is cut into
1.5 s windows (≤ 20) and scored; if a window reaches accept and the owner opens the turn (window 0 or 1 ≥ accept — the person who was asked is the
one who answers; a stranger who starts while the owner talks later is not lifted), the owner windows are joined and scored again; VERIFIED only if
that score reaches accept, otherwise the whole-clip verdict stays. Log «mixed clip (§111): windows …». Tests: `Policy23223Test.mixedOwner`.

## 112. A cached line shorter than the track buffer starts at once — `ShortClipStart.padBytes`
Phone: cached «جانم؟» «quick line local finished after 2462ms» (hit→listening ≈ 2.95 s). CI run 51033414792 API 34: «جانم؟» = 19680 frames in a
24000-frame stream track, AudioFlinger «BUFFER TIMEOUT … remove from active list», finished 2343 ms = 0.82 s + the 1.5 s `PlaybackWait` margin;
a 3.31 s line finished in 3368 ms. A streaming AudioTrack starts only once its buffer is full, so the short line waited for the margin and was
drained by stop(). Rule: the written stream is padded with silence up to the track buffer (`bufferSizeInFrames`); the end is still judged on the
line's own frames. Expected: «جانم؟» finished ≈ 0.9–1.1 s. Tests: `Policy23223Test.shortClipStart`.
Not changed (evidence too thin): the STT primary model. Phone: 3.1-flash-lite unanswered at the 4.0/4.2 s hedge twice, 3.5-flash-lite answered
in 0.84 s once; `SttLatency.order` swaps the primary after ≥ 3 samples of each with a 20 % margin, which this phone did not have yet.

## 113. Other voices in the capture ⇒ the STT prompt carries no previous turns — `ActionSafety.contextFor(…, otherVoices)`
2.32.24 (vc114). Run 51147826301 API 30, attempt 1 and 2 (58b9d46): §109 ended the capture right (kept 0–4500 ms), but the cloud STT
(gemini-3.5-flash-lite, confidence 0.44 / 0.36) wrote the OTHER voice («روزهای سال تحویل…», «…برنامه‌سفر آخر…») and §102 asked again. The other
voice's sentence («امروز می‌خواستم درباره برنامه سفر آخر هفته…») had been transcribed in the two speech_flat turns just before, so it was in the
prompt's recent turns (`turns=6`): the context primed the model toward the room, not the owner. Rule, one decision point: when §109 cut the
capture to the owner's part (`AudioCapture.Result.otherVoices`), `contextFor` returns no previous turns; the vocabulary (the owner's names and
apps) and the pending question (Velora's own words) stay. Velora's own voice in the clip (`contaminated`) keeps its stricter rule (no turns, no
recent songs, no pending question). Log: «[stt] other voices in the clip (§109 cut) → context without previous turns (§113 …)».
Not proven: that STT on a −9 dB two-speaker mixture always picks the owner without the priming (the 51133203104 run got «ساعت چنده؟» from
8.5 s of it with 3.1-flash-lite). If the CI check still fails on text with this log line present, the clip itself is the limit (owner decision:
judge §109 on the end and «never a wrong action», or start the other voice after the owner's command).
Tests: `Policy23224Test.contextForOtherVoices`.

## 114. Sentence punctuation is not a word in the screenshot rule — `ScreenshotIntent.matches`
2.32.25 (vc115). Phone 2026-12-23 10:51:23 (2.32.24): cloud STT «از این صفحه اسکرین‌شات بگیر.» — «بگیر.» was not in the verb set, so the
no-model screenshot path was missed; the turn went to the model (2 steps, HTTP 503 on gemini-4-helium and 3.5-flash-lite, model 14.4 s,
end-of-speech → first audio 25.6 s). Rule: \p{P}/\p{S} become spaces before the word check (ZWNJ handling unchanged); the «bad» words still
block. Tests: `Policy23225Test.screenshotPunctuation`.

## 115. «دانلود» is an open intent for the action agreement — `TurnIntent.openPhrase` (§8 `ActionAgreement`)
2.32.26 (vc116). Phone 2026-12-23 10:55: «آهنگ دانلود کن» → «کدوم آهنگ رو می‌خوای دانلود کنی؟» → «خداحافظ از عرفان طهماسبی»: the model's
open_url was held («no matching intent in the transcript» — neither the task nor the question carried an OPEN word) and Velora asked «صفحه‌ش
رو باز کنم؟» once more. Rule: «دانلود / دانلودش / download» read as OPEN; «دانلود نکن» stays negated (same clause rule).
Tests: `Policy23225Test.downloadSupportsOpen`.

## 116. A request is a goal, not a step — `Tools.GOAL_RULE` (both prompts) + `Tools.DOWNLOAD_RULE` (task prompt)
2.32.27 (vc117). Owner 2026-12-23: «multi-step tasks: I say what I want once; Velora asks only what the task is if unclear, then does every
step itself, like a person — e.g. download: open a site, scroll, find Download, download, deliver». Phone 10:55: «آهنگ دانلود کن» → name →
open_url + finish «صفحه باز شد» (the quick prompt listed open_url as a one-step command). Rule: finish only when the result is on screen;
opening an app/link/search is a step; ask only what only the user knows; multi-step on the quick route ⇒ escalate. Download recipe: search
«name + دانلود» → open a result → scroll to the Download/mp3 link → tap → confirm the browser's download → wait + find_file in Download →
play it / say where it is; «دانلود شد» only with the file seen. Not unit-testable (model behaviour); judged on the phone.

## 117. Two false ducks on the wake listener latch proactive ducking off — `OwnPlaybackListen.decide` (`falseDucks`, `FALSE_LATCH` 2)
2.32.28 (vc118). Owner 2026-12-23: «music from Velora's own player goes up and down in a rhythm». §12/§24 duck the own music −15 dB for
4 s when the AEC output rises 6 dB over its baseline; on the wake listener a real name ends the capture, so a duck that runs out its 4 s was
false (the music's own transients) — then 1.5 s full, duck again: the pumping (same pattern as log 2.32.10 23:46:36–23:46:55). Rule: in a
wake capture, after 2 ducks that ran out, no more proactive ducks in that capture (the name still wakes; the wake pauses the music anyway).
Turn captures are not counted (a long command legitimately outlasts a duck). Log: «own music: no more proactive ducks in this capture (§117 …)».
Hypothesis to confirm on the phone: the pumping is these ducks (look for «own music ducked −15dB / back to full» pairs every ~5.5 s).
Tests: `Policy23228Test.table`.

## 118. A goal is not finished by opening a page or an app — `GoalGate.decide`
2.32.29 (vc119). Phone 2026-12-23 10:55: «آهنگ دانلود کن» → open_url + finish «صفحه باز شد» was accepted, because open_url returns
«[تأییدشده]» and the quick route lists it as a one-step command. Goals are read from the user's own words (the shared TurnIntent clause
plus negation: «دانلودش نکن، فقط صفحه رو باز کن», «دانلودش کن ولی فعلاً پخشش نکن», «فقط پیام رو آماده کن، ارسال نکن»), combined goals
(«دانلود کن و پخشش کن»), and one decision point runs before FinishGate: DOWNLOAD needs a file modified inside this task, seen by find_file
(no download tool exists yet; none was faked); PLAY needs verified playback (play_media/media_control «[تأییدشده]» or AudioManager playing
now) — a download alone is not playback; SEND/SAVE need an action that can send/save, opening is never enough. First miss: the finish is
held and the model is told what is missing; second: honest «… انجام نشد» (success=false), never a success claim. Text-only answers after
phone actions and the quick route's local «done» line go through the same gate. 2.32.30 (vc120): DOWNLOAD_RULE plays the file only when
the user also asked to play («دانلود کن و پخشش کن»); «only download» / «don't play» ⇒ no playback, say where it was saved — otherwise
ActionAgreement rightly held the play_media and asked an extra question. 2.32.31 (vc121): the wiring lives in small AgentRunner members,
not in runInner — the first version pushed the coroutine transformer into a Kotlin back-end StackOverflowError, same rule, same decision
point. Tests: `Policy23229Test` (goal table with rejection cases, finish decision table, honest text, quick hold, downloadRulePlaysOnlyWhenAsked).

## 119. One honest record per existing tool — `CapabilityRegistry`
2.32.32 (vc122). Pure data, nothing reads it at run time yet: name, description, inputs (schema keys without description/risk), manifest
permissions + special access (accessibility, all files), minSdk, status (IMPLEMENTED / PARTIALLY_IMPLEMENTED / NOT_IMPLEMENTED …), risk,
verification method (open_url = INTENT_STARTED: its «[تأییدشده]» only proves the browser intent started), limitations. Rule: the registry
must equal the real declarations and handlers, so no tool is advertised as functional when it is not.
`CapabilityRegistryTest`: declared tools (task + quick, incl. escalate) == registry; inputs == schema; every EXECUTOR entry has an
`ActionExecutor.execute` branch and every branch is registered; RUNNER entries handled in AgentRunner; every declared tool is usable;
permissions exist in `AndroidManifest.xml`; a tool that does not exist is NOT_IMPLEMENTED. 2.32.35: `download_file`/`await_download` are
IMPLEMENTED with `Verify.FILE_EXISTS` (§122).

## 120. The user's step setting counts for a task with an enforced goal — `StepBudget.of`
2.32.33 (vc123). AgentRunner capped every task at MAX_TASK_STEPS 15 while the settings slider is 1–25 (default 25, label «۲۵ قدم»): above 15
the setting had no effect, and the download chain (≥ 9 model steps, 503 hedges) ran out of steps. One decision point: a task whose goals
§118 enforces (DOWNLOAD/PLAY/SEND/SAVE) gets the user's setting up to 25; every other task keeps the old ceiling 15 (no cost or latency
change). A lower setting always wins. Loops stay bounded by the ceiling, TriedLog and the FinishGate/GoalGate one-retry-then-honest-end.
Whether plain tasks should also honour > 15 is left to the owner. Tests: `Policy23229Test.stepBudget`.

## 121. A file id survives a restart — `FileRef` / `FileRefStore`
2.32.34 (vc124). File ids («f1») lived only in `FileActions.found` (process memory): after the service restarted «f1» meant nothing and a
downloaded file could not be handed to anything. One persistent record per file the assistant touched (found, picked, downloaded):
uri, display name, mime, size, source, created time, task id, verification (VERIFIED / PARTIALLY_VERIFIED / UNVERIFIED / PENDING / FAILED /
BLOCKED), plus source URL, DownloadManager id and path for downloads. Stored in the same encrypted memory store (`MemoryStore.files`,
key `mem_files`), cleared with the conversation. One decision point, `FileRefStore`: ids keep the «f<n>» form from a persisted counter and
are never reused; the same URI/path is one record; a FOUND/PICKED row (a query result = UNVERIFIED) never downgrades a VERIFIED download;
eviction keeps downloads. `FileActions.get` falls back to the persistent records; `share_file` remembers the file's name, not «f1».
FileActions permission texts use `Identity.APP_NAME` (no hardcoded assistant name). Limitation: `pick_file` takes no persistable URI
permission, so a picked URI may not open after a restart. Tests: `FileRefTest` (persistence across restart, lookup, duplicate table,
eviction, damaged store, MemoryStore wiring).

## 122. A download is a verified file, not an opened page — `download_file` / `await_download` (`DownloadFlow`)
2.32.35 (vc125). Phone 2026-12-23: «دانلود کن» only opened a page. A real download through Android's DownloadManager into the public
Download folder, then the file itself is checked by one decision point, `DownloadPolicy.verify`: it opens, size > 0 and equal to the size the
server announced, not a web page (text/html by mime or first bytes), and on API 29+ its MediaStore row is no longer IS_PENDING. Only then
the result starts with «[تأییدشده]» and the FileRef (§121) is VERIFIED — that result is GoalGate's (§118) evidence for DOWNLOAD (the old
fresh find_file stays a fallback for a browser download). download_file waits ≤ 45 s, then IN_PROGRESS ⇒ `await_download` (≤ 120 s).
Failure ⇒ honest «خطا: …» with the reason, partial file removed, FileRef FAILED. Same URL (same task, verified within 24 h, or still
running) ⇒ the same FileRef, no second download. Copyright/source terms: only a URL that is itself a file; streaming-service pages
(YouTube, Spotify, Aparat, …) and search pages are refused up front, no extraction around them. «دانلودش نکن» ⇒ refused before anything
starts. WRITE_EXTERNAL_STORAGE only on API 26–28 (manifest maxSdkVersion=28). DOWNLOAD_RULE: download_file with a direct file URL; open_url
only to find the link. 2.32.36 (vc126): model-facing texts wrote «[تأییدشده]ِ» — a kasra after «]» is an orphan mark for
`PronunciationAuditTest` (run 51341343466); now «[تأییدشده] از …». Tests: `DownloadFlowTest` (success, 7 failure kinds, IS_PENDING,
IN_PROGRESS → await, paused, duplicates, refusal, unsupported sources, names/types), `DownloadPortTest` (Robolectric ShadowDownloadManager).
Not device-tested.

## 123. A file the user asked to play is played by its own URI — `play_file` (`FilePlay.check`)
2.32.37 (vc127). Before, the only way to play a downloaded file was play_media with a text query (MediaStore TITLE/ARTIST/NAME), which
may match another song or nothing (a fresh download is not always indexed yet). `play_file` takes a FileRef id (§121) from
download_file/await_download/find_file/pick_file — empty = the newest VERIFIED download («پخشش کن» in a later turn) — and hands that one
URI to the in-app player (`LocalPlayer.play(listOf(uri))`), then waits for the first real audio buffer (`awaitStarted`). One decision
point, `FilePlay.check`: unknown id / no download ⇒ «خطا», PENDING ⇒ «await_download first», FAILED/BLOCKED ⇒ never played, no URI ⇒
find_file again, not audio (video/image/document; generic type judged by extension) ⇒ refused honestly. Only a started player answers
«[تأییدشده] … پخش شد», which is GoalGate's (§118) PLAY evidence; a verified download alone is not. The user's «پخشش نکن» is
ActionAgreement's (§8) decision — play_file is in its table as PLAY, so «دانلودش کن ولی پخشش نکن» never plays. DOWNLOAD_RULE plays the
download with play_file + its id only when playback was asked. Tiers unchanged: guests denied (files are owner-only), a locked phone needs
unlock (default UNLOCK tier). Tests: `Policy23237Test` (request table with «آهنگ X رو دانلود کن» / «دانلود کن و پخشش کن» /
«دانلودش کن ولی پخشش نکن», check table, resolve after a restart, honest texts, GoalGate evidence table, wiring). Not device-tested.

## 124. Other voices in the capture ⇒ the STT transcribes only the main speaker — `MainSpeaker.rule`
2.32.38 (vc128). CI §109 owner_bg_lock1 (owner command + another synthetic voice from the same moment, −9 dB): §109 cut the capture to the
owner's part and §113 dropped the previous turns, but the cloud STT still wrote the OTHER voice's sentence in runs 51325102015, 51339845384,
51342840628 and 51343892248 (API 30: «لوت فان سورس رو به هم بریز…», «لوت هانس دروغسازه…», «لوکیشن رو باز», «روز هم ساختم … آخر هفته») while the
live transcript of the same audio had the owner's «لطفاً ساعت رو بهم بگو. ساعت چند؟»; the §102 second opinion (plain prompt) also wrote the room.
Neither prompt said which of two overlapping speakers is the user (phone 2026-12-22 20:16 is the same scene). Rule, one decision point
`MainSpeaker.rule(otherVoices)`: when §109 found other voices (`AudioCapture.Result.otherVoices`), the context prompt (`SttContext.buildPrompt`,
`Request.otherVoices`) and the §102 second opinion (`GeminiClient.transcribeSecond(…, otherVoices)`) both add: transcribe ONLY the main speaker
(closest, loudest voice talking to the assistant), never the background voices' words, never a mix; unclear main speaker ⇒ empty text rather
than the background speech. No other voices ⇒ prompts word for word as before. §100/§102/§110 and the voice check are unchanged.
Log: «[stt] other voices in the clip (§109 cut) → STT prompt: main speaker only (§124)». Tests: `Policy23238Test`.
CI evidence (one run, 51375181717 on f5a47dc): API 30 cloud «ساعت چند است؟» (3.1-flash-lite), API 34 PASS. Note: on API 30 the §102 second opinion
still wrote a mix («لوس آنجلس ساعت چند…») against the live «…ساعت چند آخر هفته با تو» ⇒ ask_again — the user would be asked to repeat in that scene
(the check passes on the cloud text + an audible turn). Baseline 251b40c (run 51372225870, no §124) also passed §109 once on API 30/34, so one
green run does not prove §124 — more runs (or the phone) are needed.

## Emulator CI audio path (2.32.38 harness — not a behaviour rule): `ci/emulator/emu_audio.py`
- Constant-delay speaker→mic loopback (`LOOP_DELAY_S` 0.05 s after the mic frame's scheduled time; a pause in Velora's output = zeros, bursts
  contiguous, resync only on a consumer jump > 40 ms; `loopback_stats` added to the §91 result, assertions unchanged). The old 150 ms «newest wins»
  FIFO was full before the mic stream opened and dropped samples on every burst over the cap, so the echo delay jumped during each reply
  (backlog 150 ms in every run; «resyncs=3 delay=0.0ms» 51325102015 API 30; «AEC delay locked at 205.2 ms … filter shifted» 51342840628 API 34)
  and Velora's NLMS echo canceller never converged (ERLE 0.0 dB) before the barge-in VAD fired. A phone's echo path has a constant delay.
  Run 51375181717: §91 PASS on API 30 and 34 (loopback_stats API 30: 1 resync, max backlog 178 ms). One run only.
- Fresh mic stream cushion (`FRESH_CUSHION_S` 0.15 s). Finding: API 30 (Intel HDA, one fresh stream per capture) records ≈ 24 % zero runs of
  ≈ 15 ms (wake STT dumps of 51325102015 / 51343892248 / 51372225870: 63–65 runs, 0.91–0.95 s of zeros in 3.9–4.0 s, «damaged inside»; API 34:
  1 run) and every long clip arrives ≈ 1.35× stretched (speech_flat 17.5 s → 23–24 s voiced; API 34 ≈ 1.0×). This damage is the likely common
  cause of the intermittent API 30 failures (eos «صدا چند» in 51372225870, madahi level depth over 3.0, garbled wake name). Hypothesis tested:
  the emulator forwarder (`audio/audio_forwarder.c` `fwd_run_in`) takes min(elapsed, queued) per tick, so an empty queue loses time ⇒ a cushion
  should help. REFUTED by 51375181717: zero runs unchanged (64, 0.94 s). The cushion stays (harmless); the damage is OPEN. Next suspects: API 30
  runs 4 emulator cores on the 4-vCPU runner (API 34 runs 3 and is clean), or the HDA forwarder's tick pattern.

## Phone test of 2.32.38 (2026-12-23 21:03–21:05, Samsung SM-A266B, Android 17 / SDK 37) — findings behind §126–§130
Two «کپی گزارش صدا» logs. Session: bare-name wake (hit→greeting audio 666 ms, hit→listening 2752 ms) → «برام آهنگ دانلود کن.» → model asked
«همون آهنگ «خداحافظ» از عرفان طهماسبی رو دانلود کنم؟» (step 1 7799 ms: gemini-4-helium 503 at +2594 ms, 3.5-flash-lite 503 at +3954 ms) →
«آهنگ یه آهنگی از منصور دانلود کن» → open_url, tap, scroll ×2, tap [31] (the browser downloaded «Mansour - Arezoomeh.mp3»), await_download
«دانلود در جریانی پیدا نشد», GoalGate RETRY then DOWNGRADE «صفحه رو باز کردم ولی دانلود انجام نشد؛ فایل تازه‌ای توی گوشی ندیدم.» (false: the
owner confirms the file was downloaded) → «خب همین آهنگی که دانلود کردی رو برام پخشش کن» (§109 cut + §124 main-speaker prompt; live «… پلیش کن»
replaced on screen by the corrected «… پخشش کن») → find_file f1 «Mansour - Arezoomeh.mp3», play_file(f1) first audio 533 ms «[تأییدشده]»
(owner confirms it played) → wake under own playback: «own music ducked −15dB … back to full» twice with nobody speaking (owner: pumping).
During the task two background utterances («بچه کوچولو یه آهنگ» 0.08, «دیگه وقت دور دورِ سیکرته.» 0.20) were REJECTED by the owner-lock and ignored.

## 126. Own-music ducking only where speech is expected — `OwnMusicDuckScope.allowed`
2.32.39 (vc129). Phone 21:05:05.493 / 21:05:14.185: the wake listener ducked Velora's own music −15 dB for 4 s twice (excess +8.5/+7.7 dB over the
echo baseline, ERLE 6–8 dB, media volume 15/15) with nobody speaking; third round of the same symptom (§12 2.32.10, §24 2.32.11, §117 2.32.28).
Root cause: the near-end detector is an energy ratio (AEC output ÷ reference); the music's own residual echo (speaker non-linearity on loud
passages) crosses +6 dB; §117 only bounded it to 2 dips per wake capture and every new wake capture starts again. A speculative duck ran on the
one listener that listens to music for minutes with no speech expected and nothing to confirm it before the name. Rule (one decision point):
only the conversation turn capture («turn», a few seconds where the user is expected to speak) may duck the own player before a word is
recognized; the wake listener never does (no Controller is made for it). Unchanged: AEC on the wake mic, the wake HIT pausing the music, the
turn capture's §12/§24 behaviour. Trade-off: the name over loud own music no longer gets a pre-emptive duck (owner question). Tests:
`Policy23239Test.duckScope*`. Phone verification needed.

## 127. A browser download is found and checked by the app — `BrowserDownload.decide`
2.32.39 (vc129). Phone 21:04:01–21:04:13: the browser downloaded the song after tap [31]; await_download knew only DownloadManager ids from
download_file and answered «no download»; GoalGate's DOWNLOAD evidence needed the model to call find_file, it did not, and the honest reply claimed
«فایل تازه‌ای توی گوشی ندیدم» though the app never looked — a verification false negative. Rule (one decision point): a MediaStore row in the
public Download folder (RELATIVE_PATH Download/…, API ≤ 28 DATA …/Download/…) with DATE_ADDED ≥ task start − 2 s, not IS_PENDING, not a browser
temp name (.crdownload/.part/.partial/.tmp/.download/.opdownload, .pending-/.trashed-), size > 0 ⇒ FOUND (newest wins); only unfinished ones ⇒
WRITING (IN_PROGRESS text); else NONE. The found file must keep its size over one 500 ms poll and pass the §122 check (`DownloadPolicy.verify`:
not empty, not a web page by its first bytes); then a VERIFIED FileRef (source DOWNLOAD, sourceUrl «browser») and the §122 «[تأییدشده]» text
with its id (play_file can use it). Never deletes the file (not the app's download). Wiring: `await_download` without a running download_file
(`DownloadFlow.await(…, taskStartMs)`, `ActionExecutor.taskStartedMs`), and GoalGate looks itself (`AgentRunner.goalBrowserLook`, 6 s, a small
member — not in runInner) before it holds a finish for a missing DOWNLOAD, so the honest «no new file» is now true. Limits: other apps' pending
rows are hidden by MediaStore (a file appears when complete); without all-files access only media files of other apps are visible (API 33+).
Tool text and DOWNLOAD_RULE mention «await_download بی شناسه». Tests: `Policy23239Test.browser*`, `awaitFindsTheBrowserDownload` (the phone
case), `awaitHonestWhenNothingCame`, `browserPageUnderAFileNameIsNotADownload`. Phone verification needed.

## 128. The screen shows the user's own words, not the AI's rewrite — `ShownText.display`
2.32.39 (vc129). Owner 2026-12-23 (explicit exception to «no UI change» for this item): the live subtitle of what the user said is fine; text
the AI rewrites/corrects (context transcript, rephrased command, internal context) must not be shown. Phone 21:04:33: live «… پلیش کن.» was
replaced on screen by the corrected «خب … پخشش کن» (§7 pushed the executed text to the subtitle). Rule (one decision point): a user line that is
this turn's transcript or a rewrite of it (assistant name removed §27, shortcut answer expanded §47) is displayed as the live (raw) words of the
same capture; no live words ⇒ the line as is; other lines (typed, queued, assistant) untouched. Wiring: the subtitle is no longer replaced
by the transcript; `ChatMessage.shown` (persisted «s») + `ChatStore.display` for the chat bubbles and the main transcript; the model and the
STT context keep reading `ChatStore.messages` (unchanged). Not changed: the chat archive of older threads (still the transcript). Tests:
`Policy23239Test.shownText*`.

## 129. The live subtitle shows only the owner's speech — `LiveOwnerGate.decide`
2.32.39 (vc129). Owner 2026-12-23: other people, TV, dogs, birds, any ambient sound must be ignored; only the owner's own speech, verified
first, is shown and treated as the user's words. The §109 owner track already cuts the STT audio and the owner-lock decides execution, but the
live subtitle (and the live text §7/§100/§105 read as evidence) came from the whole mic stream. Rule (one decision point, per live word placed
at its audio position = arrival − 700 ms, judged by the §109 windows covering it with what is known now): track off (lock off / own playback,
where §109 is off too) ⇒ SHOW as before; not scored yet ⇒ HOLD; an OWNER window ⇒ SHOW; owner not heard yet ⇒ UNSURE HOLD, ABSENT DROP; owner
heard and all covering windows «gone» (§109: not OWNER, ≤ −3 dB under the owner) ⇒ DROP; else SHOW (the same audio §109 keeps). HOLD/DROP words
are never displayed and never used as live evidence; at the end of the capture a late word is placed at the last window. Wiring:
`OwnerTrackFeed` (AudioCapture publishes the windows), `OwnerGatedSession` wraps the live session (`AgentService.liveTranscriptBegin`), log
«live text (§129): N word(s) of other voices/background left out». Execution/security unchanged. The subtitle now lags until the first
window (≈ 1.5–2 s into the capture). Tests: `Policy23239Test.liveOwner*` (phone scene words). Phone verification needed.

## 130. A model that keeps answering 5xx rests longer — `ServerBusyBackoff.cooldownMs`
2.32.39 (vc129). Phone 21:03:14–21:03:22: ≈ 4 s of a 7.8 s step went to models that were down (helium 503 after 2.6 s, 3.5-flash-lite 503 at
+3.95 s); a 5xx rested a model a flat 5 min, so a model down for longer cost the same seconds every 5 min. Rule: the n-th 5xx of the same model
in the same PT day rests it 5 / 15 / 45 min (n = 1 / 2 / ≥ 3; memo key `quota_5xx_hits`, same format as the 429 memo); a resting model stays at
the end of the chain (`ModelQuota.usable`), never dropped. Timeouts and 429s unchanged. Tests: `Policy23239Test.serverBusyBackoffTable`.

## Latency breakdown from the phone log (2.32.38, analysis — not a rule)
| stage | turn 1 (wake) | turn 2 (task) | turn 3 (play) |
|---|---|---|---|
| wake hit → greeting audio | 666 ms (hit 05.877 → decision 06.318 → audio 06.553) | — | — |
| greeting playback → listening | 2159 ms (hit→listening 2752) | — | — |
| speech (incl. end wait) | 2860 ms (700 ms end wait) | 5640 ms (860) | 9620 → 8000 ms kept (§109) |
| capture end → STT request | ≈ 250 ms (gain, voice check) | ≈ 140 ms | ≈ 190 ms |
| STT request → text | 1437 ms (3.5-flash-lite) | 1460 ms (3.1) | 1594 ms (3.1) |
| STT text → route decision | 1248 ms (first-turn checks; 465 ms before goals) | 744 ms | 1196 ms (447 ms waiting for a live final that never came) |
| model steps | 1 step 7799 ms (≈ 4 s on 503 models) | 8 steps 36.5 s: model 1.9–2.5 s (one 6.2 s), screen 0.1–1.3 s (+shot), ≈ 0.9–2 s after a scroll | 3 steps 13.4 s |
| end of speech → first audio | 12.3 s | 40.3 s | 17.3 s |
Dominant causes: (1) failed models in the chain (§130 addresses repeats); (2) per-step screen read with screenshot ≈ 1 s plus ≈ 1–2 s settle after
gestures; (3) greeting playback blocking listening (serial plan; changing it touches the open «beep/live text after name» decisions); (4)
≈ 0.4–1.2 s of local work between STT and routing (live-final wait §95 400 ms, first-turn voice checks). Changed in 2.32.39: (1) §130; and the owner-lock engine diagnostic line (134 ms on the phone) is built off the wake→greeting path (commit 3433529). (2)–(4) are measured, not changed.


## 131. Automatic problem reports: what leaves the phone — `ReportText` (`ProblemReport.kt`), `Reporter`, `ProblemReporter`
2.32.40 (vc130). Owner spec 2026-12-24 («گزارش خودکار مشکلات»; no user action). Every problem is written, with no button, as a file into the
private repo `veloratrade/hamzad-reports` (GitHub Contents API, `PUT /repos/veloratrade/hamzad-reports/contents/<path>`, base64, short commit
message; a 409 is retried with 1.5 / 3 / 4.5 s delay) at `reports/dastyar/<type>/<sig>/<UTC yyyy-MM-ddTHHmmssZ>_<device8>/report.md`.
- Types: `crash` (uncaught, every process: DastyarApp's handler calls `ProblemReporter.onCrash` next to `CrashLog`), `anr` / `native` / `killed`
  (§132), `nonfatal` (`Reporter.nonFatal(tag, throwable)` / `Reporter.problem(tag, what)` at: STT error ×3, turn capture failure, mic silenced,
  wake capture error, wake model load, model chain exhausted (`allOutError` BUSY), GoalGate DOWNGRADE, download verify failure (browser +
  manager), open_app / startActivity failure, CAM++ model load and download, Vosk model download, every `recordRecovered` coroutine error).
- Signature: 12 hex of SHA-256(root-cause exception type + top 5 frames, no line numbers, no message, lambda/synthetic numbers removed); a
  `Reporter.problem` adds its tag to the type. ANR: «ANR» + the main thread's frames of the system trace; native: signal + «library function»
  frames of the tombstone (API 31+ tombstones are protobuf: only printable runs); killed: reason + importance class.
- Device id: a random UUID made once (prefs `velora_reports`), first 8 hex in the path — never IMEI / Android ID.
- Content ONLY: type, local time with zone + UTC, process name, maker/model, Android version + SDK + skin (One UI, MIUI, HyperOS, ColorOS,
  realme UI, OxygenOS, HiOS, XOS, EMUI, HarmonyOS, MagicOS, OriginOS…, «stock»), app version + versionCode, stack trace (ANR/native: also the
  system trace), at most the last 200 lines of the app's own log (`AudioDiag` ring). ≤ 64 KB.
- Redaction (one decision point `ReportText.redact`, BEFORE the local file is written): the text of the user's messages/speech (owner decision:
  no speech text — «…» quotes, text-like key=value and JSON fields, quoted free text, every Persian/Arabic-script word), e-mails and account
  names (@handles, Account{name=}), tokens/secrets (AIza…, github_pat_/gh*_, Bearer, sk-, JWT, key=/token=/password=…), URL paths and queries
  (scheme+host kept), shared-storage file names, IPv4/IPv6, phone numbers (≥ 10 digits, separators allowed) and long digit runs (Latin ≥ 7,
  Persian/Arabic ≥ 4), long ids/hex. Stack frames, log times, ms values and dB lists stay.
- Safety: at the crash only one small local file (`files/reports/pending/<type>-<sig>.md`, temp+rename, ThreadLocal re-entry guard, ≤ 20 files,
  one per type+signature, a repeat raises its count); sending only by WorkManager (`CONNECTED`, exponential backoff from 1 min, unique work
  KEEP) — no battery exemption. Token: `BuildConfig.REPORTS_TOKEN` from the Actions secret `DASTYAR_REPORTS_TOKEN`, release build of
  push/dispatch on `feat/execution-core` only; empty (debug, PR, local) ⇒ off. Off on emulators unless `adb shell setprop debug.velora.reports 1`
  (CI e2e only). 401/403/404 ⇒ the job stops and keeps the files (≤ 14 days) for a build with a working token.
Tests: `ProblemReportTest` (signature, redaction, skin, path, body ≤ 64 KB, 200-line log, wiring), `ReportUploadTest` (local HTTP server).

## 132. Which process exits are problems — `ExitFilter.decide`
2.32.40 (vc130). API 30+: `ActivityManager.getHistoricalProcessExitReasons` at each main-process start, only entries newer than the last seen
(prefs `exit_seen`; the first start of the reporter only records where it starts). Below API 30: skipped silently. One decision point:
ANR ⇒ anr (+ `getTraceInputStream`), CRASH_NATIVE ⇒ native (+ tombstone), INITIALIZATION_FAILURE / EXCESSIVE_RESOURCE_USAGE ⇒ killed;
SIGNALED / LOW_MEMORY / OTHER / UNKNOWN / DEPENDENCY_DIED / FREEZER ⇒ killed only at importance ≤ PERCEPTIBLE (foreground, foreground service,
visible, perceptible) and not «remove task» / force stop; Java CRASH ⇒ none (the uncaught handler wrote it); USER_REQUESTED, USER_STOPPED,
PACKAGE_UPDATED, PACKAGE_STATE_CHANGE, PERMISSION_CHANGE, EXIT_SELF and cached/empty/background kills ⇒ none. At most 10 per start.
Tests: `ProblemReportTest.exitFilterTable`.

## 133. Per-device report caps — `ReportCaps.admit` + `ReportSummary.merge`
2.32.40 (vc130). So a crash loop cannot get the token blocked: per device each `<type>/<sig>` at most one file per hour and at most 30 files per
UTC day; the rest (and a sent report's extra occurrences) is only counted and written into `reports/dastyar/<type>/<sig>/summary.md` (one row
per UTC day and device; read–change–write with sha, 409/422 re-read and retry; at most one summary write per signature per hour, 30 per day).
Tests: `ProblemReportTest.capsTable`, `capsCountSummaryAndRoundTrip`, `summaryMergeTable`, `ReportUploadTest.summaryReadChangeWriteWithShaAndConflict`.

## CI problem-report checks (2.32.40 — not behaviour rules)
- `ci/reports/selftest.sh` (release job, after the tested APK artifact, `continue-on-error`): PUT / GET / PUT-with-sha / DELETE of
  `reports/dastyar/_ci-selftest/<ver>_<sha7>_<run>/report.md` with `DASTYAR_REPORTS_TOKEN`; error annotation + job summary on failure (403 names
  the missing Contents write); no token ⇒ «skipped: no token».
- `ci/reports/app_e2e.sh` (API 34 emulator, after every smoke check, never changes the job result): setprop on, one synthetic
  `Reporter.problem("ci-selftest")`, waits for the app's own WorkManager PUT, checks the fields and that no Persian text is left, deletes it.


## 134. Universal hands: one gesture planner for every app — `GesturePlan` (`Hands.kt`), `HandsActions.run`
2.32.41 (vc131). Owner 2026-12-24: «the agent has the brain, it lacks the tools; no per-app tools — one small universal set, like a person's
hands and feet». Map before the change: the model already had tap / long_press (element), tap_xy, type_text, scroll, swipe (two points,
fixed duration), global_action, wait (1–10 s), read_page, find_file / pick_file / share_file; gestures were one straight stroke built inline
in `ActionExecutor.gesture` (+ a separate tap in `TelegramScheduler`, a scheduled path left untouched). Extended, not duplicated:
- One planner (pure, `GesturePlan`): `tap(p, count 1–3, hold)`, `drag(points ≤ 40, duration | speed slow/normal/fast, holdStart, holdEnd)`,
  `pinch(centre, startSpan, scale, rotateDeg)`; px from the 0–1000 model scale kept 1 px inside the screen; move time = explicit duration or
  path length / speed (0.45 / 1.4 / 3.5 px/ms), 60 ms–20 s; total ≤ 55 s (platform 60 s); holds ≤ 10 s. A drag with holds is 3 phases joined
  by `StrokeDescription.continueStroke` (API 26 = minSdk) so the finger never lifts; a hold cannot live in one path (Android spreads a stroke's
  time evenly over its length). The start hold is not a still point: Android's injector (MotionEventInjector) rounds each 16 ms sample to
  whole pixels and emits an event only when that changes, and a continuing stroke ends at its LAST event — a still hold ended at once (31 ms
  of 500) and a 1 px creep ended at its rounding flip (183–272 ms of 500, run 51465736903). So the hold wiggles 1 px between two whole-pixel
  points once per sample (odd legs, ends 1 px toward the path, under any touch slop); the end hold is fine as is (its UP comes at the end).
  Pinch: two strokes, 16 steps when rotating, both fingers on screen and ≥ 48 px apart (the spans actually used
  are in the result).
- One dispatcher (`HandsActions.run`): every phase in order, the orb never takes the touch (overlay not touchable during the gesture);
  `ActionExecutor.gesture` (tap_xy, scroll, swipe, element fallbacks) now goes through it.
- Model tools: `tap_xy` + `count`, `hold_ms`; `long_press` + `hold_ms` (a touch of that length, e.g. pick up a clip, «hold to record»);
  `swipe` + `path`, `from_index`/`to_index`, `speed`, `hold_start_ms`, `hold_end_ms` (x1..y2 no longer required: one of the three forms);
  new `pinch`. SafetyGuard on a swipe now reads the labels under up to 8 path points (was start + end); pinch / set_value check the label
  under the centre / the element. Owner lock, guest DENY (screen tools), LockTier UNLOCK, ConfirmPolicy unchanged for all of them.
Tests: `HandsTest` (px clamp, path parsing, tap table, drag holds = continued finger, timing table, platform limit, pinch table incl. edge
and finger gap, rotation axis, declarations). Emulator: `ci/emulator/hands_e2e.sh` (below).

## 135. Exact values on sliders and timelines — `TimeText`, `SliderMath`, `TimelineMath` (`Scrub.kt`), `HandsActions.setValue`
2.32.41 (vc131). Tool `set_value(index | x1,y1,x2,y2, target «35%» / «0.4» / «7» / «0:07.5», kind auto|slider|timeline)`. One closed loop: read
→ move → read again → correct; the result starts with `OK:` only when the value read back is within tolerance, else the honest reading
(`UNVERIFIED` / `UNREADABLE` / «reached X, target Y»). `OK:` is deliberately NOT FinishGate's «[تأییدشده]»: one exact slider move is not the
user's goal, so it never lets a finish pass without on-screen evidence (FinishGate / GoalGate unchanged).
- RangeInfo slider: `ACTION_SET_PROGRESS` with the exact value, read back; if the app ignores it, press-at-fraction drags with the RangeInfo
  as the reader (direction flipped once when a move goes the wrong way — RTL tracks are not guessed). Tolerance 1 % of the range (≥ half a
  step on integer ranges). ScreenReader now lists RangeInfo nodes even when neither clickable nor labelled (SeekBar) with `{range a..b=v}`
  and `box(l,t,r,b)` for sliders and scrollables (0–1000).
- No RangeInfo, no readable value: one press at the target fraction ⇒ `UNVERIFIED` (check on the screenshot).
- Timeline (strip moving under a fixed playhead): the clock is read from labels («a / b» current/total wins, else a bare clock; Persian
  digits). Model: a finger move f moves the strip f − sign(f)·b px (b = the touch slop a ScrollView eats at the start of a drag; 0 for many
  custom timelines) and the clock spp s per strip px. One calibration drag (¼ strip) when nothing is remembered, then corrections from
  `fingerFor`, each move added to `observe`, which refits spp and b by least squares on [f, −sign f] once two different-size moves exist; a
  move that changed nothing raises b. Moves fit the strip (start on the side opposite the move, 8 % margins), hold 80 ms at the start and
  200 ms at the end (no fling), slow speed for ≤ 100 px. ≤ 8 drags (≈ 1–1.5 s each). Tolerance: clock with a fraction 0.05 s, whole-second
  clock 0.5 s. The fitted «spp=…;b=…» is remembered per app + version (§136, source auto) and re-checked by every later run.
Tests: `ScrubTest` (time parse / clock read / target / thumb x / calibration text tables; a simulated slop-eating strip converges for LTR,
RTL-like, zoomed-in one-frame and zoomed-out cases ≤ 8 drags; remembered calibration ≤ 3 drags; a stale or wrong-sign calibration is corrected).
2.32.44 addition (§135, run 51549762376 HANDS_TRACE): the 200 ms end hold of every timeline drag did not stop the strip on API 30 — the
hold was one still point, the injector emits nothing while a continued stroke stays still, and API ≤ 32's VelocityTracker takes the
velocity from the last MOVE events (not from the UP's time), so it saw the move's full speed and the strip flung ≈ 170 px after each drag
(app finger 150 px → clock ±1.92 s; 8 drags oscillating 11.54 ↔ 13.46 s around 12.5; 3.03 ↔ 5.0 around 4). API 34/35 flung ≤ 120 px only
on long fast strokes. `GesturePlan.drag` now wiggles the end hold 1 px every injector sample (16 ms) exactly like the start hold, ending
1 px back toward the path; the move's last point is the whole-pixel start of the hold (continueStroke). The model (`TimelineMath`), its
bars and tolerances are unchanged. `HandsTest.dragWithHoldsIsOneFingerThatNeverLifts` checks the new end hold.

## 136. Self-learning app knowledge — `AppKnowledge` (pure), `AppKnowledgeFile`, `AppKnowledgeHub`, tool `app_memory`
2.32.41 (vc131). Owner: every run records what it learned about an app's screens, controls and working recipes (per package + version),
reuses it next time, corrects it on failure and keeps adding. On-device file `files/app_knowledge.json` (app-private, temp + rename).
- Entry = (kind screen|control|recipe|calibration, key) → one text (≤ 240), version code last confirmed on, ✓/✗, first/last day, source
  model|auto. learn: same text ⇒ CONFIRMED; different text ⇒ CORRECTED (text replaced, counts reset).
- Outcome: entries the model learned/corrected in a task get ✓ on a finish that passed FinishGate/GoalGate, ✗ on a failed one (hook in
  AgentRunner.memEnd, independent of the memory switch since nothing personal is stored; a question asked is no outcome). `app_memory
  op=wrong` (the model saw a remembered entry fail) gives ✗, with `text` it replaces the entry. ✗ ≥ 2 and ✗ > ✓ ⇒ dropped.
- Reuse: while an app with entries is on screen, every task step carries a block «what you learned about this app (name, version) — a hint,
  not truth: match it with the screen; op=wrong if it fails» (best first, ≤ 1200 chars; on every step because AgentRunner.trimmed cuts older
  observations to 300 chars; zero cost for an app with no entries). Entries from an older version are marked «from the previous version —
  check first» and scored ×0.6 until a verified task confirms them on the new version.
- Bounded: ≤ 40 apps (least recently used go), ≤ 48 entries per app, ≤ 64 KB; score = (✓+1)/(✗+1) × 0.5^(age/60 days) × version factor
  × kind weight (recipe 1.2, calibration 1.1).
- Privacy (one decision point `AppKnowledge.Privacy.refuse`, before anything is stored): no `@` (e-mail/handle), no URL path, no digit run
  ≥ 5 (spaces/dashes between digits ignored: phones, cards, codes), no 16-letter piece of the user's own words in this task (message texts,
  names they said); calibration texts must parse. The model is told to write UI knowledge only. Not guaranteed: a contact name the user never
  said that the model copies off the screen (the instruction forbids it; no filter can know every name).
- Inspectable: «چی درباره‌ی CapCut یاد گرفتی؟» → `app_memory op=show`; `op=forget` (one key, one app, or all); diag lines `[hands] app
  knowledge (§136)` for every learn/wrong/outcome and once per task when a block is used.
Tests: `AppKnowledgeTest` (merge table, correction resets counts, wrong-knowledge drop table, failed-task outcome, version marking, privacy
table, entry/app/byte caps, block bound and order, forget table, JSON round trip, broken file, temp-file save).

## 137. Music beats — `BeatFind` (pure), `BeatDecode` (MediaCodec), tool `find_beats`
2.32.41 (vc131). The «ear» for «cut on the beat» (reference reel: 14 s CapCut edit, 0.5–1.5 s clips cut on beats of extracted music).
`find_beats(file id, from_s, to_s, max)`: MediaExtractor + MediaCodec decode of the audio (or a video's audio track) — first 180 s from
from_s, 16-bit or float PCM, mono, integer decimation to ≈ 11 kHz; 512-point FFT, hop 256 (≈ 23 ms); onset envelope = 0.6 × low band
(≤ 250 Hz) + 0.4 × full band positive log-spectral flux, each detrended (≈ 0.5 s) and normalized (full band alone locked onto off-beat
hi-hats in the test); tempo by autocorrelation (60–200 BPM, log-normal prior at 120, parabolic refinement); beats by dynamic programming
(Ellis 2007, tightness 100); strong beats = loudest third. Text: tempo, confidence (< 1.5 = no clear pulse), beat times in seconds.
Tests: `BeatFindTest` (FFT of a sine; clicks 120, kick + pad 90, kick + off-beat hats + pad 128, kick 100, clicks + pad 150 BPM: tempo ±3 %,
every beat within 35 ms, ≥ all but 2 beats found, confidence > 1.5; silence; text window).

## 138. Waiting like a person — `HandsActions.waitFor`, tool `wait`
2.32.41 (vc131). `wait(seconds, until_text, until_gone, until=settled)`: until a text appears / disappears (accessibility text polled ≈ 300 ms,
≤ 30 s; «Exported», «در حال پردازش»), or until the screen is quiet (700 ms with no event, returns early — was: wait for an event then 600 ms,
or the full time when nothing happened), or the old plain wait. Results say the real elapsed time; a seen text is `OK:` (not «[تأییدشده]»).

## 139. Several files in one share — `FileShareMany`, `FileActions.shareMany`
2.32.41 (vc131). `share_file(file «f1,f2,f3», app)`: one ACTION_SEND_MULTIPLE with a read grant per file (≤ 30), MIME = the common type, the
family wildcard (video/*), or */*; direct to the named app when it accepts it, else the chooser. Same single-question rule as one file
(target app + files certain + voice ok ⇒ no question). Use: importing several clips into an editor, several photos into a chat.
Tests: `HandsTest.multiShareIdsAndMime`.

## CI hands check (2.32.41 — not a behaviour rule)
`ci/emulator/hands_e2e.sh` (every API, after smoke, never changes the job result, like the report e2e): `setprop debug.velora.hands 1`
opens `HandsProbeActivity` (exported only for `am start`; closes at once unless ro.kernel.qemu/ro.boot.qemu and the shell-only prop), which
drives the SAME tools through `ActionExecutor.execute` on a test screen: tap, double tap, 1200 ms hold, long_press 900 ms, an L-shaped path
with holds (one finger, through the corner), pinch spread / close / rotate 90°, set_value on a SeekBar (73 %, 25) and on an editor-like
HorizontalScrollView timeline (60 dp/s, clock «00:03.0 / 00:20.0»: 3 s → 12.5 s, then 4 s with the remembered calibration, ±0.06 s),
wait until_text, type_text; plus `BeatDecode` + `BeatFind` on a synthetic 120 BPM WAV and the knowledge file round trip on a fake package.
Logs `HANDS_CHECK <name> PASS|FAIL` (tag VeloraHands) → `emu-out/api*/hands-e2e.txt`, job summary, warning annotation on FAIL. While it runs
(`HandsProbe.active`) ScreenReader also reads Velora's own test window (WindowOrder `includeOwn`); never otherwise.
Not proven by it: any real editor (no CapCut/InShot on CI), custom timelines without accessibility text, a real phone's touch stack.

## 140. Transport dropouts are not sound — `DigitalGap.strip` (`Policy23242.kt`)
2.32.42 (vc132). Built as the root cause of the intermittent §109 owner_bg_lock1 failure on the API 30 emulator (runs 51465736903 text «لوفتانزا»,
51476800255 capture closed by «silence» 13.4 s after the owner). **CI REFUTED it as the §109 fix — see «CI result» at the end of this rule.** Evidence (CI artifacts of 5 API 30 runs, green 51375181717 / 51400856659 / 51438520436 and
red 51465736903 / 51476800255; scripts and results in `docs/specs/evidence/sim109/`):
- Every API 30 wake STT dump, green or red, has 63–64 runs of EXACT digital zeros of 13.7–14.9 ms, one every ≈ 61 ms (23–24 % of the samples).
  Between the runs the samples are the injected clip itself (block correlation 0.95–0.999 with the run removed, constant offset): the content is
  delayed, not lost (≈ 1.35× stretch — the «damaged API 30 audio» of 2.32.38). The damage level does not differ between green and red runs.
- These runs reached the voiceprint model unfiltered: `SherpaSpeaker.embedWhole` (§109 windows, §90, §111) has no frame selection, and
  `SpeechSpan.voiced` keeps them (its ±3-frame hang around 10 ms speech frames covers a 14.5 ms gap). The same chopping is in the enrolment,
  so every voice that passed through the channel shares it and CAM++ scores all voices toward the middle.
- Offline reproduction with the app's model file (SHA-256 53cab20b…574b), sherpa-onnx 2.0.4, the CI clips, the app's profile/fused score/calibration
  and the measured gap pattern (60 seeds each): owner's best mixed §109 window (owner + other voice at −9 dB) min 0.66 clean → **0.50** with the
  API 30 gaps (median 0.63; accept 0.45) → 0.65 with the gaps removed (median 0.71); other-voice windows max 0.30 → 0.41 → 0.33; a stranger's
  turn 0.14 → 0.25 → 0.08; مداحی windows max 0.21 → 0.34 → 0.21. CI measured the owner's best window at 0.47–0.59 in the green runs and below
  0.45 in 51476800255 (§111 windows there 0.39/0.30/0.37): the gaps put the owner exactly on the accept bar, so whether one window crossed it
  was chance. Owner-only audio is hardly touched (long speech 0.87 CI = 0.88 sim), which is why only the mixed scene flipped.
- The cloud STT got the same gaps (`wavForStt`): every §109 text failure on API 30 since 2.32.24 («لوت فان سورس رو به هم بریز», «لوت هانس…»,
  «لوکیشن…», «روز هم…», «لوفتانزا») is the OWNER's «لطفاً ساعت رو بهم بگو» misheard, not the other voice (correction to the §124 reading). An
  offline recogniser (faster-whisper small, fa) on the same audio: clean «لطفاً سات رو بهن بگو، سات چنده», with the gaps «دوز فن ساد…»,
  «لفن ساد…», «لوز هم ساد…», gaps removed «لطفاً سات رو به هم بگو سات چنده».
Rule, one decision point: a run of exact zeros of `MIN_RUN` 48 … `MAX_RUN` 640 samples (3–40 ms at 16 kHz) is removed before every CAM++
voiceprint (`SherpaSpeaker.embed`, `embedWhole`) and from the cloud STT audio (`AudioCapture.wavForStt`, log «transport gaps removed (§140)»).
An acoustic microphone never gives ≥ 3 ms of exact zeros (noise floor ≥ 1 LSB); API 34's HAL inserts 16 ms zero runs the same way («pcm_readi was
late delivering frames»). Longer digital silence (muted source, a noise gate between words) is kept — a real pause. Audio without such runs is
returned as the same array: a normal phone capture is unchanged. No threshold, accept/reject bar, owner-lock, §109 decision, rule A,
api30_gate, wake_fixture or §108 change; the Vosk fallback voiceprint (32-bit phones) is not touched. Also: the §109 trail logs every window
(was the last 24; in 51476800255 the owner's windows 1500–3500 ms were cut from the log).
Tests: `Policy23242Test` (gap table, same-array on clean audio, API 30 pattern, bytes, wiring, trail).
CI result (run 51531892552 on e2d8d60, 2026-12-24): §140 was active on API 30 («transport gaps removed (§140): 5500ms → 4175ms»; the wake STT
dump went from 63 zero runs to 0) and §109 owner_bg_lock1 still FAILED on API 30: the end was right (owner finished, kept 0–5500) but the
owner's windows stayed on the bar (1500:0.48O, then 0.34/0.17/0.24/0.10/0.24/0.38/0.44 while the owner still spoke), the turn check scored
0.31 (REJECTED ⇒ IGNORE), and the cloud STT wrote the OTHER voice («روزانه روزهای هفته آخر هفته»; second opinion «لوفت‌هانزا… برنامه‌ی سفر آخر
هفته»). The offline model predicted owner windows ≥ 0.65 with the gaps removed, so the zero runs are NOT the (main) cause: CI's API 30
mixture scores stay 0.1–0.25 below any offline reproduction with the measured damage, while owner-only audio matches (long speech 0.87 CI vs
0.88 sim before §140; 0.78 in this run). What §140 did change in CI: مداحی windows 0.11–0.27 → 0.05–0.15 and music similar (better background
separation, as predicted); API 34 §109 PASSed (best 0.63, 54 HAL inserts stripped); owner-only long speech 0.87 → 0.78 on API 30 (one run,
profile re-enrolled through the same path). On a phone (no exact-zero runs) the code is a no-op by construction (same array). Open: what
else the API 30 path does to a two-voice mixture — the CI artifacts have no copy of the owner_bg capture audio; next step is a debug-only
dump of that capture (SttDump already exists for the wake turn) so the app's own input can be compared with the clip.
Correction (2.32.44, §142, from the SttDump of runs 51549762376 / 51554892505): the zero runs are INSERTED time, not audio replaced by
zeros. The API 30 emulator delivers the injected audio ≈ 1.43× slower than real time and fills the shortfall with the zero runs (109 runs, median
13.9 ms, every 60.8 ms, 24 %); between them the samples are the whole clip (correlation 0.976, gain 0.97, best stretch factor 1.000), so nothing
of the clip is missing. «≈ 14.5 ms every ≈ 61 ms» describes the run pattern correctly; any reading of it as lost or overwritten sound is wrong.
Consequence that §140 missed: after the strip, a «1.5 s of capture» window holds only ≈ 1.05–1.17 s of sound on API 30 — that, not the zeros
themselves, kept the owner's mixed windows on the bar (§142).

## 141. A wake hit acts before the cloud name check only when it cannot be everyday speech — `WakeTrust.decide`
2.32.43 (vc133). Owner 2026-12-24 12:21: «it turns on by itself without being called» (phone 2.32.39/2.32.40, wake sensitivity 100). No phone
log of such a wake exists yet (hamzad-reports held only CI self-test files), so the cause was measured offline with the app's wake model
(`docs/specs/evidence/wake141/`): vosk-model-small-fa-0.42 has no word «ولورا» and writes the real name as everyday words («و لورا», «و نورا»,
«ولی او را»); stage 1 joins up to 4 tokens into an accepted spelling, so ordinary speech hits too — «و لورا رفت» (guess #1), «ولی و را
ندیده‌ام» (guess #2), a TV monologue «… و لورا با دوستانش …» (guess #2): 8 of 156 negative clips at sensitivity 60 and 100. A guess-#1 final
was «confident» (2.32.1): beep + orb at the hit (§26), the bare name greeted with no cloud check (2.32.2 FastWake), and when the cloud text
lacked the name the hit still greeted (`GreetFlow.afterReject(strong)`) or ran a matching Vosk command (`WakeVerify.decideWithVosk`, ≥ 2 shared
words). Root cause: «the name is in the best guess» is not evidence of a call for a model whose best guess for the name is everyday words;
the context that separates a call from speech was not used.
Rule (one decision point `WakeTrust.decide`): a hit is TRUSTED only when it is a final result (not partial, not energy-forced), the name is in
guess #1 (not a fuzzy/variant match), nothing is playing, the name opens the utterance (no word before it), nothing was recognised in the
1500 ms before the utterance, and the matched name is not made only of everyday function words (`WakeTrust.EVERYDAY`: «ولی و را»). Only a
trusted hit is «strong» (beep/orb at the hit, bare-name greeting without the cloud check, the §26 greeting after a failed name check, the
«Vosk command matches» acceptance). And when the cloud transcript writes a similar everyday word where the name would be («similar word»,
or the name split with «لورا»/«ولی»/«نورا» in it — the CI fixture shows the cloud writes the real name as one word, «ولورا ساعت چنده؟»), even a
trusted hit is not confident (`WakeTrust.cloudHeardSimilar`). Untrusted hits keep the capture, the pause of music to hear the command and the
cloud name check; they are silent until the cloud transcript has the name, as every weak hit since 2.32.10. Nothing about stage 1 (model,
sensitivity, accepted spellings) changed, so no real wake is newly missed; the cost is the instant beep/greeting for a name said right after
other speech or over playback (then it answers after the cloud check, ≈ 1–1.5 s).
Every hit logs one line without the words heard (`WakeTrust.line`): «[wake] WAKE trusted|untrusted (why) · final guess #k/n form=… before=…
quiet=…ms playback=… sens=… owner=lock-on|off → beep/orb now | silent until the cloud name check confirms» (voice log, «کپی گزارش صدا», app log
of the problem reports); a trusted wake the cloud did not confirm sends a problem report `wake.unconfirmed` with the reason class only.
Residual (proven, not fixable at stage 1): «و لورا …» said alone after silence is the same Vosk output as «ولورا …» — beep/orb, then a quiet close.
Tests: `Policy23243Test` (tables: trust, form, span/index, quiet gap, cloud similar, no words in the log line; the recorded Vosk corpus: 0 of
156 negatives greet or act at sensitivity 60/100, every positive stage 1 hears still wakes). Emulator: «§141 wake negatives» plays 84 s of
TV speech, similar words and music at the home screen (`ci/emulator/clips/wake_negatives.flac`, informational). Phone: leave a song / TV on
10 minutes and count wakes (each one has its «WAKE …» line).

## 142. The owner track scores the voice on 1.5 s of SOUND, not 1.5 s of capture time — `OwnerTrack.window` (`Policy23223.kt`)
2.32.44 (vc134). Root cause of the intermittent §109 `owner_bg_lock1` failure on the API 30 emulator, found from the app's own input
(SttDump of 2.32.43, emulator kernel + debug.velora.sttdump=1 only; scripts and outputs in `docs/specs/evidence/sim142/`).
- What the app really heard (run 51549762376, API 30, `turn_dump_check` vs the injected clip): 6.58 s of capture held only 4.6 s of the
  clip (0.63 → 5.25 s): the API 30 emulator delivers the injected audio ≈ 1.43× slower than real time and fills the shortfall with runs of
  exact zeros (109 runs, median 13.9 ms, every 60.8 ms, 24 % of the samples). Between the runs the audio is the clip itself (segment
  correlation 0.976, gain 0.97, no resampling: best stretch factor 1.000). So the zero runs are INSERTED time, not lost audio — the §140
  reading «≈ 14.5 ms replaced every 61 ms» was wrong in that detail.
- The §109 window was «the last 1500 ms of the capture». §140 strips the zero runs before CAM++, so on API 30 each window gave CAM++ only
  1.05–1.17 s of speech (cam.txt lengths 17 519–18 802 samples). The app's CAM++ is right (its vectors = python CAM++ on the same inputs,
  cos 0.9999); the input was short: on ≈ 1.1 s of the owner mixed with the −9 dB other voice the owner's own windows fell to 0.15 / 0.22 /
  0.18 («absent») in the middle of his sentence (green run 51549762376) and 0.40 / 0.28 (red run 51554892505) — the «owner windows
  0.10–0.48, turn 0.31, STT = other voice» of red run 51531892552. API 34 (no stretch) on the same clip: 0.54–0.59 all through.
- Offline with the app's model on the dumped captures (same profile, same fused score): the same marks with the window taken as the last
  1.5 s of sound — green run: 0.34U 0.41U 0.27A 0.18A **0.60O 0.44U 0.53O 0.48O**, then 0.03 / 0.05 / 0.07 once the owner stops (was
  0.15A/0.22A/0.18A mid-sentence and 0.16A at the end of his sentence); red run: 0.51O 0.58O 0.68O 0.22A 0.59O 0.51O 0.53O 0.56O, then
  0.04 / 0.07 / 0.08; API 34: unchanged decision (owner finished at 5500, kept 0–4000).
- Rule: each window's CAM++ input is `OwnerTrack.window(last LOOKBACK_MS = 4.5 s)` = the last `SEG_MS` (1500 ms) of the capture after
  `DigitalGap.strip`. A capture without transport gaps (every phone; API 35) gets exactly the old window. The window's LEVEL (`OwnerTrack.level`,
  the «gone» test, the kept range), accept 0.45 / reject 0.33, hop 500 ms, `GONE_WINDOWS` and `decide` are unchanged and still use the
  capture-time window: a sound-time level was measured too and ends the capture ≈ 0.6 s later on API 30, keeping that much more of the
  other voice alone for the STT (both dumps).
- Correction to the `620af1c` commit message («same end and kept range as before — 6500/0–5000 and 7000/0–5500 on API 30»): in the offline
  simulation of §142 (score on the sound window, level on the capture window) the end-of-capture decision did NOT land within the recorded
  audio of the API 30 dumps (green run 51549762376: no end up to 6500 ms, the dump's last mark — the owner's windows are O up to 5000 and
  the three A windows after it do not drop the level below 0.71× the owner's; `evidence/sim142/sim_decide.out.txt` «content end at None»).
  The old end/kept range is therefore not shown by the simulation; on the device the capture continues past the dump and ends at the next
  qualifying windows or by the existing silence/max rules. The API 34 decision is unchanged (owner finished at 5500, kept 0–4000). No threshold, owner-lock, rule A, api30_gate, wake_fixture or §108 change.
- Second, separate failure mode (not this rule): red run 51554892505 (f5c3c62, no §142) had the owner track and the end RIGHT (owner
  windows O, «owner finished», kept 0–5500, turn VERIFIED 0.73) and failed only on the text: the cloud STT (gemini-3.5-flash-lite) wrote the
  other voice's overlapping sentence («لوت-هان سانزور، می‌خواهم درباره برنامه سفر آخر هفته»). The cloud STT on this two-voice mixture is a
  coin flip on every API (API 34 1dcaa7b: «روزهای هفته», SKIPped there by owner rule 2.32.21 because of HAL inserts); only API 30 judges it.
Tests: `Policy23242Test.ownerTrackWindowIsSoundNotCaptureTime` (gap-free input = old window byte for byte; API 30 pattern ⇒ 1.5 s of sound,
no zero run, the old window held < 80 % sound; short input; wiring: score on the sound window, level on the capture window).

## 143. The STT hears only the owner's part of the §109 kept range — `OwnerTrack.sttSpan` (`Policy23223.kt`)
2.32.45 (vc135), code `9cfd2db` + `83d4b14` (this entry is written from those commit messages; it was not added to this file in 2.32.45).
The cloud/local STT gets the kept range cut after the last OWNER window: end = min(window end, max(last OWNER end − 1000, energyEnd(0.35 ×
owner level) + 300)), start untouched; a span < 1 s ⇒ the whole kept range; missing inputs ⇒ the window rule (last O end + 300 ms, never
past the kept end). Voice check, owner lock, thresholds and `decide()` unchanged. Same release: hands-e2e drag-path-holds measures the end
hold as displacement from the UP point (≤ 2 px = hold), so §135's 1 px end wiggle is not motion. Gate run 51690176981 on `83d4b14`: API 30,
34, 35 + release green; tested APK Velora-2.32.45. Tests: `Policy23245Test`.

## 144. The edit director: Velora proposes the edit, says it in one sentence, asks only real decisions — `EditDirector` (pure), tool `edit_plan`
2.32.46 (vc136), code `e3e30bc`. Owner 2026-12-25 13:16: the user may know nothing about editing; Velora itself must offer the most
professional suggestion, say «I'll do it this way» in one short sentence, and ask the user only where a choice could need correcting.
Map before the change: the hands (§134), set_value timeline (§135), app knowledge (§136), find_beats (§137), wait (§138), share several
files (§139) and the HANDS_RULE editing workflow existed; nothing chose a style or decided what to ask. Added (no per-app code):
- `edit_plan(clips?, music?, request, platform?, talking?, answers?)`: clips = given ids or the newest videos/photos of the last 3 days (≤ 30,
  `FileActions.recent`); each clip's duration, size, rotation, audio track (MediaMetadataRetriever; a photo = 3 s still); music = a file id,
  decoded once with §137 (bpm, confidence, beats, strong beats) and its length.
- Style: the user's words win («ریتمی/بیت/ضرب» BEAT, «سینمایی/آروم» CINEMATIC, «ولاگ/حرف می‌زنم» VLOG); talking=yes ⇒ VLOG; music with a
  clear pulse (confidence ≥ 1.5) ⇒ BEAT at ≥ 85 BPM, CINEMATIC below; music without a pulse ⇒ CINEMATIC; no music ⇒ BEAT for ≥ 3 clips or
  short clips, else CINEMATIC.
- Length: the user's seconds («۳۰ ثانیه», «یه دقیقه»), else 15 / 20 / 45 s; never more than 90 % of the material (vlog: all of it) nor the music.
- Cuts: BEAT = from the first beat, each piece 0.5–1.5 s ending on a beat, a strong beat preferred, the one nearest 1.0 s otherwise; a gap
  in the beats steps 1.0 s; no beat data ⇒ 1.0 s grid and «snap to the editor's beat marks». CINEMATIC = 2.0–3.5 s on beats (2.5 s grid).
  VLOG = whole clips up to 8 s, speech kept, music at 20 %. Pieces take a fresh part of the clips in turn (first 0.3 s skipped, never the
  same part twice, a clip too short for a piece skipped).
- Audio/look: BEAT and CINEMATIC mute the clips (unless the answer keeps speech); effects/filter are generic (flash/shake on ≤ 4 strong
  beats + warm/vivid filter; cross-fade + film filter; light filter) — the model maps them to the app's own menus and its knowledge (§136/§145).
- Aspect: platform words (Instagram/Reels/TikTok/Shorts/story 9:16, YouTube 16:9, square 1:1), else all-portrait 9:16, all-landscape 16:9.
- Questions (only these, in this order, ONE per call, ≤ 2 per edit, each with its own default so «باشه/آره/اوکی/هرچی خودت» accepts it):
  auto-picked clips > 8 («۸ تای آخر رو بذارم؟»); no music and not a vlog («آهنگ خاصی مدنظرته، یا خودم یه آهنگ … از کتابخونه‌ی خود ویرایشگر
  بذارم؟»); style mutes, talking unknown and a clip ≥ 8 s has audio («صداشون رو قطع کنم که فقط آهنگ باشه؟»); no platform and mixed/unknown
  orientation («عمودی نُه به شونزده بسازم؟»). Anything the user said is never asked (listed as «user fixed»). After 2 answers the rest take
  their defaults.
- Answer to the model: `SAY:` the one sentence «این کار رو می‌کنم: …» (numbers in words, one full stop) to say with `say` while starting;
  or `ASK:` the plan + the one question for `ask_user`, then `edit_plan` again with `answers «key=reply»`; or `START:` (already announced).
  Then the plan line (style, length, aspect, clips, clip audio, music, level), the cut times, the pieces (clip from+length), effects/filter
  and the generic steps (import, ratio, mute, music, set_value timeline + Split per cut, trim, effects, Export, wait until saved).
- Prompt (`Tools.HANDS_RULE`, task route only): for any video request call edit_plan first, never wait for detailed commands, ask nothing
  the director decided. `edit_plan` is read-only (AgentRunner readOnly, Memory notActions); CapabilityRegistry entry with MEDIA_READ.
Not proven: no real editor run on a phone (CapCut/InShot not on CI); whether a clip holds speech is not detected (asked or told); the
model's mapping of generic effect names to an app's menus.
Tests: `EditDirectorTest` (vague detection; user-fixed style/length/aspect; yes table; beat cuts at 90/120/128/150/174 BPM all on beats
within 0.5–1.5 s; strong-beat preference; grid and gap fallback; piece assignment; vague + music ⇒ BEAT 15 s 9:16 muted, no question, one
spoken sentence; no music ⇒ one question, «باشه» ⇒ library default, song name ⇒ find_file; question order and the cap of 2; speech
keep/mute; style and length from the material; declarations and prompt).

## 145. A tutorial becomes a learned workflow of the app, replayed with the same hands — `Tutorial` (pure), `app_memory op=tutorial|step`
2.32.46 (vc136), code `e3e30bc`. Owner 2026-12-25 13:20: if Velora has seen a tutorial (a video/link the user shares, a screen recording, a
web how-to) it learns the steps and then does that edit itself; a step it cannot match on screen ⇒ one short question. No per-app tool.
Map before the change: no video/transcript tool existed in the app (GeminiClient only sent audio for STT); web reading = open_url +
read_page (screen text); app knowledge (§136) stored ≤ 240-char recipes. Reused and extended:
- Sources (`Tutorial.sourceOf`): YouTube link (watch/shorts/live/youtu.be) → Gemini `fileData.fileUri` (the model watches it); other
  http(s) page → fetched (OkHttp) and `Tutorial.htmlText` (scripts/styles/tags removed, ≤ 20 000 chars); a file id (find_file/pick_file:
  screen recording, downloaded tutorial video, screenshot) → `inlineData` up to 14 MB (`TOO_BIG` above — honest, asks for a link or a
  shorter recording); `page` → the read_page text of the screen (password screens refused as before). A link pasted in Velora's chat
  reaches the model as text.
- Extraction: one `GeminiClient.mediaText` call (quick/lite chain, 150 s cap) with `Tutorial.prompt`: JSON steps {do: tap|long_press|swipe|
  drag|pinch|set_value|type|choose|wait|other, target = the control's label as written in the app, value}, ≤ 20, UI only. `Tutorial.parse`
  is lenient (code fences, prose, unknown act ⇒ other) and `clean` drops any part with an e-mail/handle, a link or a digit run ≥ 5.
- Storage: the app is the one the tutorial names (or the user said), resolved to an INSTALLED package (`APP_NOT_INSTALLED` ⇒ steps shown,
  nothing stored); ONE `AppKnowledge.Kind.WORKFLOW` entry «goal» → «1) tap «New project» | 2) … | n) …» (≤ 720 chars, cut at a whole step;
  weight 1.3; source «tutorial»), through the same §136 privacy check, caps, version marking and JSON file. It appears in the app's
  knowledge block like any entry.
- Replay: `app_memory op=step key=<goal> n=k` matches step k's target against the current screen's labels (exact → prefix → contains →
  ≥ 60 % word overlap) and answers «[index] label — do it with the hands, then n=k+1», or `NOT_ON_SCREEN` ⇒ one scroll/screenshot, then
  ONE `ask_user` «تو آموزش این‌جا «X» رو می‌زد، ولی رو صفحه پیداش نمی‌کنم؛ کجاست، یا ازش بگذرم؟» (the answer's way is saved with op=wrong +
  fix; «skip» ⇒ next step), or `DONE` (finish only with on-screen evidence). A replayed workflow gets the task's ✓/✗ (`AppKnowledgeHub.used`)
  and is dropped after 2 failed tasks like any wrong knowledge (§136).
Not proven: a real YouTube/web/screen-recording extraction on a phone (needs the network and the model; not on CI), a tutorial in a
different app language than the installed app's UI, recordings larger than 14 MB (Files API upload not built), sharing a link INTO Velora
from another app (no share target; paste it in the chat).
Tests: `TutorialTest` (source kinds; HTML text; prompt; lenient parse + privacy clean + 20-step cap; stored round trip ≤ 720 and cut at a
whole step; WORKFLOW stored/JSON/block/dropped after 2 failures, recipe still cut at 240; on-screen match table; replay text and the question).

## 146. A video edit is done only when the edit exists; bystanders get silence; microphone mute mode — `EditCheck`, `BystanderQuiet`, `MicMute` (pure, `Policy23247.kt`)
2.32.47 (vc137), code `f49575b` + `91d10e5` (Settings rows moved). Owner phone report 2026-12-25 22:34 (SM-A266B, 2.32.46): «I asked it to edit my video. It could not pick
the video itself; I selected it. The only thing it did was save the same video again.» + 22:36: Velora reacts to bystanders («صداتو
نشناختم» while only other people talk) and needs a mute mode. No hamzad-reports file exists for the edit run (newest report
2026-12-25T125550Z, an STT exception; reports are written only for exceptions / `Reporter.problem`, and 2.32.46 had no problem call on the
edit path), so the edit root causes are from the code:
- (a) `edit_plan` without clips read only `files.recent("video", 3 days, 30)`; an older video ⇒ `NOT_FOUND … pick_file`.
- (b) `pick_file`'s answer ended «حالا share_file با همین شناسه بزن», and `share_file`'s single-file answer is the messaging text («press send,
  finish when the message is in the chat»). A video edit had no goal in GoalGate §118; «ذخیره» in the request made it SAVE, which any OK
  tap satisfies. So pick → share into the editor → tap Export/Save → «ساخته شد» was accepted with no Split, no music, the unchanged video.

**a — the clips without the user.** `edit_plan` with no clips: newest videos of 3 days (up to 30, the §144 «which clips?» rule), else the
newest of 30 days, else the newest of any age (`EditCheck.RECENT_DAYS`). The answer lists id, length, name and date and ends with
`EditCheck.IMPORT_AND_GATE`: import with `share_file` (ids, app = the named or an installed editor), never ask the user to pick; if the app
takes no share: its New project / + / Import and the newest item. `share_file` of a video while this task has an edit plan answers as an
import (no «send» text). `FileActions.share`: when the named app takes no ACTION_SEND of the type, ACTION_EDIT then ACTION_VIEW with that
package (`EditOpen`, general intents, no per-app code). `pick_file` in an edit task points to `edit_plan clips=<id>`.

**b — export gate (before the tap).** While this task has an edit plan, a tap / tap_xy whose label is Export / Save / خروجی / ذخیره /
اکسپورت (`EditCheck.isExport`, whole label) is pressed only if `EditCheck.beforeExport` passes: a plan of ≥ 2 pieces needs ≥ 1 Split tap,
or the screen's «a / b» clock shows a total that differs from the source by > 0.6 s (the app's own trim/auto-cut); planned music needs an
Audio / Music / Sounds / آهنگ control used. Filters/effects are counted but not enforced (names differ per app). Blocked ⇒
`BLOCKED_EXPORT` naming the missing step; the second block tells the model to ask ONE short question and never claim a made video.
Split / Music / Filter / Delete taps and `set_value kind=timeline` results are counted from the controls actually used.

**c — the saved file is not the source.** GoalGate gets `EDIT` for an edit order (ادیت/تدوین/ویرایش/مونتاژ + ویدیو/کلیپ/فیلم/ریلز,
«ویدیو بساز», «ادیتش کن»; not a how-to question); it replaces SAVE/SEND. A success claim is judged after `AgentRunner.goalEditLook` →
`ActionExecutor.editOutputProbe`: the newest video saved since the task began (≤ 8 s wait), not one of the sources, vs. the sources:
same sha256 (computed only when a size matches), or same size + length, or same length (± 250 ms) as a source or their sum while the plan
asked for ≥ 1 s different ⇒ `SAME_AS_SOURCE`; none ⇒ `NO_OUTPUT`; only `EDITED` is «[تأییدشده]». First miss ⇒ the model is told to really
run the plan; second ⇒ honest «ویدیو رو ویرایش نکردم؛ فقط همون ویدیوی قبلی دوباره ذخیره شد.» / «ویدیوی ویرایش‌شده‌ای ذخیره نشد.».
Every block and every non-edited output writes `Reporter.problem("edit", …)` so the next phone run leaves a report.

**d — bystanders.** Evidence (reports 2026-12-24T140434Z, 171241Z, 212550Z, 2026-12-25T125550Z, last 128 log lines each): the wake
listener decoded 56–77 sentences of other speech per 128 lines; wake hits at owner score 0.25 / 26 frames, 0.44 / 109, — / 0 frames all
«continue» (the wake check drops only «clearly other» with ≥ 200 voiced frames; a 1.4–2.1 s name clip has 26–109); 20:42:13 a
conversation captured 4.0 s and 9.6 s of others (owner track §109: no owner window, scores 0.03–0.40) and said the §83 background line.
Root cause: a false wake (or an open follow-up window) gives any voice a full turn; OwnerGate then says UNSURE/SHORT ⇒ REPEAT, once per
conversation (§87), and every new false wake is a new conversation. Rule now: the REPEAT line «صدات رو درست نشناختم…» is said only to an
addressed turn — the wake turn, the opening command of a conversation the name or a button opened (no turn accepted yet), or words that
start with the wake name (`BystanderQuiet.addressed`) — and at most once per 90 s across conversations (`REPEAT_GAP_MS`); any other
failing turn is silent (the existing silent-ignore path). Background audio that the voice check calls «other» (owner track §109 / §101
probe) gets no line: listen once more, then close quietly. OwnerGate, the wake-hit rule and the §109/§143 thresholds are unchanged (the
0.25 wake hit closed quietly already; changing the 200-frame rule would need more owner name clips than the reports hold).

**e — microphone mute mode.** `Prefs.micMuted` / `micMuteKeep`. Ways in: Settings › حریم خصوصی و امنیت › «میکروفون خاموش» (+ «خاموش ماندن
پس از راه‌اندازی»; ids lock.mute / lock.mutekeep — on the voice page they overflowed the screen), the notification buttons, the quick-settings tile «میکروفون ولورا» (`MicTileService`), and the voice order «میکروفون رو
خاموش کن» / «مایک رو ببند» / «دیگه گوش نده» (`MicMute.isMuteCommand`, local, after the owner gate, not for a guest). While muted: the wake loop
releases the mic and does not arm (`WakeWordService.resumeListening`), `startVoiceSession` refuses (overlay: «میکروفون ولورا خاموش است…»),
an open conversation is closed when muted from outside; typing still works. State: the wake notification reads «میکروفون ولورا خاموش
است» with «روشن کردن میکروفون» (else a separate low notification), the tile is inactive with subtitle «خاموش». Turning it on: button,
tile or Settings only (never voice). Process start clears the mute unless «keep» is on (`MicMute.onStart`).

Not proven on a phone: CapCut/InShot accepting the share/EDIT intent, the export label and the «a / b» clock in each editor, the saved
file landing in MediaStore within 8 s, the Samsung quick-settings tile and notification buttons, how often the 90 s rule still lets a
bystander false wake speak once.
Tests: `Policy23247Test` (edit requests and the EDIT goal; gate verdicts and honest lines; recency windows and EditOpen; labels; screen
clock; export gate table; output vs source table; addressed / rate limit; others' background; OwnerGate unchanged; mute command table;
mute state and the Settings rows).

## 147. Making a video goes through the edit director; every media «done» needs a new file (ARTIFACT_NEW) — `MakeVideo`, `ArtifactCheck` (pure, `Policy23248.kt`)
2.32.48 (vc138), code `a52f018` (a–d) + `a7e07bf` (e). Owner phone report 2026-12-26 14:28 (SM-A266B): «When I ask it to MAKE a video it just
saves a video and says it made it» — the request was «یک ویدیو تبلیغاتی بساز». hamzad-reports: the newest report,
`nonfatal/31b85e319477/2026-12-26T103323Z` (14:03 Tehran, a music turn ending in model.chain 503s), says app 2.32.46 (136) ⇒ the 14:28
turn most likely ran 2.32.46, before §146; there is no report of the 14:28 turn itself (2.32.46 had no problem call on this path).
Root causes from the code (2.32.46 and 2.32.47 alike):
- The §146 make pattern was `(ویدیو|کلیپ|…)\S*\s+(بساز|درست کن…)` — the verb had to follow the noun directly. «ویدیو تبلیغاتی بساز»,
  «یه ویدیوی کوتاه برای کافه بساز», «یه تیزر بساز» did not match ⇒ no EDIT goal; with no download/play/send/save word GoalGate §118 required
  nothing ⇒ any finish or text «ساختم» was accepted (on 2.32.46 there was no EDIT goal at all).
- RequestRoute: 4 words, no in-app verb ⇒ QUICK; the quick tools have no `edit_plan` (camera / global_action / open_app), and the
  quick rules had no «make a video» line.
- A reply «ویدیو رو ساختم» was compared with an output only when the request's words gave EDIT.

**a — make orders.** `MakeVideo.isMakeRequest`: a make verb anywhere (بساز / بسازی / بسازم / درست کن / تولید کن / آماده کن / make / create /
produce / generate) and a video word (ویدیو، کلیپ، ریلز، فیلم، استوری، موشن، اسلایدشو…), or a promo piece (تیزر، تبلیغ، پرومو، promo, ad) that
is not text or a picture (متن، کپشن، پوستر، بنر، عکس…); containers (پوشه، پلی‌لیست، یادآور، کانال…) and how / can-you questions are not.
`EditCheck.isEditRequest` includes it ⇒ GoalGate EDIT (SAVE/SEND dropped; PLAY dropped unless a strong play word), `edit_plan`, the §146
export gate and output check; `RequestRoute.classify` ⇒ TASK («video make/edit (§147)»).

**b — promo style.** `EditDirector.Style.PROMO` (تبلیغ، تیزر، پرومو، promo، معرفی محصول، کمپین، فروش، حراج، تخفیف، برند، محصول): 15 s; the hook
shot first with a headline 0–2 s; 0.8–2 s cuts (on beats when a song with a clear pulse is given, else every 1.5 s); the editor's
energetic library track (no music question); captions optional; the last 2.5 s piece is a call-to-action end card. Text: «برای X» in the
request names X and nothing is asked; otherwise ONE question with its own default — «روی ویدیو اسم چه برند یا محصولی رو بنویسم؟ اگه بگی
«باشه»، یه متن کلی می‌ذارم: «پیشنهاد ویژه» و آخرش «همین حالا سفارش بده».» (answers key `text`). The plan's `text:` line names each overlay;
the export gate also needs a Text control used for a promo (`Progress.textPlanned/textTaps`, `EditCheck.isText`: Text / متن / Caption /
عنوان / Title…), else BLOCKED_EXPORT «متن (دکمه‌ی Text/متن خود اپ…)».

**c / e — one general check: ARTIFACT_NEW (roadmap review 2026-12-26 14:40).** Not a goal per media type: `ArtifactCheck.need(text)` gives
a kind (VIDEO / IMAGE / AUDIO — only which MediaStore collection to read) and a verb (MAKE / EDIT / SAVE) for any make / create / design /
edit / save order with a video, image or audio word. Not media-producing: an in-app save without the phone named («این پست رو تو اینستا
ذخیره کن» = a bookmark; «… تو گالری ذخیره کن» is a file), a past state («ویدیویی که ذخیره شد»), contacts / notes / containers, how-questions,
«عکس بگیر» / «اسکرین شات بگیر» (capture, not make/save). GoalGate adds `ARTIFACT` (with the need) to the request's goals. A success finish
or text needs proof: `ActionExecutor.artifactProbe` (newest file of the kind modified since the task began − 60 s, size > 0, ≤ 6 s wait)
compared with the task's files that existed before it (`FileActions.known()` + edit sources): same sha256 (only when a size matches), or
same size and length (± 250 ms) ⇒ `ARTIFACT_SAME`; none ⇒ `ARTIFACT_NONE`; no media access ⇒ `ARTIFACT_UNKNOWN`; only `ARTIFACT_NEW`
proves it. Other proofs of a new file count too: §146 `edit_output` «[تأییدشده]», a checked `download_file`/`await_download`, the app's own
screenshot (`global_action` «[تأییدشده]» اسکرین…). A reply that claims a made / edited / saved file («ویدیو رو ساختم»، «عکس ذخیره شد») in a task
without that need gets the same ARTIFACT check with the claimed kind (`GoalGate.withClaim`); a text-only reply with no phone action is
checked only when it claims a file (an honest «نمی‌تونم…» passes). The first blocked claim of a task sends `Reporter.problem("claim_blocked",
"unmet … kind=… verb=… evidence=…")`.

**d — the honest sentence replaces the success sentence.** First block: the model is told what is missing (ARTIFACT_NEW / the edit). Second:
make-video ⇒ «ویدیو رو نساختم؛ <فقط یه ویدیو ذخیره شد و هیچ برش و ویرایشی روش انجام نشد | فقط همون ویدیوی قبلی دوباره ذخیره شد | ویدیوی
تازه‌ای ذخیره نشد | هنوز ویرایشی انجام ندادم>. با تازه‌ترین کلیپ‌هات یه ویدیوی (تبلیغاتی) کوتاه با برش، آهنگ و متن توی ویرایشگر بسازم؟»; other media
⇒ «<عکس|ویدیو|فایل صوتی> ذخیره نشد؛ فایل تازه‌ای توی گوشی ندیدم. دوباره امتحان کنم؟» / «… رو نساختم؛ …» / «… رو ویرایش نکردم؛ …» / «فقط همون …
قبلی دوباره ذخیره شد»; an edit order keeps the §146 lines. Prompts: task rule «ساختن ویدیو (§147)» (+ the same for image/audio), quick rule
«ساختن یا ادیت ویدیو … فقط escalate؛ هرگز با ذخیره/ضبط ویدیو نگو «ساختم»».

Behaviour change to know: «این عکس رو ذخیره کن و بعد بفرست» now also needs a new image file (Policy23229Test table updated); an in-app
«Save» that writes no file ends with the honest line instead of «ذخیره شد».
Not proven on a phone: a real promo in CapCut/InShot (Text tool label, end card), MediaStore seeing the new file within 6–8 s on One UI,
how often an app's own save writes to a folder MediaStore indexes late; whether the owner answers the closing question in the same conversation.
Tests: `Policy23248Test` (make-request table; EDIT goal + TASK route; saved-video-is-not-made gate and honest lines; claim guard; ARTIFACT
need table incl. exclusions; compare table; gate blocks success wording + screenshot proof; claimed kinds; promo style / one question /
overlays / end card; subject and answers; export needs text).
