#!/usr/bin/env python3
"""Velora — Personalisation («شخصی‌سازی») preview composites. Spec: design/personalize/SPEC.md + personalize.json.

  personalize_settings.png  the settings page (black/gold glass), one screen, live preview on top
  chat_custom_photo.png     chat with the user's own photo (blur 40 %, dim 55 %, bubbles 85 %), gold accent
  chat_theme_rosegold.png   chat with the default art, Rose-gold accent

usage: personalize.py [--out DIR]
"""
import os, sys, json
import numpy as np, cv2
from PIL import Image, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import compose as C  # noqa: E402
import fit as F  # noqa: E402

ROOT = C.ROOT
PJ = json.load(open(os.path.join(ROOT, "design/personalize/personalize.json")))
PHOTO = os.path.join(ROOT, "design/personalize/sample_user_photo.png")
SCR = F.SCREENS["2400"]
CREAM = (244, 240, 232)
GOLD = (240, 196, 92)


# ─────────────────────────── accent recolour (gold → accent), hue-band remap in HSV
def recolor(img, accent):
    if accent == "gold":
        return img
    A = PJ["accents"][accent]
    rgba = np.array(img.convert("RGBA"))
    rgb = rgba[..., :3]
    hsv = cv2.cvtColor(rgb, cv2.COLOR_RGB2HSV_FULL).astype(np.float32)  # H 0..255
    h, s, v = hsv[..., 0], hsv[..., 1] / 255, hsv[..., 2] / 255
    gold_h = 36 / 360 * 255  # gold/amber family centre (≈36°)
    dh = np.abs(h - gold_h)
    w = np.clip(1 - (dh - 20) / 10, 0, 1) * np.clip((s - 0.12) / 0.15, 0, 1)  # weight: how "gold" a pixel is
    nh = np.full_like(h, A["hue"] / 360 * 255) + (h - gold_h) * 0.5
    ns = np.clip(s * A["sat_mul"], 0, 1)
    nv = np.clip(v * A["val_mul"], 0, 1)
    new = np.stack([nh % 256, ns * 255, nv * 255], -1).astype(np.uint8)
    new_rgb = cv2.cvtColor(new, cv2.COLOR_HSV2RGB_FULL).astype(np.float32)
    out = rgb * (1 - w[..., None]) + new_rgb * w[..., None]
    rgba[..., :3] = out.clip(0, 255).astype(np.uint8)
    return Image.fromarray(rgba)


def accent_rgb(accent, base=GOLD):
    im = Image.new("RGBA", (1, 1), base + (255,))
    return recolor(im, accent).getpixel((0, 0))[:3]


# ─────────────────────────── backgrounds
def cover(im, W, H):
    k = max(W / im.size[0], H / im.size[1])
    im = im.resize((round(im.size[0] * k), round(im.size[1] * k)), Image.LANCZOS)
    x = (im.size[0] - W) // 2; y = (im.size[1] - H) // 2
    return im.crop((x, y, x + W, y + H))


def photo_bg(W, H, blur_pct, dim_pct, d):
    im = cover(Image.open(PHOTO).convert("RGBA"), W, H)
    r = blur_pct / 100 * PJ["chat_bg"]["photo"]["blur_max_dp"] * d
    if r > 0.5:
        im = im.filter(ImageFilter.GaussianBlur(r / 2))
    dim = Image.new("RGBA", (W, H), (0, 0, 0, round(255 * dim_pct / 100)))
    im.alpha_composite(dim)
    # a soft vertical vignette keeps the header and composer areas darkest
    g = np.zeros((H, 1), np.float32)
    g[:int(H * .18)] = np.linspace(0.45, 0, int(H * .18))[:, None]
    g[int(H * .85):] = np.linspace(0, 0.5, H - int(H * .85))[:, None]
    v = np.zeros((H, W, 4), np.uint8); v[..., 3] = (g * 255).astype(np.uint8)
    im.alpha_composite(Image.fromarray(v))
    return im


