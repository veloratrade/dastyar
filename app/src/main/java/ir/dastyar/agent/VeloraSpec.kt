package ir.dastyar.agent

import kotlin.math.max
import kotlin.math.min

/**
 * ۲.۲۹.۲: عددهای طرح تأییدشده (design/mockup-slicer/layout.json و fit.json و design/personalize/personalize.json).
 * واحد «mock» = یک پیکسل ماکاپ ۸۸۷×۱۷۷۴ (u = پهنای صفحه / ۸۸۷). عددهای گفت‌وگو (Chat) به پیکسلِ پهنای ۱۰۸۰ هستند.
 * VeloraSpecTest این عددها را با همان فایل‌های JSON مقایسه می‌کند تا پیش‌نمایش و برنامه از هم جدا نشوند.
 */
object VeloraSpec {
    const val MOCK_W = 887f
    /** پیکسل ۱۰۸۰ بر پیکسل ماکاپ */
    const val S = 1080f / 887f

    // ───────── fit (صفحه‌ی اصلی بدون اسکرول)
    /** کاربر (۲۰۲۶-۱۲-۱۹): در گوشی‌های بلند اندازه‌ی ماکاپ (۱٫۰)، فقط در صفحه‌های کوچک تا ۰٫۷۵ کوچک شود */
    const val S_MAX = 1.0f
    const val S_MIN = 0.75f
    const val PAD_TOP_DP = 4f
    const val PAD_BOTTOM_DP = 6f
    const val MIN_TEXT_SP = 11f

    class Band(val name: String, val y0: Float, val y1: Float) { val h get() = y1 - y0 }
    class Gap(val min: Float, val w: Float)

    val BANDS = listOf(
        Band("header", 0f, 240f), Band("status", 262f, 312f), Band("answer", 325f, 510f), Band("result", 522f, 570f),
        Band("cards", 596f, 1200f), Band("buttons", 1212f, 1432f), Band("input", 1436f, 1632f)
    )
    val GAPS = listOf(Gap(22f, 1.0f), Gap(13f, 0.8f), Gap(12f, 0.8f), Gap(26f, 1.2f), Gap(12f, 1.0f), Gap(4f, 0.8f))

    /** زمینه: نوار سربرگ، میانه‌ی محو، موج پایین (mock) */
    const val BG_HEADER_END = 240f
    const val BG_SWOOSH_START = 1600f
    const val MOCK_H = 1774f

    class Fit(
        val w: Int, val h: Int, val top: Int, val bottom: Int, val u: Float, val s: Float, val sFit: Float,
        val slack: Float, val bandY: Map<String, Float>, val overflow: Float, val density: Float
    ) {
        val us get() = u * s
        /** چپ محتوای مقیاس‌شده (محتوا حول خط وسط صفحه کوچک می‌شود) */
        val ox get() = (w - MOCK_W * us) / 2f
        fun x(mx: Float) = ox + mx * us
        fun band(name: String) = BANDS.first { it.name == name }
        fun y(band: String, my: Float): Float = bandY.getValue(band) + (my - band(band).y0) * us
        /** اندازه‌ی متن به پیکسل با کف ۱۱sp */
        fun text(mockSize: Float, scaledDensity: Float = density): Float = max(mockSize * us, MIN_TEXT_SP * scaledDensity)
        val inputTop get() = bandY.getValue("input")
    }

