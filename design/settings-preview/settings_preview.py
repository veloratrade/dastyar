#!/usr/bin/env python3
"""Velora — Settings + chat ≡ drawer PROPOSAL previews, v2 (images only; no app code).

v2 (after 2.29.3 v1): premium grouped-list redesign of the same real inventory (8 sections, 55 items, every item =
title + one-line Persian description, unchanged from v1 / SettingsActivity 2.29.3):
  · compact app bar, status summary card on the home page (ready / needs attention + count), search field
  · grouped inset lists with hairline dividers instead of one card per row; sub-groups with captions
  · a real control per item type: gold switch (on/off), value + chevron (pickers), inline slider, swatches,
    orb carousel, text/filled buttons; a status chip ONLY where the user must act (نیاز به دسترسی + «فعال‌سازی»)
  · gold line icons in rounded squares (home + drawer only), 8 pt (dp) spacing grid, 4-step type scale
  · drawer: profile header (emblem B), two primary actions, grouped links, version at the bottom
Values/states are SAMPLE data (a phone with screen control, files, exact alarm, smart call and the wake word not yet
granted; no voice print), except where the default is read from Prefs.kt (models, speed, max steps, city, toggles).
1080×2400 @ 420 dpi (411×914 dp), status bar 24 dp + 3-button nav 48 dp. Nothing scrolls. No text below 11 sp.
Every text/control box is measured: out of its column, overlapping another element, below 11 sp, below 4.5:1
contrast (3:1 for intentionally dimmed rows), or past the nav bar → listed under PROBLEMS and the run fails.

usage: python3 settings_preview.py [out_dir]     (default: next to this file)
       VELORA_REPO=/path/to/dastyar overrides the repo root (for a copy of this script outside the repo)
"""
import os, sys, math
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.environ.get("VELORA_REPO") or os.path.abspath(os.path.join(HERE, "..", ".."))
if not os.path.isdir(os.path.join(ROOT, "design/mockup-slicer")):
    ROOT = "/workspace/work/dastyar"
sys.path.insert(0, os.path.join(ROOT, "design/mockup-slicer"))
import compose as C   # noqa
import fit as F       # noqa
import personalize as P  # noqa

RES = os.path.join(ROOT, "app/src/main/res/drawable-nodpi")
SCR = F.SCREENS["2400"]
W, H, DEN = SCR["w"], SCR["h"], SCR["density"]
TOP = round(SCR["status_dp"] * DEN); BOT = round(SCR["nav_dp"] * DEN)
PF = dict(W=W, H=H, top=TOP, bot=BOT, d=DEN)


def dp(v): return v * DEN
def sp(v): return v * DEN


# ─────────────────────────── tokens
BG = (7, 6, 5)
CARD = (19, 17, 14)
CREAM = (244, 240, 232)          # primary text
SUB = (164, 156, 141)            # secondary text
VAL = (196, 188, 172)            # values next to chevrons
DIM = (118, 112, 100)            # disabled
CAP = (205, 168, 96)             # group captions (gold, muted)
GOLD = (240, 196, 92); GOLD_L = (255, 228, 160); GOLD_D = (178, 126, 38)
AMBER = (255, 176, 72); RED = (240, 112, 96)
HAIR = (255, 232, 190, 24)
MIN_PX = 29                      # 11 sp @ 420 dpi (28.9 px)
# type scale (px): page title 21 sp · row title 15 sp · value 13 sp · description/caption 11.5 sp · small 11 sp
T_PAGE, T_HERO, T_ROW, T_VAL, T_DESC, T_SMALL = sp(21), sp(17), sp(15), sp(13), sp(11.5), MIN_PX
M = round(dp(16))                # screen margin
PAD = round(dp(16))              # card inner padding
X0, X1 = M, W - M                # card edges
CX0, CX1 = X0 + PAD, X1 - PAD    # content column

PROBLEMS = []
ELEMS = []                       # (page, kind, box, group, where, clip_ok)
PAGE = [""]
_gid = [0]


def gid():
    _gid[0] += 1; return _gid[0]


def reg(kind, box, group, where, clip_ok=False):
    ELEMS.append((PAGE[0], kind, tuple(box), group, where, clip_ok))


def res(name):
    im = Image.open(os.path.join(RES, name)).convert("RGBA")
    if name == "vl_emblem_brand.png":   # the cut-out ends on a hard row (its light floor); feather the last 7 %
        a = np.array(im); h = a.shape[0]; n = int(h * .07)
        a[h - n:, :, 3] = (a[h - n:, :, 3] * np.linspace(1, 0, n)[:, None] ** 1.5).astype(np.uint8)
        im = Image.fromarray(a)
    return im


# ─────────────────────────── text: baseline-consistent placement, measured, contrast-checked
_kbase = {}


def _baseline_k(weight):
    """offset from visual centre to baseline (fraction of size), from typical Persian words."""
    if weight not in _kbase:
        f = C.font(weight, 100); dr = ImageDraw.Draw(Image.new("L", (10, 10)))
        ks = []
        for w in ("تنظیمات", "ولورا", "صدای من", "حساب و هوش"):
            b = dr.textbbox((0, 0), w, font=f, anchor="ls", direction="rtl", language="fa")
            ks.append(-(b[1] + b[3]) / 2 / 100)
        _kbase[weight] = sum(ks) / len(ks)
    return _kbase[weight]


def lum(c):
    def ch(v):
        v = v / 255; return v / 12.92 if v <= .04045 else ((v + .055) / 1.055) ** 2.4
    return .2126 * ch(c[0]) + .7152 * ch(c[1]) + .0722 * ch(c[2])


def contrast(a, b):
    la, lb = sorted((lum(a), lum(b)), reverse=True); return (la + .05) / (lb + .05)


def is_fa(t): return any("\u0600" <= ch <= "\u06ff" for ch in t)


DOT = "، "   # Persian comma: «·» before a Persian digit gets reordered by bidi (۰–۹ are EN), «،» does not


def measure(t, size, weight="medium"):
    f = C.font(weight, size); dirn = "rtl" if is_fa(t) else "ltr"
    b = ImageDraw.Draw(Image.new("L", (10, 10))).textbbox((0, 0), t, font=f, anchor="ls", direction=dirn,
                                                          language="fa" if dirn == "rtl" else None)
    return b[2] - b[0], b


def tx(img, t, x, cy, size, weight="medium", color=CREAM, anchor="r", minx=None, maxx=None, group=None,
       where="", min_contrast=4.5, clip_ok=False):
    """draw text with its visual centre on cy; anchor r/l/c on x. Returns ink box."""
    if size < MIN_PX - 0.2: PROBLEMS.append(f"{PAGE[0]}/{where}: «{t}» {size:.1f}px < 11 sp")
    f = C.font(weight, size); dirn = "rtl" if is_fa(t) else "ltr"
    w, b = measure(t, size, weight)
    left = x - w if anchor == "r" else (x - w / 2 if anchor == "c" else x)
    base = cy + _baseline_k(weight) * size
    box = (left, base + b[1], left + w, base + b[3])
    lo = 0 if minx is None else minx; hi = W if maxx is None else maxx
    if not clip_ok and (box[0] < lo - .5 or box[2] > hi + .5):
        PROBLEMS.append(f"{PAGE[0]}/{where}: «{t}» overflows ({box[0]:.0f}..{box[2]:.0f} not in {lo:.0f}..{hi:.0f})")
    # contrast against what is under it now
    x0, y0, x1, y1 = [int(round(v)) for v in box]
    iw, ih = img.size
    x0, y0 = min(max(0, x0), iw - 1), min(max(0, y0), ih - 1); x1, y1 = min(iw, max(x0 + 1, x1)), min(ih, max(y0 + 1, y1))
    under = np.array(img.crop((x0, y0, x1, y1)).convert("RGB")).reshape(-1, 3)
    bgc = tuple(np.median(under, axis=0)) if len(under) else BG
    cr = contrast(color, bgc)
    if cr < min_contrast: PROBLEMS.append(f"{PAGE[0]}/{where}: «{t}» contrast {cr:.2f} < {min_contrast}")
    pad = int(size * .6) + 4
    L = Image.new("RGBA", (int(w + 2 * pad), int(b[3] - b[1] + 2 * pad)))
    ImageDraw.Draw(L).text((pad - b[0], pad - b[1]), t, font=f, fill=color + (255,), anchor="ls", direction=dirn,
                           language="fa" if dirn == "rtl" else None)
    ox, oy = int(round(left - pad)), int(round(base + b[1] - pad))
    img.alpha_composite(L, (ox, oy)) if ox >= 0 and oy >= 0 else img.alpha_composite(L.crop((max(0, -ox), max(0, -oy), L.width, L.height)), (max(0, ox), max(0, oy)))
    reg("text", box, group if group is not None else gid(), where, clip_ok)
    return box


