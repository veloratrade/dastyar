package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** ۲.۲۹.۳: منطق خالص دکمه‌ها، یک اُرب، شخصی‌سازی اُرب، میکروفون (بهره/محدودکننده/VAD) و رونویسی با زمینه. */
class V2293Test {
    // ───────── ۲: یک اُرب برای هر بیدار شدن
    @Test fun overlayOnlyWhenAppInBackground() {
        assertFalse(OverlayPolicy.showOverlay(appForeground = true))
        assertTrue(OverlayPolicy.showOverlay(appForeground = false))
    }

    @Test fun handoverMidSession() {
        assertEquals(OverlayPolicy.Handover.SHOW_OVERLAY, OverlayPolicy.handover(nowForeground = false, sessionActive = true, taskRunning = false, speaking = false))
        assertEquals(OverlayPolicy.Handover.HIDE_OVERLAY, OverlayPolicy.handover(nowForeground = true, sessionActive = true, taskRunning = false, speaking = false))
        assertEquals(OverlayPolicy.Handover.HIDE_OVERLAY, OverlayPolicy.handover(nowForeground = true, sessionActive = false, taskRunning = true, speaking = false))
        assertEquals(OverlayPolicy.Handover.NONE, OverlayPolicy.handover(nowForeground = false, sessionActive = false, taskRunning = false, speaking = false))
    }

    @Test fun veloraUiNotifiesOnChangeOnly() {
        val seen = ArrayList<Boolean>()
        val l: (Boolean) -> Unit = { seen += it }
        VeloraUi.listeners.add(l)
        try {
            VeloraUi.setForeground(true); VeloraUi.setForeground(true); VeloraUi.setForeground(false)
            assertEquals(listOf(true, false), seen)
            assertTrue(VeloraUi.showOverlay())
        } finally { VeloraUi.listeners.remove(l); VeloraUi.setForeground(false) }
    }

    /** اُرب بعد از پایان نوبت به سربرگ برمی‌گردد (ریشه‌ی «دکمه‌ها بعد از جواب صوتی کار نمی‌کنند») */
    @Test fun orbReturnsToHeaderWhenTurnEnds() {
        var aw = false; var prev = "idle"
        fun feed(state: String, text: String = ""): Boolean { aw = OrbPresence.awaiting(aw, prev, state, text, fresh = false); prev = state; return OrbPresence.out(state, aw) }
        assertTrue(feed("listening", "بفرمایید…"))           // نوبت اول (بیدارباش)
        assertTrue(feed("listening", "دارم گوش می‌دم…"))     // شروع حرف
        assertTrue(feed("thinking", "یه آهنگ بذار"))
        assertTrue(feed("speaking", "باشه"))
        assertFalse("turn ended → orb back in header", feed("listening", "گوش می‌دم…"))
        assertFalse(aw.not())
        assertTrue("user speaks again → orb out", feed("listening", OrbPresence.SPEECH_ONSET_TEXT))
        assertFalse(feed("idle"))
        // دکمه‌ی میکروفون / میان‌بر: نوبت تازه
        assertFalse(OrbPresence.awaiting(true, "speaking", "listening", "گوش می‌دم…", fresh = true))
    }

    @Test fun orbTapWhileThinkingDoesSomething() {
        assertEquals(OrbTap.Action.STOP_SPEAKING, OrbTap.decide(speaking = true, sessionActive = true, voiceState = "speaking", taskRunning = false))
        assertEquals(OrbTap.Action.STOP_TASK, OrbTap.decide(speaking = false, sessionActive = true, voiceState = "thinking", taskRunning = true))
        assertEquals(OrbTap.Action.END_SESSION, OrbTap.decide(speaking = false, sessionActive = true, voiceState = "thinking", taskRunning = false))
        assertEquals(OrbTap.Action.END_SESSION, OrbTap.decide(speaking = false, sessionActive = true, voiceState = "listening", taskRunning = false))
        assertEquals(OrbTap.Action.START, OrbTap.decide(speaking = false, sessionActive = false, voiceState = "idle", taskRunning = false))
    }

    // ───────── ۱: آهنگ
    @Test fun musicDiscAndCard() {
        assertEquals(MusicTap.Action.OWN_TOGGLE, MusicTap.disc(ownActive = true, otherPlaying = false))
        assertEquals(MusicTap.Action.MEDIA_KEY_TOGGLE, MusicTap.disc(ownActive = false, otherPlaying = true))
        // پخش‌کننده‌ی مکث‌شده‌ی اپ دیگر: اول کلید PLAY (ادامه)، نه «یه آهنگ از گوشی پخش کن»
        assertEquals(MusicTap.Action.MEDIA_KEY_PLAY_THEN_FALLBACK, MusicTap.disc(ownActive = false, otherPlaying = false))
        // کارت هنگام پخش دیگر بی‌کار نیست
        assertEquals(MusicTap.Action.OPEN_PLAYER, MusicTap.card(ownActive = false, otherPlaying = true))
        assertEquals(MusicTap.Action.OWN_TOGGLE, MusicTap.card(ownActive = true, otherPlaying = false))
        assertEquals(MusicTap.Action.ASK_MUSIC, MusicTap.card(ownActive = false, otherPlaying = false))
    }

