# Velora (دستیار) — guide for agents working on the UI

> **خلاصه‌ی فارسی:** این پوشه راهنمای ایجنت‌های بعدی است. ولورا یک دستیار صوتی فارسی برای اندروید است با ظاهر مشکی‌وطلایی.
> قانون‌های کاربر: ماکاپ = مشخصات دقیق پیکسلی؛ لوگو و واترمارک همیشه بُرش شفاف، بدون قاب؛ میکروفون حلقه‌ی طلایی توخالی؛
> هنر واقعی و عکس‌گونه، هرگز کارتونی؛ اُرب = خودِ نشان سربرگ (نسخه‌ی B) که هنگام بیدار شدن به وسط صفحه می‌آید و بزرگ می‌شود
> و بعد برمی‌گردد؛ کل صفحه بدون اسکرول در یک صفحه‌ی گوشی جا شود؛ فونت وزیرمتن و اعداد فارسی؛ شخصی‌سازی گفتگو به سبک تلگرام.
> روش کار: برش ماکاپ ← تصویر ترکیبی ← مقایسه‌ی کنار‌به‌کنار ← تأیید کاربر ← فقط بعد پیاده‌سازی ← رندر CI (حداقل دو دور)
> ← افزایش نسخه ← APK امضاشده (CN=Dastyar) که روی نسخه‌ی قبلی نصب شود. همیشه شاخه‌ی جدا و PR؛ بدون تأیید کاربر هرگز merge نکنید.
> **کار بعدی از `docs/HANDOFF-NEXT.md` شروع می‌شود؛ قانون‌ها در `docs/specs/policy-rules.md`.** ۲.۳۲.۴۱: §134–§139 «دست‌وپای همگانی» برای هر اپی، بی ابزار مخصوص اپ: یک برنامه‌ریز و یک اجراکنندهٔ حرکت (تپ، دوبار تپ، نگه داشتن به مدت دلخواه، کشیدن در هر مسیر با سرعت و مکث اول/آخر، دو انگشت برای بزرگ‌نمایی و چرخاندن)، set_value برای گذاشتن دقیق اسلایدر یا تایم‌لاین ویدیو روی یک مقدار/زمان با خواندن دوباره و اصلاح، صبر تا آمدن/رفتن یک متن یا آرام شدن صفحه، find_beats برای زمان ضرب‌های آهنگ، اشتراک چند فایل با هم، و لایهٔ دانش خودآموز هر اپ (برای هر بسته و نسخه: صفحه‌ها، کنترل‌ها و دستورالعمل‌های کارکرده؛ استفادهٔ دوباره، اصلاح با شکست، سقف اندازه، بی هیچ اطلاعات شخصی، قابل پرسیدن با «چی درباره‌ی … یاد گرفتی؟») (`docs/HANDOFF-2.32.24.md` §16). ۲.۳۲.۴۰: §131–§133 گزارش خودکار مشکلات (کرش، ANR، کرش بومی، بسته‌شدن ناگهانی، خطای غیرکشنده) بی کار کاربر به مخزن خصوصی hamzad-reports، بی هیچ اطلاعات شخصی و بی متن حرف‌های کاربر، با سقف هر دستگاه (`docs/crash-reports.md`، `docs/HANDOFF-2.32.24.md` §15). ۲.۳۲.۳۹ (آزمون گوشی ۲.۳۲.۳۸): §126 آهنگ پخش‌کنندهٔ خود ولورا وقتی بیدارباش گوش می‌دهد دیگر آرام/بلند نمی‌شود (فقط نوبت گفت‌وگو)، §127 فایلی که مرورگر در Download دانلود کرده پیدا و بررسی می‌شود (دیگر «دانلود نشد» دروغ نیست)، §128 روی صفحه حرف خود کاربر (متن زنده) می‌ماند نه متن اصلاح‌شدهٔ هوش مصنوعی، §129 زیرنویس زنده فقط حرف صاحب گوشی (صدای تلویزیون/آدم‌های دیگر/محیط حذف)، §130 مدلی که پشت‌سرهم 503 می‌دهد طولانی‌تر کنار می‌رود (`docs/HANDOFF-2.32.24.md` §14). ۲.۳۲.۳۸: §124 وقتی §109 صدای آدم‌های دیگر را در ضبط پیدا کرد، هر دو درخواست رونویسی (با زمینه و نظر دوم §102) فقط حرفِ گوینده‌ی اصلی (نزدیک‌ترین و بلندترین صدا) را می‌خواهند؛ در CI حلقه‌ی بلندگو→میکروفون حالا تأخیر ثابت دارد (مثل گوشی). اجرای 51375181717 روی f5a47dc: API 30، 34 و 35 سبز و APK آزموده‌شده‌ی 2.32.38 ساخته شد (فقط یک اجرای سبز؛ آسیب صدای API 30 در شبیه‌ساز هنوز باز است). ۲.۳۲.۳۷: §123 پخش همان فایل دانلودشده/پیداشده با نشانی خودش (play_file)، فقط وقتی پخش خواسته شده و فقط با شروع واقعی پخش «پخش شد». ۲.۳۲.۳۴–۲.۳۲.۳۶: §121 شناسهٔ فایل (f1…) بعد از راه‌اندازی دوباره هم معتبر است (FileRef ماندگار در حافظهٔ رمزشده)، §122 دانلود واقعی با مدیر دانلود اندروید در پوشهٔ Download و بررسی خود فایل (کامل، صفحهٔ وب نیست)، بی دانلود تکراری؛ سرویس‌های پخش آنلاین پشتیبانی نمی‌شوند (`docs/HANDOFF-2.32.24.md` §12). ۲.۳۲.۲۹–۲.۳۲.۳۳ (شاخهٔ `feat/execution-core`): هستهٔ اجرا — §118 دروازهٔ هدف (باز کردن صفحه/برنامه انجام کار نیست؛ دانلود = فایلِ دیده‌شده، پخش = پخشِ تأییدشده، بار اول نگه‌داشتن و گفتن کمبود، بار دوم پیام صادقانه)، §119 رجیستری قابلیت‌ها (هر ابزار یک رکوردِ راست، برابر با اعلان‌ها و هندلرها)، §120 سقف قدم‌ها = تنظیم کاربر تا ۲۵ برای کارِ هدف‌دار؛ §116/§118 دستور دانلود فقط وقتی پخش می‌کند که پخش خواسته شده باشد (`docs/HANDOFF-2.32.24.md` §11). ۲.۳۲.۲۸: §117 آهنگ پخش‌کنندهٔ خود ولورا دیگر ریتمیک کم‌وزیاد نمی‌شود. ۲.۳۲.۲۷: §116 درخواست «هدف» است نه یک قدم؛ دانلود مثل آدم تا آخر. ۲.۳۲.۲۶: §115 «دانلود» نیت باز کردن صفحه است. ۲.۳۲.۲۵: §114 «اسکرین‌شات بگیر.» با نقطه هم بی مدل اجرا می‌شود. ۲.۳۲.۲۴: §113 وقتی §109 صدای دیگران را در ضبط دید، نوبت‌های قبلی به پرامپت رونویسی نمی‌روند (اجرای 51147826301: جملهٔ صدای دیگر در نوبت‌های قبلی بود و مدل همان را نوشت). ۲.۳۲.۲۳: §109 پایان ضبط با پایان حرف صاحب (پنجرهٔ «رفته» = نه صاحب و ≤ −۳ دسی‌بل)، §110 Telegram≡تلگرام، §111، §112 (`docs/HANDOFF-2.32.24.md`). ۲.۳۲.۲۲: لاگ تشخیصی پیکربندی پخش در precapture (§106) و ترتیب منبع ضبط (§107)؛ علامت «منبع مرده» بعد از ۵ دقیقه منقضی می‌شود (§108، تصمیم مالک)؛ فایل صوتی بیدارباش CI از اسم + فرمانِ ۳۰/۳۰ ساخته و پیش از داوری با STT ابری سنجیده می‌شود (`docs/HANDOFF-2.32.22.md`). ۲.۳۲.۲۱: §105 متن زندهٔ بلندِ نانهایی شاهد §102؛ فرضیهٔ برش pre-roll با WAV ذخیره‌شده در شبیه‌ساز رد شد؛ صدای API 35 با شاهد کرنل SKIP (`docs/HANDOFF-2.32.21.md`). ۲.۳۲.۱۸: آزمون شبیه‌ساز (API ۳۰/۳۴/۳۵) روی همان APK امضاشده؛ APK تحویلی فقط وقتی هر سه روی یک commit سبز باشند (بخش ۷ و `docs/HANDOFF-2.32.18.md`). ۲.۳۲.۱۷: رفع‌های لاگ گوشی ۲.۳۲.۱۶ — بستن ضبط «پس‌زمینه» فقط با سنجش صدا (§90)، سنجش فقط بعد از صدای خود ولورا (§91)، جواب نادیده هرگز بی‌صدا نیست (§92)، فعل‌ها/اسم‌های پخش فارسی (§93)، درخواست دوم مسیر سریع زود و به مدل دیگر (§94)، متن زنده‌ی نهایی پیش از رونویسی ابری (§95)، یک نمایه‌ی ضبط (§96)، پانویس نسخه‌ی تنظیمات هرگز روی کارت‌ها نیست (§97) (`docs/HANDOFF-2.32.17.md`). ۲.۳۲.۱۱: رفع‌های لاگ‌های گوشی ۲.۳۲.۱۰ — نتیجه‌ی صادق ابزار (§18)، جواب سیم (§19)، تماس/پیام مستقیم با مخاطب قطعی و صدای کافی یا یک سؤال ترکیبی (§20)، «آره» با قانون تأیید (§21)، «نه،» ساعت نیست + اسم آوایی (§22)، فرمان از جمله‌ی آخر (§23)، آرام کردن آهنگ بی نوسان (§24)، بی متن «فکر می‌کنم» (§25)، بیدارباش ضعیف بی‌صدا تا تأیید ابری اسم (§26)، هویت = اسم بیدارباش تنظیم‌شده‌ی هر کاربر، بی هیچ اسم ثابت (§27) (`docs/specs/device-2.32.10-fixes.md`). ۲.۳۲.۱۰: رفع‌های لاگ‌های گوشی ۲.۳۲.۹ — گوش دادن روی آهنگ خود ولورا و بیدارباش ضعیف که به سنجش ابری می‌رسد (§12)، سیم تماس با یک قانون (§13)، قفل صفحه (§14)، کار بی‌صدا تمام نمی‌شود و گیرنده/متن پیام اول (§15)، کار حساس با مرز بالاتر و یک «یه بار دیگه بگو» با شواهد ترکیبی فقط برای CAM++ (§16)، یادگیری امن صدا (§17) (`docs/specs/device-2.32.9-fixes.md`). ۲.۳۲.۹: رفع‌های لاگ‌های گوشی ۲.۳۲.۸ — متن روی صفحه = متن اجرا (§7)، اقدام باید از متن درآمدنی باشد (§8)، هر جمله دوم‌شخص و کلمه‌به‌کلمه با بررسی رونوشت صدای Live (§9)، هرگز «دارم فکر می‌کنم» (§10)، جواب «آره»ی تأیید در کار صاحب گوشی (§11) (`docs/specs/device-2.32.8-fixes.md`). ۲.۳۲.۸: رفع‌های لاگ گوشی ۲.۳۲.۷ — قطع کاذب با صدای خود ولورا (پنجره‌ی پهن تا قفل تأخیر، توقف واقعی TTS، قانون پژواک اول)، آلودگی صدا فقط از همین ضبط، اسم بیدارباش جدا سنجیده، سلام ≤ ۲ کلمه، قانون ۵ جواب گفتاری کوتاه (`docs/specs/device-2.32.7-fixes.md`). ۲.۳۲.۷: چهار قانون کلی با یک نقطه‌ی تصمیم (دروازه‌ی صدای واحد `OwnerGate`، `SelfLine` برای جمله‌های خود ولورا، `ActionSafety`، `CancelRule` برای نفی/لغو) + ۶ باگ ممیزی (`docs/specs/device-2.32.6-fixes.md`). **قانون صاحب پروژه: قانون کلی و یک نقطه‌ی تصمیم، نه وصله‌ی موردی برای هر جمله.** ۲.۳۲.۶: رفع‌های لاگ‌های ۲.۳۲.۵ («سارا سارا» به مدل نمی‌رود، اقدام از صدای آلوده/حدسی با رونویسی بی‌زمینه یا یک سؤال، اسکرین‌شات محلی، صدای «رد»شده وسط کار اجرا نمی‌شود، ولورا با صدای امضای خودش قطع نمی‌شود، منشأ هر توقف، لاگ متن/مسیر/ابزار هر نوبت و حدس‌ها/سطح صدای بیدارباش) (`docs/specs/device-2.32.5-fixes.md`). ۲.۳۲.۵: رفع‌های لاگ ۲.۳۲.۴ (دستورِ هم‌نفسِ اسم کامل یا اصلاً، بیدارباش بی‌صدا نمی‌ماند، آهنگ خودش را مکث نمی‌کند، درخواست دوم تطبیقی) + بازبینی ریشه‌ای قابلیت‌های طبیعی + حال/صدا/خنده‌ی مشخصات شخصیت (`docs/specs/device-2.32.4-fixes.md`). ۲.۳۲.۲: بیدار شدن فوری (سلام ذخیره‌شده‌ی محلی) و قفل صدای امن (صدای آلوده سنجیده نمی‌شود) (`docs/specs/fast-wake-safe-lock-2.32.2.md`). ۲.۳۲.۰: قفل صدای صاحب گوشی + مهمان ۵ دقیقه‌ای، موتور بردار صدای CAM++ (sherpa-onnx)، ثبت صدای ۸ جمله‌ای (`docs/specs/voice-lock-2.32.0.md`). ۲.۳۱.۰: علت کرش‌های ۲.۳۰.۱ (regex ناسازگار با ICU اندروید) رفع شد، همه‌ی regexها با ICU واقعی سنجیده می‌شوند، گزارش خطا روی گوشی (`docs/specs/audit-2.31.0.md`). ۲.۳۰.۱: یادداشت لحن دیگر هرگز به شکل متن به موتور گفتار نمی‌رود + بازبینی تلفظ. وضعیت ۲.۳۰.۰: تنظیمات و منوی ≡ پیاده شد (طرح v2)، حافظه‌ی ساختاری/گفت‌وگوی طبیعی/تلفظ/لحن
> احساسی با یک صدا (`docs/specs/plan-2.30.md`)، متن زنده زیر اُرب، آهنگ روی قفل با «قفل سخت»، یک آیکون در لانچر. هیچ‌کدام روی گوشی آزموده نشده.

