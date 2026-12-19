#!/usr/bin/env python3
"""Velora — PROPOSAL previews (no app code yet): grouped Settings home, one page per section, chat ≡ drawer.
2.29.3: rebuilt from the real inventory (docs/HANDOFF-2.29.3.md §5 / audit §5): 8 sections incl. «تماس و پیام»,
every item = title + one-line Persian description + status badge (فعال / غیرفعال / نیاز به دسترسی).
Badge states are SAMPLE data (a phone with screen control off and no voice print), not read from a device.
Same assets/fonts/helpers as design/mockup-slicer (compose.py, fit.py, personalize.py). 1080×2400 @420dpi, 3-button nav.
No text below 11 sp (29 px at 420 dpi). Every text is measured: overflow/clipping is reported and fails the run.
  settings_main.png          settings home (8 sections)
  settings_<id>.png          one page per section (fits one screen, no scroll)
  drawer_menu.png            chat ≡ menu (black/gold glass drawer)
usage: python3 settings_preview.py   (writes next to this file)
"""
import os, sys, math
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "design/mockup-slicer"))
import compose as C   # noqa
import fit as F       # noqa
import personalize as P  # noqa

RES = os.path.join(ROOT, "app/src/main/res/drawable-nodpi")
SCR = F.SCREENS["2400"]
W, H, d = SCR["w"], SCR["h"], SCR["density"]
TOP = round(SCR["status_dp"] * d); BOT = round(SCR["nav_dp"] * d)
PF = dict(W=W, H=H, top=TOP, bot=BOT, d=d)
CREAM = (244, 240, 232); SUB = (170, 162, 146); GOLD = (240, 196, 92); GOLD_L = (255, 226, 150)
OK = (54, 207, 77); WARN = (255, 170, 60); OFF = (120, 114, 102)
glass = P.glass
MIN_PX = 29          # 11 sp @ 420 dpi
BADGE_PX = 29
PROBLEMS = []


def txt(img, t, x, cy, size, weight="medium", color=CREAM, anchor="right", minx=None, maxx=None, where=""):
    """P.txt + measurement: text must stay inside [minx, maxx] (default: the screen) and be ≥ 11 sp."""
    if size < MIN_PX - 0.01: PROBLEMS.append(f"{where}: «{t}» {size}px < 11sp")
    d = "rtl" if any("\u0600" <= ch <= "\u06ff" for ch in t) else "ltr"
    b = C.ink(t, C.font(weight, size), d); w = b[2] - b[0]
    left = x - w if anchor == "right" else (x - w / 2 if anchor == "center" else x)
    lo = 0 if minx is None else minx; hi = W if maxx is None else maxx
    if left < lo - 0.5 or left + w > hi + 0.5:
        PROBLEMS.append(f"{where}: «{t}» overflows ({left:.0f}..{left + w:.0f} not in {lo:.0f}..{hi:.0f})")
    P.txt(img, t, x, cy, size, weight, color, anchor)
    return w


def res(name):
    return Image.open(os.path.join(RES, name)).convert("RGBA")


def ambient(img):
    hdr = res("vl_bg_header.webp")
    hh = round(W * hdr.height / hdr.width)
    hdr = hdr.resize((W, hh), Image.LANCZOS).filter(ImageFilter.GaussianBlur(3))
    a = np.array(hdr); a[..., 3] = (np.linspace(255, 0, hh)[:, None] * .55).astype(np.uint8)
    img.alpha_composite(Image.fromarray(a), (0, TOP - 120))