# ─────────────────────────── shapes (3× supersampled, local layers)
SS = 3


def shape(img, box, fn, pad=4):
    """fn(draw, ox, oy, k) draws in a local SS× layer; coordinates are passed through helper p()."""
    x0, y0, x1, y1 = box
    lx, ly = int(math.floor(x0)) - pad, int(math.floor(y0)) - pad
    lw, lh = int(math.ceil(x1)) + pad - lx, int(math.ceil(y1)) + pad - ly
    L = Image.new("RGBA", (lw * SS, lh * SS)); dr = ImageDraw.Draw(L)
    fn(dr, lambda x, y: ((x - lx) * SS, (y - ly) * SS), SS)
    L = L.resize((lw, lh), Image.LANCZOS)
    img.alpha_composite(L, (max(0, lx), max(0, ly)) if lx >= 0 and ly >= 0 else (0, 0))
    return L


def rrect(img, box, r, fill=None, outline=None, width=2):
    def fn(dr, p, k):
        a, b = p(box[0], box[1]), p(box[2], box[3])
        dr.rounded_rectangle([a, b], radius=r * k, fill=fill, outline=outline, width=int(width * k) if outline else 0)
    shape(img, box, fn)


def gradient_fill(img, box, r, top, bot, mask_fn=None):
    """vertical gradient inside a rounded rect (or a custom mask)."""
    x0, y0, x1, y1 = [int(round(v)) for v in box]
    w, h = x1 - x0, y1 - y0
    t = np.linspace(0, 1, h)[:, None, None]
    col = np.array(top)[None, None, :] * (1 - t) + np.array(bot)[None, None, :] * t
    arr = np.repeat(col, w, axis=1).astype(np.uint8)
    im = Image.fromarray(arr, "RGB").convert("RGBA")
    mk = Image.new("L", (w * SS, h * SS), 0)
    if mask_fn: mask_fn(ImageDraw.Draw(mk), w * SS, h * SS)
    else: ImageDraw.Draw(mk).rounded_rectangle([0, 0, w * SS - 1, h * SS - 1], radius=r * SS, fill=255)
    im.putalpha(mk.resize((w, h), Image.LANCZOS))
    img.alpha_composite(im, (x0, y0))


def glow(img, box, r, col, alpha=90, blur=10):
    L = Image.new("RGBA", img.size); ImageDraw.Draw(L).rounded_rectangle(box, radius=r, fill=col + (alpha,))
    img.alpha_composite(L.filter(ImageFilter.GaussianBlur(blur)))


def card(img, box, r=dp(20)):
    """grouped inset list surface: solid dark card, hairline gold rim bright at the top, fading down."""
    gradient_fill(img, box, r, (23, 21, 17), (16, 14, 12))
    x0, y0, x1, y1 = box
    R = Image.new("RGBA", img.size)
    ImageDraw.Draw(R).rounded_rectangle(box, radius=r, outline=GOLD + (255,), width=2)
    a = np.array(R); ys = np.arange(H)
    k = np.clip(1 - (ys - y0) / max(1, (y1 - y0)), 0, 1) * .75 + .25
    a[..., 3] = (a[..., 3] * k[:, None] * .34).astype(np.uint8)
    img.alpha_composite(Image.fromarray(a))


def hairline(img, x0, x1, y):
    L = Image.new("RGBA", (int(x1 - x0), 2), HAIR); img.alpha_composite(L, (int(x0), int(y)))


def chevron(img, x, cy, col=(132, 124, 108), s=dp(5), group=None, where="chev"):
    """RTL forward chevron (points left). x = left tip."""
    def fn(dr, p, k):
        dr.line([p(x + s, cy - s * 1.6), p(x, cy), p(x + s, cy + s * 1.6)], fill=col + (255,), width=int(dp(1.8) * k), joint="curve")
    shape(img, (x - 4, cy - s * 2, x + s + 4, cy + s * 2), fn)
    reg("ctrl", (x, cy - s * 1.6, x + s, cy + s * 1.6), group if group is not None else gid(), where)
    return s


def switch(img, xl, cy, on, dim=False, group=None, where="switch"):
    """M3/One UI style switch, RTL mirrored: ON = thumb on the left. xl = left edge. width 46 dp, height 28 dp."""
    w, h = dp(46), dp(28); box = (xl, cy - h / 2, xl + w, cy + h / 2)
    if on:
        if not dim: glow(img, box, h / 2, GOLD, 60, 9)
        top, bot = ((255, 222, 140), (204, 148, 48)) if not dim else ((120, 102, 66), (96, 80, 50))
        gradient_fill(img, box, h / 2, top, bot)
        tr = h / 2 - dp(3); tcx = xl + h / 2
        thumb = (250, 246, 236) if not dim else (170, 164, 150)
    else:
        rrect(img, box, h / 2, fill=(40, 37, 32, 255), outline=(98, 90, 74, 255), width=dp(1.2))
        tr = h / 2 - dp(6); tcx = xl + w - h / 2
        thumb = (150, 142, 126) if not dim else (96, 90, 80)

    def fn(dr, p, k):
        a, b = p(tcx - tr, cy - tr), p(tcx + tr, cy + tr)
        dr.ellipse([a, b], fill=thumb + (255,))
    if on and not dim:  # thumb shadow
        L = Image.new("RGBA", img.size); ImageDraw.Draw(L).ellipse([tcx - tr, cy - tr + 3, tcx + tr, cy + tr + 3], fill=(60, 36, 0, 120)); img.alpha_composite(L.filter(ImageFilter.GaussianBlur(4)))
    shape(img, (tcx - tr, cy - tr, tcx + tr, cy + tr), fn)
    reg("ctrl", box, group if group is not None else gid(), where)
    return w


def mini_slider(img, xl, cy, w, pct, dim=False, group=None, where="slider"):
    th = dp(4); x1 = xl + w
    rrect(img, (xl, cy - th / 2, x1, cy + th / 2), th / 2, fill=(56, 51, 42, 255))
    kx = x1 - w * pct / 100          # RTL: fills from the right
    col = GOLD if not dim else (110, 96, 66)
    gradient_fill(img, (kx, cy - th / 2, x1, cy + th / 2), th / 2, GOLD_L if not dim else col, GOLD_D if not dim else col)
    kr = dp(9)
    if not dim:
        L = Image.new("RGBA", img.size); ImageDraw.Draw(L).ellipse([kx - kr - 6, cy - kr - 6, kx + kr + 6, cy + kr + 6], fill=GOLD + (90,)); img.alpha_composite(L.filter(ImageFilter.GaussianBlur(7)))

    def fn(dr, p, k):
        dr.ellipse([p(kx - kr, cy - kr), p(kx + kr, cy + kr)], fill=(252, 246, 232, 255) if not dim else (150, 144, 130, 255), outline=col + (255,), width=int(dp(1.6) * k))
    shape(img, (kx - kr, cy - kr, kx + kr, cy + kr), fn)
    reg("ctrl", (xl - kr, cy - kr, x1 + kr, cy + kr), group if group is not None else gid(), where)


