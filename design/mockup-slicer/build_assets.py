#!/usr/bin/env python3
"""Velora 2.29.2 — slice the user's main-screen mockup into app assets (pixel spec).

Source: design/mockup-slicer/main_mockup.png (887x1774, the user's own design).
Every coordinate below is in mockup pixels. Output assets are scaled by S = 1080/887
(the test phone, SM-A266B, is 1080 px wide) and written to app/src/main/res/drawable-nodpi/.

Method
1. Backdrop  = mockup with every foreground element removed (OpenCV Telea inpaint).
2. Each layer = mockup "un-blended" against that backdrop, so  backdrop OVER layer == mockup
   exactly (alpha a = smallest value that explains the pixel; no rectangular tiles, no black box).
3. Live values (time, temperature, track, alarm, texts) are inpainted out of the card art.
"""
import os, sys, json
import numpy as np, cv2

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
OUT = os.path.join(ROOT, "app/src/main/res/drawable-nodpi")
PREV = os.path.join(HERE, "build")
os.makedirs(OUT, exist_ok=True); os.makedirs(PREV, exist_ok=True)
S = 1080 / 887

O = cv2.imread(os.path.join(HERE, "main_mockup.png")).astype(np.float32)
H, W = O.shape[:2]
lum = O.max(axis=2)


def rect_mask(rects, shape=(H, W)):
    m = np.zeros(shape, np.uint8)
    for (x0, y0, x1, y1) in rects:
        m[y0:y1, x0:x1] = 255
    return m


def bright_mask(img, rects, thr, dil=3):
    """pixels inside rects brighter than thr (text, icons), dilated to catch anti-aliasing"""
    m = np.zeros(img.shape[:2], np.uint8)
    L = img.max(axis=2)
    for (x0, y0, x1, y1) in rects:
        sub = (L[y0:y1, x0:x1] > thr).astype(np.uint8) * 255
        m[y0:y1, x0:x1] = np.maximum(m[y0:y1, x0:x1], sub)
    if dil: m = cv2.dilate(m, np.ones((dil * 2 + 1, dil * 2 + 1), np.uint8))
    return m


def inpaint(img, mask, r=9, sigma=4.0):
    """Telea inpaint, then smooth only the filled pixels (no mottled patches where text was)"""
    out = cv2.inpaint(np.clip(img, 0, 255).astype(np.uint8), mask, r, cv2.INPAINT_TELEA).astype(np.float32)
    if sigma:
        bl = cv2.GaussianBlur(out, (0, 0), sigma)
        m = cv2.GaussianBlur(mask.astype(np.float32) / 255, (0, 0), 1.5)[..., None]
        out = out * (1 - m) + bl * m
    return out


# ───────── rects (mockup px)
R = dict(
    settings=(24, 26, 134, 136), chat=(141, 26, 251, 136),
    emblem=(362, 12, 528, 180), topright=(650, 28, 875, 138),
    status=(340, 265, 530, 312), bigtext=(110, 352, 780, 478), subtitle=(228, 525, 655, 568),
    rule_l=(80, 534, 228, 560), rule_r=(655, 534, 850, 560),
    weather=(14, 604, 443, 894), clock=(443, 604, 873, 894),
    music=(14, 898, 443, 1192), alarm=(443, 898, 873, 1192),
    sc_msg=(48, 1222, 200, 1425), sc_alarm=(260, 1222, 412, 1425), sc_music=(471, 1222, 623, 1425), sc_call=(683, 1222, 835, 1425),
    capsule=(36, 1448, 852, 1618),
    mic=(46, 1453, 200, 1610), wave=(208, 1488, 390, 1576), hint=(530, 1502, 815, 1562),
)

# ───────── 1. backdrop: remove all foreground
fg = rect_mask([R[k] for k in ("settings", "chat", "emblem", "topright", "status", "bigtext", "subtitle", "rule_l", "rule_r",
                               "weather", "clock", "music", "alarm", "sc_msg", "sc_alarm", "sc_music", "sc_call",
                               "mic", "wave", "hint")])
