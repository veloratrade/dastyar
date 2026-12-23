package ir.dastyar.agent

/**
 * ۲.۳۲.۲۰ (vc110): قانون‌های §103–§104 (docs/specs/policy-rules.md). منطق خالص با تست جدولی `Policy23220Test`.
 * هر دو از لاگ‌های شبیه‌ساز روی API 30 (کارت صدای HDA، صدای تزریقی سالم، hal_late_inserts=0) — یعنی خطای خودِ برنامه، نه شبیه‌ساز.
 */

// ───────────────────────────────── §103 the script rule runs before the second opinion (§102)

/**
 * run 50910691295 API 30 (wake): synthetic «… ساعت چنده؟»; Vosk «ساعت چنده» (right), cloud «Velora, touch and go» (Persian heard as English).
 * §102 ran first: no independent text agreed → second model «ولورا، صبح‌بخیر.» → «three different texts» → ASK_AGAIN, the command was lost;
 * the 2.25.1 script rule (stray Latin ⇒ the Persian alternative) never got its turn.
 * Rule (one decision point, an order): the cloud text first goes through [SttScript.choose]; §102 compares the RESULT with the independent texts.
 */
object SttScriptFirst {
    /** the text §102 judges: the script-rule result of [cloud] with the Persian alternative [alt] (Vosk of the wake turn / on-device) */
    fun textForSecondOpinion(cloud: String, alt: String?): String = SttScript.choose(cloud, alt).first
}

// ───────────────────────────────── §104 «words after the name» use the same name locator as the wake spotter

/**
 * run 50911991676 API 30 (wake): Vosk «و لورا تا چنده» (the name split in two tokens), cloud «Velora»; the wake spotter (stage 1) joins
 * 1–4 tokens and found the name, but NameOnly.voskTailWords matched the name one token at a time ⇒ «vosk after name: «»» ⇒ GREET, the
 * command was dropped. Rule: there is ONE locator for «where the name ends» — [WakeMatcher.lastNameEnd] (joined tokens, as stage 1);
 * NameOnly.voskTailWords and WakeMatcher.textAfterWake both use it.
 */
object NameTail {
    fun words(voskText: String, phrase: String): List<String> = NameOnly.voskTailWords(voskText, phrase)
}