def pill_button(img, label, xl, cy, filled=True, color=GOLD, h=dp(34), size=sp(13), group=None, where="btn", pad_x=dp(16)):
    w = measure(label, size, "bold")[0] + 2 * pad_x
    box = (xl, cy - h / 2, xl + w, cy + h / 2); g = group if group is not None else gid()
    if filled:
        glow(img, box, h / 2, color, 70, 10)
        gradient_fill(img, box, h / 2, GOLD_L if color == GOLD else color, GOLD_D if color == GOLD else color)
        tc = (26, 18, 6)
    else:
        rrect(img, box, h / 2, fill=(30, 26, 19, 255), outline=color + (255,), width=dp(1.2))
        tc = color if color != GOLD else GOLD_L
    reg("ctrl", box, g, where)
    tx(img, label, xl + w / 2, cy, size, "bold", tc, anchor="c", group=g, where=where)
    return w


def need_chip(img, xl, cy, group=None, where="chip"):
    t = "نیاز به دسترسی"; size = T_SMALL
    tw = measure(t, size, "medium")[0]; h = dp(22); w = tw + dp(12) + dp(14) + dp(10)
    box = (xl, cy - h / 2, xl + w, cy + h / 2); g = group if group is not None else gid()
    rrect(img, box, h / 2, fill=(22, 16, 8, 255), outline=AMBER + (230,), width=dp(1.2))
    dx = box[2] - dp(12)
    rrect(img, (dx - dp(3.5), cy - dp(3.5), dx + dp(3.5), cy + dp(3.5)), dp(3.5), fill=(22, 16, 8, 255), outline=AMBER + (255,), width=dp(1.2))
    reg("ctrl", box, g, where)
    tx(img, t, dx - dp(10), cy, size, "medium", AMBER, group=g, where=where)
    return w


def count_badge(img, n, x_right, cy, group=None, where="count"):
    """hollow attention badge: thin amber ring, dark fill, digit in the ring colour, ink-centred; fixed 24 dp."""
    t = P.fa(n); size = sp(12.5); D = dp(24)
    box = (x_right - D, cy - D / 2, x_right, cy + D / 2); g = group if group is not None else gid()
    cx = x_right - D / 2
    L = Image.new("RGBA", img.size); ImageDraw.Draw(L).ellipse(box, outline=AMBER + (90,), width=int(dp(2)))
    img.alpha_composite(L.filter(ImageFilter.GaussianBlur(dp(2))))          # subtle glow
    rrect(img, box, D / 2, fill=(22, 16, 8, 255), outline=AMBER + (255,), width=dp(1.3))
    reg("ctrl", box, g, where)
    # ink-centre the digit (digits sit differently from letters, so no baseline rule here)
    f = C.font("bold", size); dr = ImageDraw.Draw(Image.new("L", (10, 10)))
    b = dr.textbbox((0, 0), t, font=f, anchor="ls", direction="rtl", language="fa")
    w, h = b[2] - b[0], b[3] - b[1]
    if w > D - dp(6) or h > D - dp(6): PROBLEMS.append(f"{PAGE[0]}/{where}: digit «{t}» too big for badge")
    pad = 8; T = Image.new("RGBA", (int(w + 2 * pad), int(h + 2 * pad)))
    ImageDraw.Draw(T).text((pad - b[0], pad - b[1]), t, font=f, fill=AMBER + (255,), anchor="ls", direction="rtl", language="fa")
    img.alpha_composite(T, (int(round(cx - w / 2 - pad)), int(round(cy - h / 2 - pad))))
    reg("text", (cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), g, where)
    return D


def check_mark(img, xl, cy, col=GOLD, s=dp(7), group=None, where="check"):
    def fn(dr, p, k):
        dr.line([p(xl, cy), p(xl + s * .8, cy + s * .8), p(xl + s * 2.1, cy - s * .9)], fill=col + (255,), width=int(dp(2) * k), joint="curve")
    shape(img, (xl, cy - s, xl + s * 2.2, cy + s), fn)
    reg("ctrl", (xl, cy - s, xl + s * 2.1, cy + s * .8), group if group is not None else gid(), where)
    return s * 2.1


# ─────────────────────────── gold line icons (drawn 4×, no heavy glow)
def icon(img, kind, cx, cy, s, col=GOLD):
    k = 4; S = int(s * k); L = Image.new("RGBA", (S, S)); dr = ImageDraw.Draw(L)
    c = col + (255,); w = max(3, int(S * .082)); m = S / 2

    def ln(pts): dr.line([(x * S, y * S) for x, y in pts], fill=c, width=w, joint="curve")

    def circ(x, y, r, fill=False): dr.ellipse([(x - r) * S, (y - r) * S, (x + r) * S, (y + r) * S], outline=None if fill else c, fill=c if fill else None, width=w)

    def arc(x, y, r, a0, a1): dr.arc([(x - r) * S, (y - r) * S, (x + r) * S, (y + r) * S], a0, a1, fill=c, width=w)
    if kind == "ai":
        dr.polygon([(m, S * .1), (m + S * .1, m - S * .1), (S * .9, m), (m + S * .1, m + S * .1), (m, S * .9), (m - S * .1, m + S * .1), (S * .1, m), (m - S * .1, m - S * .1)], outline=c, width=w)
        circ(.84, .18, .055, True)
    elif kind == "voice":
        for i, hh in enumerate((.22, .46, .66, .42, .24)):
            x = .18 + i * .16; ln([(x, .5 - hh / 2), (x, .5 + hh / 2)])
    elif kind == "look":
        arc(.5, .52, .38, 40, 330); ln([(.79, .73), (.64, .62), (.58, .74)]); circ(.36, .36, .06, True); circ(.56, .28, .06, True); circ(.3, .58, .06, True)
    elif kind == "perm":
        ln([(.5, .08), (.84, .22), (.8, .58), (.5, .9), (.2, .58), (.16, .22), (.5, .08)]); ln([(.34, .5), (.46, .62), (.68, .38)])
    elif kind == "bell":
        ln([(.24, .7), (.28, .4)]); arc(.5, .42, .22, 180, 360); ln([(.72, .4), (.76, .7), (.24, .7)]); arc(.5, .74, .1, 0, 180); circ(.5, .14, .04, True)
    elif kind == "lock":
        dr.rounded_rectangle([.22 * S, .44 * S, .78 * S, .88 * S], radius=S * .08, outline=c, width=w); arc(.5, .44, .18, 180, 360); circ(.5, .64, .05, True)
    elif kind == "info":
        circ(.5, .5, .38); circ(.5, .31, .045, True); ln([(.5, .44), (.5, .7)])
    elif kind == "home":
        ln([(.14, .5), (.5, .16), (.86, .5)]); ln([(.24, .42), (.24, .84), (.76, .84), (.76, .42)]); ln([(.43, .84), (.43, .62), (.57, .62), (.57, .84)])
    elif kind == "new":
        dr.rounded_rectangle([.12 * S, .16 * S, .88 * S, .7 * S], radius=S * .14, outline=c, width=w); ln([(.3, .7), (.24, .88), (.46, .7)]); ln([(.5, .3), (.5, .56)]); ln([(.37, .43), (.63, .43)])
    elif kind == "memory":
        arc(.38, .5, .26, 90, 270); arc(.62, .5, .26, 270, 90); ln([(.5, .24), (.5, .76)]); circ(.36, .42, .04, True); circ(.64, .58, .04, True)
    elif kind == "clock":
        circ(.5, .52, .36); ln([(.5, .52), (.5, .32)]); ln([(.5, .52), (.66, .6)]); ln([(.2, .14), (.1, .26)]); ln([(.8, .14), (.9, .26)])
    elif kind == "log":
        for y in (.28, .5, .72): ln([(.38, y), (.86, y)]); circ(.18, y, .05, True)
    elif kind == "call":
        dr.arc([.1 * S, .1 * S, .9 * S, .9 * S], 100, 170, fill=c, width=w)
        ln([(.13, .38), (.2, .2), (.36, .3), (.3, .42)]); ln([(.58, .7), (.7, .64), (.8, .8), (.62, .87)])
        dr.rounded_rectangle([.52 * S, .1 * S, .9 * S, .4 * S], radius=S * .07, outline=c, width=w); ln([(.6, .4), (.58, .5), (.68, .4)])
    elif kind == "gear":
        for i in range(8):
            a = i * math.pi / 4; ln([(.5 + .3 * math.cos(a), .5 + .3 * math.sin(a)), (.5 + .42 * math.cos(a), .5 + .42 * math.sin(a))])
        circ(.5, .5, .28); circ(.5, .5, .1)
    elif kind == "search":
        circ(.44, .44, .26); ln([(.63, .63), (.86, .86)])
    elif kind == "plus":
        ln([(.5, .2), (.5, .8)]); ln([(.2, .5), (.8, .5)])
    L = L.resize((int(s), int(s)), Image.LANCZOS)
    img.alpha_composite(L, (int(round(cx - s / 2)), int(round(cy - s / 2))))