    /** همان solve() در fit.py: s = بزرگ‌ترین مقیاسی که جا شود، میان S_MIN و S_MAX؛ فضای اضافه بین فاصله‌ها به نسبت وزن. */
    fun solve(w: Int, h: Int, topInset: Int, bottomInset: Int, density: Float, sMax: Float = S_MAX): Fit {
        val avail = (h - topInset - bottomInset).toFloat()
        val u = w / MOCK_W
        val bandH = BANDS.sumOf { it.h.toDouble() }.toFloat()
        val gMin = GAPS.sumOf { it.min.toDouble() }.toFloat()
        val pad = (PAD_TOP_DP + PAD_BOTTOM_DP) * density
        val sFit = (avail - pad) / ((bandH + gMin) * u)
        val s = max(S_MIN, min(sMax, sFit))
        val used = (bandH + gMin) * u * s + pad
        val slack = max(0f, avail - used)
        val wsum = GAPS.sumOf { it.w.toDouble() }.toFloat()
        var y = topInset + PAD_TOP_DP * density
        val place = LinkedHashMap<String, Float>()
        BANDS.forEachIndexed { i, b ->
            place[b.name] = y
            y += b.h * u * s
            if (i < GAPS.size) y += GAPS[i].min * u * s + slack * GAPS[i].w / wsum
        }
        val overflow = y + PAD_BOTTOM_DP * density - (h - bottomInset)
        return Fit(w, h, topInset, bottomInset, u, s, sFit, slack, place, overflow, density)
    }

    // ───────── layout.json → main
    class R(val x0: Float, val y0: Float, val x1: Float, val y1: Float)
    val RECTS = mapOf(
        // ۲.۳۲.۱۴ (صاحب پروژه، ۱۱:۳۵): یک ردیف هم‌تراز با نشان (مرکز y = EMBLEM_CY = 96): چپِ صفحه تنظیمات، راستِ صفحه گفت‌وگوها (سمت مطلق، نه start/end)
        "vl_btn_settings" to R(24f, 41f, 134f, 151f), "vl_btn_chat" to R(753f, 41f, 863f, 151f),
        // ۲.۳۲.۱۴ (بی‌نظمی، تأیید صاحب پروژه ۱۱:۴۶): خط راست قرینه‌ی خط چپ حول زیرنویس (پهنای ۱۴۸ هر دو)؛ میان‌برها با حاشیه‌ی برابر ۵۰ از دو طرف
        "vl_rule_l" to R(80f, 534f, 228f, 560f), "vl_rule_r" to R(652f, 534f, 800f, 560f),
        "vl_card_weather" to R(14f, 604f, 443f, 894f), "vl_card_clock" to R(443f, 604f, 873f, 894f),
        "vl_card_music" to R(14f, 898f, 443f, 1192f), "vl_card_alarm" to R(443f, 898f, 873f, 1192f),
        "vl_wx_moon" to R(50f, 680f, 172f, 795f), "vl_play_disc" to R(44f, 988f, 174f, 1118f),
        "vl_sc_msg" to R(50f, 1222f, 202f, 1370f), "vl_sc_msg_label" to R(50f, 1370f, 202f, 1425f),
        "vl_sc_alarm" to R(262f, 1222f, 414f, 1370f), "vl_sc_alarm_label" to R(262f, 1370f, 414f, 1425f),
        "vl_sc_music" to R(473f, 1222f, 625f, 1370f), "vl_sc_music_label" to R(473f, 1370f, 625f, 1425f),
        "vl_sc_call" to R(685f, 1222f, 837f, 1370f), "vl_sc_call_label" to R(685f, 1370f, 837f, 1425f)
    )

