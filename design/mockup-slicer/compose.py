#!/usr/bin/env python3
"""Composite preview of the Velora main + chat screens from the SAME assets, positions and fonts
the app uses (design/mockup-slicer/layout.json is the spec both read). Output 1080 px wide.

usage: compose.py [--mockdata] [--out DIR]
  --mockdata  use the mockup's own strings (for a pixel diff against the mockup)
"""
import os, sys, json, math
import numpy as np, cv2
from PIL import Image, ImageDraw, ImageFont, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
RES = os.path.join(ROOT, "app/src/main/res")
D = os.path.join(RES, "drawable-nodpi")
FONT = {w: os.path.join(RES, "font", f"vazirmatn_{w}.ttf") for w in ("regular", "medium", "bold")}
S = 1080 / 887
SPEC = json.load(open(os.path.join(HERE, "layout.json")))


def layer(name):
    return Image.open(os.path.join(D, name + ".png")).convert("RGBA")


def put(img, name, rect):
    """rect = mockup rect the layer was cut from (x0,y0,x1,y1); placed at the same spot."""
    L = layer(name)
    x0, y0 = rect[0], rect[1]
    img.alpha_composite(L, (round(x0 * S), round(y0 * S)))


_fcache = {}


def font(weight, px):
    k = (weight, round(px * 4))
    if k not in _fcache:
        _fcache[k] = ImageFont.truetype(FONT[weight], max(4, round(px * 4)) / 4, layout_engine=ImageFont.Layout.RAQM)
    return _fcache[k]


def ink(text, f, direction):
    d = ImageDraw.Draw(Image.new("L", (10, 10)))
    return d.textbbox((0, 0), text, font=f, direction=direction, language="fa" if direction == "rtl" else None)


def text(img, t, spec, override_color=None):
    """spec: weight, size (mockup px), color, anchor ('right'|'left'|'center'), x (mockup), cy (mockup), [maxw]"""
    f = font(spec["weight"], spec["size"] * S)
    direction = "rtl" if any("\u0600" <= ch <= "\u06ff" for ch in t) else "ltr"
    if spec.get("maxw"):
        maxw = spec["maxw"] * S
        while True:
            b = ink(t, f, direction)
            if b[2] - b[0] <= maxw or len(t) < 4: break
            t = t[:-2].rstrip() + "…"
    b = ink(t, f, direction)
    w = b[2] - b[0]
    x = spec["x"] * S
    if spec["anchor"] == "right": left = x - w
    elif spec["anchor"] == "center": left = x - w / 2
    else: left = x
    # vertical: centre of the ink box (ascender..baseline area) on cy
    cy = spec["cy"] * S
    top = cy - (b[1] + b[3]) / 2
    layer_ = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(layer_).text((left - b[0], top), t, font=f, fill=tuple(override_color or spec["color"]) + (255,),
                                direction=direction, language="fa" if direction == "rtl" else None)
    if spec.get("glow"):
        g = layer_.filter(ImageFilter.GaussianBlur(spec["glow"] * S))
        arr = np.array(g); arr[..., 3] = (arr[..., 3] * 0.55).astype(np.uint8)
        img.alpha_composite(Image.fromarray(arr))
    img.alpha_composite(layer_)


def multiline(img, t, spec):
    """centered wrapped paragraph (the big reply text)."""
    f = font(spec["weight"], spec["size"] * S)
    maxw = spec["maxw"] * S
    words = t.split(" "); lines = []; cur = ""
    for w_ in words:
        cand = (cur + " " + w_).strip()
        b = ink(cand, f, "rtl")
        if b[2] - b[0] > maxw and cur: lines.append(cur); cur = w_
        else: cur = cand
    if cur: lines.append(cur)
    lines = lines[:spec.get("maxLines", 3)]
    lh = spec["lineh"]
    n = len(lines)
    for i, ln in enumerate(lines):
        cy = spec["cy"] + (i - (n - 1) / 2) * lh
        text(img, ln, dict(spec, cy=cy, anchor="center", x=spec["x"]))


