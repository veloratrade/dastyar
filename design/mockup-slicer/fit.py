#!/usr/bin/env python3
"""Velora 2.29.2 — fit-to-one-screen previews (no scrolling), inside a phone frame with a real
status bar and navigation bar. Reads fit.json (the layout numbers the Compose layout will use) and the
same vl_* assets / Vazirmatn fonts as compose.py.

The fit model (identical in the app):
  u      = screenWidthPx / 887                      (one mockup pixel)
  avail  = screenH - statusBar - navBar             (edge-to-edge, insets from WindowInsets)
  need(s)= (sum(band heights) + sum(min gaps)) * u * s + padTop + padBottom
  s      = clamp(largest s with need(s) <= avail, sMin, sMax)       (sMax = 1.0: user, Dec 19 2026 — mockup size on tall phones, shrink only when needed)
  every element of a band is scaled by s about the screen's vertical centre line;
  header band is pinned under the status bar, input band is pinned above the nav bar,
  the slack (avail - need) is shared by the gaps by their weights.
  Background bands (header arc, ambient, bottom swoosh) are stretched to the full width and mapped
  vertically with the band they belong to.

usage: fit.py [--out DIR]
"""
import os, sys, json, math
import numpy as np, cv2
from PIL import Image, ImageDraw, ImageFilter, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import compose as C  # noqa: E402

FIT = json.load(open(os.path.join(HERE, "fit.json")))
D = C.D
S = C.S  # 1080/887 — the composite render is done in 1080-px space and then mapped


# ─────────────────────────── helpers
def blank(w=1080, h=2160):
    return Image.new("RGBA", (w, h), (0, 0, 0, 0))


def emblem_B(diam_px):
    """header emblem variant B (branding/velora-logo.png cut-out). diam_px = rendered width."""
    em = C.layer("vl_emblem_brand")
    k = diam_px / em.size[0]
    return em.resize((max(1, round(em.size[0] * k)), max(1, round(em.size[1] * k))), Image.LANCZOS)


def clean_backdrop():
    """backdrop with the baked VELORA wordmark and the ghost emblem removed (both are drawn live)."""
    bd = cv2.imread(os.path.join(D, "vl_backdrop.webp"))
    H = FIT["main"]["header"]
    mask = np.zeros(bd.shape[:2], np.uint8)
    x, y, w, h = H["wordmark_px"]  # wordmark position in the 1080-px backdrop
    wm = cv2.imread(os.path.join(D, "vl_wordmark.png"), cv2.IMREAD_UNCHANGED)
    a = (wm[..., 3] > 18).astype(np.uint8) * 255
    mask[y:y + h, x:x + w] = cv2.dilate(a, np.ones((7, 7), np.uint8))
    bd = cv2.inpaint(bd, mask, 9, cv2.INPAINT_TELEA)
    # ghost emblem + the dark box it left: refill x 432..652, y 0..224 by interpolating the two sides row by
    # row (rule-line rows borrow the row above so the rules keep stopping at the emblem), feathered.
    x0, x1, y1 = 428, 656, 226
    f = bd.astype(np.float32)
    L = f[:y1, x0 - 6:x0].mean(1); R = f[:y1, x1:x1 + 6].mean(1)
    lum = L.mean(1) + R.mean(1)
    for yy in range(y1):
        if lum[yy] > lum[max(0, yy - 14):yy + 1].min() + 40:  # bright rule rows
            L[yy] = L[yy - 1]; R[yy] = R[yy - 1]; lum[yy] = lum[yy - 1]
    t = np.linspace(0, 1, x1 - x0)[None, :, None]
    fill = L[:, None, :] * (1 - t) + R[:, None, :] * t
    fill = cv2.GaussianBlur(fill, (0, 0), 6)
    m = np.zeros(bd.shape[:2], np.float32); m[:y1, x0:x1] = 1
    m = cv2.GaussianBlur(m, (0, 0), 5)[:y1, x0:x1, None]
    f[:y1, x0:x1] = f[:y1, x0:x1] * (1 - m) + fill * m
    bd = f.clip(0, 255).astype(np.uint8)
    return Image.fromarray(cv2.cvtColor(bd, cv2.COLOR_BGR2RGB)).convert("RGBA")


