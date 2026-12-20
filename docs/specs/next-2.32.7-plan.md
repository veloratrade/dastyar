# Velora 2.32.7 — plan for the next agent (NOT started in code)

Status (2026-12-20 18:31 Tehran): `main` = **2.32.6 (vc96)**, merge 886b3de7 (PR #20). Work on 2.32.7 was started by an agent and **cancelled by the owner before anything was pushed** — no branch `hark-2.32.7`, no PR. Everything below is the agreed scope. Nothing here is tested on the phone.

## خلاصه‌ی فارسی
- **قانون کلی صاحب پروژه (اجباری از این به بعد):** رفتار را با «قانون کلی / یک نقطه‌ی تصمیم» درست کن، نه با وصله‌ی تک‌جمله‌ای یا استثنای موردی. هر استثنای تازه فقط با شاهد از لاگ و داخل جدول قانون. وقتی عمومی شود، وصله‌های موردی باگ بیشتر می‌سازند.
- **باگ ۱ — قفل صدا (اثبات‌شده از لاگ):** با «فقط به صدای من جواب بده» روشن، صدای نفر دوم جواب گرفت. لاگ ۱۸:۱۷:۳۷: `owner-lock: session start unsure → accepted, verify on next clean turn` ⇒ دستور اول هر جلسه با امتیاز «نامطمئن» عمداً پذیرفته می‌شود (طراحی ۲.۳۲.۲).
- **باگ ۲ — سلام‌های عجیب:** «جانم؟ دوباره «آهنگ» بذارم؟» (سؤال بله/نه با گیومه) و «جانم؟ درباره‌ی پخش آهنگ بهرام از گوشی بگو.» (متن خام حافظه به‌صورت دستور). سلام‌ها هم طولانی‌اند (hit→listening ۴ و ۶٫۷ ثانیه).
- **باگ ۳ — نفی:** دکمه‌ی آهنگ ← «چه آهنگی بذارم؟» ← کاربر: «آهنگ نذار» ← باز آهنگ پخش شد. کلمه‌ی «آهنگ» دیده شد، «نذار» نه.

## Rules to implement (English)
1. **One speaker gate.** Every input path (wake command, follow-up turn, barge-in, during-task, yes/no confirm, queued request, guest pass) goes through one `OwnerGate.decide(clip, ctx)` with one rule table:
   - VERIFIED → act. UNSURE → ask once «صدات رو درست نشناختم، یه بار دیگه بگو؟» and re-score; never act/answer personally on UNSURE. REJECTED (clean audio, ≥ ~60 frames) → ignore silently, log. Unscorable (too little speech, < ~1 s voiced) → ask to repeat a bit longer. Contaminated (over Velora's voice / music / earcon / barge-in) → score the clean part after Velora stops or re-capture; **"not scored" never means owner**.
   - Remove the scattered lenient branches: (a) session-start UNSURE accepted, (b) "clearly another voice" only with ≥200 frames in conversation turns, (c) contaminated → accepted as owner, (d) wake-hit check "continue … (never rejected)" under playback, (e) bare-name wake where the following command may come from another person.
   - Guest pass «به این صدا جواب بده» must keep working. Trade-off to document: the owner may sometimes be asked to repeat.
2. **One output policy** for everything Velora says on its own initiative (greetings, fallbacks, confirmations, quick lines), checked in one validator: short statement or open question; never a yes/no question unless actually confirming an action; never quote internal memory/topic/tool text; no markers or quote marks; ≤ N words / ≤ ~1.5 s audio. Greetings built from structured slots that must pass the validator; on failure → «جانم؟». Fold the 2.32.5/2.32.6 phrase special-cases into this rule.
3. **One action-safety rule.** Any action from uncertain or contaminated input is confirmed once (one rule, no per-command lists).
4. **One negation/cancel rule**, applied before every intent / fast-path match (FastPath, MusicIntent, RequestRoute, ShortcutAsk): a negated imperative (نذار/نزن/نکن/نمی‌خوام/ولش کن/بی‌خیال/لازم نیست …) or a cancel phrase never triggers the action. An answer to any question Velora asked (shortcut ask, confirm, clarification) is checked for cancel/refusal first → cancel pending action + short «باشه.». A shortcut's intent is only a hint, never forced.
5. **Logging:** per turn in the short app log: owner-lock decision with score / frames / clean ms (today only the full diag has scores).

Write `docs/specs/policy-rules.md` (the rule tables) and add to `skills/README.md` as a standing rule: *prefer general rules over special cases; add a case only with evidence and inside the rule table.* Tests must be table-driven (rules × inputs), not single phrases.

## Delivery
Branch `hark-2.32.7` from `main`, versionName 2.32.7 / versionCode 97, PR → main, CI green (unit tests + signed APK CN=Dastyar). **Do not merge without the owner's explicit approval for that version.** Write `docs/specs/device-2.32.6-fixes.md` (evidence → cause → fix → test; proven vs hypothesis; untested; not done) and update HANDOFF-NEXT.md + skills/README.md.

## Evidence
- `docs/specs/evidence/device-2.32.6-app-log-18-17.txt` — owner-lock "session start unsure → accepted" (18:17:37) and both bad greetings.
- The «آهنگ نذار» case came from the owner's verbal report (no log yet). Ask for «کپی گزارش صدا» after reproducing; 2.32.6 logs text/route/action per turn.

## Device test steps (after 2.32.7)
1. Lock on. Owner wakes; a second person gives the command → no answer/action (log: REJECTED/UNSURE + re-ask).
2. Second person talks mid-conversation and during a task → ignored.
3. Owner guest pass «به این صدا جواب بده» → guest works for 5 min.
4. Music shortcut → «چه آهنگی بذارم؟» → «آهنگ نذار» / «بی‌خیال» → «باشه.», no music.
5. Bare «سارا» several times → only short natural greetings, never yes/no, never memory text; listening starts within ~1.5 s.
