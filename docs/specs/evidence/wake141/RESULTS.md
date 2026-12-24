# §141 evidence (2.32.43) — false wakes: stage 1 of the wake path on everyday speech

Model: the app's wake model `vosk-model-small-fa-0.42` (python vosk 0.3.45), `maxAlternatives 7`, words on; the app's `WakeMatcher.spot`
(k = 2 + sens/20 guesses within 1 + sens/60 of the best; up to 4 tokens joined into an accepted spelling) and the playback partial check
ported 1:1 in `stage1.py`. Voices: the CI piper voices (amir, gyro, ganji). Corpus (`gen.py`, `gen_tv.py`): 10 TV/talk sentences × 3 voices,
20 similar-word sentences × 3 («و لورا رفت», «ولی او را ندیدم», «فلورا», «دلارا», «ولو شدم», «والا» …), a 2-minute TV monologue, the CI
music and مداحی, the similar words and the TV also under music; 12 real wakes («ولورا», «ولورا ساعت چنده؟», «ولورا آهنگ بذار», «ولورا
هوای فردا چطوره؟» × 3 voices) with and without music. Recorded Vosk outputs: `app/src/test/resources/wake_corpus.json` (180 entries).

| finding | data |
|---|---|
| the model has no word «ولورا» | real name → «و لورا» (ganji), «و نورا»/«و لورا» (amir), «ولی او را»/«وی او را» (gyro) |
| everyday speech hits stage 1 (sens 60 and 100) | 8 of 156 negatives: «و لورا رفت» guess #1 (×2), «داد و لورا رفت» guess #1, «ولی و را ندیده‌ام» guess #2–#4 (×3), the TV monologue «… و لورا با دوستانش …» guess #2 (×2) |
| what the 2.32.42 rules did with them | guess #1 ⇒ «confident»: beep + orb at the hit, cloud name check fails («split»), `GreetFlow.afterReject(strong=true)` ⇒ **greeting + listening** (2 negatives); a longer split sentence would have been ACCEPTED as a command by `decideWithVosk` (≥ 2 shared words) |
| §141 rules (Policy23243Test, recorded corpus) | 0 negatives greet or act at sens 60/100; 1 trusted stage-1 hit left («و لورا رفت» alone after silence: beep/orb, then quiet close — indistinguishable from «ولورا» for this model) |
| recall | every positive that stage 1 hears still wakes (cloud has the name); the 3 ganji wakes in a quiet room stay «trusted» (instant beep/greeting) |
| stage-1 recall itself (unchanged) | 12–13 of 24 synthetic positives heard by stage 1 (voice-dependent: gyro is mostly missed) — not changed by §141 |
