package ir.dastyar.agent

/** منطق خالص گوی واحد (اندازه، لمس، چسبیدن به لبه)؛ با تست واحد. */
object OrbGesture {
    enum class Size { BIG, MINI }
    enum class Action { NONE, TAP, DRAG, LONG_PRESS }

    /** ضریب پیش‌بینی مقصد پرتاب (ثانیه × سرعت) */
    const val FLING_FACTOR = 0.12f

    fun toggle(s: Size): Size = if (s == Size.BIG) Size.MINI else Size.BIG

    fun beyondSlop(dx: Float, dy: Float, slop: Float): Boolean = dx * dx + dy * dy > slop * slop

    /**
     * تصمیم هنگام برداشتن انگشت. long-press همان لحظه اجرا شده؛ بعد از کشیدن هیچ تپی ثبت نمی‌شود.
     * گوی بزرگ کشیده نمی‌شود: حرکت بیش از slop فقط تپ را لغو می‌کند.
     */
    fun decide(moved: Boolean, longPressed: Boolean, mini: Boolean): Action = when {
        longPressed -> Action.LONG_PRESS
        moved && mini -> Action.DRAG
        moved -> Action.NONE
        else -> Action.TAP
    }

    /** لبه‌ی مقصد (چپ = true) با توجه به سرعت پرتاب */
    fun snapLeft(centerX: Float, velocityX: Float, screenW: Int): Boolean = centerX + velocityX * FLING_FACTOR < screenW / 2f

    /** x پنجره‌ی گوی کوچک کنار لبه، داخل حاشیه‌ی امن */
    fun edgeX(left: Boolean, screenW: Int, size: Int, insetLeft: Int, insetRight: Int, margin: Int): Int =
        if (left) insetLeft + margin else screenW - insetRight - margin - size

    fun clampY(y: Int, size: Int, screenH: Int, insetTop: Int, insetBottom: Int, margin: Int): Int {
        val min = insetTop + margin
        val max = (screenH - insetBottom - margin - size).coerceAtLeast(min)
        return y.coerceIn(min, max)
    }

    /** y مقصد بعد از پرتاب عمودی */
    fun flingY(y: Int, velocityY: Float, size: Int, screenH: Int, insetTop: Int, insetBottom: Int, margin: Int): Int =
        clampY((y + velocityY * FLING_FACTOR).toInt(), size, screenH, insetTop, insetBottom, margin)
}