    // ───────── ۱: میان‌برهای گرد
    @Test fun shortcutQuestionsAndAnswers() {
        val call = ShortcutAsk.of(HomeWidgets.Shortcut.CALL)
        assertEquals("به کی زنگ بزنم؟", call.question)
        assertEquals("به علی زنگ بزن", ShortcutAsk.request(call, "علی"))
        assertEquals("به علی زنگ بزن", ShortcutAsk.request(call, "به علی."))
        assertEquals("به مامان زنگ بزن", ShortcutAsk.request(call, "به مامان زنگ بزن"))
        val msg = ShortcutAsk.of(HomeWidgets.Shortcut.MESSAGE)
        assertEquals("به سارا پیام بده که دیر میام", ShortcutAsk.request(msg, "سارا که دیر میام"))
        val alarm = ShortcutAsk.of(HomeWidgets.Shortcut.ALARM)
        assertEquals("برای ساعت هفت زنگ بذار", ShortcutAsk.request(alarm, "ساعت هفت"))
        val music = ShortcutAsk.of(HomeWidgets.Shortcut.MUSIC)
        assertEquals("آهنگ شادمهر رو پخش کن", ShortcutAsk.request(music, "شادمهر"))
        assertEquals("یه آهنگ آروم بذار", ShortcutAsk.request(music, "یه آهنگ آروم بذار"))
        assertEquals("", ShortcutAsk.request(call, "  "))
        HomeWidgets.Shortcut.values().forEach { assertTrue(ShortcutAsk.of(it).question.endsWith("؟")) }
    }

    // ───────── ۱: عکس دوم گفت‌وگو
    @Test fun photoNamesAreUniqueAndOldOnesRecognised() {
        val a = VeloraLook.photoName(1000L); val b = VeloraLook.photoName(2000L)
        assertTrue(a != b)
        assertTrue(VeloraLook.isPhotoName(a)); assertTrue(VeloraLook.isPhotoName("chat_bg.jpg"))
        assertFalse(VeloraLook.isPhotoName("chat_bg_x.jpg")); assertFalse(VeloraLook.isPhotoName("other.jpg"))
        // Look با مسیر تازه برابر نیست ← MainActivity دوباره ساخته می‌شود و کلید کش پس‌زمینه عوض می‌شود
        assertTrue(VeloraLook.Look(chatBg = "photo", photoPath = "/f/$a") != VeloraLook.Look(chatBg = "photo", photoPath = "/f/$b"))
    }

    @Test fun exifOrientations() {
        assertEquals(0 to false, VeloraLook.exifTransform(1))
        assertEquals(90 to false, VeloraLook.exifTransform(6))
        assertEquals(180 to false, VeloraLook.exifTransform(3))
        assertEquals(270 to false, VeloraLook.exifTransform(8))
        assertEquals(0 to true, VeloraLook.exifTransform(2))
        assertEquals(90 to true, VeloraLook.exifTransform(5))
        assertEquals(270 to true, VeloraLook.exifTransform(7))
        assertEquals(0 to false, VeloraLook.exifTransform(0))
    }

    // ───────── ۳: گوی
    @Test fun emblemIsDefaultAndFirst() {
        assertEquals("emblem", OrbCatalog.DEFAULT)
        assertEquals("emblem", OrbCatalog.ALL.first().id)
        assertTrue(OrbCatalog.byId("emblem").followsAccent)
        assertFalse(OrbCatalog.byId("smoke").followsAccent)
        assertEquals("vl_emblem_brand", OrbCatalog.byId("emblem").resName)
    }

    @Test fun crossFadeEmblemToChosenOrb() {
        assertEquals(0f, VeloraOrbLayer.crossFade(1f, hasChosen = false), 0f)
        assertEquals(0f, VeloraOrbLayer.crossFade(0f, true), 0f)
        assertEquals(0f, VeloraOrbLayer.crossFade(VeloraOrbLayer.CF0, true), 1e-6f)
        assertEquals(1f, VeloraOrbLayer.crossFade(VeloraOrbLayer.CF1, true), 1e-6f)
        assertEquals(1f, VeloraOrbLayer.crossFade(1f, true), 0f)
        val mid = VeloraOrbLayer.crossFade((VeloraOrbLayer.CF0 + VeloraOrbLayer.CF1) / 2, true)
        assertEquals(0.5f, mid, 1e-4f)
        var last = -1f
        for (i in 0..100) { val v = VeloraOrbLayer.crossFade(i / 100f, true); assertTrue(v >= last); last = v }
    }