def preset_bg(p, W, H):
    a = np.zeros((H, W, 3), np.float32)
    c0, c1 = np.array(p["from"], np.float32), np.array(p["to"], np.float32)
    if p["kind"] == "solid":
        a[:] = c0
    else:
        yy, xx = np.mgrid[0:H, 0:W].astype(np.float32)
        t = np.clip((yy / H) * 0.8 + (xx / W) * 0.2, 0, 1) if p["kind"] == "linear" else np.clip(np.hypot((xx - W * .7) / W, (yy - H * .25) / H) * 1.4, 0, 1)
        a = c0 * (1 - t[..., None]) + c1 * t[..., None]
    a += np.random.default_rng(1).normal(0, 1.2, a.shape)  # tiny dither so gradients don't band
    return Image.fromarray(a.clip(0, 255).astype(np.uint8)).convert("RGBA")


def default_art(W, H, top=0):
    im = Image.new("RGBA", (W, H), (3, 3, 3, 255))
    bg = Image.open(os.path.join(C.D, "vl_chat_art.webp")).convert("RGBA")
    k = W / bg.size[0]
    im.alpha_composite(bg.resize((W, round(bg.size[1] * k)), Image.LANCZOS), (0, top))
    return im


# ─────────────────────────── chat results
PREVIEW_MSGS = [("user", "برام آهنگ بذار."), ("bot", "آهنگ «Day Night» داره پخش می‌شه.")]


def chat_state(state, msgs=None):
    W, H, d = SCR["w"], SCR["h"], SCR["density"]
    top = round(SCR["status_dp"] * d)
    kw = dict(bubble_alpha=round(255 * state["bubble_pct"] / 100))
    if state["bg"] == "photo":
        kw["bg"] = photo_bg(W, H, state["blur_pct"], state["dim_pct"], d)
    elif state["bg"] != "default":
        kw["bg"] = preset_bg(PJ["chat_bg"]["presets"][state["bg"]], W, H)
    if msgs: kw["msgs"] = msgs
    img, P = F.render_chat(SCR, **kw)
    if state["accent"] != "gold":
        if state["bg"] == "photo":  # recolour only the UI, never the user's photo
            ui, _ = F.render_chat(SCR, msgs=msgs or C.CHAT_MSGS, bg=Image.new("RGBA", (W, H), (0, 0, 0, 0)), **{k: v for k, v in kw.items() if k not in ("bg", "msgs")})
            ui = recolor(ui, state["accent"])
            base = kw["bg"].copy(); base.alpha_composite(ui); img = base
        else:
            img = recolor(img, state["accent"])
    return img, P


# ─────────────────────────── settings page widgets
def glass(img, box, radius, fill=(14, 12, 9, 215), rim=GOLD, rim_alpha=170, sheen=True):
    x0, y0, x1, y1 = box
    L = Image.new("RGBA", img.size)
    ImageDraw.Draw(L).rounded_rectangle(box, radius=radius, fill=fill)
    img.alpha_composite(L)
    if sheen:
        S_ = Image.new("RGBA", img.size)
        ImageDraw.Draw(S_).rounded_rectangle([x0 + 4, y0 + 4, x1 - 4, y0 + (y1 - y0) * .42], radius=radius - 4, fill=(255, 236, 190, 12))
        img.alpha_composite(S_.filter(ImageFilter.GaussianBlur(5)))
    # rim: bright on top, fading toward the bottom (like the cut glass of the cards)
    R = Image.new("RGBA", img.size)
    ImageDraw.Draw(R).rounded_rectangle(box, radius=radius, outline=rim + (255,), width=3)
    a = np.array(R); ys = np.arange(img.size[1])
    k = np.clip(1 - (ys - y0) / max(1, (y1 - y0)) * 0.65, 0.35, 1)
    a[..., 3] = (a[..., 3] * k[:, None] * rim_alpha / 255).astype(np.uint8)
    rim_img = Image.fromarray(a)
    img.alpha_composite(rim_img.filter(ImageFilter.GaussianBlur(5)))
    img.alpha_composite(rim_img)


def txt(img, t, x, cy, size, weight="medium", color=CREAM, anchor="right"):
    C.text(img, t, dict(weight=weight, size=size / C.S, color=color, anchor=anchor, x=x / C.S, cy=cy / C.S))


def fa(n):
    return str(n).translate(str.maketrans("0123456789", "۰۱۲۳۴۵۶۷۸۹"))


