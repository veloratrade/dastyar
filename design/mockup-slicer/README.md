# Velora 2.29.2 — mockup → app assets (WIP, awaiting the user's approval of the previews)

The user's mockups are the pixel spec (`main_mockup.png`, `chat_mockup.jpg`, top variant).

* `build_assets.py` — slices the main mockup into transparent layers in `app/src/main/res/drawable-nodpi/vl_*`
  (backdrop with every element removed; each element un-blended against it, so it sits on the black app
  background with no box or edge; live values inpainted out of the card art; hollow gold ring; gold mic glyph;
  glass pill for chat bubbles; emblem and VELORA wordmark as separate transparent files).
* `build_chat_art.py` — chat background (gold line-art profile, generated to match the chat mockup:
  `chat_art_generated.png`) placed where the mockup has it.
* `layout.json` — positions/sizes/fonts in mockup pixels (887 px wide; ×1080/887 on the 1080-px test phone).
  The app's layout will read the same numbers.
* `compose.py` — composite preview of both screens from the same assets, positions and Vazirmatn fonts.
  `preview/` holds the composites (NOT device renders).