    // ───────── ۴: میکروفون
    @Test fun wakeUsesVoiceRecognitionFirst() {
        MicPolicy.resetMemory()
        assertEquals(MicPolicy.VOICE_RECOGNITION, MicPolicy.wakeSources().first())
        assertEquals(MicPolicy.VOICE_RECOGNITION, MicPolicy.wakeSources(ownAec = true, otherAudible = true).first())
        assertEquals(MicPolicy.VOICE_COMMUNICATION, MicPolicy.wakeSources(ownAec = false, otherAudible = true).first())
        assertTrue(MicPolicy.wakeEffects(MicPolicy.VOICE_COMMUNICATION))
        assertFalse(MicPolicy.wakeEffects(MicPolicy.VOICE_RECOGNITION))
        assertFalse(MicPolicy.wakeEffects(MicPolicy.MIC))
    }

    @Test fun micDescribe() {
        assertEquals("Built-in bottom mainbody omni pos=(0.035,0.001,0.000)", MicField.describe(1, Triple(0.035f, 0.001f, 0f), 1, "Built-in bottom"))
        assertEquals("mic unknown unknown-dir", MicField.describe(0, null, 0, null))
    }

    private fun tone(n: Int, amp: Double, f: Double = 220.0) = ShortArray(n) { i -> (amp * sin(2 * Math.PI * f * i / 16000)).toInt().toShort() }
    private fun rms(s: ShortArray) = sqrt(s.sumOf { it.toDouble() * it } / s.size)

    @Test fun softGainBringsQuietSpeechToTarget() {
        // صدای دور: سینوس با RMS ≈ ۲۰۰ (≈ −۴۴ dBFS) بعد از ۳۰۰ms سکوت کم‌نویز
        val quiet = ShortArray(4800) { i -> ((i * 7919) % 11 - 5).toShort() }
        val speech = tone(16000, 283.0)
        val r = SoftAgc.process(quiet + speech)
        assertEquals(SoftAgc.MAX_GAIN_DB, r.gainDb, 0.01)            // −۴۴ → سقف +۱۸ dB
        assertTrue(r.outDbfs > r.inDbfs + 17.9)
        // صدای متوسط (≈ −۳۰ dBFS): دقیقاً به −۲۰
        val mid = tone(16000, 1465.0)
        val r2 = SoftAgc.process(mid)
        assertEquals(-20.0, r2.outDbfs, 0.6)
        assertTrue(r2.gainDb in 9.0..11.0)
    }

    @Test fun softGainNeverAttenuatesOrClips() {
        val loud = tone(16000, 20000.0)
        val r = SoftAgc.process(loud)
        assertEquals(0.0, r.gainDb, 0.0)
        assertTrue(r.pcm === loud || r.pcm.contentEquals(loud))
        // محدودکننده: بالای −۱ dBFS نرم و هرگز بیرون بازه
        val t = SoftAgc.fromDb(SoftAgc.LIMIT_DBFS) * 32767
        assertEquals(1000.0, SoftAgc.limit(1000.0), 0.0)
        assertTrue(SoftAgc.limit(60000.0) < 32767.0); assertTrue(SoftAgc.limit(60000.0) > t)
        assertTrue(SoftAgc.limit(-60000.0) > -32767.0)
        var prev = 0.0
        for (x in 0..80000 step 500) { val y = SoftAgc.limit(x.toDouble()); assertTrue(y >= prev); prev = y }
        // سکوت مطلق: بی بهره
        assertEquals(0.0, SoftAgc.process(ShortArray(3200)).gainDb, 0.0)
    }

    @Test fun softGainBytesRoundTrip() {
        val s = shortArrayOf(0, 1, -1, 32767, -32768, 1234, -4321)
        assertTrue(SoftAgc.toShorts(SoftAgc.toBytes(s)).contentEquals(s))
    }

    @Test fun relativeVadHearsFarSpeechButNotSteadyNoise() {
        // اتاق ساکت (نویز ≈ ۴۰): صدای دور RMS ≈ ۲۲۰ — آستانه‌ی قدیم ۳۲۰ آن را از دست می‌داد
        val old = VadGate(prior = 40.0); val rel = VadGate(prior = 40.0, relative = true)
        repeat(15) { old.feed(40.0, false); rel.feed(40.0, false) }
        assertFalse(old.feed(220.0, false))
        assertTrue(rel.feed(220.0, false))
        assertEquals(VadGate.RELATIVE_MIN, VadGate.relativeThreshold(10.0), 0.0)
        // آستانه همیشه ≥ ۸ dB بالای کف
        for (n in listOf(60.0, 100.0, 300.0, 1000.0)) assertTrue(VadGate.relativeThreshold(n) >= n * 2.5)
        // نویز ثابت ۲۰۰–۲۸۰ (تلویزیون آرام) صحبت حساب نمی‌شود
        val g = VadGate(relative = true)
        var loud = 0
        repeat(400) { if (g.feed(200.0 + (it % 5) * 20, false)) loud++ }
        assertEquals(0, loud)
    }