def slider(img, x0, x1, cy, pct, label, value, accent_col, enabled=True, d=2.625):
    """RTL slider: label on the right, value on the left, track fills from the right."""
    col = accent_col if enabled else (110, 104, 92)
    txtc = CREAM if enabled else (130, 126, 118)
    txt(img, label, x1, cy - 40, 38, "medium", txtc)
    txt(img, value, x0, cy - 40, 36, "bold", col, anchor="left")
    ty = cy + 26; th = 10
    dr = ImageDraw.Draw(img)
    dr.rounded_rectangle([x0, ty - th / 2, x1, ty + th / 2], radius=th / 2, fill=(58, 52, 42, 255))
    kx = x1 - (x1 - x0) * pct / 100
    fill = Image.new("RGBA", img.size)
    ImageDraw.Draw(fill).rounded_rectangle([kx, ty - th / 2, x1, ty + th / 2], radius=th / 2, fill=col + (255,))
    img.alpha_composite(fill.filter(ImageFilter.GaussianBlur(4))); img.alpha_composite(fill)
    kr = 22
    g = Image.new("RGBA", img.size); ImageDraw.Draw(g).ellipse([kx - kr - 8, ty - kr - 8, kx + kr + 8, ty + kr + 8], fill=col + (110,))
    if enabled: img.alpha_composite(g.filter(ImageFilter.GaussianBlur(8)))
    dr = ImageDraw.Draw(img)
    dr.ellipse([kx - kr, ty - kr, kx + kr, ty + kr], fill=(255, 238, 190, 255) if enabled else (140, 134, 120, 255), outline=col + (255,), width=4)


def check_badge(img, cx, cy, r, col):
    dr = ImageDraw.Draw(img)
    dr.ellipse([cx - r, cy - r, cx + r, cy + r], fill=col + (255,), outline=(20, 16, 10, 255), width=3)
    dr.line([(cx - r * .45, cy + r * .02), (cx - r * .1, cy + r * .38), (cx + r * .5, cy - r * .35)], fill=(20, 16, 10, 255), width=max(3, int(r * .28)), joint="curve")


def tile(img, box, im, label, selected, accent_col, radius=26, plus=False):
    x0, y0, x1, y1 = [round(v) for v in box]
    w, h = x1 - x0, y1 - y0
    th = cover(im, w, h)
    # bottom label gradient
    g = np.zeros((h, w, 4), np.uint8); n = int(h * .38)
    g[h - n:, :, 3] = (np.linspace(0, 200, n)[:, None]).astype(np.uint8)
    th.alpha_composite(Image.fromarray(g))
    m = Image.new("L", (w, h), 0); ImageDraw.Draw(m).rounded_rectangle([0, 0, w - 1, h - 1], radius=radius, fill=255)
    th.putalpha(m)
    img.alpha_composite(th, (x0, y0))
    dr = ImageDraw.Draw(img)
    if plus:
        cx, cy = x0 + w / 2, y0 + h * .40; r = 34
        dr.ellipse([cx - r, cy - r, cx + r, cy + r], fill=(0, 0, 0, 150), outline=accent_col + (255,), width=3)
        dr.line([(cx - 15, cy), (cx + 15, cy)], fill=accent_col + (255,), width=5); dr.line([(cx, cy - 15), (cx, cy + 15)], fill=accent_col + (255,), width=5)
    txt(img, label, x0 + w / 2, y1 - 30, 28, "medium", CREAM, anchor="center")
    if selected:
        R = Image.new("RGBA", img.size)
        ImageDraw.Draw(R).rounded_rectangle([x0 - 7, y0 - 7, x1 + 7, y1 + 7], radius=radius + 7, outline=accent_col + (255,), width=5)
        img.alpha_composite(R.filter(ImageFilter.GaussianBlur(6))); img.alpha_composite(R)
        check_badge(img, x1 - 30, y0 + 30, 20, accent_col)
    else:
        ImageDraw.Draw(img).rounded_rectangle([x0, y0, x1, y1], radius=radius, outline=(90, 78, 56, 255), width=2)