def wave_bars(img, rect, heights, color_top=(255, 226, 140), color_bot=(206, 142, 32), bar=6.0, gap=7.5):
    x0, y0, x1, y1 = [v * S for v in rect]
    cy = (y0 + y1) / 2
    d = ImageDraw.Draw(img)
    n = len(heights)
    total = n * bar * S + (n - 1) * (gap - bar) * S
    x = x0
    for h in heights:
        hh = max(bar * S, h * (y1 - y0))
        top, bot = cy - hh / 2, cy + hh / 2
        # vertical gradient bar with round caps
        col = Image.new("RGBA", (int(bar * S) + 2, int(hh) + 2))
        cd = ImageDraw.Draw(col)
        for yy in range(int(hh) + 2):
            k = yy / max(1, hh)
            c = tuple(int(color_top[j] * (1 - k) + color_bot[j] * k) for j in range(3))
            cd.line([(0, yy), (bar * S + 2, yy)], fill=c + (255,))
        m = Image.new("L", col.size, 0)
        ImageDraw.Draw(m).rounded_rectangle([0, 0, bar * S, hh], radius=bar * S / 2, fill=255)
        col.putalpha(m)
        img.alpha_composite(col, (int(x), int(top)))
        x += gap * S


def gold_glyph(img, name, cx, cy, size):
    g = layer(name)
    k = size * S / max(g.size)
    g = g.resize((round(g.size[0] * k), round(g.size[1] * k)), Image.LANCZOS)
    img.alpha_composite(g, (round(cx * S - g.size[0] / 2), round(cy * S - g.size[1] / 2)))


def ring(img, cx, cy, diameter):
    """hollow gold ring button (cut from the shortcut buttons) scaled to the given outer diameter"""
    r = layer("vl_ring")
    k = diameter / 134 * 1.0  # the shortcut ring is 134 mockup px wide inside its 152 px slice
    r = r.resize((round(r.size[0] * k), round(r.size[1] * k)), Image.LANCZOS)
    # the ring's centre inside its slice: (759-683, 1300-1222) mockup px
    ox, oy = (759 - 683) * S * k, (1300 - 1222) * S * k
    img.alpha_composite(r, (round(cx * S - ox), round(cy * S - oy)))