# the capsule stays in the backdrop (fixed at the bottom), only its live parts go
B = inpaint(O, fg, 15, 8)
# the holes become plain near-black (what the mockup has between its elements), so nothing
# of a removed element can ever show through when the layout moves (scroll, taller screens)
clamp = fg.copy()
for k in ("mic", "wave", "hint"):  # inside the glass capsule: keep the glass, only the live parts go
    x0, y0, x1, y1 = R[k]; clamp[y0:y1, x0:x1] = 0
soft = cv2.GaussianBlur(clamp.astype(np.float32) / 255, (0, 0), 4)[..., None]
B = B * (1 - soft) + np.minimum(B, np.array([5, 5, 6], np.float32)) * soft
# never brighter than the mockup under a layer: layers then only ADD light (they work on any dark background)
# (not where nothing is put back: the removed top-right logo must leave no trace at all)
fgl = fg.copy(); x0, y0, x1, y1 = R["topright"]; fgl[y0:y1, x0:x1] = 0
B = np.where(fgl[..., None] > 0, np.minimum(B, cv2.GaussianBlur(O, (0, 0), 1.0)), B)

# the mic disc covered the capsule's left end: rebuild it as the mirror of the right end,
# only inside the capsule outline (outside it the inpainted background stays)
cy0, cy1 = 1440, 1626
src = B[cy0:cy1, 846 - 200:846 + 14][:, ::-1].copy()     # right end, mirrored: x 646..860 -> 28..242
dst_x0 = 42 - 14
cap = np.zeros((H, W), np.uint8)
cv2.rectangle(cap, (42 + 77, 1456), (846 - 77, 1610), 255, -1)
cv2.circle(cap, (42 + 77, 1533), 77, 255, -1); cv2.circle(cap, (846 - 77, 1533), 77, 255, -1)
cap = cv2.dilate(cap, np.ones((13, 13), np.uint8))
capf = cv2.GaussianBlur(cap.astype(np.float32) / 255, (0, 0), 3)[cy0:cy1, dst_x0:dst_x0 + src.shape[1], None]
ramp = 60
hor = np.ones((1, src.shape[1], 1), np.float32); hor[0, -ramp:, 0] = np.linspace(1, 0, ramp)
wmap = capf * hor
B[cy0:cy1, dst_x0:dst_x0 + src.shape[1]] = src * wmap + B[cy0:cy1, dst_x0:dst_x0 + src.shape[1]] * (1 - wmap)

# ───────── 2. foreground with live values removed (card art without text)
O2 = O.copy()
live_text = [
    (178, 712, 252, 782),   # temperature
    (262, 812, 412, 852),   # weather label
    (485, 712, 652, 785),   # clock time
    (672, 812, 840, 852),   # date
    (172, 1012, 418, 1112), # track title + artist
    (592, 1026, 765, 1082), # next alarm
]
O2 = inpaint(O2, bright_mask(O2, live_text, 70, 3), 7)
# moon (changes with the weather) and the play disc (button) become their own layers
moon_box = (50, 680, 172, 795)
O2_nomoon = inpaint(O2, bright_mask(O2, [moon_box], 22, 4), 9)
disc_box = (44, 988, 174, 1118)
dm = np.zeros((H, W), np.uint8); cv2.circle(dm, (109, 1052), 61, 255, -1)
O2_clean = inpaint(O2_nomoon, dm, 9, 6)


def unblend(Ov, Bv):
    """layer (rgb, a) with  a*rgb + (1-a)*Bv == Ov"""
    Ov = Ov.astype(np.float32); Bv = Bv.astype(np.float32)
    up = np.where(Ov > Bv, (Ov - Bv) / np.maximum(255 - Bv, 1e-3), 0)
    dn = np.where(Ov < Bv, (Bv - Ov) / np.maximum(Bv, 1e-3), 0)
    a = np.clip(np.maximum(up, dn).max(axis=2), 0, 1)
    a = np.where(a < 1.5 / 255, 0, a)
    C = Bv + (Ov - Bv) / np.maximum(a[..., None], 1e-3)
    C = np.where(a[..., None] > 0, C, 0)
    return np.clip(C, 0, 255), a