# ─────────────────────────── gold line icons (drawn, 2× supersampled)
def icon(img, kind, cx, cy, s, col=GOLD):
    k = 2; S = int(s * k); L = Image.new("RGBA", (S, S)); dr = ImageDraw.Draw(L)
    c = col + (255,); w = max(3, int(S * .075)); m = S / 2

    def ln(pts): dr.line([(x * S, y * S) for x, y in pts], fill=c, width=w, joint="curve")

    def circ(x, y, r, fill=False): dr.ellipse([(x - r) * S, (y - r) * S, (x + r) * S, (y + r) * S], outline=None if fill else c, fill=c if fill else None, width=w)

    def arc(x, y, r, a0, a1): dr.arc([(x - r) * S, (y - r) * S, (x + r) * S, (y + r) * S], a0, a1, fill=c, width=w)
    if kind == "ai":       # sparkle
        dr.polygon([(m, S * .08), (m + S * .1, m - S * .1), (S * .92, m), (m + S * .1, m + S * .1), (m, S * .92), (m - S * .1, m + S * .1), (S * .08, m), (m - S * .1, m - S * .1)], outline=c, width=w)
        circ(.82, .2, .05, True)
    elif kind == "voice":  # orb + waves
        circ(.5, .5, .2); arc(.5, .5, .34, 300, 60); arc(.5, .5, .34, 120, 240); arc(.5, .5, .46, 315, 45); arc(.5, .5, .46, 135, 225)
    elif kind == "look":   # palette
        arc(.5, .52, .38, 40, 330); ln([(.79, .73), (.64, .62), (.58, .74)]); circ(.36, .36, .06, True); circ(.56, .28, .06, True); circ(.3, .58, .06, True)
    elif kind == "perm":   # shield + check
        ln([(.5, .08), (.84, .22), (.8, .58), (.5, .9), (.2, .58), (.16, .22), (.5, .08)]); ln([(.34, .5), (.46, .62), (.68, .38)])
    elif kind == "bell":
        ln([(.24, .7), (.28, .4)]); arc(.5, .42, .22, 180, 360); ln([(.72, .4), (.76, .7), (.24, .7)]); arc(.5, .74, .1, 0, 180); circ(.5, .14, .04, True)
    elif kind == "lock":
        dr.rounded_rectangle([.22 * S, .44 * S, .78 * S, .88 * S], radius=S * .08, outline=c, width=w); arc(.5, .44, .18, 180, 360); ln([(.32, .44), (.32, .44)]); circ(.5, .64, .05, True)
    elif kind == "info":
        circ(.5, .5, .38); circ(.5, .3, .045, True); ln([(.5, .44), (.5, .7)])
    elif kind == "home":
        ln([(.14, .5), (.5, .16), (.86, .5)]); ln([(.24, .42), (.24, .84), (.76, .84), (.76, .42)]); ln([(.43, .84), (.43, .62), (.57, .62), (.57, .84)])
    elif kind == "new":    # chat bubble +
        dr.rounded_rectangle([.12 * S, .16 * S, .88 * S, .7 * S], radius=S * .14, outline=c, width=w); ln([(.3, .7), (.24, .88), (.46, .7)]); ln([(.5, .3), (.5, .56)]); ln([(.37, .43), (.63, .43)])
    elif kind == "memory":  # brain-ish: two arcs + dots
        arc(.38, .5, .26, 90, 270); arc(.62, .5, .26, 270, 90); ln([(.5, .24), (.5, .76)]); circ(.36, .42, .04, True); circ(.64, .58, .04, True)
    elif kind == "clock":
        circ(.5, .52, .36); ln([(.5, .52), (.5, .32)]); ln([(.5, .52), (.66, .6)]); ln([(.2, .14), (.1, .26)]); ln([(.8, .14), (.9, .26)])
    elif kind == "log":
        for y in (.28, .5, .72): ln([(.36, y), (.86, y)]); circ(.18, y, .045, True)
    elif kind == "call":   # handset + message bubble
        dr.line([(.2 * S, .3 * S), (.3 * S, .2 * S)], fill=c, width=w)
        arc(.5, .5, .36, 120, 240); ln([(.2, .3), (.3, .2), (.42, .34), (.34, .44)]); ln([(.32, .76), (.46, .66), (.58, .78), (.48, .86)])
        dr.rounded_rectangle([.54 * S, .12 * S, .9 * S, .4 * S], radius=S * .07, outline=c, width=w); ln([(.62, .4), (.6, .5), (.7, .4)])
    elif kind == "gear":
        for i in range(8):
            a = i * math.pi / 4; ln([(.5 + .3 * math.cos(a), .5 + .3 * math.sin(a)), (.5 + .42 * math.cos(a), .5 + .42 * math.sin(a))])
        circ(.5, .5, .28); circ(.5, .5, .11)
    L = L.resize((int(s), int(s)), Image.LANCZOS)
    g = L.filter(ImageFilter.GaussianBlur(4)); a = np.array(g); a[..., 3] = (a[..., 3] * .55).astype(np.uint8)
    img.alpha_composite(Image.fromarray(a), (int(cx - s / 2), int(cy - s / 2)))
    img.alpha_composite(L, (int(cx - s / 2), int(cy - s / 2)))