# ─────────────────────────── main screen
def main_screen(data, variant="A"):
    bd = Image.open(os.path.join(D, "vl_backdrop.webp")).convert("RGBA")
    img = bd.copy()
    sp = SPEC["main"]
    for nm in ("vl_btn_settings", "vl_btn_chat"):
        put(img, nm, sp["rects"][nm])
    if variant == "B":
        # header variant: brand emblem from branding/velora-icon (sharper, heavier strokes)
        em = Image.open(os.path.join(D, "vl_emblem_brand.png")).convert("RGBA")
        k = 150 * S / em.size[0]
        em = em.resize((round(em.size[0] * k), round(em.size[1] * k)), Image.LANCZOS)
        img.alpha_composite(em, (round(445 * S - em.size[0] / 2), round(96 * S - em.size[1] / 2)))
    else:
        put(img, "vl_emblem", sp["rects"]["vl_emblem"])
    if data.get("orb"):
        orb_glow(img, 445, 96, 73, data["orb"])
    # status
    d = ImageDraw.Draw(img)
    dc = sp["status_dot"]
    glow = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(glow).ellipse([(dc["cx"] - dc["r"] - 4) * S, (dc["cy"] - dc["r"] - 4) * S, (dc["cx"] + dc["r"] + 4) * S, (dc["cy"] + dc["r"] + 4) * S], fill=tuple(dc["color"]) + (120,))
    img.alpha_composite(glow.filter(ImageFilter.GaussianBlur(5 * S)))
    d = ImageDraw.Draw(img)
    d.ellipse([(dc["cx"] - dc["r"]) * S, (dc["cy"] - dc["r"]) * S, (dc["cx"] + dc["r"]) * S, (dc["cy"] + dc["r"]) * S], fill=tuple(dc["color"]) + (255,))
    text(img, data["status"], sp["text"]["status"])
    multiline(img, data["big"], sp["text"]["big"])
    put(img, "vl_rule_l", sp["rects"]["vl_rule_l"]); put(img, "vl_rule_r", sp["rects"]["vl_rule_r"])
    text(img, data["sub"], sp["text"]["sub"])
    for nm in ("vl_card_weather", "vl_card_clock", "vl_card_music", "vl_card_alarm"):
        put(img, nm, sp["rects"][nm])
    put(img, data.get("wx_art", "vl_wx_moon"), sp["rects"]["vl_wx_moon"])
    put(img, "vl_play_disc", sp["rects"]["vl_play_disc"])
    for k in ("temp", "wlabel", "time", "date", "title", "artist", "alarm"):
        text(img, data[k], sp["text"][k])
    for nm in ("vl_sc_msg", "vl_sc_alarm", "vl_sc_music", "vl_sc_call"):
        put(img, nm, sp["rects"][nm]); put(img, nm + "_label", sp["rects"][nm + "_label"])
    # input capsule (in backdrop) + live parts: hollow mic ring, wave, hint
    m = sp["mic"]
    ring(img, m["cx"], m["cy"], m["d"])
    gold_glyph(img, "vl_glyph_mic", m["cx"], m["cy"], m["glyph"])
    wave_bars(img, sp["wave"]["rect"], sp["wave"]["heights"], bar=sp["wave"].get("bar", 6.0), gap=sp["wave"].get("gap", 7.5))
    text(img, data["hint"], sp["text"]["hint"])
    return img


def orb_glow(img, cx, cy, r, level=.7):
    """the header emblem is the orb: listening = breathing gold halo + bright arc sweeping the rim"""
    cx, cy, r = cx * S, cy * S, r * S
    halo = Image.new("RGBA", img.size)
    d = ImageDraw.Draw(halo)
    for i in range(18, 0, -1):
        rr = r + i * 3.2 * (0.6 + level)
        d.ellipse([cx - rr, cy - rr, cx + rr, cy + rr], outline=(255, 196, 80, int(10 + 6 * (18 - i) * level)), width=6)
    img.alpha_composite(halo.filter(ImageFilter.GaussianBlur(10)))
    arc = Image.new("RGBA", img.size)
    d = ImageDraw.Draw(arc)
    for k in range(14):
        a0 = -110 + k * 6
        d.arc([cx - r - 2, cy - r - 2, cx + r + 2, cy + r + 2], a0, a0 + 7, fill=(255, 236, 170, int(40 + 15 * k)), width=5)
    img.alpha_composite(arc.filter(ImageFilter.GaussianBlur(2.2)))
    img.alpha_composite(arc)


def save(img, path):
    img.convert("RGB").save(path)
    print("wrote", path, img.size)


if __name__ == "__main__":
    out = sys.argv[sys.argv.index("--out") + 1] if "--out" in sys.argv else os.path.join(HERE, "build")
    os.makedirs(out, exist_ok=True)
    mock = dict(status="آماده‌ام", big="Screen shot بگیر، من به لحظه تو را فکر می‌کنم.", sub="اسکرین‌شات گرفتن و ذخیره شد.",
                temp="۵°", wlabel="صاف - تهران", time="۲۱:۵۶", date="شنبه ۲۸ آذر", title="Day Night 05",
                artist="— ??? @A_29_Dance", alarm="فردا ۷:۰۰", hint="از ولورا بپرسید...")
    save(main_screen(mock), os.path.join(out, "main_screen.png"))


