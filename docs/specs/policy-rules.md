# Velora policy rules (from 2.32.7)

> **قانون صاحب پروژه (اجباری):** رفتار با «قانون کلی و یک نقطه‌ی تصمیم» درست می‌شود، نه وصله‌ی تک‌جمله‌ای. هر استثنای تازه فقط با شاهد
> از لاگ و فقط داخل جدول قانون همین سند. تست‌ها جدولی‌اند (قانون × ورودی): `Policy2327Test`، `Policy2328Test`، `Policy2329Test` (۲.۳۲.۹: §7–§11).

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