def icon_disk(img, kind, cx, cy, D=100):
    lay = Image.new("RGBA", img.size); dr = ImageDraw.Draw(lay)
    dr.ellipse([cx - D / 2, cy - D / 2, cx + D / 2, cy + D / 2], fill=(20, 16, 10, 235))
    img.alpha_composite(lay)
    ring = res("vl_ring.png")   # the real hollow gold ring (centre 76,78 of 185×180 at S; Ø134 mock)
    k = D / (134 * C.S); rw, rh = round(ring.width * k), round(ring.height * k)
    img.alpha_composite(ring.resize((rw, rh), Image.LANCZOS), (round(cx - 76 * C.S * k), round(cy - 78 * C.S * k)))
    icon(img, kind, cx, cy, D * .46)


def badge(img, kind, x_left, cy, label=None):
    col, t = {"on": (OK, "فعال"), "need": (WARN, "نیاز به دسترسی"), "off": (OFF, "غیرفعال")}[kind]
    t = label or t
    f = C.font("medium", BADGE_PX); b = C.ink(t, f, "rtl"); tw = b[2] - b[0]
    w = tw + 72; h = 54
    box = (x_left, cy - h / 2, x_left + w, cy + h / 2)
    glass(img, box, 25, fill=(10, 9, 7, 215), rim=col, rim_alpha=200, sheen=False)
    dr = ImageDraw.Draw(img); dx = box[2] - 26
    g = Image.new("RGBA", img.size); ImageDraw.Draw(g).ellipse([dx - 12, cy - 12, dx + 12, cy + 12], fill=col + (120,)); img.alpha_composite(g.filter(ImageFilter.GaussianBlur(5)))
    dr.ellipse([dx - 7, cy - 7, dx + 7, cy + 7], fill=col + (255,))
    txt(img, t, dx - 20, cy, BADGE_PX, "medium", CREAM)
    return w


def badge_w(kind, label=None):
    t = label or {"on": "فعال", "need": "نیاز به دسترسی", "off": "غیرفعال"}[kind]
    b = C.ink(t, C.font("medium", BADGE_PX), "rtl"); return b[2] - b[0] + 72


def chevron_left(img, x, cy, col=GOLD, s=18):
    ImageDraw.Draw(img).line([(x + s, cy - s), (x, cy), (x + s, cy + s)], fill=col + (255,), width=5, joint="curve")


def orb_thumb(name, D):
    im = res(name).resize((D, D), Image.LANCZOS)
    a = np.array(im).astype(np.float32)
    mx = a[..., :3].max(axis=2)
    alpha = np.clip((mx - 6) * 255 / 249, 0, 255)
    yy, xx = np.mgrid[0:D, 0:D]; r = np.hypot(xx - (D - 1) / 2, yy - (D - 1) / 2) / (D / 2)
    alpha *= np.clip((1 - r) / .08, 0, 1)
    k = 255 / np.maximum(mx, 1)
    out = np.dstack([np.clip(a[..., i] * k, 0, 255) for i in range(3)] + [alpha]).astype(np.uint8)
    return Image.fromarray(out)


def header(img, title, subtitle):
    M = 48; x1 = W - M; cy = TOP + 28 + 50
    ImageDraw.Draw(img).line([(x1 - 28, cy - 24), (x1 - 4, cy), (x1 - 28, cy + 24)], fill=GOLD + (255,), width=7, joint="curve")
    txt(img, title, x1 - 60, cy, 56, "bold", CREAM)
    txt(img, subtitle, x1 - 60, cy + 62, 30, "medium", SUB)
    return TOP + 28 + 176


