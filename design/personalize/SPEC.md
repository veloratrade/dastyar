# Personalisation («شخصی‌سازی») — spec (preview stage, not implemented)

Entry: Settings → «شخصی‌سازی» (also reachable from the chat screen's gear). Full-screen page in the black/gold glass
style; fits one 1080×2400 screen with status + 3-button nav bar, no scrolling (preview: `out/preview/fit/personalize_settings.png`).
Numbers/options: `personalize.json`. Preview code: `design/mockup-slicer/personalize.py`.

## Page, top to bottom (RTL)
1. Header: back chevron (right), title «شخصی‌سازی», subtitle «ظاهر گفتگو و رنگ اصلی ولورا».
2. **Live preview** card (rounded 40 px, accent rim) with a chip «پیش‌نمایش زنده» on its top edge: a real mini chat
   (one user + one Velora bubble + the composer) rendered with the current choices; updates instantly on every change.
3. «پس‌زمینه گفتگو» — 4×2 tiles: پیش‌فرض (gold profile art), شب طلایی, نیمه‌شب, زمرد تیره, آلبالویی, گرافیت, مشکی,
   عکس من (+ opens the system Photo Picker; once chosen the tile shows the photo and «عکس من · تغییر»).
   Selected tile: accent ring + check badge.
4. Photo sliders (enabled only when «عکس من» is selected): «محو کردن عکس» 0–100 % → 0–30 dp blur;
   «تیرگی» 0–85 % black dim. A fixed vignette darkens the top 18 % / bottom 15 % so header and composer stay readable.
5. «رنگ اصلی» — 5 metallic swatches: طلایی (default), رزگلد, پلاتینی, زمردی, یاقوتی.
6. «تیرگی شیشه‌ی حباب‌ها» — bubble glass body opacity 40–100 % (default 85 %).
7. «بازگشت به پیش‌فرض» — resets every key below to its default (with a 4 s undo snackbar).

## Accent
Applies to both screens: card/bubble/capsule rims, icons, mic ring + glyph, wave, header emblem / orb halo and arc,
the default chat art, titles in accent. Creams/whites (text), green status and the user's photo are never recoloured.
Implementation: hue remap of the gold family (hue ≈ 22–50°, saturation > 0.12) to the accent's hue/sat/value
(`personalize.json → accents`) applied once to the `vl_*` bitmaps (ColorMatrix is not enough for a hue-band remap:
use a RuntimeShader on API 33+, or precompute the recoloured bitmaps off the main thread and cache them in
`cacheDir/accent/<accent>/`), plus accent colours for vector strokes.

## Persistence (DataStore Preferences, file `velora_prefs`)
| key | type | default |
|---|---|---|
| `chat_bg` | string: `default` / preset id / `photo` | `default` |
| `chat_bg_photo` | string: internal file path (photo copied into `filesDir/chat_bg.jpg`, long side ≤ 1440 px) | — |
| `chat_bg_blur_pct` | int 0–100 | 40 |
| `chat_bg_dim_pct` | int 0–85 | 55 |
| `bubble_opacity_pct` | int 40–100 | 85 |
| `accent` | string `gold`/`rose`/`platinum`/`emerald`/`sapphire` | `gold` |

Photo: `ActivityResultContracts.PickVisualMedia(ImageOnly)` (no storage permission); copy + downscale immediately so the
URI grant can expire; pre-blur and cache the blurred bitmap per (blur) value — blur is not re-run while scrolling.

Previews: `out/preview/fit/chat_custom_photo.png` (sample photo is AI-generated, `sample_user_photo.png`),
`chat_theme_rosegold.png`.
