#!/usr/bin/env python3
"""Velora — PROPOSAL previews (no app code): grouped Settings home + chat ≡ drawer.
Same assets/fonts/helpers as design/mockup-slicer (compose.py, fit.py, personalize.py). 1080×2400 @420dpi, 3-button nav.
  settings_main.png   grouped settings home (7 sections, status badges, orb picker placement under «صدا و گوی»)
  drawer_menu.png     chat ≡ menu as a black/gold glass drawer
usage: python3 settings_preview.py   (writes next to this file)
"""
import os, sys, math
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", "..", ".."))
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
txt = P.txt; glass = P.glass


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
    col, t = {"on": (OK, "فعال"), "need": (WARN, "نیاز به دسترسی"), "off": (OFF, "غیرفعال"), "new": (GOLD, "پیشنهاد")}[kind]
    t = label or t
    f = C.font("medium", 25); b = C.ink(t, f, "rtl"); tw = b[2] - b[0]
    w = tw + 72; h = 50
    box = (x_left, cy - h / 2, x_left + w, cy + h / 2)
    glass(img, box, 25, fill=(10, 9, 7, 215), rim=col, rim_alpha=200, sheen=False)
    dr = ImageDraw.Draw(img); dx = box[2] - 26
    g = Image.new("RGBA", img.size); ImageDraw.Draw(g).ellipse([dx - 12, cy - 12, dx + 12, cy + 12], fill=col + (120,)); img.alpha_composite(g.filter(ImageFilter.GaussianBlur(5)))
    dr.ellipse([dx - 7, cy - 7, dx + 7, cy + 7], fill=col + (255,))
    txt(img, t, dx - 20, cy, 25, "medium", CREAM)
    return w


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


# ─────────────────────────── settings home
SECTIONS = [
    ("ai", "حساب و هوش مصنوعی", "کلید Gemini، مدل اصلی و سریع، سرعت پاسخ، پراکسی", ("on", "کلید ذخیره شده"), "۶ مورد"),
    ("voice", "صدا و گوی", "جواب صوتی، گوینده، بیدارباش، قطع حرف و گوی ولورا", ("on", None), "۱۴ مورد"),
    ("look", "ظاهر و شخصی‌سازی", "پس‌زمینه‌ی گفتگو، رنگ اصلی، شیشه‌ی حباب‌ها", ("on", "طلایی"), "۵ مورد"),
    ("perm", "دسترسی‌ها", "کنترل صفحه، میکروفون، اعلان، مخاطبین، فایل‌ها", ("need", "۳ از ۴"), "۸ مورد"),
    ("bell", "اعلان‌ها و زنگ", "کارهای زمان‌بندی‌شده، آلارم دقیق، صدای پایان کار", ("on", None), "۴ مورد"),
    ("lock", "حریم خصوصی و امنیت", "فقط صدای من، ضد پخش ضبط، قفل صفحه، حافظه", ("off", "صدای من ثبت نشده"), "۸ مورد"),
    ("info", "درباره و عیب‌یابی", "نسخه، گزارش اقدام‌ها، عیب‌یابی صدا، گزارش خطا", None, "۵ مورد"),
]