---

## 1. What Velora is

Velora (package `ir.dastyar.agent`, repo `veloratrade/dastyar`) is a Persian-language voice assistant for Android:
wake word / mic button → speech → Gemini → actions (calls, SMS/WhatsApp/Telegram, alarms, reminders, music, screenshots,
weather…) with spoken replies. The UI is black-and-gold "luxe": a main screen (header emblem, status, answer text,
gold result line, 4 info cards, 4 round shortcut buttons, input capsule with a hollow gold-ring mic) and a chat screen.

Current state of the UI code (2.29.3, vc86 — look identical to the approved 2.29.2, behaviour fixed): Android **Views**, no Jetpack Compose. The approved design is implemented:

| file | what |
|---|---|
| `VeloraSpec.kt` | every layout number from `layout.json` / `fit.json` (+ the fit solver, same maths as `fit.py → solve()`). `VeloraSpecTest` fails if they drift from the JSON. |
| `VeloraMain.kt` → `VeloraMainScreen` | main screen: `content` layer (backdrop + header + status + answer + result + cards + shortcuts, positioned in mockup px per fit band), `orb` layer, `inputLayer` (capsule, hollow ring mic, wave, input). Pure view code, no Prefs/Keystore. |
| `VeloraOrbLayer.kt` | header emblem B *is* the orb: draws the emblem at rest; on wake lerps to the centre (360/320 ms, reversible) with blurred snapshot backdrop, 72 % scrim, breathing halo, sweeping arc, «گوش می‌دم…» + heard text. |
| `VeloraChat.kt` → `VeloraChatScreen` | chat: background (default art / preset / own photo), header (emblem B, wordmark, ≡, gear), bottom-anchored list of 9-slice `vl_pill` bubbles with ring avatars, composer always above nav/IME. |
| `PersonalizeActivity.kt` → `PersonalizePage` | «شخصی‌سازی» (Settings → ظاهر, or chat ≡ menu): live preview, 8 background tiles, blur/dim sliders, 5 accents, bubble opacity, reset + undo. Absolute layout copied from `personalize.py`. |
| `VeloraLook.kt` | persisted look (SharedPreferences `velora_prefs`), accent hue-remap (`recolorPixel`, same as `personalize.py → recolor`) with disk cache `cacheDir/accent/<id>/`, presets, photo import/blur/dim. |
| `VeloraUi.kt` (2.29.3) | `VeloraUi.foreground` (MainActivity onResume/onPause) = the one source of truth for "main screen visible" → overlay orb only when false; pure policies `OverlayPolicy`, `OrbPresence` (orb out only while a turn runs), `OrbTap`, `MusicTap`, `ShortcutAsk`. |
| `SttContext.kt` (2.29.3) | provider-neutral context transcription: prompt + JSON parse + vocabulary, `ContextTranscriber` seam (Gemini impl in `GeminiClient`), `SttConfirm` (one short confirmation). |
| `SoftAgc.kt` (2.29.3) | software gain to ≈ −20 dBFS (cap +18 dB) + soft limiter, applied in `AudioCapture.wavForStt` before STT only. |
| `VeloraViews.kt` | `MockLayer`, `InkText` (ink-centred text like `compose.text`), `WaveBars`, `RingButton`, `NinePill`, small vector icons. |