# ─────────────────────────── main screen content (transparent, 1080-px mockup space)
def main_content(data, min_mock=0.0):
    """min_mock: smallest text size in mockup px (from fit.json min_text_sp at this screen's density and s)."""
    sp = json.loads(json.dumps(C.SPEC["main"]))
    for k, t in sp["text"].items():
        t["size"] = max(t["size"], min_mock)
    H = FIT["main"]["header"]
    img = blank()
    for nm in ("vl_btn_settings", "vl_btn_chat"):
        C.put(img, nm, sp["rects"][nm])
    if not data.get("orb_out"):
        em = emblem_B(H["emblem_w"] * S)
        img.alpha_composite(em, (round(H["emblem_cx"] * S - em.size[0] / 2), round(H["emblem_cy"] * S - em.size[1] / 2)))
    # VELORA wordmark (was baked in the backdrop) + «ولورا» top-right, no logo
    wm = C.layer("vl_wordmark")
    x, y, w, h = H["wordmark_px"]
    img.alpha_composite(wm, (x, y))
    C.text(img, "ولورا", H["title"])
    # status
    dc = sp["status_dot"]
    glow = blank()
    ImageDraw.Draw(glow).ellipse([(dc["cx"] - dc["r"] - 4) * S, (dc["cy"] - dc["r"] - 4) * S, (dc["cx"] + dc["r"] + 4) * S, (dc["cy"] + dc["r"] + 4) * S], fill=tuple(dc["color"]) + (120,))
    img.alpha_composite(glow.filter(ImageFilter.GaussianBlur(5 * S)))
    ImageDraw.Draw(img).ellipse([(dc["cx"] - dc["r"]) * S, (dc["cy"] - dc["r"]) * S, (dc["cx"] + dc["r"]) * S, (dc["cy"] + dc["r"]) * S], fill=tuple(dc["color"]) + (255,))
    C.text(img, data["status"], sp["text"]["status"])
    C.multiline(img, data["big"], sp["text"]["big"])
    C.put(img, "vl_rule_l", sp["rects"]["vl_rule_l"]); C.put(img, "vl_rule_r", sp["rects"]["vl_rule_r"])
    C.text(img, data["sub"], sp["text"]["sub"])
    for nm in ("vl_card_weather", "vl_card_clock", "vl_card_music", "vl_card_alarm"):
        C.put(img, nm, sp["rects"][nm])
    C.put(img, "vl_wx_moon", sp["rects"]["vl_wx_moon"])
    C.put(img, "vl_play_disc", sp["rects"]["vl_play_disc"])
    for k in ("temp", "wlabel", "time", "date", "title", "artist", "alarm"):
        C.text(img, data[k], sp["text"][k])
    for nm in ("vl_sc_msg", "vl_sc_alarm", "vl_sc_music", "vl_sc_call"):
        C.put(img, nm, sp["rects"][nm]); C.put(img, nm + "_label", sp["rects"][nm + "_label"])
    # input capsule: glass body + gold rim (vl_capsule, same as chat), hollow ring mic, wave, hint
    cap = C.layer("vl_capsule")
    cx0, cy0 = 24 * S, 1440 * S
    body = blank()
    ih = 154 * S
    ImageDraw.Draw(body).rounded_rectangle([cx0 + 20 * S, cy0 + 16 * S, cx0 + cap.size[0] - 20 * S, cy0 + 16 * S + ih], radius=ih / 2, fill=(8, 7, 6, 225))
    img.alpha_composite(body)
    img.alpha_composite(cap, (round(cx0), round(cy0)))
    m = sp["mic"]
    C.ring(img, m["cx"], m["cy"], m["d"])
    C.gold_glyph(img, "vl_glyph_mic", m["cx"], m["cy"], m["glyph"])
    C.wave_bars(img, sp["wave"]["rect"], data.get("wave", sp["wave"]["heights"]), bar=sp["wave"]["bar"], gap=sp["wave"]["gap"])
    C.text(img, data["hint"], sp["text"]["hint"])
    return img


