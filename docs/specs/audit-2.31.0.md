# Velora 2.31.0 (versionCode 89): robustness audit after 2.30.1

> **خلاصه‌ی فارسی:** ۲.۳۰.۱ روی گوشی کاربر (SM-A266B، اندروید ۱۷) پشت‌سرهم بسته می‌شد و اپ با این‌که «ولورا» در تنظیمات
> دسترس‌پذیری روشن بود می‌گفت «دسترسی را روشن کن». علت ریشه‌ای هر دو یکی بود: یک regex در `SpeechClean.kt` که «}» آزاد داشت.
> جاوای رومیزی (تست‌ها) آن را می‌پذیرد ولی موتور regex اندروید (ICU) نه؛ پس اولین استفاده از پاک‌کن یادداشت لحن اپ را می‌کشت و
> اندروید سرویس دسترس‌پذیریِ کرش‌کرده را «روشن ولی قطع» نگه می‌داشت. در ۲.۳۱.۰: regex درست شد، یک لایه‌ی بی‌خطر دورش گذاشته شد،
> همه‌ی regexهای برنامه با خود ICU سنجیده می‌شوند، گزارش خطا روی گوشی ذخیره می‌شود و چند ایراد دیگر (سهمیه‌ی 429، قفل سخت،
> اعلان، فوکوس صدا) رفع شد. ظاهر برنامه عوض نشده؛ فقط چند متن. **هیچ‌کدام روی گوشی آزموده نشده.**

## 1. Root causes

### 1.1 Crashes in 2.30.1 (fatal, every chat message / spoken reply)
`StageDirections.brackets` (SpeechClean.kt) contained `Regex("\\{([^{}\\n]{1,$MAXC})}")`: the closing `}` is not escaped.
`java.util.regex` on the desktop JVM treats a lone `}` as a literal, so every JVM unit test passed. Android's `java.util.regex` is
backed by **ICU**, which rejects it (`U_REGEX_RULE_SYNTAX`). The pattern sits in the `StageDirections` object initialiser, so the
first call (`ChatStore.add`, `Speaker.speakImpl`, `AgentService.onReply`) threw `ExceptionInInitializerError` → process death.

### 1.2 "Enable Accessibility" while it is ON
Consequence of 1.1 plus two status sources that disagreed:
- When an accessibility service's process crashes repeatedly, Android keeps it in `ENABLED_ACCESSIBILITY_SERVICES` (shown ON in
  Settings) but does not bind it again until the user toggles it off/on.
- The main-screen banner and Settings read the *enabled* list ("ON"), while the mic button read `AgentService.instance`
  ("connected") → the app asked the user to turn on something that Settings showed as on.