2.30 additions (same rules; settings pages are drawn like the preview script, not built from widgets):

| file | what |
|---|---|
| `SettingsModel.kt` | `SettingsCatalog` (8 sections, 56 items, texts = `settings_preview.py`, checked by `SettingsModelTest`), `SettingsEnv` (real phone state; `SAMPLE` = the preview data for CI renders), `SettingsState.ctrl()` (control per item), `SettingsSearch` (Persian-normalised filter). |
| `VeloraSettings.kt` | `SettingsPainter` (every primitive of the preview script in dp: card, hairline, chevron, gold switch, slider, hollow need-chip, hollow 24 dp count badge, line icons…), `SettingsCanvasView` (hit regions ≥ 48 dp, real touch, TalkBack via `ExploreByTouchHelper`, scroll only if a page cannot fit), `SettingsHomeView`, `SettingsSectionView`, `VeloraDrawerView`. |
| `SettingsActivity.kt` | hosts the pages, real EditText over the drawn search field, dialogs for value editors; `SettingsEnvReader` reads prefs/permissions/roles. Intent extra `section` opens a page directly. |
| `Natural.kt` / `LiveTranscript.kt` | provider-neutral natural-talk layer and live transcript (see `docs/specs/plan-2.30.md`). |

`MainActivity` only wires live data (weather, clock, now playing, next alarm, transcript, task cards, confirm sheet) and
callbacks into these classes; `ScreenRenderTest` renders the *same* classes. The old `LuxeHome`/`IosHome` widgets are no
longer used by MainActivity (IosHome still provides weather/now-playing helpers).

## 2. The user's UI rules (non-negotiable)

1. **The mockup is the pixel spec.** Match layout, order, sizes, spacing, glow, card art and fonts. Slice the art out
   of the mockup or generate photo-real assets in the same style. Hand-drawn vector approximations were rejected as
   "cartoonish".
2. **Logos, wordmarks and watermarks are transparent cut-outs** (soft glow kept, un-blended against the backdrop),
   never a boxed/rectangular image. Check edges on black at 2–4× brightness — faint boxes show up there.
3. **Mic = hollow gold ring** with a gold mic glyph (not a filled gold disc).
4. **Photo-real art, never cartoonish.**
5. **Orb = the header emblem itself, variant B** (`vl_emblem_brand`, cut from `branding/velora-logo.png`). On wake
   (button / mic / hotword) it flies from the header to the screen centre and grows into a large orb (breathing gold
   halo + sweeping arc, status «گوش می‌دم…», content behind blurred+dimmed, input bar stays live); when the interaction
   ends it shrinks back into the header. No separate orb view. Numbers and timing: `design/mockup-slicer/fit.json → orb`.
6. **The whole main screen fits on one phone screen without scrolling**, including the real status bar and the
   navigation bar (3-button nav is the worst case). **Mockup size on tall phones (s_max = 1.0, user's choice after
   seeing 0.90 leave gaps too wide), shrink only as needed (floor 0.75)**, never crop; no text below 11 sp. Header «ولورا» sits top-right with no logo next to it. Chat: input bar always visible, list
   bottom-anchored. Model: `fit.json`, reference implementation: `design/mockup-slicer/fit.py → solve()`.
7. **Vazirmatn** (regular/medium/bold in `res/font`), RTL, **Persian digits**.
8. **Personalisation («شخصی‌سازی»)**, Telegram-style, mainly for chat: background = default gold art / 6 dark presets /
   own photo (blur + dim sliders); accent = Gold, Rose gold, Platinum, Emerald, Sapphire (applies to both screens:
   rims, icons, mic ring, orb); bubble glass opacity slider; live preview on top; reset to default; persisted in
   DataStore. Spec: `design/personalize/SPEC.md` + `personalize.json`.

## 3. The workflow that worked

1. **Slice the mockup** — `design/mockup-slicer/build_assets.py` cuts the mockup into transparent `vl_*` layers
   (backdrop with every element removed; each element un-blended against it; live values inpainted out of card art).