    enum class Anchor { RIGHT, LEFT, CENTER }
    class T(val bold: Boolean, val size: Float, val color: Int, val anchor: Anchor, val x: Float, val cy: Float,
            val maxw: Float = 0f, val lineh: Float = 0f, val maxLines: Int = 1, val glow: Float = 0f)
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    val TEXT = mapOf(
        "status" to T(true, 31.43f, rgb(46, 227, 76), Anchor.RIGHT, 464f, 287f),
        "big" to T(true, 43.87f, rgb(251, 241, 216), Anchor.CENTER, 445f, 417f, 660f, 60f, 3),
        "sub" to T(true, 31.65f, rgb(248, 201, 60), Anchor.CENTER, 440f, 545f, 410f),
        "temp" to T(true, 53.74f, rgb(253, 253, 253), Anchor.LEFT, 186f, 748f),
        "wlabel" to T(false, 25.77f, rgb(244, 243, 241), Anchor.RIGHT, 402f, 830f, 230f),
        "time" to T(true, 66.69f, rgb(253, 253, 253), Anchor.LEFT, 491f, 748f),
        "date" to T(false, 30.29f, rgb(249, 248, 245), Anchor.RIGHT, 830f, 833f, 330f),
        "title" to T(true, 30.32f, rgb(250, 250, 250), Anchor.LEFT, 182f, 1035f, 232f),
        "artist" to T(false, 28.21f, rgb(236, 235, 235), Anchor.LEFT, 182f, 1087f, 225f),
        "alarm" to T(true, 43.4f, rgb(251, 251, 251), Anchor.RIGHT, 756f, 1056f, 260f),
        "hint" to T(true, 37.26f, rgb(128, 128, 128), Anchor.RIGHT, 799f, 1536f, 360f),
    )
    const val DOT_CX = 500f; const val DOT_CY = 288f; const val DOT_R = 11f
    val DOT_COLOR = rgb(54, 207, 77)
    const val MIC_CX = 123f; const val MIC_CY = 1531f; const val MIC_D = 136f; const val MIC_GLYPH = 118f
    val WAVE_RECT = R(219f, 1493f, 380f, 1569f)
    val WAVE_HEIGHTS = floatArrayOf(.12f, .28f, .5f, .62f, .35f, .78f, 1.0f, .7f, .9f, .55f, .42f, .5f, .3f, .18f, .12f, .08f)
    const val WAVE_BAR = 5.0f; const val WAVE_GAP = 10.2f
    /** کپسول ورودی: vl_capsule در (۲۴،۱۴۴۰) با اندازه‌ی خودش؛ بدنه‌ی شیشه‌ای زیرش */
    const val CAP_X = 24f; const val CAP_Y = 1440f
    // header (fit.json)
    const val EMBLEM_W = 150f; const val EMBLEM_CX = 445f; const val EMBLEM_CY = 96f
    /** wordmark_px در فضای ۱۰۸۰ */
    val WORDMARK_PX = floatArrayOf(421f, 214f, 241f, 49f)

    // ───────── orb (fit.json → orb)
    const val ORB_LISTEN_D_FRAC_W = 0.56f
    const val ORB_LISTEN_D_FRAC_ZONE = 0.5f
    const val ORB_LISTEN_CY_FRAC = 0.42f
    const val ORB_ARC_R_FRAC = 0.935f
    const val ORB_SCRIM = 0.72f
    const val ORB_BLUR_DP = 12f
    const val ORB_STATUS_SIZE = 34f; const val ORB_STATUS_GAP = 40f; const val ORB_STATUS_DOT = 10f; const val ORB_PARTIAL_SIZE = 30f
    const val ORB_ENTER_MS = 360L; const val ORB_EXIT_MS = 320L
    const val HALO_BREATH_MS = 1600L; const val ARC_TURN_MS = 2400L; const val ARC_TURN_THINKING_MS = 1200L
    const val ARC_SWEEP_DEG = 110f

    // ───────── chat (layout.json → chat; پیکسل در پهنای ۱۰۸۰)
    object Chat {
        const val EMBLEM_D = 178f; const val EMBLEM_CY = 150f; const val EMBLEM_B_OVER_A = 1.03f
        const val WORDMARK_W = 250f; const val WORDMARK_CY = 272f
        const val ICON = 64f; const val MENU_X = 56f; const val ICON_Y = 112f
        const val LIST_TOP = 345f; const val FONT = 41f; const val MAXW = 650f; const val LINEH = 60f
        const val PAD_V = 18f; const val PAD_H = 32f; const val TOOLS_H = 72f; const val TOOLS_W = 330f; const val TOOL_ICON = 50f
        const val PILL_GLOW = 10f; const val PILL_GLOW_Y = 11f; const val PILL_SCALE = 0.58f
        const val SIDE = 36f; const val GAP = 26f; const val AVATAR = 90f; const val ROW_MIN = 94f; const val ROW_GAP = 26f
        const val CAP_W = 1020f; const val CAP_BOTTOM = 24f; const val MIC_D = 150f; const val SEND = 70f; const val RADIUS = 52f
        const val HEADER_PULL_UP = 44f; const val LIST_GAP_ABOVE_COMPOSER = 24f; const val LIST_FADE = 40f
    }
}