# ─────────────────────────── the fit solver (same maths as the app)
def solve(screen):
    F = FIT["main"]
    W, Hs = screen["w"], screen["h"]
    d = screen["density"]
    top = round(screen["status_dp"] * d); bot = round(screen["nav_dp"] * d)
    avail = Hs - top - bot
    u = W / 887.0
    bands = F["bands"]
    band_h = sum(b[2] - b[1] for b in bands)
    gaps = F["gaps"]
    gmin = sum(g["min"] for g in gaps)
    pad = (F["pad_top_dp"] + F["pad_bottom_dp"]) * d
    s_fit = (avail - pad) / ((band_h + gmin) * u)
    s = max(F["s_min"], min(F["s_max"], s_fit))
    used = (band_h + gmin) * u * s + pad
    slack = max(0.0, avail - used)
    wsum = sum(g["w"] for g in gaps)
    # place bands
    y = top + F["pad_top_dp"] * d
    place = []
    for i, b in enumerate(bands):
        place.append((b[0], b[1], b[2], y))
        y += (b[2] - b[1]) * u * s
        if i < len(gaps):
            y += gaps[i]["min"] * u * s + slack * gaps[i]["w"] / wsum
    overflow = y + F["pad_bottom_dp"] * d - (Hs - bot)
    return dict(W=W, H=Hs, top=top, bot=bot, avail=avail, u=u, s=s, s_fit=s_fit, slack=slack, place=place, overflow=overflow, d=d)


def map_band(src, y0, y1, dst_y, sx, sy, W, out, centre=True):
    """crop rows [y0,y1) (mockup px) from a 1080-px render, scale by (sx,sy) [px per mockup px] and paste.
    centre: scaled about the vertical centre line; otherwise stretched to full width."""
    crop = src.crop((0, round(y0 * S), 1080, round(y1 * S)))
    h = max(1, round((y1 - y0) * sy))
    w = max(1, round(1080 / S * sx))
    crop = crop.resize((w, h), Image.LANCZOS)
    out.alpha_composite(crop, (round((W - w) / 2), round(dst_y)))