# ─────────────────────────── real inventory (SettingsActivity + MainActivity ≡, 2.29.3)
# (icon, id, title, one-line description, [(title, description, status)])  status: on / off / need
SECTIONS = [
    ("ai", "ai", "حساب و هوش مصنوعی", "کلید Gemini، مدل‌ها، سرعت پاسخ و رفتار دستیار", [
        ("کلید Gemini", "کلید شخصی شما برای فهمیدن و جواب دادن", "on"),
        ("مدل اصلی", "مغز کارهای چندمرحله‌ای روی گوشی", "on"),
        ("مدل پاسخ سریع", "برای گپ، سؤال و دستور یک‌قدمی", "on"),
        ("سرعت پاسخ", "سریع‌تر یا دقیق‌تر؛ چهار سطح", "on"),
        ("پراکسی (Base URL)", "نشانی واسط؛ خالی یعنی مستقیم", "off"),
        ("تست اتصال", "بررسی کلید و فهرست مدل‌ها", "on"),
        ("اجرای کارها در پس‌زمینه", "آهنگ و زنگ بی‌بیرون بردن شما از اپ", "on"),
        ("اسکرین‌شات هوشمند", "تصویر صفحه به مدل؛ فیلد رمز هرگز", "on"),
        ("گزارش صوتی کارها", "وسط کار با صدا می‌گوید چه می‌کند", "off"),
        ("حداکثر اقدام", "سقف قدم‌های هر کار", "on"),
    ]),
    ("voice", "voice", "صدا و گوی", "گوی ولورا، گوینده، بیدارباش و گفت‌وگوی هم‌زمان", [
        ("گوی ولورا", "شکل گوی هنگام گوش دادن؛ پیش‌فرض نشان ولورا", "on"),
        ("جواب صوتی", "پاسخ‌ها با صدا خوانده شوند", "on"),
        ("گوینده", "صدای ثابت ولورا (زن/مرد) و تست صدا", "on"),
        ("اعراب‌گذاری کامل", "تلفظ دقیق‌تر کلمه‌ها", "on"),
        ("گوش دادن به کلمه‌ی بیدارباش", "صدا زدن ولورا بی‌لمس، آفلاین", "need"),
        ("کلمه‌ی بیدارباش", "اسمی که با آن صدا می‌زنید", "on"),
        ("صفحه خاموش هم گوش بده", "مصرف باتری بیشتر", "off"),
        ("حساسیت", "کمتر یا بیشتر بیدار شدن", "on"),
        ("تأیید دوم کلمه (آنلاین)", "کمتر بیدار شدن بی‌جا", "on"),
        ("صدای بیدار شدن و لرزش", "بازخورد لحظه‌ی بیدار شدن", "on"),
        ("گفت‌وگوی هم‌زمان", "وسط حرف ولورا هم می‌شنود", "on"),
        ("قطع حرف ولورا", "همیشه، فقط با هدفون یا خاموش", "on"),
    ]),
    ("look", "look", "ظاهر و شخصی‌سازی", "پس‌زمینه‌ی گفتگو، رنگ اصلی، شیشه‌ی حباب‌ها", [
        ("پس‌زمینه‌ی گفتگو", "طرح پیش‌فرض، شش رنگ تیره یا عکس خودتان", "on"),
        ("محو و تیرگی عکس", "فقط وقتی عکس خودتان انتخاب شده", "off"),
        ("رنگ اصلی", "طلایی، رزگلد، پلاتینی، زمردی، یاقوتی", "on"),
        ("شیشه‌ی حباب‌ها", "تیرگی حباب‌های گفت‌وگو", "on"),
        ("شهر هوا", "شهری که کارت هوا نشان می‌دهد", "on"),
        ("بازگشت به پیش‌فرض", "ظاهر اولیه، با امکان برگرداندن", "on"),
    ]),
    ("perm", "perm", "دسترسی‌ها", "مجوزهایی که هر قابلیت لازم دارد", [
        ("کنترل صفحه (دسترس‌پذیری)", "لازم برای همه‌ی کارها روی اپ‌ها", "need"),
        ("نمایش روی برنامه‌ها", "گوی شناور روی اپ‌های دیگر (اختیاری)", "on"),
        ("میکروفون و اعلان", "شنیدن صدای شما و اعلان‌ها", "on"),
        ("دسترسی به فایل‌ها", "فرستادن و پیدا کردن فایل", "need"),
        ("مخاطبین، تماس و آهنگ‌ها", "زنگ زدن، پیام و پخش آهنگ گوشی", "on"),
        ("وضعیت تماس (اختیاری)", "میکروفون وسط تماس خاموش بماند", "need"),
        ("رفع «تنظیم محدودشده»", "برای اپ نصب‌شده خارج از فروشگاه", "on"),
    ]),
    ("call", "call", "تماس و پیام", "تماس هوشمند، اسم مخاطب‌ها، سیم‌کارت", [
        ("تماس هوشمند", "گرفتن تماس بی‌لمس صفحه؛ یک بار راه‌اندازی", "need"),
        ("اسم‌های یادگرفته‌ی مخاطب", "«مامان» یعنی کدام مخاطب؛ ویرایش و حذف", "on"),
        ("سیم‌کارت تماس ولورا", "سیم‌کارت انتخاب‌شده برای تماس", "on"),
        ("میکروفون وسط تماس خاموش", "حریم طرف تماس حفظ می‌شود", "on"),
    ]),
    ("bell", "bell", "اعلان‌ها و زنگ", "کارهای زمان‌بندی‌شده و صدای پایان کار", [
        ("کارهای زمان‌بندی‌شده", "تماس، پیامک، واتس‌اپ، تلگرام و یادآوری", "on"),
        ("آلارم دقیق", "اجرای کار درست سر ساعت", "need"),
        ("صدای امضا در پایان کار", "وقتی کاری با موفقیت تمام شد", "on"),
        ("اجازه‌ی اعلان", "پیوند کوتاه به همان مجوز", "on"),
    ]),
    ("lock", "lock", "حریم خصوصی و امنیت", "صدای من، ضد پخش ضبط، قفل صفحه، حافظه", [
        ("فقط به صدای من جواب بده", "تا ثبت صدای شما خاموش است", "off"),
        ("ثبت یا آزمایش صدای من", "چند جمله برای شناختن صدای شما", "on"),
        ("ضد پخش صدای ضبط‌شده", "صدای پخش‌شده از بلندگو دستور نیست", "on"),
        ("قفل سخت صفحه", "کار حساس وقتی گوشی قفل است نه", "off"),
        ("به خاطر سپردن گفت‌وگوها", "ولورا گفت‌وگوها را به یاد دارد", "on"),
        ("دیدن و ویرایش حافظه", "حذف تکی، افزودن و زمینه", "on"),
        ("پاک کردن همه‌ی حافظه", "همه‌ی چیزهای ذخیره‌شده پاک شود", "on"),
        ("گزارش اقدام‌ها", "آنچه ولورا انجام داد، بی‌محتوا", "on"),
    ]),
    ("info", "info", "درباره و عیب‌یابی", "نسخه، عیب‌یابی صدا و گزارش خطا", [
        ("نسخه‌ی ولورا", "۲.۲۹.۳ · نسخه‌ی شخصی", "on"),
        ("عیب‌یابی صدا", "میکروفون فعال، سطح صدا و رخدادها", "on"),
        ("کپی گزارش صدا", "برای فرستادن به پشتیبانی", "on"),
        ("گزارش خطا", "فقط بعد از یک خطا دیده می‌شود", "off"),
    ]),
]