    // ───────── ۵: رونویسی با زمینه
    @Test fun promptCarriesContextAndCapsVocabulary() {
        val turns = (1..9).map { SttContext.Turn(if (it % 2 == 1) "user" else "assistant", "نوبت $it") }
        val vocab = (1..150).map { "اسم$it" } + listOf("09121234567", "a@b.com", "علی", "علی")
        val p = SttContext.buildPrompt(SttContext.Request(turns, "به کدوم علی زنگ بزنم؟", vocab, "ولورا"), " RULE.")
        assertTrue(p.contains("Return ONLY JSON"))
        assertTrue(p.contains(" RULE."))
        assertTrue(p.contains("به کدوم علی زنگ بزنم؟"))
        assertTrue(p.contains("«ولورا»"))
        assertFalse("only the last 6 turns", p.contains("نوبت 3"))
        assertTrue(p.contains("User: نوبت 9")); assertTrue(p.contains("Assistant: نوبت 8"))
        val v = SttContext.vocabulary(vocab)
        assertEquals(SttContext.MAX_VOCAB, v.size)
        assertFalse(v.contains("09121234567")); assertFalse(v.contains("a@b.com"))
        assertEquals(1, SttContext.vocabulary(listOf("علی", " علی ", "«علی»")).size)
        // بی زمینه: فقط دستور
        val bare = SttContext.buildPrompt(SttContext.Request())
        assertFalse(bare.contains("Recent conversation")); assertFalse(bare.contains("Vocabulary"))
    }

    @Test fun parseModelJson() {
        val r = SttContext.parse("```json\n{\"text\":\"به علی زنگ بزن\",\"confidence\":0.62,\"uncertain\":[{\"heard\":\"عالی\",\"guess\":\"علی\",\"p\":0.55}]}\n```")!!
        assertEquals("به علی زنگ بزن", r.text); assertEquals(0.62, r.confidence, 1e-9)
        assertEquals(1, r.uncertain.size); assertEquals("علی", r.uncertain[0].guess)
        assertTrue(r.structured)
        val r2 = SttContext.parse("Sure: {\"text\": \"سلام\", \"confidence\": 7}")!!
        assertEquals(1.0, r2.confidence, 0.0)
        assertEquals(1.0, SttContext.parse("{\"text\":\"x\"}")!!.confidence, 0.0)
        assertNull(SttContext.parse("سلام خوبی"))
        assertNull(SttContext.parse("{\"foo\":1}"))
        assertNull(SttContext.parse(""))
        assertFalse(SttContext.fallback("سلام").structured)
    }

    @Test fun confirmOnlyWhenUnsureOrSensitive() {
        val guess = listOf(SttContext.Guess("عالی", "علی", 0.55))
        val call = SttContext.Result("به علی زنگ بزن", 0.7, guess)
        assertTrue(SttConfirm.sensitive(call.text))
        assertEquals(SttConfirm.Decision.CONFIRM, SttConfirm.decide(call, SttConfirm.sensitive(call.text)))
        assertEquals("منظورت «علی» بود؟", SttConfirm.question(call))
        // همان اطمینان، کار کم‌خطر ← اجرا
        val music = SttContext.Result("آهنگ علی رو بذار", 0.7, guess)
        assertFalse(SttConfirm.sensitive(music.text))
        assertEquals(SttConfirm.Decision.RUN, SttConfirm.decide(music, false))
        // اطمینان خیلی کم ← همیشه یک پرسش
        assertEquals(SttConfirm.Decision.CONFIRM, SttConfirm.decide(SttContext.Result("یه چیزی", 0.3), false))
        // مطمئن، حتی حساس ← اجرا (تأیید ایمنی تماس/پیام خودش جداست)
        assertEquals(SttConfirm.Decision.RUN, SttConfirm.decide(SttContext.Result("به مامان زنگ بزن", 0.95, guess), true))
        // JSON نبود یا متن خالی ← بی پرسش
        assertEquals(SttConfirm.Decision.RUN, SttConfirm.decide(SttContext.fallback("به علی زنگ بزن").copy(confidence = 0.1), true))
        assertEquals(SttConfirm.Decision.RUN, SttConfirm.decide(SttContext.Result("", 0.1), true))
        assertTrue(SttConfirm.sensitive("پنجاه تومن واریز کن"))
        assertTrue(abs(SttConfirm.LOW - 0.5) < 1e-9)
    }
}