def icon_tile(img, kind, cx, cy, D=dp(32), group=None):
    box = (cx - D / 2, cy - D / 2, cx + D / 2, cy + D / 2)
    gradient_fill(img, box, D * .28, (64, 48, 22), (30, 24, 14))
    rrect(img, box, D * .28, outline=GOLD + (95,), width=dp(.9))
    icon(img, kind, cx, cy, D * .56, GOLD_L)
    reg("ctrl", box, group if group is not None else gid(), f"icon:{kind}")


# ─────────────────────────── page chrome
def canvas():
    img = Image.new("RGBA", (W, H), BG + (255,))
    hdr = res("vl_bg_header.webp"); hh = round(W * hdr.height / hdr.width)
    hdr = hdr.resize((W, hh), Image.LANCZOS).filter(ImageFilter.GaussianBlur(4))
    a = np.array(hdr); a[..., 3] = (np.linspace(1, 0, hh)[:, None] ** 1.4 * 255 * .42).astype(np.uint8)
    img.alpha_composite(Image.fromarray(a), (0, int(TOP - dp(30))))
    return img


def app_bar(img, title, subtitle=None):
    """56 dp bar: back (points right in RTL) + title; optional one-line description under it."""
    cy = TOP + dp(28)
    g = gid()
    def fn(dr, p, k):
        x = X1 - dp(4); s = dp(6.5)
        dr.line([p(x - s, cy - s * 1.7), p(x, cy), p(x - s, cy + s * 1.7)], fill=GOLD + (255,), width=int(dp(2.4) * k), joint="curve")
    shape(img, (X1 - dp(16), cy - dp(14), X1, cy + dp(14)), fn)
    reg("ctrl", (X1 - dp(11), cy - dp(11), X1 - dp(4), cy + dp(11)), g, "back")
    tx(img, title, X1 - dp(28), cy, T_PAGE, "bold", CREAM, minx=X0, where="title")
    y = TOP + dp(56)
    if subtitle:
        tx(img, subtitle, X1 - dp(28), y + dp(6), T_DESC, "medium", SUB, minx=X0, where="subtitle")
        y += dp(24)
    return y


def caption(img, t, y):
    """group caption: 12 sp bold muted gold, aligned with the card's content column."""
    tx(img, t, CX1, y + dp(12), sp(12), "bold", CAP, minx=X0, where=f"caption:{t}")
    return y + dp(24)


def chrome(img, foot=None):
    if foot:
        tx(img, foot, W / 2, H - BOT - dp(14), T_SMALL, "regular", (146, 138, 122), anchor="c", where="foot")
    F.status_bar(img, PF); F.nav_bar(img, PF)


def fit_check(y, where):
    lim = H - BOT - dp(28)
    if y > lim: PROBLEMS.append(f"{PAGE[0]}/{where}: content ends at {y:.0f} > {lim:.0f} (would need scrolling)")


# ─────────────────────────── real inventory (SettingsActivity + MainActivity ≡, 2.29.3) — unchanged from v1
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
        ("وضعیت تماس (اختیاری)", "میکروفون وسط تماس خاموش بماند", "on"),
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
SEC = {s[1]: s for s in SECTIONS}

# control per item (same order as SECTIONS). kinds:
#  sw:on|off  value:<text>  ltr:<latin value>  slider:<pct>  need  ok:<text>  btn:<label>  danger:<label>
#  orb  swatch  thumb:<text>  none  — suffix "|dim" = depends on something not yet set (drawn muted)
CTRL = {
    "ai": ["value:ذخیره شده", "ltr:gemini-4-helium", "ltr:gemini-3.5-flash-lite", "value:خیلی سریع", "value:مستقیم",
           "btn:تست", "sw:on", "sw:on", "sw:off", "value:۲۵ قدم"],
    "voice": ["orb", "sw:on", "value:صدای زن", "sw:on", "need", "value:ولورا|dim", "sw:off|dim", "slider:50/متوسط|dim",
              "sw:on|dim", "sw:on|dim", "sw:on", "value:همیشه"],
    "look": ["thumb:پیش‌فرض", "value:فقط با عکس|dim", "swatch", "slider:85/۸۵٪", "value:تهران", "btn:بازگشت"],
    "perm": ["need", "ok:داده شده", "ok:داده شده", "need", "ok:داده شده", "ok:داده شده", "ok:انجام شده"],
    "call": ["need", "value:۴ اسم", "value:سیم ۱", "sw:on"],
    "bell": ["value:۲ کار فعال", "need", "sw:on", "ok:داده شده"],
    "lock": ["sw:off|dim", "value:ثبت نشده", "sw:on", "sw:off", "sw:on", "value:۱۸ مورد", "danger:پاک کردن", "value:"],
    "info": ["none:vc86", "value:", "btn:کپی", "value:خطایی نیست|dim"],
}
# sub-groups per page: (caption, [item indexes])
GROUPS = {
    "ai": [("حساب و اتصال", [0, 4, 5]), ("مدل‌ها", [1, 2, 3]), ("رفتار دستیار", [6, 7, 8, 9])],
    "voice": [("گوی، گوینده و گفت‌وگو", [0, 1, 2, 3, 10, 11]), ("بیدارباش", [4, 5, 6, 7, 8, 9])],
    "look": [("گفتگو", [0, 1, 3]), ("رنگ و کارت‌ها", [2, 4]), ("", [5])],
    "perm": [("لازم برای کار ولورا", [0, 2, 3, 4]), ("اختیاری", [1, 5, 6])],
    "call": [("", [0, 1, 2, 3])],
    "bell": [("", [0, 1, 2, 3])],
    "lock": [("صدا و قفل", [0, 1, 2, 3]), ("حافظه و گزارش", [4, 5, 6, 7])],
    "info": [("", [0, 1, 2, 3])],
}


def need_count(sid): return sum(1 for c in CTRL[sid] if c.split("|")[0] == "need")


TOTAL = sum(len(s[4]) for s in SECTIONS)
NEED = sum(need_count(s[1]) for s in SECTIONS)