def section_badge(items):
    st = [s for _, _, s in items]
    if "need" in st: return ("need", None)
    return ("on", None)


def settings_main():
    img = Image.new("RGBA", (W, H), (4, 4, 4, 255)); ambient(img)
    M = 40; x0, x1 = M, W - M
    y = header(img, "تنظیمات", "همه‌ی تنظیمات ولورا، مرتب در هشت بخش")
    # readiness strip
    sh = 124; glass(img, (x0, y, x1, y + sh), 34)
    cy = y + sh / 2
    txt(img, "آمادگی ولورا", x1 - 40, cy - 24, 36, "bold", CREAM, minx=x0 + 230, where="main/ready")
    txt(img, "کنترل صفحه خاموش است؛ برای روشن کردن بزنید", x1 - 40, cy + 26, 29, "medium", SUB, minx=x0 + 230, where="main/ready")
    for i in range(4):
        cx = x0 + 56 + i * 44; col = OK if i != 0 else WARN
        ImageDraw.Draw(img).ellipse([cx - 13, cy - 13, cx + 13, cy + 13], fill=col + (255 if i != 0 else 70,), outline=col + (255,), width=3)
    y += sh + 26
    ch = 190
    for kind, sid, title, desc, items in SECTIONS:
        glass(img, (x0, y, x1, y + ch), 38)
        icy = y + ch / 2
        icon_disk(img, kind, x1 - 78, icy, 100)
        st = section_badge(items)
        bw = badge_w(*st)
        left = x0 + 64 + bw + 20
        txt(img, title, x1 - 150, icy - 28, 40, "bold", CREAM, minx=left, where=f"main/{sid}")
        txt(img, desc, x1 - 150, icy + 30, 29, "medium", SUB, minx=x0 + 64, where=f"main/{sid}")
        chevron_left(img, x0 + 26, icy - 28)
        badge(img, st[0], x0 + 64, icy - 28, st[1])
        y += ch + 14
    txt(img, "نمونه‌ی پیشنهادی ۲.۲۹.۳ · وضعیت‌ها نمونه‌اند", W / 2, y + 30, 29, "medium", (120, 112, 98), anchor="center", where="main/foot")
    if y + 60 > H - BOT: PROBLEMS.append(f"main: content ends at {y + 60:.0f} > {H - BOT} (does not fit one screen)")
    F.status_bar(img, PF); F.nav_bar(img, PF)
    return img