# ─────────────────────────── chat screen
def nine(name, w, h, scale, cap_l=None, cap_r=None):
    """9-slice the glass pill: corners keep their shape, middle column stretches."""
    src = layer(name)
    k = scale
    src = src.resize((round(src.size[0] * k), round(src.size[1] * k)), Image.LANCZOS)
    sw, sh = src.size
    cw = (sw - 1) // 2
    w = max(w, 2 * cw + 2); h = max(h, sh)
    out = Image.new("RGBA", (int(w), int(h)))
    # vertical: if taller than the pill, stretch the middle rows of each part
    def vfit(part):
        if part.size[1] == h: return part
        ph = part.size[1]; c = ph // 2
        top = part.crop((0, 0, part.size[0], c)); bot = part.crop((0, ph - c, part.size[0], ph))
        mid = part.crop((0, c - 1, part.size[0], c)).resize((part.size[0], int(h) - 2 * c))
        o = Image.new("RGBA", (part.size[0], int(h))); o.paste(top, (0, 0)); o.paste(mid, (0, c)); o.paste(bot, (0, c + mid.size[1])); return o
    left = vfit(src.crop((0, 0, cw, sh))); right = vfit(src.crop((sw - cw, 0, sw, sh)))
    midc = vfit(src.crop((cw, 0, cw + 1, sh))).resize((int(w) - 2 * cw, int(h)))
    out.paste(left, (0, 0)); out.paste(midc, (cw, 0)); out.paste(right, (int(w) - cw, 0))
    return out


def person_glyph(size, col=(236, 190, 96)):
    im = Image.new("RGBA", (size, size)); d = ImageDraw.Draw(im)
    r = size * .2; cx = size / 2
    d.ellipse([cx - r, size * .16, cx + r, size * .16 + 2 * r], fill=col + (255,))
    d.chord([cx - size * .36, size * .58, cx + size * .36, size * 1.15], 180, 360, fill=col + (255,))
    return im