def settings_main():
    img = Image.new("RGBA", (W, H), (4, 4, 4, 255)); ambient(img)
    M = 48; x0, x1 = M, W - M
    y = header(img, "تنظیمات", "همه‌ی تنظیمات ولورا، مرتب در هفت بخش")
    # readiness strip
    sh = 118; glass(img, (x0, y, x1, y + sh), 34)
    cy = y + sh / 2
    txt(img, "آمادگی ولورا", x1 - 40, cy - 22, 36, "bold", CREAM)
    txt(img, "کنترل صفحه خاموش است — برای فعال‌سازی بزنید", x1 - 40, cy + 26, 26, "medium", SUB)
    for i in range(4):   # 4 setup steps
        cx = x0 + 60 + i * 44
        col = OK if i < 3 else WARN
        ImageDraw.Draw(img).ellipse([cx - 13, cy - 13, cx + 13, cy + 13], fill=col + (255 if i < 3 else 70,), outline=col + (255,), width=3)
    y += sh + 30
    for kind, title, desc, st, count in SECTIONS:
        exp = kind == "voice"
        ch = 452 if exp else 176
        glass(img, (x0, y, x1, y + ch), 38, rim_alpha=230 if exp else 170)
        icy = y + 92
        icon_disk(img, kind, x1 - 82, icy, 104)
        txt(img, title, x1 - 158, icy - 26, 40, "bold", CREAM)
        txt(img, desc, x1 - 158, icy + 26, 26, "medium", SUB)
        chevron_left(img, x0 + 30, icy)
        if st:
            badge(img, st[0], x0 + 74, icy - 24, st[1])
        txt(img, count, x0 + 80, icy + 30, 24, "medium", (130, 122, 106), anchor="left")
        if exp:
            # proposal: orb personalisation lives here
            oy = y + 196
            ImageDraw.Draw(img).line([(x0 + 40, oy - 14), (x1 - 40, oy - 14)], fill=(90, 74, 44, 255), width=2)
            txt(img, "گوی ولورا", x1 - 40, oy + 22, 32, "bold", GOLD_L)
            txt(img, "آرام: نشان سربرگ · بیدار: همین گوی وسط صفحه", x1 - 196, oy + 24, 24, "medium", SUB)
            badge(img, "new", x0 + 40, oy + 22, "جای پیشنهادی")
            Dd = 128; gap = 26
            items = [("vl_emblem_brand.png", "نشان ولورا", True), ("velora_orb_smoke.webp", "دود طلایی", False),
                     ("velora_orb_crystal.webp", "کریستال", False), ("velora_orb_silk_champagne.webp", "شامپاینی", False),
                     ("velora_orb_cres_liquidgold.webp", "طلای مایع", False)]
            tcy = oy + 138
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
                txt(img, lbl, cx, tcy + Dd / 2 + 30, 23, "bold" if sel else "medium", CREAM if sel else SUB, anchor="center")
            # «+۱۴» more tile
            cx = x1 - 40 - Dd / 2 - 5 * (Dd + gap)
            if cx - Dd / 2 > x0 + 20:
                glass(img, (cx - Dd / 2, tcy - Dd / 2, cx + Dd / 2, tcy + Dd / 2), Dd / 2, fill=(14, 12, 9, 215), sheen=False)
                txt(img, "۱۸", cx, tcy - 4, 38, "bold", GOLD_L, anchor="center")
                txt(img, "گوی دیگر", cx, tcy + Dd / 2 + 30, 23, "medium", SUB, anchor="center")
        y += ch + 16
    txt(img, "ولورا ۲.۲۹.۲ · پیشنهاد چیدمان (نمونه)", W / 2, y + 24, 24, "medium", (120, 112, 98), anchor="center")
    F.status_bar(img, PF); F.nav_bar(img, PF)
    return img


# ─────────────────────────── chat ≡ drawer
DRAWER = [
    ("گفت‌وگو", [("new", "گفت‌وگوی جدید", "پاک کردن صفحه و شروع یک گفت‌وگوی تازه", None),
                 ("home", "صفحه‌ی اصلی", "برگشت به خانه‌ی ولورا", None)]),
    ("ولورا", [("look", "شخصی‌سازی گفتگو", "پس‌زمینه، رنگ اصلی و شیشه‌ی حباب‌ها", None),
               ("memory", "حافظه ولورا", "دیدن، افزودن یا فراموش کردن", ("on", None)),
               ("clock", "کارهای زمان‌بندی‌شده", "تماس‌های سر وقت و سابقه‌ی اجرا", None),
               ("log", "گزارش اقدام‌ها", "آنچه ولورا انجام داد، بدون محتوا", None)]),
    ("", [("gear", "تنظیمات", "همه‌ی تنظیمات در هفت بخش", ("need", "۱ دسترسی")),
          ("info", "درباره‌ی ولورا", "نسخه‌ی ۲.۲۹.۲ · راهنما و عیب‌یابی", None)]),
]