ORBS = [("emblem", "نشان ولورا"), ("crescent_glass", "هلال شیشه‌ای"), ("smoke", "دود طلایی"), ("crystal", "کریستال"),
        ("cres_liquidgold", "طلای مایع"), ("silk_champagne", "شامپاینی"), ("nightsky", "آسمان شب")]
ORB_COUNT = 20   # OrbCatalog.ALL (2.29.3): emblem + 19


# ─────────────────────────── one list row (section pages)
def control(img, spec, cy, g, where, text_left_limit):
    """draws the trailing control (left side in RTL); returns the x where it ends on the right (its right edge)."""
    kind, _, arg = spec.partition(":"); dim = "|dim" in spec; arg = arg.split("|")[0]
    x = CX0
    if kind == "sw":
        switch(img, x, cy, arg == "on", dim, g, where); return x + dp(46)
    if kind in ("value", "ltr"):
        cw = chevron(img, x + dp(2), cy, DIM if dim else (132, 124, 108), group=g, where=where)
        if arg:
            b = tx(img, arg, x + dp(2) + cw + dp(10), cy, T_VAL, "medium", DIM if dim else VAL, anchor="l", group=g, where=where, min_contrast=3 if dim else 4.5)
            return b[2]
        return x + dp(2) + cw
    if kind == "none":
        b = tx(img, arg, x, cy, T_VAL, "medium", SUB, anchor="l", group=g, where=where); return b[2]
    if kind == "slider":
        pct, _, label = arg.partition("/")
        b = tx(img, label, x, cy, T_VAL, "medium", DIM if dim else VAL, anchor="l", group=g, where=where, min_contrast=3 if dim else 4.5)
        w = dp(96); sx = b[2] + dp(12) + dp(9); mini_slider(img, sx, cy, w, int(pct), dim, g, where); return sx + w + dp(9)
    if kind == "btn":
        w = pill_button(img, arg, x, cy, filled=False, h=dp(32), size=sp(12.5), group=g, where=where); return x + w
    if kind == "danger":
        b = tx(img, arg, x, cy, T_VAL, "bold", RED, anchor="l", group=g, where=where); return b[2]
    if kind == "ok":
        cw = check_mark(img, x + dp(2), cy, GOLD, group=g, where=where)
        b = tx(img, arg, x + dp(2) + cw + dp(8), cy, T_VAL, "medium", SUB, anchor="l", group=g, where=where); return b[2]
    if kind == "thumb":
        cw = chevron(img, x + dp(2), cy, group=g, where=where)
        b = tx(img, arg, x + dp(2) + cw + dp(10), cy, T_VAL, "medium", VAL, anchor="l", group=g, where=where)
        tw, th = dp(26), dp(40); tx0 = b[2] + dp(10)
        art = res("vl_chat_art.webp"); art = art.crop((0, 300, 1080, 300 + int(1080 * th / tw))).resize((int(tw), int(th)), Image.LANCZOS)
        mk = Image.new("L", (int(tw) * SS, int(th) * SS), 0); ImageDraw.Draw(mk).rounded_rectangle([0, 0, int(tw) * SS - 1, int(th) * SS - 1], radius=dp(6) * SS, fill=255)
        art.putalpha(mk.resize((int(tw), int(th)), Image.LANCZOS)); img.alpha_composite(art, (int(tx0), int(cy - th / 2)))
        rrect(img, (tx0, cy - th / 2, tx0 + tw, cy + th / 2), dp(6), outline=GOLD + (150,), width=dp(1))
        reg("ctrl", (tx0, cy - th / 2, tx0 + tw, cy + th / 2), g, where)
        return tx0 + tw
    if kind == "swatch":
        D = dp(22); gap = dp(8); acc = ["gold", "rose", "platinum", "emerald", "sapphire"]
        xs = x + D / 2 + dp(4)
        for i, a in enumerate(reversed(acc)):       # gold (selected) nearest to the text, RTL order
            cx = xs + i * (D + gap)
            sw = P.metal_swatch(int(D), a); img.alpha_composite(sw, (int(cx - D / 2), int(cy - D / 2)))
            if a == "gold":
                rrect(img, (cx - D / 2 - dp(4), cy - D / 2 - dp(4), cx + D / 2 + dp(4), cy + D / 2 + dp(4)), D / 2 + dp(4), outline=GOLD_L + (255,), width=dp(1.6))
            reg("ctrl", (cx - D / 2 - dp(4), cy - D / 2 - dp(4), cx + D / 2 + dp(4), cy + D / 2 + dp(4)), g, where)
        return xs + 4 * (D + gap) + D / 2 + dp(4)
    raise ValueError(spec)


ROW_H = dp(64)
ORB_H = dp(46) + dp(48) + dp(34) + dp(4)


def row(img, y, rh, title, desc, spec, sid, first):
    g = gid(); cy = y + rh / 2; where = f"{sid}/{title}"
    dim = "|dim" in spec
    kind = spec.split(":")[0].split("|")[0]
    if not first: hairline(img, X0, CX1, y)
    ty, dy = cy - dp(10.5), cy + dp(11.5)
    tcol = SUB if dim else CREAM; dcol = DIM if dim else SUB
    mc = 3.0 if dim else 4.5
    if kind == "need":
        cw = need_chip(img, CX0, ty, g, where)
        tlim = CX0 + cw + dp(12)
        chw = chevron(img, CX0 + dp(2), dy, GOLD, s=dp(4), group=g, where=where)
        b = tx(img, "فعال‌سازی", CX0 + dp(2) + chw + dp(8), dy, T_VAL, "bold", GOLD_L, anchor="l", group=g, where=where)
        dlim = b[2] + dp(12)
    elif kind == "danger":
        r = control(img, spec, cy, g, where, None); tlim = dlim = r + dp(16)
        tcol = (250, 214, 206)
    else:
        r = control(img, spec, cy, g, where, None); tlim = dlim = r + dp(16)
    tx(img, title, CX1, ty, T_ROW, "medium", tcol, minx=tlim, group=g, where=where, min_contrast=mc)
    tx(img, desc, CX1, dy, T_DESC, "regular", dcol, minx=dlim, group=g, where=where, min_contrast=mc)