def render_main(screen, data, listening=False):
    P = solve(screen)
    W, Hs, u, s = P["W"], P["H"], P["u"], P["s"]
    out = Image.new("RGBA", (W, Hs), (3, 3, 3, 255))
    bd = clean_backdrop()
    F = FIT["main"]
    place = {p[0]: p for p in P["place"]}
    # background: header arc band (full width, vertical scale s), ambient middle (blurred, stretched), bottom swoosh
    hb = F["bg"]["header"]  # [y0,y1] mockup rows of the backdrop
    hy = place["header"][3] - place["header"][1] * u * s  # where mockup y=0 lands for the header band
    if hy > 0:
        out.alpha_composite(bd.crop((0, 0, 1080, 12)).resize((W, round(hy) + 2)), (0, 0))
    map_band(bd, hb[0], hb[1], hy + hb[0] * u * s, u, u * s, W, out, centre=False)
    mid = bd.crop((0, round(hb[1] * S), 1080, round(F["bg"]["mid_end"] * S))).filter(ImageFilter.GaussianBlur(28))
    mid_top = hy + hb[1] * u * s
    inp = place["input"]
    sw0 = F["bg"]["swoosh"][0]
    sw_top = inp[3] + (sw0 - inp[1]) * u * s
    out.alpha_composite(mid.resize((W, max(1, round(sw_top - mid_top) + 40))), (0, round(mid_top) - 20))
    # re-lay the header band on top of the ambient edge (soft seam)
    hdr = blank(W, Hs); map_band(bd, hb[0], hb[1], hy + hb[0] * u * s, u, u * s, W, hdr, centre=False)
    a = np.array(hdr); fade = np.ones(Hs, np.float32)
    e = int(hy + hb[1] * u * s); fade[max(0, e - 40):e] = np.linspace(1, 0, min(40, e)); fade[e:] = 0
    a[..., 3] = (a[..., 3] * fade[:, None]).astype(np.uint8); out.alpha_composite(Image.fromarray(a))
    sw = bd.crop((0, round(sw0 * S), 1080, 2160))
    sw_h = max(round((1774 - sw0) * u * s), Hs - round(sw_top))
    swl = sw.resize((W, sw_h), Image.LANCZOS)
    a = np.array(swl); fade = np.linspace(0, 1, 50)
    a[:50, :, 3] = (a[:50, :, 3] * fade[:, None]).astype(np.uint8)
    out.alpha_composite(Image.fromarray(a), (0, round(sw_top)))
    # content bands, uniform scale s about the centre line
    min_mock = FIT["main"]["min_text_sp"] * P["d"] / (u * s)
    content = main_content(dict(data, orb_out=listening), min_mock)
    behind = blank(W, Hs)
    for name, y0, y1, dy in P["place"]:
        if listening and name == "status":
            continue  # the status moves under the orb
        tgt = out if (not listening or name == "input") else behind
        layer = blank(W, Hs)
        map_band(content, y0, y1, dy, u * s, u * s, W, layer)
        tgt.alpha_composite(layer)
    if listening:
        O = FIT["orb"]; ib = place["input"]
        # scrim + blur over everything above the input bar (header included), then the content (blurred, dimmed)
        under = out.crop((0, 0, W, round(ib[3])))
        under = under.filter(ImageFilter.GaussianBlur(O["blur_dp"] * P["d"] / 2))
        out.alpha_composite(under, (0, 0))
        b = behind.filter(ImageFilter.GaussianBlur(O["blur_dp"] * P["d"] / 2))
        out.alpha_composite(b)
        sc = Image.new("RGBA", (W, round(ib[3]) - 10), (0, 0, 0, round(255 * O["scrim"])))
        m = np.full((sc.size[1], 1), 255, np.float32); m[-60:] = np.linspace(255, 0, 60)[:, None]
        a = np.array(sc); a[..., 3] = (a[..., 3] * m / 255).astype(np.uint8)
        out.alpha_composite(Image.fromarray(a), (0, 0))
        big_orb(out, P, data)
    return out, P