def drawer_menu():
    bgp = os.path.join(ROOT, "out/chat_screen.png")
    img = Image.open(bgp).convert("RGBA").resize((W, H)) if os.path.exists(bgp) else Image.new("RGBA", (W, H), (6, 6, 6, 255))
    img = img.filter(ImageFilter.GaussianBlur(10))
    img.alpha_composite(Image.new("RGBA", (W, H), (0, 0, 0, 175)))
    PW = 880   # panel from the left edge (where ≡ sits)
    pan = Image.new("RGBA", (W, H)); ImageDraw.Draw(pan).rounded_rectangle([-60, 0, PW, H], radius=56, fill=(9, 8, 6, 246)); img.alpha_composite(pan)
    # soft gold header light inside the panel
    hdr = res("vl_bg_header.webp"); hh = round(PW * hdr.height / hdr.width)
    hdr = hdr.resize((PW, hh), Image.LANCZOS).filter(ImageFilter.GaussianBlur(4))
    a = np.array(hdr); a[..., 3] = (np.linspace(255, 0, hh)[:, None] * .5).astype(np.uint8)
    img.alpha_composite(Image.fromarray(a), (0, TOP - 90))
    # panel rim (right edge, gold fading down)
    R = Image.new("RGBA", (W, H)); ImageDraw.Draw(R).rounded_rectangle([-60, 0, PW, H], radius=56, outline=GOLD + (255,), width=3)
    ra = np.array(R); ra[..., 3] = (ra[..., 3] * np.clip(1 - np.arange(H) / H * .7, .3, 1)[:, None] * .7).astype(np.uint8)
    R = Image.fromarray(ra); img.alpha_composite(R.filter(ImageFilter.GaussianBlur(6))); img.alpha_composite(R)
    x0, x1 = 44, PW - 44
    # header: emblem B + «ولورا» + status
    e = res("vl_emblem_brand.png"); ew = 210; eh = round(ew * e.height / e.width)
    ey = TOP + 40
    img.alpha_composite(e.resize((ew, eh), Image.LANCZOS), (round(PW / 2 - ew / 2), ey))
    y = ey + eh + 8
    txt(img, "ولورا", PW / 2, y + 26, 52, "bold", (243, 202, 93), anchor="center")
    y += 82
    dr = ImageDraw.Draw(img); st = "آماده‌ام · بیدارباش روشن"
    f = C.font("medium", 27); b = C.ink(st, f, "rtl"); tw = b[2] - b[0]
    dx = PW / 2 + tw / 2 + 22
    dr.ellipse([dx - 8, y - 8, dx + 8, y + 8], fill=OK + (255,))
    txt(img, st, dx - 22, y, 27, "medium", SUB)
    y += 46
    # close ✕ top-left of panel
    cx, cyc = x0 + 30, TOP + 66
    dr.line([(cx - 18, cyc - 18), (cx + 18, cyc + 18)], fill=GOLD + (255,), width=6); dr.line([(cx + 18, cyc - 18), (cx - 18, cyc + 18)], fill=GOLD + (255,), width=6)
    rowh = 142
    for gname, rows in DRAWER:
        if gname:
            txt(img, gname, x1 - 8, y + 30, 28, "bold", (200, 160, 80)); y += 60
        else:
            y += 14
        gh = rowh * len(rows)
        glass(img, (x0, y, x1, y + gh), 36)
        for i, (k, t, ds, bd) in enumerate(rows):
            ry = y + i * rowh; cyr = ry + rowh / 2
            if i:
                ImageDraw.Draw(img).line([(x0 + 40, ry), (x1 - 130, ry)], fill=(70, 58, 36, 255), width=2)
            icon_disk(img, k, x1 - 70, cyr, 86)
            txt(img, t, x1 - 132, cyr - 22, 36, "bold", CREAM)
            txt(img, ds, x1 - 132, cyr + 25, 24, "medium", SUB)
            chevron_left(img, x0 + 28, cyr, s=14)
            if bd: badge(img, bd[0], x0 + 64, cyr - 22, bd[1])
        y += gh + 22
    txt(img, "نسخه‌ی ۲.۲۹.۲ · پیشنهاد چیدمان (نمونه)", PW / 2, H - BOT - 60, 24, "medium", (120, 112, 98), anchor="center")
    F.status_bar(img, PF); F.nav_bar(img, PF)
    return img


if __name__ == "__main__":
    a = settings_main(); a.convert("RGB").save(os.path.join(HERE, "settings_main.png"))
    b = drawer_menu(); b.convert("RGB").save(os.path.join(HERE, "drawer_menu.png"))
    for n, im in (("settings_main", a), ("drawer_menu", b)):
        F.phone_frame(im, (n + " — proposal (1080×2400, 420 dpi, 3-button nav)"), PF).convert("RGB").save(os.path.join(HERE, n + "_framed.png")) if hasattr(F, "phone_frame") else None
    print("ok")