def orb_block(img, y, title, desc):
    """«گوی ولورا»: title row + polished horizontal carousel (peeks off the left edge = scrollable)."""
    g = gid(); where = "voice/orb"
    ty = y + dp(19)
    # trailing: «همه‌ی ۲۰ گوی ›»
    cw = chevron(img, CX0 + dp(2), ty + dp(10.5), group=g, where=where)
    b = tx(img, f"همه‌ی {P.fa(ORB_COUNT)} گوی", CX0 + dp(2) + cw + dp(10), ty + dp(10.5), T_VAL, "medium", GOLD_L, anchor="l", group=g, where=where)
    tx(img, title, CX1, ty, T_ROW, "medium", CREAM, minx=b[2] + dp(16), group=g, where=where)
    tx(img, desc, CX1, ty + dp(21), T_DESC, "regular", SUB, minx=b[2] + dp(16), group=g, where=where)
    # carousel strip, clipped to the card, fading at the left edge
    D = dp(48); gap = dp(20); top = y + dp(46); stripH = D + dp(34)
    strip = Image.new("RGBA", (int(X1 - X0), int(stripH)))
    sx1 = CX1 - X0; n0 = len(ELEMS)
    for i, (oid, lbl) in enumerate(ORBS):
        cx = sx1 - D / 2 - dp(4) - i * (D + gap); cyo = D / 2 + dp(6)
        sel = i == 0
        if cx + D / 2 < 0: break
        L = Image.new("RGBA", strip.size); dr = ImageDraw.Draw(L)
        dr.ellipse([cx - D / 2, cyo - D / 2, cx + D / 2, cyo + D / 2], fill=(10, 9, 7, 255))
        strip.alpha_composite(L)
        if oid == "emblem":
            e = res("vl_emblem_brand.png"); ew = int(D * .9); eh = int(ew * e.height / e.width)
            strip.alpha_composite(e.resize((ew, eh), Image.LANCZOS), (int(cx - ew / 2), int(cyo - eh / 2)))
        else:
            t = orb_thumb(f"velora_orb_{oid}.webp", int(D - dp(4))); strip.alpha_composite(t, (int(cx - t.width / 2), int(cyo - t.height / 2)))
        if sel:
            G = Image.new("RGBA", strip.size); ImageDraw.Draw(G).ellipse([cx - D / 2 - dp(5), cyo - D / 2 - dp(5), cx + D / 2 + dp(5), cyo + D / 2 + dp(5)], outline=GOLD + (150,), width=int(dp(3)))
            strip.alpha_composite(G.filter(ImageFilter.GaussianBlur(6)))
            rrect(strip, (cx - D / 2 - dp(4), cyo - D / 2 - dp(4), cx + D / 2 + dp(4), cyo + D / 2 + dp(4)), D / 2 + dp(4), outline=GOLD_L + (255,), width=dp(2))
            P.check_badge(strip, cx + D / 2 - dp(5), cyo - D / 2 + dp(5), dp(8.5), GOLD)
        else:
            rrect(strip, (cx - D / 2, cyo - D / 2, cx + D / 2, cyo + D / 2), D / 2, outline=(92, 80, 58, 255), width=dp(.8))
        peek = cx - (D + gap) / 2 < dp(10)
        if not peek: tx(strip, lbl, cx, cyo + D / 2 + dp(16), T_SMALL, "bold" if sel else "medium", GOLD_L if sel else SUB, anchor="c",
                minx=cx - (D + gap) / 2, maxx=cx + (D + gap) / 2, group=g, where=where)
    # left-edge fade (peek)
    a = np.array(strip); fw = int(dp(64)); ramp = np.clip(np.arange(a.shape[1]) / fw, 0, 1) ** 1.3
    a[..., 3] = (a[..., 3] * ramp[None, :]).astype(np.uint8)
    img.alpha_composite(Image.fromarray(a), (int(X0), int(top)))
    # strip elements were registered in strip coordinates; shift them to the screen
    for i in range(n0, len(ELEMS)):
        pg, k, bx, gg, wh, cl = ELEMS[i]
        ELEMS[i] = (pg, k, (bx[0] + X0, bx[1] + top, bx[2] + X0, bx[3] + top), gg, wh, cl)
    return ORB_H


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


def look_preview(img, y):
    """live preview of the chat look (same art + glass bubbles), 120 dp."""
    h = dp(120); box = (X0, y, X1, y + h)
    art = res("vl_chat_art.webp"); w = int(X1 - X0)
    crop = art.crop((0, 620, 1080, 620 + int(1080 * h / w))).resize((w, int(h)), Image.LANCZOS)
    dim = Image.new("RGBA", crop.size, (0, 0, 0, 70)); crop.alpha_composite(dim)
    mk = Image.new("L", (w * SS, int(h) * SS), 0); ImageDraw.Draw(mk).rounded_rectangle([0, 0, w * SS - 1, int(h) * SS - 1], radius=dp(20) * SS, fill=255)
    crop.putalpha(mk.resize((w, int(h)), Image.LANCZOS)); img.alpha_composite(crop, (int(X0), int(y)))
    rrect(img, box, dp(20), outline=GOLD + (110,), width=dp(1))
    g = gid()
    # bubbles: user (left, RTL other side) and Velora (right)
    t1 = "فردا ساعت ۷ بیدارم کن"; w1 = measure(t1, T_VAL, "medium")[0] + dp(28)
    b1 = (X0 + dp(16), y + dp(18), X0 + dp(16) + w1, y + dp(18) + dp(36))
    P.glass(img, b1, dp(18), fill=(14, 12, 9, 217), rim_alpha=150, sheen=False)
    tx(img, t1, b1[2] - dp(14), (b1[1] + b1[3]) / 2, T_VAL, "medium", CREAM, group=g, where="look/preview")
    t2 = "باشه، آلارم ساعت ۷ صبح تنظیم شد."; w2 = measure(t2, T_VAL, "medium")[0] + dp(28)
    b2 = (X1 - dp(16) - w2, y + dp(64), X1 - dp(16), y + dp(64) + dp(36))
    P.glass(img, b2, dp(18), fill=(14, 12, 9, 217), rim_alpha=150, sheen=False)
    tx(img, t2, b2[2] - dp(14), (b2[1] + b2[3]) / 2, T_VAL, "medium", CREAM, group=g, where="look/preview")
    return h


def info_brand(img, y):
    e = res("vl_emblem_brand.png"); ew = int(dp(76)); eh = int(ew * e.height / e.width)
    G = Image.new("RGBA", img.size); ImageDraw.Draw(G).ellipse([W / 2 - ew * .6, y + eh / 2 - ew * .6, W / 2 + ew * .6, y + eh / 2 + ew * .6], fill=GOLD + (40,))
    img.alpha_composite(G.filter(ImageFilter.GaussianBlur(30)))
    img.alpha_composite(e.resize((ew, eh), Image.LANCZOS), (int(W / 2 - ew / 2), int(y)))
    tx(img, "ولورا", W / 2, y + eh + dp(20), T_HERO, "bold", (243, 202, 93), anchor="c", where="info/brand")
    tx(img, f"دستیار صوتی فارسی{DOT}نسخه‌ی ۲.۲۹.۳", W / 2, y + eh + dp(46), T_DESC, "regular", SUB, anchor="c", where="info/brand")
    return eh + dp(64)


def section_page(sec):
    kind, sid, title, desc, items = sec
    PAGE[0] = f"settings_{sid}"
    img = canvas()
    y = app_bar(img, title) + dp(4)
    groups = GROUPS[sid]
    # extras on short pages
    if sid == "look": y += look_preview(img, y) + dp(8)
    if sid == "info": y += info_brand(img, y + dp(8)) + dp(8)
    # row height: 64 dp when it fits, down to 56 dp (still two clear lines + 48 dp touch target)
    n_rows = sum(len(ix) for _, ix in groups)
    extra = sum(dp(24) if c else dp(8) for c, _ in groups) + dp(8) * (len(groups) - 1)
    orb_h = ORB_H if sid == "voice" else 0
    avail = H - BOT - dp(28) - y - extra - orb_h
    rh = min(ROW_H, avail / (n_rows - (1 if sid == "voice" else 0)))
    if rh < dp(48): PROBLEMS.append(f"{PAGE[0]}: rows would be {rh / DEN:.1f} dp (< 48 dp)")
    rh = max(rh, dp(48))
    for gi, (cap, ix) in enumerate(groups):
        if gi: y += dp(8)
        y = caption(img, cap, y) if cap else y + dp(8)
        hgt = sum(orb_h if (sid == "voice" and i == 0) else rh for i in ix)
        card(img, (X0, y, X1, y + hgt))
        yy = y
        for j, i in enumerate(ix):
            t, ds, _ = items[i]
            if sid == "voice" and i == 0:
                orb_block(img, yy, t, ds); yy += orb_h
            else:
                row(img, yy, rh, t, ds, CTRL[sid][i], sid, j == 0); yy += rh
        y = yy
    fit_check(y, "rows")
    nn = need_count(sid)
    foot = f"{P.fa(len(items))} مورد" + (f"{DOT}{P.fa(nn)} مورد نیاز به دسترسی" if nn else "") + f"{DOT}وضعیت‌ها نمونه‌اند"
    chrome(img, foot)
    return img