def save_layer(name, Ov, Bv, rect, scale=S, feather=6):
    x0, y0, x1, y1 = rect
    C, a = unblend(Ov[y0:y1, x0:x1], Bv[y0:y1, x0:x1])
    # feather the outer border so no straight edge can ever show
    h, w = a.shape
    f = np.ones((h, w), np.float32)
    for i in range(feather):
        k = (i + 1) / (feather + 1)
        f[i, :] = np.minimum(f[i, :], k); f[h - 1 - i, :] = np.minimum(f[h - 1 - i, :], k)
        f[:, i] = np.minimum(f[:, i], k); f[:, w - 1 - i] = np.minimum(f[:, w - 1 - i], k)
    a = a * f
    rgba = np.dstack([C[..., 0], C[..., 1], C[..., 2], a * 255])  # BGRA
    nw, nh = round(w * scale), round(h * scale)
    # premultiplied resize keeps edges clean
    pm = rgba.copy(); pm[..., :3] *= a[..., None]
    pm = cv2.resize(pm, (nw, nh), interpolation=cv2.INTER_LANCZOS4)
    pm = np.clip(pm, 0, 255)
    al = pm[..., 3:4] / 255
    col = np.where(al > 1e-3, pm[..., :3] / np.maximum(al, 1e-3), 0)
    # gentle unsharp to compensate the 1.22x upscale
    sh = cv2.GaussianBlur(col, (0, 0), 1.0); col = np.clip(col * 1.35 - sh * .35, 0, 255)
    out = np.dstack([col, pm[..., 3:4]]).astype(np.uint8)
    path = os.path.join(OUT, name + ".png")
    cv2.imwrite(path, out)
    return dict(name=name, rect=rect, size=[nw, nh])


meta = {"scale": S, "mockup": [W, H], "layers": []}
# backdrop: full screen, opaque
bd = cv2.resize(np.clip(B, 0, 255).astype(np.uint8), (1080, round(H * S)), interpolation=cv2.INTER_LANCZOS4)
cv2.imwrite(os.path.join(OUT, "vl_backdrop.webp"), bd, [cv2.IMWRITE_WEBP_QUALITY, 96])
cv2.imwrite(os.path.join(PREV, "backdrop.png"), bd)

L = meta["layers"]
L.append(save_layer("vl_btn_settings", O, B, R["settings"]))
L.append(save_layer("vl_btn_chat", O, B, R["chat"]))
L.append(save_layer("vl_emblem", O, B, R["emblem"]))
L.append(save_layer("vl_rule_l", O, B, R["rule_l"]))
L.append(save_layer("vl_rule_r", O, B, R["rule_r"]))
for k in ("weather",):
    L.append(save_layer("vl_card_weather", O2_clean, B, R[k]))
for k in ("clock", "music", "alarm"):
    L.append(save_layer("vl_card_" + k, O2_clean, B, R[k]))
L.append(save_layer("vl_wx_moon", O2, O2_nomoon, moon_box))
L.append(save_layer("vl_play_disc", O2_nomoon, O2_clean, disc_box))
for k in ("sc_msg", "sc_alarm", "sc_music", "sc_call"):
    # icon + ring only (label is drawn live with Vazirmatn so it stays crisp)
    x0, y0, x1, y1 = R[k]
    L.append(save_layer("vl_" + k, O, B, (x0, y0, x1, 1370)))
    L.append(save_layer("vl_" + k + "_label", O, B, (x0, 1370, x1, 1425)))

# ───────── hollow ring (no icon) from the call shortcut, for mic / send / stop
x0, y0, x1, y1 = R["sc_call"][0], R["sc_call"][1], R["sc_call"][2], 1370
cx, cy = 759, 1300
ring_src = O.copy()
im = np.zeros((H, W), np.uint8); cv2.circle(im, (cx, cy), 50, 255, -1)
icon = bright_mask(ring_src, [(cx - 50, cy - 50, cx + 50, cy + 50)], 75, 3) & im
ring_src = inpaint(ring_src, icon, 9)
L.append(save_layer("vl_ring", ring_src, B, (x0, y0, x1, y1)))

