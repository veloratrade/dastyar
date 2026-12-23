# گزارش خودکار مشکلات (۲.۳۲.۴۰، vc130) — §131–§133

تصمیم صاحب پروژه (۲۰۲۶-۱۲-۲۴): هر مشکل برنامه بی هیچ کار کاربر، به‌صورت فایل در مخزن خصوصی `veloratrade/hamzad-reports` نوشته می‌شود.
قانون‌ها: `docs/specs/policy-rules.md` §131–§133. کد: `ProblemReport.kt` (منطق خالص، تست جدولی `ProblemReportTest`)، `ReportUpload.kt`
(Contents API، تست با سرور محلی `ReportUploadTest`)، `Reporter.kt` (تابعی که کد صدا می‌زند)، `ProblemReporter.kt` (بخش اندروید و WorkManager).

## مسیر فایل‌ها در مخزن
`reports/dastyar/<نوع>/<امضا>/<تاریخ‌ساعت UTC>_<شناسهٔ کوتاه دستگاه>/report.md` — نوع: crash، anr، native، killed، nonfatal.
امضا = ۱۲ کاراکتر هش نوع استثنای ریشه + ۵ فریم بالایی (بی شمارهٔ خط و متن پیام). شناسهٔ دستگاه = ۸ حرف اول یک UUID تصادفی که یک‌بار ساخته می‌شود.
موارد بیش از سقف فقط در `reports/dastyar/<نوع>/<امضا>/summary.md` شمرده می‌شوند (هر روز UTC و هر دستگاه یک ردیف).
`reports/dastyar/_ci-selftest/` فقط برای آزمون CI است و هر بار پاک می‌شود.

## محتوای هر گزارش (فقط این‌ها)
نوع، زمان با منطقهٔ زمانی (و UTC)، نام پردازش، سازنده و مدل، نسخهٔ اندروید و پوسته، نسخهٔ برنامه و versionCode، stack trace (برای ANR و
کرش بومی trace سیستم هم)، حداکثر ۲۰۰ خط آخر لاگ خود برنامه. پیش از ذخیره روی گوشی و ارسال حذف می‌شود: متن پیام‌ها و حرف‌های کاربر
(هر واژهٔ فارسی، هر متن داخل «»)، ایمیل و نام حساب، توکن و کلید، IP، مسیر و پرس‌وجوی URL، نام فایل‌ها، شماره تلفن و عددهای بلند (لاتین و فارسی).

## روی گوشی
- لحظهٔ کرش فقط یک فایل کوچک محلی (≤ ۶۴ KB) در پوشهٔ خصوصی برنامه؛ ارسال بعداً با WorkManager (شرط اینترنت، backoff). معافیت باتری لازم نیست.
- سقف هر دستگاه: هر امضا حداکثر یک فایل در ساعت، حداکثر ۳۰ فایل در روز UTC؛ بقیه فقط شمرده می‌شوند.
- API ۳۰ به بالا: علت‌های توقف پردازش (ANR، کرش بومی، خطای شروع، مصرف زیاد، کشته شدن پردازش در حال استفاده) در هر اجرا؛ زیر API ۳۰ بی‌صدا رد می‌شود.
- بیلد دیباگ/PR/محلی توکن ندارد ⇒ هیچ چیزی نوشته یا فرستاده نمی‌شود. روی شبیه‌ساز هم خاموش است (مگر آزمون CI با `setprop debug.velora.reports 1`).

## توکن (صاحب پروژه)
1. github.com ← Settings ← Developer settings ← Personal access tokens ← **Fine-grained tokens** ← Generate new token.
2. Resource owner: `veloratrade`؛ Repository access: **Only select repositories** ← فقط `veloratrade/hamzad-reports`.
3. Repository permissions ← **Contents: Read and write** (Metadata: Read-only خودکار). هیچ اجازهٔ دیگری لازم نیست. تاریخ انقضا کوتاه.
4. `veloratrade/dastyar` ← Settings ← Secrets and variables ← Actions ← New repository secret ← نام `DASTYAR_REPORTS_TOKEN`، مقدار = همان توکن.
5. هر نسخه توکن را عوض کنید (همان secret را Update کنید). CI فقط به بیلد ریلیزِ push/اجرای دستیِ `feat/execution-core` می‌دهدش، نه PR.

## آزمون CI
- کار release: `ci/reports/selftest.sh` بعد از APK یک فایل در `_ci-selftest` می‌نویسد، می‌خواند، با sha به‌روز می‌کند و پاک می‌کند؛ شکست ⇒
  خطای بلند در annotation و خلاصهٔ کار، ولی APK را نگه نمی‌دارد. بی توکن: «skipped: no token». 403 یعنی توکن اجازهٔ Contents write ندارد.
- شبیه‌ساز API 34: `ci/reports/app_e2e.sh` بعد از همهٔ آزمون‌ها خود برنامه را وادار به یک گزارش آزمایشی می‌کند، فایل را در مخزن پیدا و بررسی و پاک می‌کند (نتیجه‌ی کار را تغییر نمی‌دهد).