def icon_copy(size, col=(240, 196, 92)):
    im = Image.new("RGBA", (size, size)); d = ImageDraw.Draw(im); w = max(2, size // 11)
    d.rounded_rectangle([size * .32, size * .12, size * .9, size * .7], radius=size * .1, outline=col + (255,), width=w)
    d.rounded_rectangle([size * .1, size * .32, size * .68, size * .9], radius=size * .1, outline=col + (255,), width=w)
    return im


def icon_volume(size, col=(240, 196, 92)):
    im = Image.new("RGBA", (size, size)); d = ImageDraw.Draw(im); w = max(2, size // 11)
    d.polygon([(size * .1, size * .38), (size * .28, size * .38), (size * .5, size * .18), (size * .5, size * .82), (size * .28, size * .62), (size * .1, size * .62)], outline=col + (255,), width=w)
    d.arc([size * .45, size * .28, size * .75, size * .72], -50, 50, fill=col + (255,), width=w)
    d.arc([size * .45, size * .12, size * .95, size * .88], -50, 50, fill=col + (255,), width=w)
    return im


def icon_send(size, col=(240, 196, 92)):
    im = Image.new("RGBA", (size, size)); d = ImageDraw.Draw(im); w = max(3, size // 10)
    pts = [(size * .12, size * .15), (size * .9, size * .5), (size * .12, size * .85), (size * .26, size * .5)]
    d.line(pts + [pts[0]], fill=col + (255,), width=w, joint="curve")
    d.line([(size * .26, size * .5), (size * .58, size * .5)], fill=col + (255,), width=w)
    return im


def icon_menu(size, col=(240, 196, 92)):
    im = Image.new("RGBA", (size, size)); d = ImageDraw.Draw(im); w = max(3, size // 9)
    for y in (.25, .5, .75):
        d.line([(size * .1, size * y), (size * .9, size * y)], fill=col + (255,), width=w)
    return im


def gear_from_button():
    """the gold gear of the main screen's settings button, without its ring"""
    b = layer("vl_btn_settings")
    w, h = b.size
    m = Image.new("L", b.size, 0); ImageDraw.Draw(m).ellipse([w * .27, h * .27, w * .73, h * .73], fill=255)
    a = np.array(b); a[..., 3] = (a[..., 3].astype(np.float32) * np.array(m) / 255).astype(np.uint8)
    return Image.fromarray(a).crop((int(w * .25), int(h * .25), int(w * .75), int(h * .75)))


def soft_glow(img, im, pos, radius, alpha=.6):
    g = Image.new("RGBA", img.size); g.alpha_composite(im, pos)
    g = g.filter(ImageFilter.GaussianBlur(radius))
    a = np.array(g); a[..., 3] = (a[..., 3] * alpha).astype(np.uint8)
    img.alpha_composite(Image.fromarray(a))


def chat_screen(msgs, height=2160, variant="A", emblem="A", bg=None, bubble_alpha=218, top_inset=0, bottom_inset=0):
    """emblem: 'A' mockup cut, 'B' branding/velora-logo.png cut (user's choice, Dec 19).
    bg: None = default gold profile art, or an RGBA image already sized to the screen (personalisation).
    bubble_alpha: glass body opacity 0..255 (personalisation slider).
    top_inset/bottom_inset: status/nav bar px; the list is bottom-anchored between header and composer, older
    messages scroll away under a fade below the header (the composer is always visible)."""
    Wd = 1080
    img = Image.new("RGBA", (Wd, height), (3, 3, 3, 255))
    # background art: luminous line-art profile, right-upper, as in the mockup
    T = max(0, top_inset - SPEC["chat"].get("header_pull_up", 0)) if top_inset else 0
    if bg is None:
        bg = Image.open(os.path.join(D, "vl_chat_art.webp")).convert("RGBA")
        k = Wd / bg.size[0]
        bg = bg.resize((Wd, round(bg.size[1] * k)), Image.LANCZOS)
        img.alpha_composite(bg, (0, T))
    else:
        img.alpha_composite(bg, (0, 0))
    cs = SPEC["chat"]
    header = Image.new("RGBA", img.size)
    # header
    if emblem == "B":
        em = layer("vl_emblem_brand"); kk = cs["emblem_d"] * cs.get("emblem_b_over_a", 1.03) / em.size[0]
    else:
        em = layer("vl_emblem"); kk = cs["emblem_d"] / 146
    em = em.resize((round(em.size[0] * kk), round(em.size[1] * kk)), Image.LANCZOS)
    header.alpha_composite(em, (round(Wd / 2 - em.size[0] / 2), round(T + cs["emblem_cy"] - em.size[1] / 2)))
    wm = layer("vl_wordmark"); kk = cs["wordmark_w"] / wm.size[0]
    wm = wm.resize((round(wm.size[0] * kk), round(wm.size[1] * kk)), Image.LANCZOS)
    header.alpha_composite(wm, (round(Wd / 2 - wm.size[0] / 2), round(T + cs["wordmark_cy"] - wm.size[1] / 2)))
    mi = icon_menu(cs["icon"]); soft_glow(header, mi, (cs["menu_x"], T + cs["icon_y"]), 6); header.alpha_composite(mi, (cs["menu_x"], T + cs["icon_y"]))
    ge = gear_from_button(); ge = ge.resize((cs["icon"] + 6, cs["icon"] + 6), Image.LANCZOS)
    header.alpha_composite(ge, (Wd - cs["menu_x"] - ge.size[0], T + cs["icon_y"] - 3))
    # messages are drawn on their own tall layer, then bottom-anchored and clipped
    screen_img = img
    img = Image.new("RGBA", (Wd, 6000))
    y = cs["list_top"]
    f = font(cs.get("weight", "medium"), cs["font"])
    av = cs["avatar"]
    for role, t in msgs:
        is_user = role == "user"
        maxw = cs["maxw"]
        words = t.split(" "); lines = []; cur = ""
        for w_ in words:
            cand = (cur + " " + w_).strip()
            b = ink(cand, f, "rtl")
            if b[2] - b[0] > maxw and cur: lines.append(cur); cur = w_
            else: cur = cand
        lines.append(cur)
        lh = cs["lineh"]
        tw = max(ink(l, f, "rtl")[2] - ink(l, f, "rtl")[0] for l in lines)
        tools_h = 0 if is_user else cs["tools_h"]
        bh = cs["pad_v"] * 2 + lh * len(lines) + tools_h
        bw = tw + cs["pad_h"] * 2
        if not is_user: bw = max(bw, cs["tools_w"])
        pill = nine("vl_pill", bw + 2 * cs["pill_glow"], bh + 2 * cs["pill_glow_y"], cs["pill_scale"])
        if is_user:
            ax = cs["side"]; bx = ax + av + cs["gap"]
        else:
            ax = Wd - cs["side"] - av; bx = ax - cs["gap"] - bw
        body = Image.new("RGBA", img.size)
        ImageDraw.Draw(body).rounded_rectangle([bx + 3, y + 3, bx + bw - 3, y + bh - 3], radius=min(bh / 2, cs["radius"]), fill=(26, 21, 15, bubble_alpha))
        # glass sheen on the upper half
        sheen = Image.new("RGBA", img.size)
        ImageDraw.Draw(sheen).rounded_rectangle([bx + 6, y + 5, bx + bw - 6, y + bh * .5], radius=min(bh / 2, cs["radius"]) - 4, fill=(255, 236, 190, 16))
        img.alpha_composite(body); img.alpha_composite(sheen.filter(ImageFilter.GaussianBlur(6)))
        img.alpha_composite(pill, (round(bx - cs["pill_glow"]), round(y - cs["pill_glow_y"])))
        # avatar: hollow gold ring + person / emblem
        acy = y + (min(bh, cs["row_min"]) / 2 if is_user else cs["row_min"] / 2)
        r = layer("vl_ring"); kk = av / 134 / S
        r = r.resize((round(r.size[0] * kk), round(r.size[1] * kk)), Image.LANCZOS)
        img.alpha_composite(r, (round(ax + av / 2 - (759 - 683) * S * kk), round(acy - (1300 - 1222) * S * kk)))
        if is_user:
            pg = person_glyph(int(av * .58)); img.alpha_composite(pg, (round(ax + av / 2 - pg.size[0] / 2), round(acy - pg.size[1] / 2)))
        else:
            e = layer("vl_emblem"); kk2 = av * .78 / 146
            e = e.resize((round(e.size[0] * kk2), round(e.size[1] * kk2)), Image.LANCZOS)
            img.alpha_composite(e, (round(ax + av / 2 - e.size[0] / 2), round(acy - e.size[1] / 2)))
        for i, ln in enumerate(lines):
            text(img, ln, dict(weight=cs.get("weight", "medium"), size=cs["font"] / S, color=(244, 240, 232), anchor="right",
                               x=(bx + bw - cs["pad_h"]) / S, cy=(y + cs["pad_v"] + lh * (i + .5)) / S))
        if not is_user:
            ty = y + cs["pad_v"] + lh * len(lines) + 8
            ic = cs["tool_icon"]
            img.alpha_composite(icon_copy(ic), (round(bx + cs["pad_h"]), round(ty)))
            d = ImageDraw.Draw(img); sx = bx + cs["pad_h"] + ic + 22
            d.line([(sx, ty + 6), (sx, ty + ic - 6)], fill=(120, 96, 50, 255), width=2)
            img.alpha_composite(icon_volume(ic), (round(sx + 22), round(ty)))
        y += max(bh, cs["row_min"]) + cs["row_gap"]
    list_end = y - cs["row_gap"]
    msgs_layer = img; img = screen_img
    # composer: the main screen's glass capsule, hollow mic ring, live wave, hint, send
    cap = layer("vl_capsule")
    kk = cs["cap_w"] / (816 * S)
    cap = cap.resize((round(cap.size[0] * kk), round(cap.size[1] * kk)), Image.LANCZOS)
    cx0 = Wd / 2 - cap.size[0] / 2
    cy0 = height - bottom_inset - cs["cap_bottom"] - cap.size[1]
    # place the list: bottom-anchored above the composer, clipped under the header with a fade
    list_bot = cy0 - cs.get("list_gap_above_composer", 24)
    list_top = T + cs["list_top"]
    shift = list_bot - list_end  # always bottom-anchored (newest message just above the composer)
    lay = Image.new("RGBA", img.size)
    lay.alpha_composite(msgs_layer.crop((0, max(0, -shift), Wd, max(0, -shift) + height - max(0, shift))), (0, max(0, shift)))
    a = np.array(lay); fade = np.ones(height, np.float32)
    clip_top = list_top - cs.get("list_fade", 40)
    fade[:max(0, clip_top)] = 0
    fade[max(0, clip_top):list_top] = np.linspace(0, 1, list_top - max(0, clip_top))
    fade[list_bot:] = 0
    a[..., 3] = (a[..., 3] * fade[:, None]).astype(np.uint8)
    img.alpha_composite(Image.fromarray(a))
    img.alpha_composite(header)
    body = Image.new("RGBA", img.size)
    ih = 154 * S * kk
    ImageDraw.Draw(body).rounded_rectangle([cx0 + 20 * S * kk, cy0 + 16 * S * kk, cx0 + cap.size[0] - 20 * S * kk, cy0 + 16 * S * kk + ih], radius=ih / 2, fill=(8, 7, 6, 225))
    img.alpha_composite(body)
    img.alpha_composite(cap, (round(cx0), round(cy0)))
    ccy = cy0 + (1533 - 1440) * S * kk
    mcx = cx0 + (123 - 24) * S * kk
    ring(img, mcx / S, ccy / S, cs["mic_d"] / S)
    gold_glyph(img, "vl_glyph_mic", mcx / S, ccy / S, cs["mic_d"] * .87 / S)
    wave_bars(img, ((mcx + cs["mic_d"] / 2 + 30) / S, (ccy - 50) / S, (mcx + cs["mic_d"] / 2 + 210) / S, (ccy + 50) / S),
              [.12, .3, .5, .7, .4, .85, 1.0, .65, .9, .5, .35, .2, .1], bar=4.6, gap=11)
    sd = icon_send(cs["send"]); sx = cx0 + cap.size[0] - (24 + 80) * S * kk - sd.size[0] / 2 + 10
    soft_glow(img, sd, (round(sx), round(ccy - sd.size[1] / 2)), 6)
    img.alpha_composite(sd, (round(sx), round(ccy - sd.size[1] / 2)))
    text(img, "از ولورا بپرسید...", dict(weight="medium", size=cs["font"] / S, color=(150, 146, 140), anchor="right", x=(sx - 30) / S, cy=ccy / S))
    return img


CHAT_MSGS = [("user", "چقدر دهه؟"), ("user", "سرچ کار کنین."), ("user", "صدا ضبط کن مکالمم تو گوگل‌رستو، ببینین، شو داخلش."),
             ("user", "برام آهنگ بذار."), ("bot", "پخش «Day Night 05 – ??? @A_z9_Danc»"), ("user", "بگیر"),
             ("bot", "آهنگ «Day Night» داره پخش می‌شه."), ("user", "اهنگ، بگیر، من یه لحظه تو را فکر می‌کنم."),
             ("bot", "اسکرین‌شات گرفتم و ذخیره شد.")]

if __name__ == "__main__":
    save(chat_screen(CHAT_MSGS), os.path.join(out, "chat_screen.png"))