# ───────── gold glyph from the filled mic disc (black icon on gold) -> gold icon on transparent
mx, my = 123, 1531
disc = O[my - 60:my + 60, mx - 60:mx + 60]
dl = disc.max(axis=2)
circ = np.zeros(dl.shape, np.uint8); cv2.circle(circ, (60, 60), 50, 1, -1)
glyph = np.clip((150 - dl) / 110, 0, 1) * circ
gh, gw = glyph.shape
yy = np.linspace(0, 1, gh)[:, None]
gold_top = np.array([138, 222, 255], np.float32); gold_bot = np.array([30, 140, 205], np.float32)
col = gold_top * (1 - yy[..., None]) + gold_bot * yy[..., None]
col = np.broadcast_to(col, (gh, gw, 3))
g = cv2.resize(np.dstack([col, glyph[..., None] * 255]).astype(np.float32), None, fx=S * 1.4, fy=S * 1.4, interpolation=cv2.INTER_CUBIC)
cv2.imwrite(os.path.join(OUT, "vl_glyph_mic.png"), np.clip(g, 0, 255).astype(np.uint8))

json.dump(meta, open(os.path.join(HERE, "layers.json"), "w"), indent=1)
print("ok", len(L), "layers")

# ───────── chat-screen parts (same glass as the main screen)
DARK = np.full((H, W, 3), 4, np.float32)
cap_rect = (24, 1440, 864, 1628)
L.append(save_layer("vl_capsule", B, np.zeros_like(B), cap_rect, feather=10))
# glass pill for chat bubbles: mirrored right end | 1px middle | right end (9-slice source)
re = B[1440:1628, 846 - 120:864]
pill = np.hstack([re[:, ::-1], B[1440:1628, 640:641], re])
Cp, ap = unblend(pill, np.zeros_like(pill))
# keep only the outline + its glow: drop the uniform haze and anything outside the stadium
ph, pw = ap.shape
st = np.zeros((ph, pw), np.uint8)
cv2.rectangle(st, (14 + 77, 16), (pw - 14 - 77, 16 + 154), 255, -1)
cv2.circle(st, (14 + 77, 16 + 77), 77, 255, -1); cv2.circle(st, (pw - 14 - 77, 16 + 77), 77, 255, -1)
st = cv2.GaussianBlur(cv2.dilate(st, np.ones((19, 19), np.uint8)).astype(np.float32) / 255, (0, 0), 4)
ap = np.clip((ap - 16 / 255) / (1 - 16 / 255), 0, 1) * st
cv2.imwrite(os.path.join(OUT, "vl_pill.png"), np.dstack([Cp, ap[..., None] * 255]).astype(np.uint8))
# VELORA wordmark alone (chat header)
L.append(save_layer("vl_wordmark", O, DARK, (346, 176, 544, 216), feather=4))
# the slice keeps the dark backdrop around the letters as near-opaque black, which shows as a box on photo
# backgrounds: keep only the lit letters + glow (alpha follows brightness)
_wm = os.path.join(OUT, "vl_wordmark.png")
_a = cv2.imread(_wm, cv2.IMREAD_UNCHANGED).astype(np.float32)
_lum = _a[..., :3].max(-1)
_a[..., 3] *= np.clip((_lum - 18) / 80, 0, 1)
cv2.imwrite(_wm, _a.clip(0, 255).astype(np.uint8))
# brand emblem (sharper source, branding/velora-logo.png) for header variant B
logo = cv2.imread(os.path.join(ROOT, "branding/velora-logo.png")).astype(np.float32)
circle = logo[20:925, 150:1105]
Cb, ab = unblend(circle, np.zeros_like(circle))
cv2.imwrite(os.path.join(OUT, "vl_emblem_brand.png"), np.dstack([Cb, ab[..., None] * 255]).astype(np.uint8))
print("chat parts ok")
