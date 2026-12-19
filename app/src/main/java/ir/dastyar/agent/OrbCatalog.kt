package ir.dastyar.agent

/**
 * 2.26 (#3): ۱۹ گوی قابل انتخاب ولورا (فایل‌های velora_orb_*.webp در drawable-nodpi، ۱۰۲۴px روی زمینه‌ی مشکی).
 * منطق خالص (بدون اندروید، با تست): فهرست، گروه‌ها، نام فارسی و پیش‌فرض (دود طلایی).
 */
object OrbCatalog {
    enum class Group(val fa: String) {
        SIGNATURE("گوی‌های امضا"),
        SILK("گوی‌های ابریشمی"),
        CRESCENT("گوی‌های هلالی")
    }

    data class Orb(val id: String, val fa: String, val group: Group) {
        /** نام منبع drawable: velora_orb_<id> */
        val resName: String get() = "velora_orb_$id"
    }

    /** پیش‌فرض: دود طلایی (velora_orb_smoke.webp) */
    const val DEFAULT = "smoke"

    val ALL: List<Orb> = listOf(
        // ۷ گوی امضا
        Orb("crescent_glass", "هلال طلایی شیشه‌ای", Group.SIGNATURE),
        Orb("frosted", "شیشه‌ی مات", Group.SIGNATURE),
        Orb("crystal", "کریستال", Group.SIGNATURE),
        Orb("violet", "بنفش", Group.SIGNATURE),
        Orb("rosegold", "رزگلد", Group.SIGNATURE),
        Orb("nightsky", "آسمان شب", Group.SIGNATURE),
        Orb("smoke", "دود طلایی", Group.SIGNATURE),
        // ۶ گوی ابریشمی
        Orb("silk_pearl", "مرواریدی", Group.SILK),
        Orb("silk_champagne", "شامپاینی", Group.SILK),
        Orb("silk_rosegold", "رزگلد", Group.SILK),
        Orb("silk_violet", "بنفش", Group.SILK),
        Orb("silk_aqua", "فیروزه‌ای", Group.SILK),
        Orb("silk_black", "مشکی-طلایی", Group.SILK),
        // ۶ گوی هلالی
        Orb("cres_liquidgold", "طلای مایع", Group.CRESCENT),
        Orb("cres_thin", "هلال باریک", Group.CRESCENT),
        Orb("cres_ribbon", "روبان", Group.CRESCENT),
        Orb("cres_iridescent", "صدفی", Group.CRESCENT),
        Orb("cres_champagne", "شامپاینی", Group.CRESCENT),
        Orb("cres_violetgold", "بنفش-طلایی", Group.CRESCENT)
    )

    fun byId(id: String?): Orb = ALL.firstOrNull { it.id == id } ?: ALL.first { it.id == DEFAULT }

    fun inGroup(g: Group): List<Orb> = ALL.filter { it.group == g }

    /** شناسه‌ی معتبر (شناسه‌ی ناشناخته یا خالی ← پیش‌فرض) */
    fun normalize(id: String?): String = byId(id?.trim()).id
}

/**
 * پیکسل‌های گوی: تصویرها روی زمینه‌ی مشکی‌اند؛ برای نشستن روی هر زمینه‌ای (از جمله گوی شناور روی اپ‌های دیگر)
 * مشکی به شفافیت تبدیل می‌شود («unscreen»: آلفا = روشن‌ترین کانال) و لبه‌ی مربع با یک vignette گرد نرم محو می‌شود.
 * روی زمینه‌ی مشکی نتیجه همان تصویر اصلی است.
 */
object OrbPixels {
    /** زیر این روشنایی (نویز زمینه‌ی مشکی) کاملاً شفاف */
    const val FLOOR = 6

    /**
     * [px] پیکسل‌های ARGB (در جا عوض می‌شوند)، [w]×[h]. [matrix] اختیاری: ColorMatrix اندروید (۴×۵، ردیف‌به‌ردیف) که پیش از
     * unscreen روی RGB اعمال می‌شود.
     */
    fun process(px: IntArray, w: Int, h: Int, matrix: FloatArray? = null) {
        val cx = (w - 1) / 2f; val cy = (h - 1) / 2f
        val half = minOf(w, h) / 2f
        val r0 = half * 0.90f; val r1 = half * 0.995f
        for (y in 0 until h) {
            val dy = y - cy
            for (x in 0 until w) {
                val i = y * w + x
                val c = px[i]
                var r = (c shr 16) and 0xFF; var g = (c shr 8) and 0xFF; var b = c and 0xFF
                if (matrix != null) {
                    val nr = matrix[0] * r + matrix[1] * g + matrix[2] * b + matrix[4]
                    val ng = matrix[5] * r + matrix[6] * g + matrix[7] * b + matrix[9]
                    val nb = matrix[10] * r + matrix[11] * g + matrix[12] * b + matrix[14]
                    r = nr.toInt().coerceIn(0, 255); g = ng.toInt().coerceIn(0, 255); b = nb.toInt().coerceIn(0, 255)
                }
                val dx = x - cx
                val d = kotlin.math.sqrt(dx * dx + dy * dy)
                val vig = when {
                    d <= r0 -> 1f
                    d >= r1 -> 0f
                    else -> { val q = (r1 - d) / (r1 - r0); q * q * (3 - 2 * q) }
                }
                val m = maxOf(r, maxOf(g, b))
                val a = (((m - FLOOR).coerceAtLeast(0) * 255f / (255 - FLOOR)) * vig).toInt().coerceIn(0, 255)
                px[i] = if (a == 0 || m == 0) 0 else {
                    // رنگ بدون پیش‌ضرب: کانال‌ها نسبت به روشن‌ترین کانال (روی مشکی همان رنگ اصلی برمی‌گردد)
                    val k = 255f / m
                    (a shl 24) or ((r * k).toInt().coerceIn(0, 255) shl 16) or ((g * k).toInt().coerceIn(0, 255) shl 8) or (b * k).toInt().coerceIn(0, 255)
                }
            }
        }
    }
}
