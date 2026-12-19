#!/usr/bin/env python3
"""Chat background: generated gold line-art profile (chat_art_generated.png, made to match the user's
chat mockup), moved to the mockup's spot (upper right, facing right) and toned to line-art."""
import os, numpy as np, cv2
HERE = os.path.dirname(os.path.abspath(__file__)); ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
g = cv2.imread(os.path.join(HERE, "chat_art_generated.png")).astype(np.float32)
W, H = 1080, 2340
sc = 0.86 * W / g.shape[1]
nose_src = (565, 700); nose_dst = (0.90 * W, 0.255 * H)
M = np.float32([[sc, 0, nose_dst[0] - nose_src[0] * sc], [0, sc, nose_dst[1] - nose_src[1] * sc]])
out = cv2.warpAffine(g, M, (W, H), flags=cv2.INTER_LANCZOS4, borderValue=(0, 0, 0))
# remove the generator's top/bottom light bars
yy = np.arange(H)[:, None, None]
out *= np.clip((yy - 0.05 * H) / (0.05 * H), 0, 1)
# line-art tone: gamma pulls down the soft fill/glow more than the bright strokes; overall dim for legibility
out = 255 * (np.clip(out, 0, 255) / 255) ** 1.45 * 0.82
# fade toward the bubbles column on the left and toward the composer at the bottom
xx = np.arange(W)[None, :, None]
out *= np.clip(0.35 + (xx - 0.15 * W) / (0.55 * W), 0.35, 1)
out *= np.clip((0.86 * H - yy) / (0.25 * H), 0.25, 1)
out = np.clip(out + 3, 0, 255).astype(np.uint8)
cv2.imwrite(os.path.join(ROOT, "app/src/main/res/drawable-nodpi/vl_chat_art.webp"), out, [cv2.IMWRITE_WEBP_QUALITY, 92])
print("ok")
