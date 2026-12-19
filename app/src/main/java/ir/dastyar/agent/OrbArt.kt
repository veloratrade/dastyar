package ir.dastyar.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory

/**
 * 2.26 (#3): آرت‌ورک گوی انتخاب‌شده در تنظیمات برای همه‌ی گوی‌ها (خانه، سرصفحه‌ی کار، گوی شناور، پیش‌نمایش).
 * تصویر یک بار برای هر (گوی، اندازه) خوانده و شفاف می‌شود (OrbPixels) و در حافظه‌ی کوچک نگه داشته می‌شود.
 * هر بار انتخاب عوض شود، [listeners] خبر می‌گیرند تا گوی‌های روی صفحه همان لحظه عوض شوند.
 */
object OrbArt {
    fun res(id: String): Int = when (OrbCatalog.normalize(id)) {
        "crescent_glass" -> R.drawable.velora_orb_crescent_glass
        "frosted" -> R.drawable.velora_orb_frosted
        "crystal" -> R.drawable.velora_orb_crystal
        "violet" -> R.drawable.velora_orb_violet
        "rosegold" -> R.drawable.velora_orb_rosegold
        "nightsky" -> R.drawable.velora_orb_nightsky
        "silk_pearl" -> R.drawable.velora_orb_silk_pearl
        "silk_champagne" -> R.drawable.velora_orb_silk_champagne
        "silk_rosegold" -> R.drawable.velora_orb_silk_rosegold
        "silk_violet" -> R.drawable.velora_orb_silk_violet
        "silk_aqua" -> R.drawable.velora_orb_silk_aqua
        "silk_black" -> R.drawable.velora_orb_silk_black
        "cres_liquidgold" -> R.drawable.velora_orb_cres_liquidgold
        "cres_thin" -> R.drawable.velora_orb_cres_thin
        "cres_ribbon" -> R.drawable.velora_orb_cres_ribbon
        "cres_iridescent" -> R.drawable.velora_orb_cres_iridescent
        "cres_champagne" -> R.drawable.velora_orb_cres_champagne
        "cres_violetgold" -> R.drawable.velora_orb_cres_violetgold
        else -> R.drawable.velora_orb_smoke
    }

    val listeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()

    /** گوی فعلی (از تنظیمات) */
    fun currentId(): String = try { OrbCatalog.normalize(DastyarApp.app.prefs.orbStyle) } catch (_: Throwable) { OrbCatalog.DEFAULT }

    fun select(id: String) {
        DastyarApp.app.prefs.orbStyle = OrbCatalog.normalize(id)
        notifyChanged()
    }

    /** رنگ گوی [orb] (ردیف رنگ، #4) */
    fun tintOf(orb: String): String = try { DastyarApp.app.prefs.orbTint(orb) } catch (_: Throwable) { OrbTint.ORIGINAL }

    fun setTint(orb: String, tint: String) {
        DastyarApp.app.prefs.setOrbTint(orb, tint)
        notifyChanged()
    }

    fun notifyChanged() = listeners.forEach { try { it() } catch (_: Throwable) {} }

    /** سقف حافظه‌ی کش (۱۹ کاشی کوچک + چند گوی بزرگ) */
    private const val MAX_BYTES = 24L * 1024 * 1024
    private val cache = object : LinkedHashMap<String, Bitmap>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean =
            size > 1 && values.sumOf { it.byteCount.toLong() } > MAX_BYTES
    }

    /** اندازه‌ها به پله‌های ۶۴ پیکسلی گرد می‌شوند تا تغییر کوچک اندازه دوباره پردازش نخواهد. */
    private fun bucket(px: Int) = ((px.coerceIn(48, 1024) + 63) / 64) * 64

    /** بیت‌مپ شفاف گوی [id] در اندازه‌ی تقریبی [sizePx] (مربع). */
    @Synchronized
    fun bitmap(ctx: Context, id: String = currentId(), sizePx: Int, tint: String = tintOf(id)): Bitmap? {
        val s = bucket(sizePx)
        val key = "${OrbCatalog.normalize(id)}|$tint|$s"
        cache[key]?.let { return it }
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(ctx.resources, res(id), opts)
            var sample = 1
            while (opts.outWidth / (sample * 2) >= s) sample *= 2
            val raw = BitmapFactory.decodeResource(ctx.resources, res(id), BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
                ?: return null
            val scaled = if (raw.width != s) Bitmap.createScaledBitmap(raw, s, s, true).also { if (it !== raw) raw.recycle() } else raw
            val px = IntArray(s * s)
            scaled.getPixels(px, 0, s, 0, 0, s, s)
            OrbPixels.process(px, s, s, OrbTint.matrix(tint))
            val out = Bitmap.createBitmap(px, s, s, Bitmap.Config.ARGB_8888)
            if (scaled !== out) scaled.recycle()
            cache[key] = out
            out
        } catch (_: Throwable) { null }
    }
}