# ─────────────────────────── settings home
HOME_GROUPS = [("دستیار", ["ai", "voice", "look"]), ("دسترسی و ارتباط", ["perm", "call", "bell"]), ("امنیت و پشتیبانی", ["lock", "info"])]


def summary_card(img, y):
    h = dp(104); box = (X0, y, X1, y + h)
    gradient_fill(img, box, dp(24), (40, 31, 16), (18, 15, 11))
    R = Image.new("RGBA", img.size); ImageDraw.Draw(R).rounded_rectangle(box, radius=dp(24), outline=GOLD + (200,), width=2)
    a = np.array(R); ys = np.arange(H); k = np.clip(1 - (ys - y) / h, 0, 1) * .7 + .3
    a[..., 3] = (a[..., 3] * k[:, None]).astype(np.uint8); R = Image.fromarray(a)
    img.alpha_composite(R.filter(ImageFilter.GaussianBlur(4))); img.alpha_composite(R)
    g = gid()
    # emblem with halo
    ecx = CX1 - dp(30); ecy = y + dp(42)
    G = Image.new("RGBA", img.size); ImageDraw.Draw(G).ellipse([ecx - dp(36), ecy - dp(36), ecx + dp(36), ecy + dp(36)], fill=GOLD + (60,))
    img.alpha_composite(G.filter(ImageFilter.GaussianBlur(22)))
    e = res("vl_emblem_brand.png"); ew = int(dp(60)); eh = int(ew * e.height / e.width)
    img.alpha_composite(e.resize((ew, eh), Image.LANCZOS), (int(ecx - ew / 2), int(ecy - eh / 2)))
    reg("ctrl", (ecx - ew / 2, ecy - eh / 2, ecx + ew / 2, ecy + eh / 2), g, "summary/emblem")
    tr = CX1 - dp(76)
    bw = pill_button(img, "بررسی", CX0, y + dp(34), filled=True, h=dp(36), size=sp(13.5), group=g, where="summary")
    tx(img, "ولورا تقریباً آماده است", tr, y + dp(25), T_HERO, "bold", CREAM, minx=CX0 + bw + dp(12), group=g, where="summary")
    tx(img, f"{P.fa(NEED)} مورد نیاز به دسترسی دارد", tr, y + dp(50), T_VAL, "medium", AMBER, minx=CX0 + bw + dp(12), group=g, where="summary")
    # progress: ready items / total
    py = y + dp(80); bx0, bx1 = CX0, tr
    lbl = f"{P.fa(TOTAL - NEED)} از {P.fa(TOTAL)} آماده"
    lb = tx(img, lbl, bx0, py, T_SMALL, "medium", SUB, anchor="l", group=g, where="summary/progress")
    bx0 = lb[2] + dp(12); th = dp(5)
    rrect(img, (bx0, py - th / 2, bx1, py + th / 2), th / 2, fill=(64, 54, 38, 255))
    fx = bx1 - (bx1 - bx0) * (TOTAL - NEED) / TOTAL
    gradient_fill(img, (fx, py - th / 2, bx1, py + th / 2), th / 2, GOLD_L, GOLD)
    reg("ctrl", (bx0, py - th / 2, bx1, py + th / 2), g, "summary/progress")
    return h


def search_field(img, y):
    h = dp(44); box = (X0, y, X1, y + h)
    rrect(img, box, h / 2, fill=(22, 20, 17, 255), outline=(255, 232, 190, 30), width=dp(.8))
    g = gid(); cy = y + h / 2
    icon(img, "search", CX1 - dp(2) - dp(9), cy, dp(19), (170, 160, 140))
    reg("ctrl", (CX1 - dp(21), cy - dp(10), CX1 - dp(2), cy + dp(10)), g, "search/icon")
    tx(img, "جستجو در ۵۵ تنظیم", CX1 - dp(32), cy, T_VAL, "regular", (150, 142, 128), minx=CX0, group=g, where="search")
    return h


def settings_main():
    PAGE[0] = "settings_main"
    img = canvas()
    y = app_bar(img, "تنظیمات") + dp(8)
    y += summary_card(img, y) + dp(16)
    y += search_field(img, y) + dp(8)
    rh = dp(60)
    for gi, (cap, sids) in enumerate(HOME_GROUPS):
        if gi: y += dp(8)
        y = caption(img, cap, y)
        card(img, (X0, y, X1, y + rh * len(sids)))
        for j, sid in enumerate(sids):
            kind, _, title, desc, items = SEC[sid]
            g = gid(); cy = y + rh / 2; where = f"main/{sid}"
            if j: hairline(img, X0, CX1 - dp(48), y)
            icon_tile(img, kind, CX1 - dp(16), cy, dp(32), g)
            xr = CX1 - dp(48)
            cw = chevron(img, CX0 + dp(2), cy, group=g, where=where)
            lim = CX0 + dp(2) + cw + dp(12)
            n = need_count(sid)
            if n:
                bw = count_badge(img, n, lim + dp(24), cy, g, where); lim = lim + dp(24) + dp(12)
            tx(img, title, xr, cy - dp(11), T_ROW, "medium", CREAM, minx=lim, group=g, where=where)
            tx(img, desc, xr, cy + dp(12), T_DESC, "regular", SUB, minx=lim, group=g, where=where)
            y += rh
    fit_check(y, "groups")
    chrome(img, f"پیش‌نمایش پیشنهادی ۲.۲۹.۳{DOT}وضعیت‌ها نمونه‌اند")
    return img


# ─────────────────────────── chat ≡ drawer
DRAWER_LINKS = [
    ("ولورا", [("look", "شخصی‌سازی گفتگو", "پس‌زمینه، رنگ اصلی و حباب‌ها", 0),
               ("memory", "حافظه ولورا", "دیدن، افزودن یا فراموش کردن", 0),
               ("clock", "کارهای زمان‌بندی‌شده", "تماس، پیام و یادآوری سر وقت", 0),
               ("log", "گزارش اقدام‌ها", "آنچه ولورا انجام داد، بی‌محتوا", 0)]),
    ("", [("gear", "تنظیمات", "همه‌ی تنظیمات در هشت بخش", NEED),
          ("info", "درباره‌ی ولورا", "نسخه و عیب‌یابی صدا", 0)]),
]


def chat_backdrop():
    try:
        im, _ = F.render_chat(SCR)
        return im.convert("RGBA").resize((W, H))
    except Exception as e:  # noqa
        PROBLEMS.append(f"drawer: chat backdrop not rendered ({e}); plain background used")
        return Image.new("RGBA", (W, H), (8, 7, 6, 255))