def orb_row(img, x0, x1, y):
    """گوی ولورا: ردیف انتخاب (نشان ولورا پیش‌فرض) — زیر «صدا و گوی»"""
    Dd = 112; gap = 62; tcy = y + 70
    items = [("vl_emblem_brand.png", "نشان ولورا", True), ("velora_orb_smoke.webp", "دود طلایی", False),
             ("velora_orb_crystal.webp", "کریستال", False), ("velora_orb_cres_liquidgold.webp", "طلای مایع", False)]
    for i, (fn, lbl, sel) in enumerate(items):
        cx = x1 - 40 - Dd / 2 - i * (Dd + gap)
        lay = Image.new("RGBA", img.size); ImageDraw.Draw(lay).ellipse([cx - Dd / 2, tcy - Dd / 2, cx + Dd / 2, tcy + Dd / 2], fill=(8, 7, 5, 255)); img.alpha_composite(lay)
        if fn.startswith("vl_"):
            e = res(fn); ew = int(Dd * .92); eh = int(ew * e.height / e.width)
            img.alpha_composite(e.resize((ew, eh), Image.LANCZOS), (int(cx - ew / 2), int(tcy - eh / 2)))
        else:
            t = orb_thumb(fn, Dd - 10); img.alpha_composite(t, (int(cx - t.width / 2), int(tcy - t.height / 2)))
        dr = ImageDraw.Draw(img)
        if sel:
            g = Image.new("RGBA", img.size); ImageDraw.Draw(g).ellipse([cx - Dd / 2 - 10, tcy - Dd / 2 - 10, cx + Dd / 2 + 10, tcy + Dd / 2 + 10], outline=GOLD + (150,), width=12); img.alpha_composite(g.filter(ImageFilter.GaussianBlur(6)))
            dr.ellipse([cx - Dd / 2 - 6, tcy - Dd / 2 - 6, cx + Dd / 2 + 6, tcy + Dd / 2 + 6], outline=GOLD + (255,), width=5)
            P.check_badge(img, cx + Dd / 2 - 12, tcy - Dd / 2 + 12, 20, GOLD)
        else:
            dr.ellipse([cx - Dd / 2, tcy - Dd / 2, cx + Dd / 2, tcy + Dd / 2], outline=(90, 78, 56, 255), width=2)
        txt(img, lbl, cx, tcy + Dd / 2 + 30, 29, "bold" if sel else "medium", CREAM if sel else SUB, anchor="center",
            minx=cx - (Dd + gap) / 2 + 6, maxx=cx + (Dd + gap) / 2 - 6, where="voice/orb")
    cx = x1 - 40 - Dd / 2 - len(items) * (Dd + gap)
    glass(img, (cx - Dd / 2, tcy - Dd / 2, cx + Dd / 2, tcy + Dd / 2), Dd / 2, fill=(14, 12, 9, 215), sheen=False)
    txt(img, P.fa(len(ORB_IDS) - len(items)), cx, tcy - 2, 38, "bold", GOLD_L, anchor="center", where="voice/orb")
    txt(img, "گوی دیگر", cx, tcy + Dd / 2 + 30, 29, "medium", SUB, anchor="center", minx=x0 + 10, maxx=cx + (Dd + gap) / 2, where="voice/orb")
    return 196


# همان کاتالوگ برنامه (OrbCatalog.ALL، ۲.۲۹.۳): نشان ولورا + ۱۹ گوی
ORB_IDS = ["emblem", "crescent_glass", "frosted", "crystal", "violet", "rosegold", "nightsky", "smoke",
           "silk_pearl", "silk_champagne", "silk_rosegold", "silk_violet", "silk_aqua", "silk_black",
           "cres_liquidgold", "cres_thin", "cres_ribbon", "cres_iridescent", "cres_champagne", "cres_violetgold"]