def big_orb(out, P, data):
    """listening: the header emblem has flown to the centre and grown; breathing halo + sweeping arc."""
    O = FIT["orb"]
    W, d = P["W"], P["d"]
    avail_top = P["top"]
    ib = [p for p in P["place"] if p[0] == "input"][0]
    zone_bot = ib[3]
    diam = min(O["listen_d_frac_w"] * W, O["listen_d_frac_zone"] * (zone_bot - avail_top))
    cx = W / 2
    cy = avail_top + (zone_bot - avail_top) * O["listen_cy_frac"]
    r = diam / 2
    lvl = 0.85
    halo = blank(W, P["H"]); dr = ImageDraw.Draw(halo)
    for i in range(18, 0, -1):
        rr = r * 0.97 + i * r * 0.016 * (0.6 + lvl)
        dr.ellipse([cx - rr, cy - rr, cx + rr, cy + rr], outline=(255, 190, 70, int(6 + 7 * (18 - i) * lvl)), width=max(4, int(r * .03)))
    out.alpha_composite(halo.filter(ImageFilter.GaussianBlur(r * 0.07)))
    # dark glass disc behind the emblem so it reads on the dimmed content
    g = blank(W, P["H"]); ImageDraw.Draw(g).ellipse([cx - r * .95, cy - r * .95, cx + r * .95, cy + r * .95], fill=(6, 5, 4, 235))
    out.alpha_composite(g.filter(ImageFilter.GaussianBlur(r * .04)))
    em = emblem_B(diam * O["emblem_over_ring"])
    out.alpha_composite(em, (round(cx - em.size[0] / 2), round(cy - em.size[1] / 2)))
    # sweeping bright arc on the rim (comet tail)
    arc = blank(W, P["H"]); da = ImageDraw.Draw(arc)
    rr = r * O["arc_r_frac"]
    for k in range(22):
        a0 = -120 + k * 5
        da.arc([cx - rr, cy - rr, cx + rr, cy + rr], a0, a0 + 6, fill=(255, 238, 180, int(20 + 11 * k)), width=max(6, int(r * .045)))
    out.alpha_composite(arc.filter(ImageFilter.GaussianBlur(r * .03)))
    out.alpha_composite(arc)
    # status under the orb: green dot + «گوش می‌دم…»
    f = C.font("bold", O["status_size_mock"] * P["u"] * P["s"])
    t = data["status"]
    b = C.ink(t, f, "rtl"); tw = b[2] - b[0]
    ty = cy + r + O["status_gap_mock"] * P["u"] * P["s"]
    dot = O["status_dot_mock"] * P["u"] * P["s"]
    gap = dot * 1.6
    x_text = cx - (tw + gap + dot * 2) / 2
    lay = blank(W, P["H"]); dl = ImageDraw.Draw(lay)
    dl.text((x_text - b[0], ty - (b[1] + b[3]) / 2), t, font=f, fill=(46, 227, 76, 255), direction="rtl", language="fa")
    dcx = x_text + tw + gap + dot
    gl = blank(W, P["H"]); ImageDraw.Draw(gl).ellipse([dcx - dot * 1.7, ty - dot * 1.7, dcx + dot * 1.7, ty + dot * 1.7], fill=(54, 207, 77, 120))
    out.alpha_composite(gl.filter(ImageFilter.GaussianBlur(dot)))
    dl.ellipse([dcx - dot, ty - dot, dcx + dot, ty + dot], fill=(54, 207, 77, 255))
    out.alpha_composite(lay)
    # live partial transcript (dim cream) under the status
    if data.get("partial"):
        f2 = C.font("medium", O["partial_size_mock"] * P["u"] * P["s"])
        b2 = C.ink(data["partial"], f2, "rtl")
        l2 = blank(W, P["H"])
        ImageDraw.Draw(l2).text((cx - (b2[2] - b2[0]) / 2 - b2[0], ty + dot * 5 - (b2[1] + b2[3]) / 2), data["partial"], font=f2, fill=(230, 222, 200, 220), direction="rtl", language="fa")
        out.alpha_composite(l2)
    return dict(cx=cx, cy=cy, d=diam)