def metal_swatch(d_px, accent):
    """metallic disc: the gold glyph gradient recoloured to the accent."""
    s = d_px
    yy, xx = np.mgrid[0:s, 0:s].astype(np.float32)
    t = np.clip((yy / s) * 0.75 + (xx / s) * 0.25, 0, 1)
    stops = [(0, (255, 236, 170)), (.35, (236, 186, 82)), (.62, (176, 120, 30)), (1, (246, 206, 110))]
    a = np.zeros((s, s, 3), np.float32)
    for (t0, c0), (t1, c1) in zip(stops, stops[1:]):
        k = np.clip((t - t0) / (t1 - t0), 0, 1)[..., None]; m = ((t >= t0) & (t <= t1))[..., None]
        a = np.where(m, np.array(c0) * (1 - k) + np.array(c1) * k, a)
    im = Image.fromarray(a.astype(np.uint8)).convert("RGBA")
    mk = Image.new("L", (s, s), 0); ImageDraw.Draw(mk).ellipse([0, 0, s - 1, s - 1], fill=255); im.putalpha(mk)
    return recolor(im, accent)


def settings_page(state):
    W, H, d = SCR["w"], SCR["h"], SCR["density"]
    top = round(SCR["status_dp"] * d); bot = round(SCR["nav_dp"] * d)
    acc = accent_rgb(state["accent"])
    img = Image.new("RGBA", (W, H), (4, 4, 4, 255))
    # ambient: the main screen's header arc + soft glow, blurred
    bd = F.clean_backdrop().crop((0, 0, 1080, 560)).filter(ImageFilter.GaussianBlur(3))
    a = np.array(bd); a[..., 3] = (np.linspace(255, 0, a.shape[0])[:, None] * .55).astype(np.uint8)
    img.alpha_composite(Image.fromarray(a), (0, top - 120))
    M = 48; x0, x1 = M, W - M
    y = top + 28
    # header row: back chevron (RTL: points right), title; subtitle
    dr = ImageDraw.Draw(img); cy = y + 50
    dr.line([(x1 - 28, cy - 24), (x1 - 4, cy), (x1 - 28, cy + 24)], fill=acc + (255,), width=7, joint="curve")
    txt(img, "شخصی‌سازی", x1 - 60, cy, 56, "bold", CREAM)
    txt(img, "ظاهر گفتگو و رنگ اصلی ولورا", x1 - 60, cy + 62, 30, "medium", (170, 162, 146))
    y += 176
    # live preview card
    ph = PJ["layout"]["preview_h"]
    chat, _ = chat_state(state, PREVIEW_MSGS)
    crop_h = round(ph * W / (x1 - x0))
    cH = chat.size[1] - bot
    pv = chat.crop((0, cH - crop_h - 10, W, cH - 10)).resize((x1 - x0, ph), Image.LANCZOS)
    m = Image.new("L", pv.size, 0); ImageDraw.Draw(m).rounded_rectangle([0, 0, pv.size[0] - 1, ph - 1], radius=40, fill=255)
    pv.putalpha(m)
    img.alpha_composite(pv, (x0, y))
    glass(img, (x0, y, x1, y + ph), 40, fill=(0, 0, 0, 0), rim=acc, sheen=False)
    # chip «پیش‌نمایش زنده»
    cw = 270; chip = ((x0 + x1) / 2 - cw / 2, y - 30, (x0 + x1) / 2 + cw / 2, y + 30)
    glass(img, chip, 30, fill=(10, 9, 7, 200), rim=acc, rim_alpha=200)
    ImageDraw.Draw(img).ellipse([chip[2] - 40, chip[1] + 22, chip[2] - 24, chip[1] + 38], fill=(54, 207, 77, 255))
    txt(img, "پیش‌نمایش زنده", chip[2] - 52, (chip[1] + chip[3]) / 2, 28, "medium", CREAM)
    y += ph + 40
    # background section
    txt(img, "پس‌زمینه گفتگو", x1, y + 20, 40, "bold", acc)
    y += 62
    cols, gap = 4, 22
    tw = (x1 - x0 - (cols - 1) * gap) / cols; thh = PJ["layout"]["tile_h"]
    items = [("default", "پیش‌فرض", default_art(540, 1200))]
    for k, p in PJ["chat_bg"]["presets"].items():
        items.append((k, p["label"], preset_bg(p, 300, 400)))
    items.append(("photo", "عکس من", photo_bg(540, 1200, state["blur_pct"], 0, d)))
    for i, (k, label, im) in enumerate(items):
        r, c = divmod(i, cols)
        bx1 = x1 - c * (tw + gap); bx0 = bx1 - tw
        by0 = y + r * (thh + gap)
        tile(img, (bx0, by0, bx1, by0 + thh), im, label if not (k == "photo" and state["bg"] == "photo") else "عکس من · تغییر", state["bg"] == k, acc, plus=(k == "photo" and state["bg"] != "photo"))
    y += 2 * thh + gap + 34
    # photo sliders (only active when a photo is chosen)
    en = state["bg"] == "photo"
    glass(img, (x0, y, x1, y + 250), 34)
    slider(img, x0 + 40, x1 - 40, y + 80, state["blur_pct"], "محو کردن عکس", fa(state["blur_pct"]) + "٪", acc, en)
    slider(img, x0 + 40, x1 - 40, y + 190, state["dim_pct"], "تیرگی", fa(state["dim_pct"]) + "٪", acc, en)
    y += 250 + 40
    # accent
    txt(img, "رنگ اصلی", x1, y + 20, 40, "bold", acc)
    y += 66
    names = list(PJ["accents"].keys())
    sd = 104; slot = (x1 - x0) / len(names)
    for i, k in enumerate(names):
        cx = x1 - slot * (i + .5); cyy = y + sd / 2 + 4
        sw = metal_swatch(sd, k)
        if state["accent"] == k:
            ring_col = accent_rgb(k)
            R = Image.new("RGBA", img.size); ImageDraw.Draw(R).ellipse([cx - sd / 2 - 12, cyy - sd / 2 - 12, cx + sd / 2 + 12, cyy + sd / 2 + 12], outline=ring_col + (255,), width=5)
            img.alpha_composite(R.filter(ImageFilter.GaussianBlur(6))); img.alpha_composite(R)
        img.alpha_composite(sw, (round(cx - sd / 2), round(cyy - sd / 2)))
        if state["accent"] == k:
            check_badge(img, cx, cyy, 22, (255, 250, 236))
        txt(img, PJ["accents"][k]["label"], cx, cyy + sd / 2 + 38, 29, "medium", CREAM if state["accent"] == k else (170, 162, 146), anchor="center")
    y += sd + 90
    # bubble opacity
    glass(img, (x0, y, x1, y + 140), 34)
    slider(img, x0 + 40, x1 - 40, y + 78, state["bubble_pct"], "تیرگی شیشه‌ی حباب‌ها", fa(state["bubble_pct"]) + "٪", acc, True)
    y += 140 + 34
    # reset
    rb = (x0 + 150, y, x1 - 150, y + 100)
    glass(img, rb, 50, fill=(10, 9, 7, 200), rim=acc, rim_alpha=220)
    txt(img, "بازگشت به پیش‌فرض", (rb[0] + rb[2]) / 2, (rb[1] + rb[3]) / 2, 36, "bold", acc, anchor="center")
    y_end = rb[3]
    P = dict(W=W, H=H, top=top, bot=bot, d=d)
    over = y_end - (H - bot)
    return img, P, over, (H - bot) - y_end