def drawer_menu():
    PAGE[0] = "drawer_menu"
    img = chat_backdrop().filter(ImageFilter.GaussianBlur(8))
    img.alpha_composite(Image.new("RGBA", (W, H), (0, 0, 0, 150)))
    PW = int(dp(336))                     # 336 dp of 411 (M3 drawer max 360 dp); ≡ is top-left → opens from the left
    # shadow + panel (square at screen edges, rounded on the open side)
    S_ = Image.new("RGBA", (W, H)); ImageDraw.Draw(S_).rectangle([0, 0, PW + 10, H], fill=(0, 0, 0, 200))
    img.alpha_composite(S_.filter(ImageFilter.GaussianBlur(24)))
    pan = Image.new("RGBA", (W, H)); ImageDraw.Draw(pan).rounded_rectangle([-100, -100, PW, H + 100], radius=dp(28), fill=(10, 9, 7, 255))
    img.alpha_composite(pan)
    hdr = res("vl_bg_header.webp"); hh = round(PW * hdr.height / hdr.width)
    hdr = hdr.resize((PW, hh), Image.LANCZOS).filter(ImageFilter.GaussianBlur(4))
    a = np.array(hdr); a[..., 3] = (np.linspace(1, 0, hh)[:, None] ** 1.3 * 255 * .45).astype(np.uint8)
    img.alpha_composite(Image.fromarray(a), (0, TOP - int(dp(20))))
    edge = Image.new("RGBA", (2, H)); ea = np.zeros((H, 2, 4), np.uint8); ea[..., :3] = GOLD
    ea[..., 3] = (np.clip(1 - np.arange(H) / H, .25, 1) * 110)[:, None].astype(np.uint8)
    img.alpha_composite(Image.fromarray(ea), (PW - 2, 0))
    gx0, gx1 = dp(16), PW - dp(16); cx0, cx1 = gx0 + dp(16), gx1 - dp(16)
    # profile header: emblem B + name + status
    y = TOP + dp(20); g = gid()
    ecx = cx1 - dp(30); ecy = y + dp(30)
    G = Image.new("RGBA", img.size); ImageDraw.Draw(G).ellipse([ecx - dp(34), ecy - dp(34), ecx + dp(34), ecy + dp(34)], fill=GOLD + (55,))
    img.alpha_composite(G.filter(ImageFilter.GaussianBlur(20)))
    e = res("vl_emblem_brand.png"); ew = int(dp(60)); eh = int(ew * e.height / e.width)
    img.alpha_composite(e.resize((ew, eh), Image.LANCZOS), (int(ecx - ew / 2), int(ecy - eh / 2)))
    reg("ctrl", (ecx - ew / 2, ecy - eh / 2, ecx + ew / 2, ecy + eh / 2), g, "drawer/emblem")
    tr = cx1 - dp(76)
    tx(img, "ولورا", tr, ecy - dp(11), sp(20), "bold", (243, 202, 93), minx=cx0, maxx=PW, group=g, where="drawer/name")
    st = f"{P.fa(NEED)} مورد نیاز به دسترسی"
    sw_, _ = measure(st, T_SMALL, "medium")
    dx = tr - dp(4)
    rrect(img, (dx - dp(4), ecy + dp(14) - dp(4), dx + dp(4), ecy + dp(14) + dp(4)), dp(4), fill=(10, 9, 7, 255), outline=AMBER + (255,), width=dp(1.3))
    tx(img, st, dx - dp(12), ecy + dp(14), T_SMALL, "medium", (255, 206, 140), minx=cx0, maxx=PW, group=g, where="drawer/status")
    y += dp(76)
    # primary actions
    bh = dp(48); half = (gx1 - gx0 - dp(10)) / 2
    b1 = (gx1 - half, y, gx1, y + bh); b2 = (gx0, y, gx0 + half, y + bh)
    glow(img, b1, dp(16), GOLD, 60, 12); gradient_fill(img, b1, dp(16), GOLD_L, GOLD_D)
    g1 = gid(); reg("ctrl", b1, g1, "drawer/new")
    icon(img, "plus", b1[2] - dp(24), y + bh / 2, dp(18), (34, 22, 6))
    tx(img, "گفت‌وگوی جدید", b1[2] - dp(40), y + bh / 2, sp(13.5), "bold", (30, 20, 6), minx=b1[0] + dp(8), group=g1, where="drawer/new")
    rrect(img, b2, dp(16), fill=(26, 23, 18, 255), outline=GOLD + (140,), width=dp(1))
    g2 = gid(); reg("ctrl", b2, g2, "drawer/home")
    icon(img, "home", b2[2] - dp(24), y + bh / 2, dp(18), GOLD_L)
    tx(img, "صفحه‌ی اصلی", b2[2] - dp(40), y + bh / 2, sp(13.5), "bold", CREAM, minx=b2[0] + dp(8), group=g2, where="drawer/home")
    y += bh + dp(12)
    rh = dp(64)
    for cap, rows in DRAWER_LINKS:
        if cap:
            tx(img, cap, cx1, y + dp(14), sp(12), "bold", CAP, maxx=PW, where="drawer/caption"); y += dp(28)
        else:
            y += dp(12)
        card(img, (gx0, y, gx1, y + rh * len(rows)))
        for j, (k, t, ds, n) in enumerate(rows):
            g = gid(); cy = y + rh / 2; where = f"drawer/{t}"
            if j: hairline(img, gx0, cx1 - dp(46), y)
            icon_tile(img, k, cx1 - dp(15), cy, dp(30), g)
            cw = chevron(img, cx0 + dp(2), cy, group=g, where=where); lim = cx0 + dp(2) + cw + dp(12)
            if n:
                count_badge(img, n, lim + dp(24), cy, g, where); lim += dp(24) + dp(12)
            xr = cx1 - dp(44)
            tx(img, t, xr, cy - dp(11), T_ROW, "medium", CREAM, minx=lim, group=g, where=where)
            tx(img, ds, xr, cy + dp(12), T_DESC, "regular", SUB, minx=lim, group=g, where=where)
            y += rh
    fit_check(y, "links")
    # version at the bottom of the panel
    vy = H - BOT - dp(28)
    hairline(img, gx0, gx1, vy - dp(22))
    tx(img, f"ولورا ۲.۲۹.۳{DOT}نسخه‌ی شخصی", PW / 2, vy, T_SMALL, "regular", (150, 142, 126), anchor="c", minx=0, maxx=PW, where="drawer/version")
    if y > vy - dp(30): PROBLEMS.append(f"drawer: links end at {y:.0f}, collide with version line")
    F.status_bar(img, PF); F.nav_bar(img, PF)
    return img


# ─────────────────────────── overlap check (different groups must not touch)
def overlaps():
    by = {}
    for e in ELEMS: by.setdefault(e[0], []).append(e)
    for pg, es in by.items():
        for i in range(len(es)):
            for j in range(i + 1, len(es)):
                a, b = es[i], es[j]
                if a[3] == b[3]: continue
                A, B = a[2], b[2]
                if A[0] < B[2] - 1 and B[0] < A[2] - 1 and A[1] < B[3] - 1 and B[1] < A[3] - 1:
                    PROBLEMS.append(f"{pg}: overlap {a[4]} ↔ {b[4]}")


def same_group_text_overlaps():
    """texts of one row must not overlap each other either (title vs value etc.)."""
    by = {}
    for e in ELEMS:
        if e[1] == "text": by.setdefault((e[0], e[3]), []).append(e)
    for (pg, _), es in by.items():
        for i in range(len(es)):
            for j in range(i + 1, len(es)):
                A, B = es[i][2], es[j][2]
                if A[0] < B[2] - 1 and B[0] < A[2] - 1 and A[1] < B[3] - 1 and B[1] < A[3] - 1:
                    PROBLEMS.append(f"{pg}: text overlap «{es[i][4]}» ↔ «{es[j][4]}»")


if __name__ == "__main__":
    out = sys.argv[1] if len(sys.argv) > 1 else HERE
    os.makedirs(out, exist_ok=True)
    pages = [("settings_main", settings_main())] + [("settings_" + s[1], section_page(s)) for s in SECTIONS] + [("drawer_menu", drawer_menu())]
    for n, im in pages:
        im.convert("RGB").save(os.path.join(out, n + ".png"))
    overlaps(); same_group_text_overlaps()
    texts = [e for e in ELEMS if e[1] == "text"]
    print(f"{len(SECTIONS)} sections, {TOTAL} items, {NEED} need access · {len(texts)} texts measured · out: {out}")
    if PROBLEMS:
        print("PROBLEMS:"); [print(" -", p) for p in PROBLEMS]; sys.exit(1)
    print("ok: no clipped/overflowing/overlapping text, all ≥ 11 sp, contrast ≥ 4.5:1 (3:1 dimmed), every page fits")