2. **Composite preview** — `compose.py` (both screens), `fit.py` (fit-to-screen inside a phone frame with status and
   nav bars, several screen sizes, listening state), `personalize.py`. Same assets, same numbers, same fonts as the app.
3. **Compare side by side with the mockup** (`out/preview/compare_*`), fix, repeat.
4. **User approval** of the previews. Nothing else starts before it.
5. **Only then implement** in the app (Views now; Compose if/when the user approves the migration), reading the same
   JSON numbers.
6. **CI render comparison, at least two rounds** — the `screens` job (Robolectric, native graphics) renders the real
   screen classes to `out/main_screen.png`, `chat_screen.png`, `main_listening.png`, `main_typing.png`,
   `personalize.png`, `chat_rose.png` (artifact `Velora-screens`). Download it and run
   `python3 design/mockup-slicer/compare_render.py <renders> <out>` → side-by-side + heat-map + MAE per 200-px band.
   For the main screen it compares against `design/mockup-slicer/build/fit_s1/` (re-render the composites at the current
   `s_max` first: `fit.py` reads `fit.json`). 2.29.2 reached MAE ≈ 4 (main), ≈ 8 (chat, mostly bidi of mixed text).
7. **Version bump** (`VERSION_CODE` / `VERSION_NAME`, default in `app/build.gradle.kts`).
8. **Signed APK** with the existing release key (CN=Dastyar) so it installs over the previous version — never a new key.
   Only CI has the key (repo secrets). The `build` job now runs `apksigner verify --print-certs` and uploads
   `apksigner.txt` next to the APK; expected cert SHA-256 `6d59360321e62ec3795f7a647f38983d214ab694bbcff3d1ee1729f8b75d2cb4`
   (`CN=Dastyar, O=Dastyar, C=IR`). `python3 skills/tools/apkcert.py X.apk` (pip `cryptography`) reads the v2/v3 signer without a JDK.