## 2. Fixes (code)
| fix | where | tests |
|---|---|---|
| Escape the `}` (`\\}`); every regex in the app now passes ICU | `SpeechClean.kt` | `V2302AuditTest.stageDirections_braceNoteRemoved_andPatternIcuSafe`, `RegexInventoryTest` |
| `SafeSpeechText` wrapper: if the sanitizer ever fails to initialise, the text is kept as is and one line goes to «عیب‌یابی صدا» — display/speech/chat never crash | `SpeechClean.kt`; callers `AgentService`, `Speaker`, `ChatStore`, `LiveTts`, `Natural` | `V2302AuditTest.safeSpeechText_neverThrows`, `RobustnessFuzzTest` |
| One accessibility status: `A11yCheck.state()` = RUNNING / STARTING (6 s grace) / ENABLED_NOT_RUNNING («یک بار خاموش و روشن کن») / DISABLED («تنظیمات محدودشده») used by banner, onboarding, settings and mic | `A11yCheck.kt` (new), `MainActivity`, `OnboardingActivity`, `SettingsActivity`, `Perms` | `V2302AuditTest.a11y_*` |
| Crash-proof `onServiceConnected`: core init failure is recorded (not fatal); optional subsystems guarded one by one; coroutine scopes get a logging `CoroutineExceptionHandler` | `AgentService.kt`, `DastyarApp.kt` (`safeHandler`, `recordRecovered`) | — (Android-only paths) |
| Crash reports on the phone: last 5 in `files/crashes/`, fatal + recovered; error count in «عیب‌یابی صدا», buttons «کپی گزارش خطا» / «ارسال گزارش خطا»; voice report gets a crashes section | `CrashLog.kt` (new), `DastyarApp`, `AudioDiag`, `AudioDiagActivity` | `V2302AuditTest.crashLog_keepsLastFive_andLegacy` |
| 429 fallback chain: a per-minute 429 rests that model for the server's `retryDelay` (5–60 s, default 30 s) and the request moves to the next model; rested models are still tried last (never "no attempt"); «سهمیه‌ی امروز تموم شد» only when **every** model hit its daily limit, otherwise «کمی بعد» | `ModelQuota.kt`, `GeminiClient.kt` | `V2302AuditTest.quota_*`, `stt_backupModel` |
| Strict lock: `say` / `wait` (harmless) allowed on the lock screen like media | `VoiceSecurity.kt`, `SpeakerId.kt` | `V2302AuditTest.strictLock_sayAndWaitAllowed` |
| Notification action «پایان گفت‌وگو» handled before re-entering the foreground (could fail on Android 14+ when mic FGS was not allowed) | `MicHoldService.kt` | — |
| Audio focus re-requested on resume / next / previous after another app took it | `LocalPlayer.kt` | — |
| Null race in follow-up listening (reply question read after the field was cleared) | `AgentService.kt`, `AgentRunner.kt` | — |
| 2.31.0 extras: backup barge-in listener (`legacyBargeIn`) no longer throws if `AudioRecord` construction / `startRecording` fails (mic permission revoked, mic busy) — it logs and skips barge-in for that turn | `AudioCapture.kt` | — |
| Removed unused prefs `speakSteps`, `lastReply` (stored values are simply ignored) | `Prefs.kt` | full suite |

Not changed: `orbTints` is **used** (per-orb tint via `Prefs.orbTint/setOrbTint` → `OrbArt`, `SettingsActivity`) and stays.
`set_alarm`'s `label` parameter is already declared in the tool schema (`Tools.kt`, «اختیاری: برچسب») and read by
`ActionExecutor.setAlarm` → no change needed.

## 3. New guards
- `RegexInventoryTest` (JVM): lint rules where ICU is stricter than Java (bare `{`/`}`, unbounded look-behind), applied to (a) every
  static `Regex`/`Pattern` field found by reflection, dumped to `app/build/regex-inventory.txt`, and (b) every regex literal in
  `src/main/java`. In 2.31.0 the source scan uses a char-by-char Kotlin string scanner (`KotlinRegexLiterals`); the previous
  regex-based scanner overflowed the stack on long string literals.
- `skills/tools/icu_regex_check.py all .` compiles both sets with the **real ICU library** (libicui18n via ctypes). 2.31.0 result:
  246 source literals, 70 static patterns, 0 failures. Run it before every release.
- `RobustnessFuzzTest` (speech pipeline, pronunciation dictionary, memory migration with garbage input never throw) and
  `SettingsPagesTest` (all settings pages + drawer build, draw, tap, search without exceptions).

## 4. Deferred / by design
- **Voice and typing control require the Accessibility service** (reading the screen, tapping, typing). This is by design and cannot
  be removed; 2.31.0 only makes its real state visible and tells the user the exact fix («یک بار خاموش و روشن کن» when it is ON but
  not running, «تنظیمات محدودشده» when it is OFF on a sideloaded install).
- The Android-only fixes (service start-up guards, notification action, audio focus, mic open) have no JVM test; they need the
  device check below.

## 5. Device check for 2.31.0 (not done — nothing here is device-tested)
1. Install over 2.30.1. Open Velora: no crash; the banner must not ask for Accessibility if the service runs. If it says
   «روشن است ولی کار نمی‌کند», toggle Velora off/on once in Accessibility.
2. Send a chat message and ask something by voice: answer shown and spoken, no «ولورا متوقف شد».
3. «عیب‌یابی صدا»: error count should be 0; if not, «کپی گزارش خطا» and send it.
4. Many requests in a row (to hit per-minute 429): Velora should switch model and never say the daily quota is over unless it is.
5. Strict lock on, phone locked: «بگو سلام» / music should work; anything else asks to unlock.
6. Play music, open another audio app, come back, say «ادامه بده» / «بعدی».
7. Notification «پایان گفت‌وگو» ends the conversation.