def section_page(sec):
    kind, sid, title, desc, items = sec
    img = Image.new("RGBA", (W, H), (4, 4, 4, 255)); ambient(img)
    M = 40; x0, x1 = M, W - M
    y = header(img, title, desc)
    n = len(items)
    avail = H - BOT - 70 - y - (196 if sid == "voice" else 0)
    rowh = min(140, int(avail / n))
    if rowh < 118: PROBLEMS.append(f"{sid}: rows {rowh}px too tight for {n} items")
    gh = rowh * n + (196 if sid == "voice" else 0)
    glass(img, (x0, y, x1, y + gh), 36)
    ry = y
    maxbw = max(badge_w(s) for _, _, s in items)
    for i, (t, ds, st) in enumerate(items):
        cyr = ry + rowh / 2
        if i:
            ImageDraw.Draw(img).line([(x0 + 40, ry), (x1 - 40, ry)], fill=(70, 58, 36, 255), width=2)
        bw = badge_w(st)
        badge(img, st, x0 + 36, cyr - 22, None)
        txt(img, t, x1 - 40, cyr - 22, 36, "bold", CREAM, minx=x0 + 36 + bw + 20, where=f"{sid}/{t}")
        txt(img, ds, x1 - 40, cyr + 26, 29, "medium", SUB, minx=x0 + 36, where=f"{sid}/{t}")
        ry += rowh
        if sid == "voice" and i == 0:
            ry += orb_row(img, x0, x1, ry - 6)
    if ry > H - BOT - 60: PROBLEMS.append(f"{sid}: content ends at {ry:.0f} > {H - BOT - 60} (does not fit one screen)")
    txt(img, f"{P.fa(n)} مورد · وضعیت‌ها نمونه‌اند", W / 2, ry + 40, 29, "medium", (120, 112, 98), anchor="center", where=f"{sid}/foot")
    F.status_bar(img, PF); F.nav_bar(img, PF)
    return img


# ─────────────────────────── chat ≡ drawer (today the menu has 3 items; the rest are NEW shortcuts to existing pages)
DRAWER = [
    ("گفت‌وگو", [("new", "گفت‌وگوی جدید", "پاک کردن صفحه و شروع دوباره", "on", False),
                 ("home", "صفحه‌ی اصلی", "برگشت به خانه‌ی ولورا", "on", False)]),
    ("ولورا", [("look", "شخصی‌سازی گفتگو", "پس‌زمینه، رنگ اصلی و حباب‌ها", "on", False),
               ("memory", "حافظه ولورا", "دیدن، افزودن یا فراموش کردن", "on", True),
               ("clock", "کارهای زمان‌بندی‌شده", "تماس، پیام و یادآوری سر وقت", "on", True),
               ("log", "گزارش اقدام‌ها", "آنچه ولورا انجام داد، بی‌محتوا", "on", True)]),
    ("", [("gear", "تنظیمات", "همه‌ی تنظیمات در هشت بخش", "need", True),
          ("info", "درباره‌ی ولورا", "نسخه‌ی ۲.۲۹.۳ و عیب‌یابی صدا", "on", True)]),
]


def new_tag(img, x_right, cy):
    f = C.font("medium", 29); b = C.ink("تازه", f, "rtl"); w = b[2] - b[0] + 32
    glass(img, (x_right - w, cy - 22, x_right, cy + 22), 22, fill=(30, 24, 12, 220), rim=GOLD, rim_alpha=230, sheen=False)
    P.txt(img, "تازه", x_right - 16, cy, 29, "medium", GOLD_L)
    return w