if __name__ == "__main__":
    out = sys.argv[sys.argv.index("--out") + 1] if "--out" in sys.argv else os.path.join(HERE, "build", "fit")
    os.makedirs(out, exist_ok=True)
    photo_state = dict(bg="photo", blur_pct=40, dim_pct=55, bubble_pct=85, accent="gold")
    img, P, over, spare = settings_page(photo_state)
    F.status_bar(img, P); F.nav_bar(img, P)
    F.phone_frame(img, [F.SCREENS["2400"]["name"] + " · Settings › شخصی‌سازی",
                        ("fits, no scrolling · %dpx spare" % spare) if over <= 0 else ("OVERFLOW %dpx" % over)], P).convert("RGB").save(os.path.join(out, "personalize_settings.png"))
    print("settings spare", spare)
    img, P = chat_state(photo_state)
    F.status_bar(img, P); F.nav_bar(img, P)
    F.phone_frame(img, ["Chat · own photo from gallery · blur 40 % · dim 55 % · bubbles 85 % · accent Gold"], P).convert("RGB").save(os.path.join(out, "chat_custom_photo.png"))
    rose = dict(bg="default", blur_pct=40, dim_pct=55, bubble_pct=85, accent="rose")
    img, P = chat_state(rose)
    F.status_bar(img, P); F.nav_bar(img, P)
    F.phone_frame(img, ["Chat · default art · accent Rose gold (borders, icons, mic ring, emblem, art)"], P).convert("RGB").save(os.path.join(out, "chat_theme_rosegold.png"))