9. **Separate branch + PR** (e.g. `hark-2.29`, PR #17). **Never merge without the user's explicit approval.**

Always report honestly what was compromised; if you loop more than twice on one problem, stop and report.

## 4. Tools to install / load first

- Python 3 with `Pillow` (built with **libraqm** for correct Persian shaping — `ImageFont.Layout.RAQM`), `numpy`,
  `opencv-python-headless`. `pip install pillow numpy opencv-python-headless`; on Debian/Ubuntu `apt install libraqm0`.
- Fonts: Vazirmatn TTFs are in `app/src/main/res/font/` — use those, not system fonts.
- JDK 17, Android SDK; Robolectric 4.14.x (already a `testImplementation`). Paparazzi is **not** set up; Robolectric
  `@GraphicsMode(NATIVE)` renders on Linux x86_64 only.
- Skills to read first: `skills/mobile-ui-design-pack.md` (index + house rules), then `design/mobile-app-ui-design.md`,
  `design/ui-ux-pro-max.md`, `design/logo-design.md` (cut-outs, clear space), `design/canvas-design.md` (art assets),
  `design/m3-expressive.md` (if moving to Compose), `design/frontend-design.md`. Sources/licences: `design/SOURCES.md`.

## 5. Known pitfalls

- **Robolectric qualifier order.** Qualifiers must follow Android's resource order:
  `w411dp-h891dp-night-xxhdpi` works, `w411dp-h891dp-xxhdpi-night` fails to parse and the test errors out.
- **`continue-on-error: true` hid failures.** The old render step "passed" while producing nothing. The `screens`
  job now fails if the test fails or a PNG is missing (`if-no-files-found: error`). Never re-add `continue-on-error`
  to a check you rely on.
- **Small mockups are too low-res to slice.** The chat mockup (343 px wide) could not be sliced; its art was
  regenerated in the same style instead. Ask the user for the full-resolution export (≥ 1080 px wide) first.
- Backdrop leftovers: removing an element leaves faint ghosts/boxes (e.g. the box behind the header emblem). Inspect
  at 2–4× brightness; `fit.py → clean_backdrop()` shows the fix.
- Baked text in card art (card titles «هوا», «ساعت»…) scales with the card and cannot get the 11 sp floor — re-slice
  as live text if it must be larger.
- Browser/CI clocks run in other time zones; never trust a timestamp's zone without checking.
- `__pycache__` got committed once — keep it out (`.gitignore`).

- **Robolectric native graphics needs Linux x86_64.** The Hark sandbox is aarch64 (`UnsatisfiedLinkError … linux-aarch_64`),
  so renders only come from CI. Local `compileDebugKotlin` / `testDebugUnitTest` work if a JDK 17 + SDK are installed,
  but the sandbox home (`~/tools`, `~/.gradle`) can be wiped between sessions, and `assembleRelease` locally ran out of
  memory (7 GB). Plan on CI (~6 min per push) and batch fixes per round.
- **EditText text/hint invisible in the render (rounds 1–3):** setting `inputType` *after* `setHorizontallyScrolling(false)`
  silently turns the field back into a horizontally-scrolling single line (layout width 1 048 576, text far off-screen;
  only a dark smear was visible). Always configure `inputType` first, then `setHorizontallyScrolling(false)` / `maxLines`.
  `ScreenRenderTest.mainTyping` asserts the layout fits the field. Hints are `InkText` overlays (same ink placement as
  `compose.text`); the EditText hint is transparent (kept for TalkBack).
- `TextUtils.ellipsize` did not shorten Latin-in-RTL strings in the render; `InkText.fitWidth` drops 2 chars + «…» like compose.
- `RenderEffect` blur is hardware-only (API 31+) and absent from software/Robolectric drawing. The orb backdrop is a
  ¼-scale snapshot of the content blurred in Kotlin (`VeloraLook.boxBlur`) — identical on every API level and in CI.
- Kotlin: a property named `top`/`bottom` on a `View` subclass clashes with `View.getTop()` (“accidental override”);
  inside `object : MockLayer(...)` the name `fit` resolves to the layer's lambda, not the screen's property.
- Accent recolour of all art (~6 Mpx) takes ~1 s on a phone the first time; `PersonalizePage` warms the cache on a
  background thread when the accent changes.
- Mixed Persian/Latin bubbles («Day Night 05 – ???») wrap per Android's Unicode bidi; PIL/raqm in `compose.py` reorders
  each wrapped line separately, so guillemets/order can differ slightly from the composite — the app's is the correct one.
- Live transcript under the orb (2.30): partial words come from a separate transcription-only Live session fed by `AudioCapture.frameTap`;
  the command itself is still understood from the recorded turn (display-only, so a failed live session changes nothing).

### Pitfalls learned in 2.29.3
- **A full-screen layer that returns `true` on ACTION_DOWN swallows every control under it.** The orb scrim did that for
  the whole voice session (up to 2 min idle) → "buttons don't work". Return `false` on DOWN outside the orb circle (after
  firing the scrim action) so the same gesture reaches the view below; `ClickTargetsTest.orbOut_*` asserts it.
- **Click tests must use real `root.dispatchTouchEvent(DOWN/UP)` at the view's centre in root coordinates**, not
  `performClick()` — only that exercises the z-order (content ← orb ← input layer). Attach the screen to a Robolectric
  `Activity` (long-press needs a window for `postDelayed`). Locate anonymous hit views by `contentDescription`.
- **Robolectric LEGACY tests run on aarch64 only with `@ConscryptMode(OFF)`** (Conscrypt has no linux-aarch_64 JNI);
  NATIVE graphics still needs CI x86_64.
- **Local toolchain on the aarch64 sandbox (works, ~3.5 min first compile, 30–60 s incremental):** Temurin 17 aarch64
  tarball + `platforms;android-34` and `build-tools_r34` zips straight from dl.google.com (sdkmanager's manifest fetch
  fails here), `aapt2` from `lzhiyong/android-sdk-tools` 34.0.3 aarch64 copied into `build-tools/34.0.0`, and
  `android.aapt2FromMavenOverride=<that aapt2>` in `~/.gradle/gradle.properties`. The shell kills foreground gradle at
  120 s: start it with `setsid nohup ./gradlew … > log 2>&1 &` and poll the log. `local.properties` (sdk.dir) is gitignored.
- **Overlay `hideAfter()` refuses to hide while a session/task is active** (by design for the background case) — that is why
  the floating orb stayed for the whole in-app session. Use `Overlay.hideForApp()` for the in-app handover.
- **Same file path ⇒ same `Look` ⇒ no recreate, same cache key.** Imported photos now get a unique name
  (`chat_bg_<ms>.jpg`, old ones deleted); EXIF rotation applied (rotate first, then mirror — TRANSPOSE/TRANSVERSE).
- **`continue` inside `?.let {}` does not compile on Kotlin 1.9** (non-local break/continue in lambdas is 2.2+): use `if`.
- **Settings preview script imported `compose`/`fit` from the wrong ROOT (one `..` too many)** — fixed; it now measures every
  text (fails on overflow or < 11 sp). Old previews used 23–26 px (< 11 sp) labels.
- **Transient CI failure «Plugin [id: 'com.google.devtools.ksp' …] was not found»** (plugin portal hiccup, 28 s into the build
  job): not a code problem — `POST /repos/veloratrade/dastyar/actions/runs/<id>/rerun-failed-jobs` re-ran it green.
- **Verify "no visual regression" two ways:** `compare_render.py` vs the approved composites (MAE per band) *and* a direct
  pixel diff against the previous version's CI renders (2.29.3 vs 2.29.2 artifact: 0.00 on all six screens).

### Pitfalls learned in 2.31 (crash audit)
- **Android regex = ICU, not the JVM.** A pattern that compiles in JVM unit tests can crash on the phone. ICU rejects a bare `}` or `{`
  that is not a `{n,m}` quantifier (2.30.1: `\\{([^{}\\n]{1,70})}` → `ExceptionInInitializerError` on first use → every chat/speech
  crashed). Always escape both braces. `RegexInventoryTest` lints all static + literal regexes; before a release also run
  `python3 skills/tools/icu_regex_check.py all .` (after `testDebugUnitTest`, which writes `app/build/regex-inventory.txt`) — it compiles
  them with the real ICU library. `Regex("a" + b)` literals are only covered by the inventory (reflection), not by the source scan.
- **A crashing accessibility service stays "ON" in Android Settings but unbound** until the user toggles it. Never read only
  `ENABLED_ACCESSIBILITY_SERVICES`; use `A11yCheck.state()` (running vs enabled-not-running).
- **Do not scan source with a regex like `"((?:[^"\\]|\\.)*)"` on the JVM** — the alternation recurses per char and overflows the
  stack on long literals. Use a char-by-char scanner (`KotlinRegexLiterals` in `RegexInventoryTest`).
- Sandbox `/tmp` (JDK, Gradle, SDK) is wiped between sessions; reinstall as in §5 "Local toolchain" (Temurin 17 **aarch64**).

### Standing rule (owner, 2026-12-20): general rules, single decision points
- **Prefer general rules over special cases.** Each behaviour has one decision function (`OwnerGate.decide`, `SelfLine.vet`, `ActionSafety.decide`,
  `CancelRule.decide`; see `docs/specs/policy-rules.md`). Add a case only with evidence (a log line) and only as a row in that rule's table and in its
  table-driven test (`Policy2327Test`). Callers ask the rule; they never re-implement it.

### Pitfalls learned in 2.32.17 (2.32.16 device log)
- **A level-only detector cannot tell continuous speech from music.** §83 (p90/p10 < 3) closed on the owner's own fluent speech (line 33). Any "this is not the
  user" decision that ends a capture needs a voice check; on a level-flat window score the whole window (`SherpaSpeaker.embedWhole`) — `SpeechSpan` finds no
  speech frames in music *or* in flat speech.
- **A capture can start while Velora is silent and still contain her voice.** `bargeIn` only looked at the moment speech was confirmed; the question was spoken
  later in the same capture. Record TTS intervals for the capture's whole life (`TtsOverlap`).
- **Read log labels against the code.** «live transcript ready in 700ms» is the websocket handshake, not a transcript.
- **A fixed-position footer on a scrollable canvas overlaps as soon as content grows** (2.32.16 added one drawer row). Place it after the content
  (`FooterPlace`) and test geometry at several sizes/font scales (`SettingsFooterTest`), not only the approved 411×914 render.
- Kotlin test files: `private typealias X` at file level clashes with the same name in another test file of the package (`V` already in `OwnerLock232Test`).

### Pitfalls learned in 2.32.8 (2.32.7 device log)
- **A state machine fed once goes stale.** `DuplexMachine` got "speaking?" when the duplex mic opened (during the task, silent); the reply started
  3 s later and the barge-in returned NONE instead of STOP_TTS, while the log printed "voice stopped". Pass the live state at the decision and log
  only what actually happened.
- **An echo window narrower than the real delay turns your own voice into the user.** The echo arrived 128 ms after the timestamps and the GCC lock
  came 2 s after the decision. Until the delay is measured in this capture, predict the echo from the whole plausible range.
- **Session flags are not evidence.** `mediaFollowUp` marked a clean clip (player paused) as "unreliable" and threw away VERIFIED 0.50. Decide
  contamination from the capture itself (`ClipAudit`).
- **Order of rules matters for "ask once".** The self-echo turn and a bare «سارا» used up the single re-ask before the owner's real command;
  run the rules that drop non-user audio before the voice gate.
- **Check impostor statistics before calling a low score a false reject.** 0.14 on 1.1 s clean audio is in CAM++'s other-speaker range
  (`voiceprint_eval/results.txt`); log `lowBand` per turn to tell speakers apart on the next device test.
- `QuickSpeech`/greeting limits act on the spoken text only; the chat keeps the full text (no UI change).

### Pitfalls learned in 2.32.7
- **"Unsure ⇒ accept, verify later" is an open door.** Five lenient branches in `OwnerGate` each looked reasonable alone; together the lock was
  open for any first sentence (log 18:17:37 of 2.32.6). One evidence table, and "not scored" is never "owner".
- **Joining audio mixes speakers.** The owner's name + a stranger's command scored as one clip. Score each clip on its own.
- **Self-initiated text built from memory leaks raw data.** Build lines from typed slots (`Slot.NAME` vs `FREE`) and validate the final string.
- **A keyword list for intent is a trap for negation.** «آهنگ نذار» contains «آهنگ». Run the negation rule before every detector and inside
  the parsers themselves so typed/queued text is covered too.
- **An LLM fallback with a short timeout is a default decision.** `TaskInterrupt` sent «زنگ نزن» to a 1.2 s model call that always timed out ⇒
  ENQUEUE; obvious cases must be local.
- Persian negation regex: whole-token `^ن(stem)(ید|ین)?(ش|شو)?$` — near-misses to keep in the test table: «نرگس»، «نه» (ساعت نه)، «نکنه»،
  «نذاشتی»، «نشون بده»، «نگه دار»; and guest commands («جواب نده») are not cancels.
- `pkill -f <name>` from the sandbox shell kills the shell itself when the name is in its own command line; Gradle in the background:
  `setsid nohup script.sh … &` and poll the log (full `testDebugUnitTest` ≈ 1 min incremental on the aarch64 sandbox).

### Pitfalls learned in 2.32.6 (2.32.5 device logs)
- **Strip every occurrence of the name, not the first.** «سارا سارا» became the one-word request «سارا» (`NameOnly.stripAll`).
- **Every Velora sound must be in the barge-in reference or gated.** The 620 ms "done" earcon played right before `speak` and was taken for the
  user (`voice stopped at 11%`); `Sounds.ownSoundUntil` + `SelfSoundHold`.
- **Context-biased STT on contaminated audio can invent commands**; the model's own `uncertain` list is a signal — re-check actions plainly.
- **Log the words, not just counts.** 2.32.5 logged `chars=9` and `name not in 7 guesses` without text or level; nothing could be decided.
- **A hedge that wins starves the primary of samples**; requiring 3 primary samples kept the 1.5 s cold hedge for many turns.
- **Push with a User-Agent header**: the git-data push without `User-Agent: hark` hung until the shell timeout; with it, 27 blobs took 13 s.

### Pitfalls learned in 2.32.5 (2.32.4 device log + audit)
- **Persian cue lists must match whole words.** Substring checks made «نه » fire inside «خونه»، «را » inside «سارا»، «فوت» inside «فوتبال».
  Use word-boundary helpers (`StyleMirror.hasWord`, `UserMood.hit`) and add a negative test with a realistic colloquial sentence.
- **A tail match is not a match.** Accepting a transcript because it shares words with Vosk's command ran half commands; check prefix coverage.
- **In-memory latency stats reset on every app start**, so "cold start" rules fired all day. Persist small numeric state.
- **A cache keyed by display text goes stale when the spoken form changes** (pronunciation dictionary). Key by the final spoken form.
- **Log neutral decisions too**: "no `tone` lines" looked like dead code but was only an unlogged NEUTRAL.

### Pitfalls learned in 2.32.4 (first 2.32.3 device log)
- **A hedge on the same HTTP/2 client is not a hedge.** OkHttp multiplexes both requests on one pooled connection; a dead connection
  after idle/boot swallows both. Send the second request on a client with its own `ConnectionPool` and evict the shared pool after a timeout.
- **Silent exits hide the cause.** `awaitStarted` returned false with no log (focus loss → `pause()` → `userPaused`), and the player
  had no log on focus changes or a stuck AudioTrack. Log every focus change and add a position watchdog before guessing.
- **Android 17 background audio hardening** applies to all apps (any targetSdk): playback/focus without a visible activity or a proper
  foreground service fails silently. Own-player playback now runs under a `mediaPlayback` FGS (`PlayerService`) started during the session.
- **Unconverged own AEC = fake onsets.** In the first ~1 s over our own music the residual echo passes the music-calibrated threshold;
  require 2.5× threshold until the delay locks (`AecWarmup`).
- **Every spoken string needs one final sanitizer at the engine boundary** (`SpeechGuard` in `Expressive.render`, `LivePayload.turn`,
  `tts.speak`). Digits do not make bracket content "real" for SSML tags; program notes and tool-result instructions can be echoed by
  the model; `Speech2324Test.sourceScan_*` fails if a new speech path skips it. Never cache audio of text the guard would change.
- Bump `VERSION_NAME`/`VERSION_CODE` defaults in `app/build.gradle.kts`; CI reads the name from there.
- `StageTiming` treats `hitAt == 0` as "no hit": tests with an injected clock must not start at t=0.

### Pitfalls learned in 2.32 (owner-voice lock)
- **Measure speaker models before tuning thresholds.** `vosk-model-spk-0.4` is an 8 kHz callhome *diarization* x-vector: EER 10–15 % quiet,
  23–31 % noisy on 1–2.5 s commands; no threshold makes it a lock. `skills/tools/voiceprint_eval/` reproduces the comparison in the sandbox
  (pip `vosk`, `sherpa-onnx`; Mini-LibriSpeech dev-clean-2 from openslr 31; run embedding jobs with `setsid nohup … &` — ~25 min for Vosk on
  2 cores; free `/tmp` afterwards, a full `/tmp` killed the Gradle daemon once).
- **sherpa-onnx AAR**: the static-onnxruntime AAR has classes compiled with Kotlin metadata 1.7 (fine for Kotlin 1.9) and a JNI lib that
  needs only system libs. Only arm64-v8a is kept (`app/libs/…-arm64.aar`, 10 MB); on armeabi-v7a the library does not load → Vosk fallback.
- Thresholds must come from the user's own enrolment spread (leave-one-out), never a fixed floor above it (2.27–2.31 floor 0.45 > owner's 0.41).
- A gate decision has side effects (guest capture): compute it once per turn (`gateDone`), not in every caller.
- `val V = SomeEnum` is not allowed in Kotlin tests (no companion); use a file-level `typealias`.

