#!/usr/bin/env python3
"""Compare the CI renders of the real app screens (Robolectric, out/*.png) with the approved composites
(preview/fit/*_fit_2400.png etc., cropped out of their phone frame). Writes side-by-side images with a heat-map of the
difference and prints mean absolute error per band.

usage: compare_render.py RENDER_DIR OUT_DIR
"""
import os, sys
import numpy as np
from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
PREV = os.path.join(HERE, "preview", "fit")
PAIRS = [("main_screen.png", "main_fit_2400.png"), ("chat_screen.png", "chat_fit_2400.png"),
         ("main_listening.png", "main_fit_listening.png"), ("personalize.png", "personalize_settings.png"),
         ("chat_rose.png", "chat_theme_rosegold.png")]
OX = OY = 40 + 46  # phone_frame: offset + bezel
# ۲.۳۰: تنظیمات و منوی ≡ — پیش‌نمایش‌های تأییدشده‌ی v2 خودشان ۱۰۸۰×۲۴۰۰ هستند (بی قاب گوشی)
SETTINGS = os.path.join(HERE, "..", "settings-preview")
SETTINGS_PAIRS = ["settings_main.png", "settings_ai.png", "settings_voice.png", "settings_look.png", "settings_perm.png",
                  "settings_call.png", "settings_bell.png", "settings_lock.png", "settings_info.png", "drawer_menu.png"]


def screen_of(composite, w=1080, h=2400):
    im = Image.open(composite).convert("RGB")
    return im.crop((OX, OY, OX + w, OY + h))


def main():
    rdir, odir = sys.argv[1], sys.argv[2]
    os.makedirs(odir, exist_ok=True)
    f = ImageFont.truetype(os.path.join(HERE, "..", "..", "app/src/main/res/font/vazirmatn_medium.ttf"), 34)
    for r, c in PAIRS + [(n, None) for n in SETTINGS_PAIRS]:
        if c is None:
            rp = os.path.join(rdir, r); cp = os.path.join(SETTINGS, r)
            if not (os.path.exists(rp) and os.path.exists(cp)): print("skip", r); continue
            a = Image.open(rp).convert("RGB"); b = Image.open(cp).convert("RGB").resize(a.size)
            compare(r, a, b, odir, f); continue
        rp = os.path.join(rdir, r); cp = os.path.join(PREV, c)
        # main screen: the user chose full mockup size on tall phones (s_max 1.0) after approving the 0.90 previews;
        # fit.py re-renders the same composite at s = 1.0 into build/fit_s1 (python3 fit.py --out build/fit_s1)
        s1 = os.path.join(HERE, "build", "fit_s1", c)
        if r.startswith("main_") and os.path.exists(s1): cp = s1
        if not (os.path.exists(rp) and os.path.exists(cp)):
            print("skip", r); continue
        a = Image.open(rp).convert("RGB"); b = screen_of(cp, *a.size)
        compare(r, a, b, odir, f)


def compare(r, a, b, odir, f):
    if True:
        A = np.asarray(a).astype(np.float32); B = np.asarray(b).astype(np.float32)
        d = np.abs(A - B).mean(2)
        bands = [(y, y + 200) for y in range(0, a.size[1], 200)]
        print(r, "MAE %.1f" % d.mean(), " ".join("%d:%.0f" % (y0, d[y0:y1].mean()) for y0, y1 in bands))
        heat = np.zeros_like(A); heat[..., 0] = np.clip(d * 3, 0, 255); heat[..., 1] = np.clip(d * 1.2, 0, 255)
        W, H = a.size
        out = Image.new("RGB", (W * 3 + 40, H + 70), (236, 233, 226))
        out.paste(b, (0, 70)); out.paste(a, (W + 20, 70)); out.paste(Image.fromarray(heat.astype(np.uint8)), (2 * W + 40, 70))
        dr = ImageDraw.Draw(out)
        dr.text((10, 15), "approved composite", font=f, fill=(30, 30, 30)); dr.text((W + 30, 15), "CI render (app code)", font=f, fill=(30, 30, 30))
        dr.text((2 * W + 50, 15), "|difference| MAE %.1f" % d.mean(), font=f, fill=(30, 30, 30))
        out.resize((out.size[0] // 2, out.size[1] // 2), Image.LANCZOS).save(os.path.join(odir, "cmp_" + r))


if __name__ == "__main__":
    main()