# ─────────────────────────── phone frame: status bar + 3-button nav bar (worst case) + bezel + caption
def status_bar(img, P, clock="۲۱:۵۶"):
    W, top, d = P["W"], P["top"], P["d"]
    sb = Image.new("RGBA", (W, top), (0, 0, 0, 70))
    img.alpha_composite(sb, (0, 0))
    dr = ImageDraw.Draw(img)
    f = C.font("medium", 14 * d)
    b = C.ink(clock, f, "rtl")
    dr.text((16 * d - b[0], top / 2 - (b[1] + b[3]) / 2), clock, font=f, fill=(255, 255, 255, 255), direction="rtl", language="fa")
    # camera cut-out
    dr.ellipse([W / 2 - 5 * d, top / 2 - 5 * d, W / 2 + 5 * d, top / 2 + 5 * d], fill=(0, 0, 0, 255), outline=(30, 30, 30, 255))
    # battery, wifi, signal (right side)
    x = W - 16 * d; cy = top / 2
    bw, bh = 22 * d, 11 * d
    dr.rounded_rectangle([x - bw, cy - bh / 2, x, cy + bh / 2], radius=3 * d, outline=(255, 255, 255, 255), width=max(2, int(1.2 * d)))
    dr.rounded_rectangle([x - bw + 2.5 * d, cy - bh / 2 + 2.5 * d, x - bw + 2.5 * d + (bw - 5 * d) * .78, cy + bh / 2 - 2.5 * d], radius=1.5 * d, fill=(255, 255, 255, 255))
    x -= bw + 8 * d
    for i in range(4):
        hh = (4 + 3 * i) * d
        dr.rectangle([x - (4 - i) * 4.5 * d, cy + 6 * d - hh, x - (4 - i) * 4.5 * d + 3 * d, cy + 6 * d], fill=(255, 255, 255, 255))
    x -= 26 * d
    for k, rr in enumerate((9, 6, 3)):
        dr.pieslice([x - rr * d, cy + 5 * d - rr * d, x + rr * d, cy + 5 * d + rr * d], 225, 315, fill=(255, 255, 255, 255) if k == 2 else None, outline=(255, 255, 255, 255), width=max(2, int(1.6 * d)))


def nav_bar(img, P):
    W, Hs, bot, d = P["W"], P["H"], P["bot"], P["d"]
    nb = Image.new("RGBA", (W, bot), (0, 0, 0, 200))
    img.alpha_composite(nb, (0, Hs - bot))
    dr = ImageDraw.Draw(img); cy = Hs - bot / 2; c = (225, 225, 225, 255); lw = max(2, int(1.8 * d))
    # back, home, recents
    for i, kind in enumerate(("back", "home", "rec")):
        cx = W * (0.25 + 0.25 * i)
        if kind == "back":
            dr.polygon([(cx - 8 * d, cy), (cx + 6 * d, cy - 8 * d), (cx + 6 * d, cy + 8 * d)], outline=c, width=lw)
        elif kind == "home":
            dr.ellipse([cx - 8 * d, cy - 8 * d, cx + 8 * d, cy + 8 * d], outline=c, width=lw)
        else:
            dr.rounded_rectangle([cx - 7 * d, cy - 7 * d, cx + 7 * d, cy + 7 * d], radius=2 * d, outline=c, width=lw)


def phone_frame(screen_img, caption, P):
    W, Hs = screen_img.size
    bez = 46; rad = 120
    out = Image.new("RGBA", (W + 2 * bez + 80, Hs + 2 * bez + 210), (236, 233, 226, 255))
    ox, oy = 40, 40
    body = Image.new("RGBA", out.size, (0, 0, 0, 0))
    ImageDraw.Draw(body).rounded_rectangle([ox, oy, ox + W + 2 * bez, oy + Hs + 2 * bez], radius=rad + bez, fill=(22, 22, 24, 255))
    sh = body.filter(ImageFilter.GaussianBlur(18)); a = np.array(sh); a[..., 3] = (a[..., 3] * .45).astype(np.uint8)
    out.alpha_composite(Image.fromarray(a), (0, 14)); out.alpha_composite(body)
    m = Image.new("L", (W, Hs), 0); ImageDraw.Draw(m).rounded_rectangle([0, 0, W - 1, Hs - 1], radius=rad, fill=255)
    scr = screen_img.copy(); scr.putalpha(m)
    out.alpha_composite(scr, (ox + bez, oy + bez))
    dr = ImageDraw.Draw(out)
    f = ImageFont.truetype(C.FONT["medium"], 27, layout_engine=ImageFont.Layout.RAQM)
    y = oy + Hs + 2 * bez + 30
    for ln in caption:
        dr.text((ox + 10, y), ln, font=f, fill=(40, 36, 30, 255)); y += 40
    return out


