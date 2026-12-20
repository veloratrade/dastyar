# Velora policy rules (from 2.32.7)

> **قانون صاحب پروژه (اجباری):** رفتار با «قانون کلی و یک نقطه‌ی تصمیم» درست می‌شود، نه وصله‌ی تک‌جمله‌ای. هر استثنای تازه فقط با شاهد
> از لاگ و فقط داخل جدول قانون همین سند. تست‌ها جدولی‌اند (قانون × ورودی): `Policy2327Test`.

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