### Pitfalls learned in 2.32.40 (problem reports)
- **`com.sun.net.httpserver` is not on the Android unit-test compile classpath** (android.jar boot classpath): fake HTTP servers in unit tests use
  a plain `java.net.ServerSocket` (`ReportUploadTest`).
- **Kotlin raw strings expand `$name`**: `"""\$\$ExternalSynthetic"""` is a template (compile error «Unresolved reference»); write such regexes as
  normal strings (`"\\$\\\$External…"`) or use `${'$'}`.
- **Every `Reporter.*` call must stay cheap and never throw**: the facade has no Android types (JVM tests call through it with no sink); the
  sink does redaction + file I/O on its own single thread. New important catch blocks: add `Reporter.nonFatal(tag, e)` and a line to
  `ProblemReportTest.wiring`.
- The release APK carries the reports token; the emulator jobs run that APK, so the reporter is OFF on emulators (CI must not fill the
  reports repo) except `setprop debug.velora.reports 1` in `ci/reports/app_e2e.sh`.

### Pitfalls learned in 2.30
- **A helper that measures text with the drawing `TextPaint` corrupts the next draw.** `baselineK()` set `textSize = 100` on the shared paint
  after `text()` had set the real size → the first text of each weight rendered at 100 px (CI round 1: huge «تنظیمات»). Measure with a separate paint.
- **Opaque WebP art ignores alpha written with `setPixels`** unless `bitmap.setHasAlpha(true)` is called first (header fade came out fully opaque).
- **Settings previews are 1080×2400 without a phone frame**: `compare_render.py` now compares them directly (`SETTINGS_PAIRS`); main/chat
  still use the framed composites. Also diff against the previous CI artifact to prove the approved screens did not move (2.30: 0.00).
- **Robolectric unit tests need some test-only jars online once** (conscrypt, snakeyaml…): the first `testDebugUnitTest` on a fresh sandbox
  must run without `--offline`.