SCREENS = {
    "2400": dict(w=1080, h=2400, density=2.625, status_dp=24, nav_dp=48, name="1080×2400 (20:9) · 420 dpi · 411×914 dp"),
    "2160": dict(w=1080, h=2160, density=3.0, status_dp=24, nav_dp=48, name="1080×2160 (18:9) · 480 dpi · 360×720 dp"),
    "1920": dict(w=1080, h=1920, density=3.0, status_dp=24, nav_dp=48, name="1080×1920 (16:9) · 480 dpi · 360×640 dp"),
}

DATA = dict(status="آماده‌ام", big="هوای فردا تهران چطوره؟", sub="فردا آفتابی، حداکثر ۹ درجه.",
            temp="۵°", wlabel="صاف - تهران", time="۲۱:۵۶", date="شنبه ۲۸ آذر", title="Day Night 05",
            artist="— ??? @A_29_Dance", alarm="فردا ۷:۰۰", hint="از ولورا بپرسید...")


def caption(P, scr, extra=""):
    ok = "fits, no scrolling" if P["overflow"] <= 0.5 else f"OVERFLOW {P['overflow']:.0f}px"
    return [f"{scr['name']} · status bar {scr['status_dp']} dp + 3-button nav {scr['nav_dp']} dp (worst case)",
            f"content scale s = {P['s']:.3f} of mockup · free space shared by gaps {P['slack']:.0f}px · {ok}" + extra]


if __name__ == "__main__":
    out = sys.argv[sys.argv.index("--out") + 1] if "--out" in sys.argv else os.path.join(HERE, "build", "fit")
    os.makedirs(out, exist_ok=True)
    report = {}
    for key in ("2400", "2160", "1920"):
        scr = SCREENS[key]
        img, P = render_main(scr, DATA)
        status_bar(img, P); nav_bar(img, P)
        phone_frame(img, caption(P, scr), P).convert("RGB").save(os.path.join(out, f"main_fit_{key}.png"))
        report[key] = {k: (round(v, 3) if isinstance(v, float) else v) for k, v in P.items() if k != "place"}
        report[key]["bands"] = [(n, round(y)) for n, a, b, y in P["place"]]
        print(key, report[key])
    scr = SCREENS["2400"]
    L = dict(DATA, status="گوش می‌دم…", partial="یه آهنگ آروم بذار…",
             wave=[.2, .45, .7, .9, .55, 1.0, .8, .95, .6, .75, .5, .62, .4, .3, .2, .12])
    img, P = render_main(scr, L, listening=True)
    status_bar(img, P); nav_bar(img, P)
    phone_frame(img, caption(P, scr, " · listening: emblem flown to centre"), P).convert("RGB").save(os.path.join(out, "main_fit_listening.png"))
    json.dump(report, open(os.path.join(out, "fit_report.json"), "w"), ensure_ascii=False, indent=1)


# ─────────────────────────── chat screen fit
def render_chat(screen, emblem="B", **kw):
    W, Hs, d = screen["w"], screen["h"], screen["density"]
    top = round(screen["status_dp"] * d); bot = round(screen["nav_dp"] * d)
    img = C.chat_screen(kw.pop("msgs", C.CHAT_MSGS), height=Hs, emblem=emblem, top_inset=top, bottom_inset=bot, **kw)
    P = dict(W=W, H=Hs, top=top, bot=bot, d=d, s=1.0, slack=0, overflow=0, avail=Hs - top - bot)
    return img, P


def chat_main(out):
    for key in ("2400", "2160"):
        scr = SCREENS[key]
        img, P = render_chat(scr)
        status_bar(img, P); nav_bar(img, P)
        cap = [f"{scr['name']} · status bar {scr['status_dp']} dp + 3-button nav {scr['nav_dp']} dp (worst case)",
               "chat as approved (1.0) · emblem B · composer pinned above nav bar · list bottom-anchored"]
        phone_frame(img, cap, P).convert("RGB").save(os.path.join(out, f"chat_fit_{key}.png"))


if __name__ == "__main__":
    chat_main(out)