def drawer_menu():
    bgp = os.path.join(ROOT, "out/chat_screen.png")
    img = Image.open(bgp).convert("RGBA").resize((W, H)) if os.path.exists(bgp) else Image.new("RGBA", (W, H), (6, 6, 6, 255))
    img = img.filter(ImageFilter.GaussianBlur(10))
    img.alpha_composite(Image.new("RGBA", (W, H), (0, 0, 0, 175)))
    PW = 900
    pan = Image.new("RGBA", (W, H)); ImageDraw.Draw(pan).rounded_rectangle([-60, 0, PW, H], radius=56, fill=(9, 8, 6, 246)); img.alpha_composite(pan)
    hdr = res("vl_bg_header.webp"); hh = round(PW * hdr.height / hdr.width)
    hdr = hdr.resize((PW, hh), Image.LANCZOS).filter(ImageFilter.GaussianBlur(4))
    a = np.array(hdr); a[..., 3] = (np.linspace(255, 0, hh)[:, None] * .5).astype(np.uint8)
    img.alpha_composite(Image.fromarray(a), (0, TOP - 90))
    R = Image.new("RGBA", (W, H)); ImageDraw.Draw(R).rounded_rectangle([-60, 0, PW, H], radius=56, outline=GOLD + (255,), width=3)
    ra = np.array(R); ra[..., 3] = (ra[..., 3] * np.clip(1 - np.arange(H) / H * .7, .3, 1)[:, None] * .7).astype(np.uint8)
    R = Image.fromarray(ra); img.alpha_composite(R.filter(ImageFilter.GaussianBlur(6))); img.alpha_composite(R)
    x0, x1 = 40, PW - 40
    e = res("vl_emblem_brand.png"); ew = 200; eh = round(ew * e.height / e.width)
    ey = TOP + 36
    img.alpha_composite(e.resize((ew, eh), Image.LANCZOS), (round(PW / 2 - ew / 2), ey))
    y = ey + eh + 8
    txt(img, "ولورا", PW / 2, y + 26, 52, "bold", (243, 202, 93), anchor="center", maxx=PW, where="drawer")
    y += 82
    dr = ImageDraw.Draw(img); st = "آماده‌ام · بیدارباش روشن"
    f = C.font("medium", 29); b = C.ink(st, f, "rtl"); tw = b[2] - b[0]
    dx = PW / 2 + tw / 2 + 22
    dr.ellipse([dx - 8, y - 8, dx + 8, y + 8], fill=OK + (255,))
    txt(img, st, dx - 22, y, 29, "medium", SUB, maxx=PW, where="drawer")
    y += 46
    cx, cyc = x0 + 30, TOP + 66
    dr.line([(cx - 18, cyc - 18), (cx + 18, cyc + 18)], fill=GOLD + (255,), width=6); dr.line([(cx + 18, cyc - 18), (cx - 18, cyc + 18)], fill=GOLD + (255,), width=6)
    rowh = 150
    for gname, rows in DRAWER:
        if gname:
            txt(img, gname, x1 - 8, y + 30, 30, "bold", (200, 160, 80), where="drawer"); y += 60
        else:
            y += 14
        gh = rowh * len(rows)
        glass(img, (x0, y, x1, y + gh), 36)
        for i, (k, t, ds, bd, new) in enumerate(rows):
            ry = y + i * rowh; cyr = ry + rowh / 2
            if i:
                ImageDraw.Draw(img).line([(x0 + 40, ry), (x1 - 130, ry)], fill=(70, 58, 36, 255), width=2)
            icon_disk(img, k, x1 - 66, cyr, 84)
            bw = badge_w(bd)
            badge(img, bd, x0 + 30, cyr - 24, None)
            tw = txt(img, t, x1 - 124, cyr - 24, 36, "bold", CREAM, minx=x0 + 30 + bw + 16, where=f"drawer/{t}")
            if new:
                nw = new_tag(img, x1 - 124 - tw - 14, cyr - 24)
                if x1 - 124 - tw - 14 - nw < x0 + 30 + bw + 10: PROBLEMS.append(f"drawer/{t}: «تازه» tag collides with badge")
            txt(img, ds, x1 - 124, cyr + 28, 29, "medium", SUB, minx=x0 + 30, where=f"drawer/{t}")
        y += gh + 22
    if y > H - BOT - 100: PROBLEMS.append(f"drawer: content ends at {y:.0f} > {H - BOT - 100}")
    txt(img, "«تازه» = میان‌بر تازه به صفحه‌ای که الان هم هست", PW / 2, H - BOT - 60, 29, "medium", (120, 112, 98), anchor="center", minx=10, maxx=PW - 10, where="drawer/foot")
    F.status_bar(img, PF); F.nav_bar(img, PF)
    return img


if __name__ == "__main__":
    outs = [("settings_main", settings_main())] + [("settings_" + s[1], section_page(s)) for s in SECTIONS] + [("drawer_menu", drawer_menu())]
    for n, im in outs:
        im.convert("RGB").save(os.path.join(HERE, n + ".png"))
    total = sum(len(s[4]) for s in SECTIONS)
    print(f"{len(SECTIONS)} sections, {total} items")
    if PROBLEMS:
        print("PROBLEMS:"); [print(" -", p) for p in PROBLEMS]; sys.exit(1)
    print("ok: no clipped/overflowing text, all ≥ 11 sp")