- **Gradle build dir inside /workspace floods the file watcher**: symlink `app/build` → `/tmp/appbuild` (and add it to `.git/info/exclude`).
- **Commit without git push**: `skills/tools/push_gitdata.py` (= `/workspace/work/v2294/push.py`; target branch `VELORA_BRANCH`, default `hark-2.30`) uploads changed files as blobs → tree (base_tree = remote head) → commit → PATCH ref
  (no force). Tag `remote-base` marks the last pushed local commit.
- **2.32.11 lessons**: in Kotlin tests never alias an enum class as a value (`val M = Enum`) — it compiles in no JVM, CI caught it; the assistant's name is always `prefs.wakePhrase` (per user, default `WakeMatcher.DEFAULT_PHRASE`) — never write a concrete name into prompts/fixed strings (scan test `noHardcodedExampleWakeNameInProductionCode`); a weak wake gives no feedback before the cloud name check (`WakeConfirm`).
- **2.32.10 lessons**: any new "skip the check over music" shortcut must say which hits it covers — weak/variant hits must still reach the
  cloud check (`VariantWake.musicRule`); averaging voice vectors raises *every* speaker's score, so combined evidence needs a higher bar
  (`SensitiveBar.COMBINED_MARGIN`); thresholds tuned on CAM++ must be gated by engine (`SensitiveBar.applies`); never re-encode a setting
  every turn just because a filter returned a new list (`AdaptRule.changed`); an everyday word that is also an app name («بله») needs a
  preposition before it counts as the app.
- **2.32.9 lessons**: the live transcript under the orb and the executed transcript were two different transcribers — any new text source must go through `FinalTranscript.decide`; any new model tool with a clear intent family belongs in the `ActionAgreement.supports` table; never cache Live audio without `VerbatimCheck`; never add spoken wait/narration lines (`WaitSpeech`).
- **Gemini Live facts (2026-12-20)**: `enable_affective_dialog` is only on Gemini 2.5 Flash Live (not on `gemini-4-live`); a dedicated
  `gemini-3.5-transcribe-live` model streams `interimInputTranscription` (TEXT modality, fa-IR) — used for the live transcript.
- **Pronunciation commands must not swallow normal commands**: «پیام رو بلند بخون» is not a pronunciation fix; only quoted or diacritised
  targets (or «تلفظ …») are (`PronunciationLearn`, tests in `NaturalTalkTest`).

## 6. Recommendations

- **One source of numbers**: `layout.json` / `fit.json` / `personalize.json` are mirrored in `VeloraSpec.kt` /
  `VeloraLook.kt` and `VeloraSpecTest` checks every value — change the JSON, the preview script and the Kotlin together.
- Insets come from `WindowInsets` at runtime (edge-to-edge is enforced from targetSdk 35), never constants.
- Accent themes: recolour the gold `vl_*` bitmaps once per accent (ColorMatrix / RuntimeShader on API 33+) and cache;
  never recolour the user's own photo.
- Orb transition: one 0→1 animator lerping centre, diameter and scrim (FastOutSlowIn, 360 ms in / 320 ms out),
  reversible mid-flight.
- Pixel diff exists (`compare_render.py`, MAE); a next step is running it inside CI and posting the heat-maps on the PR.
- Test sizes: 1080×2400@420 dpi, 1080×2160@480 dpi, 1080×1920@480 dpi (360×640 dp) with 3-button nav.


## 7. Emulator CI (2.32.18)

Job `Emulator smoke (API 30/34/35)` in `.github/workflows/build.yml`, script `ci/emulator/smoke.py`, audio `ci/emulator/emu_audio.py`, handoff
`docs/HANDOFF-2.32.18.md`. The `release` job (deliverable `Velora-<ver>-apk`) needs all three emulator jobs green on the same commit.
- Runner must be x86_64 with KVM; images x86_64 `google_apis`, 4 cores, 4 GB. Audio: `QEMU_AUDIO_DRV=none` + gRPC forwarder (`-grpc 8554 -grpc-use-token`,
  token from the emulator's `pid_*.ini`); PulseAudio never initialised on the runner.
- Mic = `injectAudio`, MODE_UNSPECIFIED (blocking) paced at 20 ms; never open it while no AudioRecord is open (NULL voice in the emulator's
  forwarder). API 30 (Intel HDA): one stream per capture, opened ≤ 300 ms after «[turn] capture start». API ≥ 33 (virtio-snd): ONE stream per run,
  armed/disarmed per capture (2.32.20, `smoke.py PERSIST`; closing a stream after the guest released its PCM corrupts the emulator). Speaker = `streamAudio`.
- API 35 boots with `-writable-system`; `ci/emulator/hal_buffer.sh` sets the HAL ALSA buffer multiplier to 8 and reboots. 2.32.21: read EIO remained
  (virtio_snd buffer cap); the one further approach (`vsnd_buffer.sh`) broke the input → API 35 audio checks are SKIPped with the kernel evidence.
- Native libraries: the delivered APK is arm64/armv7 only; on x86_64 images Vosk/sherpa crash under `libndk_translation`. CI builds a second APK
  (`VELORA_EXTRA_ABIS=x86_64`, `Velora-<ver>-emu-x86_64.apk`), proves with `apk_same.py` that it is the delivered APK + `lib/x86_64/*` only, and
  installs it with `install -r` only for enrolment / lock ON / wake / stranger. Never hand it to the owner.
- Results: `emulator-api<N>/summary.md`; voice turns in `audio/<api>_<name>.diag.txt` (VeloraDiag mirrored to logcat with
  `setprop log.tag.VeloraDiag DEBUG`). Job logs: `GET /repos/veloratrade/dastyar/actions/jobs/<id>/logs`.

### Pitfalls learned in 2.32.22 (emulator)
- **Pre-check the fixture with the reference, in its own job, before the app is judged** (`wake_clip.py`, job `wake_fixture`): a red fixture
  job means the clip, never the app. Build fixtures from renders the reference already reads right; take the assistant name from the app source.
- **A harness timeout shorter than the app's own deadline manufactures «no reply» FAILs** (run 51045586795: 10 s wait vs §102's 11 s). Wait for
  the app's completion line, capped above its deadline.
- **Process-lifetime state leaks between checks:** zero-input captures early in the run demote mic sources (`MicPolicy.markDead`) for every later
  check; read `order (§107)` before comparing two runs.
- Diagnostics on a shared key run once, last, paced (`PENDING_AB`).
- **Read the app's deadline from its source, never copy it** (`turn_wait.py` parses `SttPolicy.deadlineMs`): run 51079657034 API 30 speech_flat
  failed only because audio_turn read the log 9 s after capture end while the app's second STT request was still inside its 15 s deadline.
- **Injection lag can grow with the stream's age** (API 30, two runs: lag ≈ 1/3 of the stream age at play): give a timed clip a fresh stream on
  one-stream-per-capture images; measure name arrival (Vosk word time + «listening») before blaming the app.
- **Dead-source marks now expire (§108, 5 min)**; `[mic] dead-source mark expired (§108)` lines explain an order change between checks.

### Pitfalls learned in 2.32.21 (emulator)
- **Dump the exact bytes before blaming a pipeline stage.** The WakeLead «pre-roll cut» hypothesis lived for two rounds; one emulator-only WAV dump
  (`SttDump`, gated by an emulator kernel AND `debug.velora.sttdump=1`) refuted it in one run: API 34 bytes identical to the clip.
- **A guest driver can cap what a HAL property asks for.** virtio_snd `pcm_buffer_ms` (160) limits `buffer_bytes_max` at probe, so HAL
  multiplier 8 could not lengthen the ALSA buffer. Raising it + rebinding removed EIO but the emulator's injectAudio then delivered zeros —
  never rebind virtio-snd under a running emulator again.
- **Fewer emulator cores helped but did not fix** «late delivering» (API 34: 4 cores 2438 lines, 3 cores 1230). Judge fidelity-sensitive checks
  on API 30 (Intel HDA, 0 inserts) and record the insert count as the SKIP evidence.
- API 30's HDA capture path reshapes the waveform (speech ≈ 1.29× longer, waveform correlation 0.1): compare envelopes there, not samples.
- **A/B the reference before blaming the app.** `stt_ab.py` sent the CLEAN synthetic wake clip to the cloud STT: 0/20 right with or without the
  name prompt, the command alone 11/11 ⇒ the fixture, not the prompt or the emulator, fails the wake text. Wake text is judged on API 30 only.
- **Validate the fixture against the reference before it judges the app.** Over four jobs the clean wake clip was read 0/39 — no API can pass
  wake text with it. Diagnostics that call the same API key (stt_ab.py) compete with the app under test for quota: run them on one API only.
- A SKIP «judged only on API 30» is only valid with the API 30 PASS of the same check in the same run: `api30_gate.py` enforces it in `release`.
- Parallel tool calls run at the same time: a «sleep N; poll» repeated in one batch does not wait N× — poll one call at a time.

### Pitfalls learned in 2.32.20 (emulator root causes)
- **Read the emulator's own source before changing the harness.** `external/qemu` (`audio/audio_forwarder.c`, `hw/audio/virtio-snd.c`) explained
  both the API 34 deaths and the zeros; «fwd: Warning! Unexpected active device!» in the job log is the tell (stderr, flushed at exit).
- **Compare image build props, not just API levels — and read them, don't infer them.** 2.32.20 claimed API 35 halved the HAL buffer
  (`period_size_multiplier` 2 vs 4); FALSE (2.32.21): API 34 getprop shows 2 and API 35 does not set it. The real difference is the kernel:
  6.6's ALSA timeout is max(100 ms, 1.1×buffer) vs 10 s on 6.1 — same stalls, EIO instead of «late».
- **Order of rules is a rule.** Adding §102 in front of the 2.25.1 script rule silently disabled it (§103).

### Pitfalls learned in 2.32.18 (emulator)
- **A loopback is only an echo test if its delay is physical.** A 2 s speaker→mic FIFO made Velora interrupt herself on API 34 (`aligned=false
  ERLE=0.0dB`); the app's echo canceller searches 0–300 ms. Keep the loopback ≤ 150 ms and record the delay.
- **Read the guest HAL before blaming the injection.** API 35 `android.hardware.audio@7.1-impl.ranchu` failed `pcm_readi`/`pcm_writei` with EIO
  even before any injection; changing the injection mode twice did not help (owner rule: same error twice → stop and report).
- **Clip time-stretch:** under load the guest inserts silence («pcm_readi was late … inserting 16000 us»), so a 21 s clip can last 25 s in the app.
  Judge end-of-speech timing on short clips only.
- **Gemini 503 is external:** all APIs saw helium 503 in the same hour; one resend after the 5-min cooldown, never PASS an all-5xx outage.

## Next work
**Start with `docs/HANDOFF-NEXT.md`** (user decisions of 2026-12-20, approved settings design v2, next-version spec, task order).
Then `docs/HANDOFF-2.29.3.md` (what 2.29.3 changed, what is untested on the SM-A266B, what remains, provider seams).
Reports: `docs/reports/audit-2.29.3.md`, `docs/reports/critic-review-release.md`. Spec: `docs/specs/memory-conversation-persian-speech.md`.

### Pitfalls learned in 2.30.1
- **Never feed tone/delivery notes to a speech model as speakable text.** 2.30.0 prefixed each Live turn with `⟦گرم و صمیمی…⟧` and told the
  model in the system prompt "don't read it"; on the device Live read it aloud («با لحن گرم و صمیمی گفته شود»). A native-audio model treats
  everything in the user turn as the script. Put tone guidance once in the system instruction (or real engine parameters: pitch/rate,
  voice config), keep turns = the sentence only (`LivePayload.turn`, `LivePayloadTest`), and keep the defensive `StageDirections` sanitizer
  on every model output that reaches speech or the screen. For audio you cannot edit, request `outputAudioTranscription` and log leaks.
- **Strip stage directions before `Speaker.clean()`**: `clean` turns `*` into spaces, so «*لبخند*» became the spoken word «لبخند».
- **Diacritics depend on the engine:** Gemini Live uses them (keep, but `Diacritics.repair` so no mark is orphaned: after a space,
  digit, `${…}` or tatweel); phone TTS engines voice them badly (strip; respell tanween «حتماً→حتمن» and ezafe «ه‌یِ→ه‌ی»).
- **Ezafe after an interpolated word is not a bare kasra:** `"${weekday}ِ"` gives «جمعهِ»/«سهِ». Use `Ezafe.attach(word)` («جمعه‌یِ»، «سه‌یِ»،
  «دویِ»، «دهِ»). `PronunciationAuditTest.everyHardCodedSpokenStringIsClean` scans all diacritised literals and fails on these patterns.
- **The toolchain in /tmp is wiped between sessions** (2.30.1 re-fetched Temurin 17 aarch64, gradle 8.5, platform-34, build-tools r34 and the
  lzhiyong aapt2 in ~1 min; same URLs as above).


### Pitfalls learned in 2.32.3 (audit)
- **A joined clip inherits the worst of its parts.** Name + command was audited as CLEAN whenever the name was clean, even when the command
  was a barge-in over Velora's greeting. Audit every part (`ClipAudit.joinName(nameClean, command)`) before concatenating audio for a voiceprint.
- **A background check with a timeout needs a single owner of the decision.** The wake-hit voice check could finish after the loop's 2 s
  wait and post a beep mid-session. Use a claim token (`HitCheckToken`): first finisher decides, the loser only logs.
- **Local toolchain:** with `GRADLE_USER_HOME` moved (e.g. `/tmp/tc/gh`), copy `gradle.properties` (aapt2 override) there too, or
  `processDebugResources` fails with «aapt2: Syntax error: Unterminated quoted string» (x86 aapt2 from Maven run on aarch64).

### Pitfalls learned in 2.32.1 (wake greeting)
- **Every path that ends a voice session must be audited, not just the obvious one.** The "wakes then shuts off" report had four separate
  silent `break`s: stage-2 name reject, owner-lock gate on a bare-name wake turn, owner-lock on the short first command, empty name transcript.
- **Custom wake names need fuzzy stage-2 matching** (Gemini writes «سارا» as «ساره»/«Sara»); keep the default name strict (its near words are real words).
- **Don't score speaker vectors on music-contaminated audio** (ERLE < 3 dB): the owner scored −0.03. Pass `unreliableAudio` to the gate.
- **Short fixed sentences**: `Speaker.speakQuick` caches the Live audio per voice and plays it locally next time.
