package ir.dastyar.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * ۲.۲۹.۲: شخصی‌سازی («شخصی‌سازی»، به سبک تلگرام) — design/personalize/SPEC.md + personalize.json.
 * ذخیره در SharedPreferences «velora_prefs» (رمزگذاری‌نشده؛ فقط ظاهر است). رنگ اصلی (Accent) با جابه‌جایی فام
 * خانواده‌ی طلایی روی همه‌ی هنرهای vl_* اعمال می‌شود (همان recolor در personalize.py) و نتیجه در cacheDir ذخیره می‌شود.
 */
object VeloraLook {
    enum class Accent(val id: String, val label: String, val hue: Float, val satMul: Float, val valMul: Float) {
        GOLD("gold", "طلایی", 36f, 1.0f, 1.0f),
        ROSE("rose", "رزگلد", 8f, 0.62f, 1.02f),
        PLATINUM("platinum", "پلاتینی", 215f, 0.07f, 1.06f),
        EMERALD("emerald", "زمردی", 150f, 0.85f, 0.92f),
        SAPPHIRE("sapphire", "یاقوتی", 218f, 0.85f, 1.0f);
        companion object { fun of(id: String?) = values().firstOrNull { it.id == id } ?: GOLD }
    }

    class Preset(val id: String, val label: String, val kind: String, val from: Int, val to: Int)
    private fun rgb(r: Int, g: Int, b: Int) = Color.rgb(r, g, b)
    val PRESETS = listOf(
        Preset("night_gold", "شب طلایی", "radial", rgb(58, 40, 14), rgb(4, 3, 2)),
        Preset("midnight", "نیمه‌شب", "linear", rgb(14, 22, 48), rgb(2, 3, 8)),
        Preset("emerald", "زمرد تیره", "linear", rgb(8, 44, 32), rgb(2, 6, 5)),
        Preset("burgundy", "آلبالویی", "radial", rgb(70, 14, 26), rgb(6, 2, 3)),
        Preset("graphite", "گرافیت", "solid", rgb(26, 26, 28), rgb(26, 26, 28)),
        Preset("black", "مشکی", "solid", rgb(0, 0, 0), rgb(0, 0, 0))
    )
    const val BLUR_MAX_DP = 30f

    data class Look(
        val chatBg: String = "default", val photoPath: String? = null, val blurPct: Int = 40, val dimPct: Int = 55,
        val bubblePct: Int = 85, val accent: Accent = Accent.GOLD
    )

    private const val FILE = "velora_prefs"
    fun load(ctx: Context): Look {
        val p = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return Look(
            chatBg = p.getString("chat_bg", "default") ?: "default",
            photoPath = p.getString("chat_bg_photo", null),
            blurPct = p.getInt("chat_bg_blur_pct", 40).coerceIn(0, 100),
            dimPct = p.getInt("chat_bg_dim_pct", 55).coerceIn(0, 85),
            bubblePct = p.getInt("bubble_opacity_pct", 85).coerceIn(40, 100),
            accent = Accent.of(p.getString("accent", "gold"))
        ).let { if (it.chatBg == "photo" && (it.photoPath == null || !File(it.photoPath).exists())) it.copy(chatBg = "default") else it }
    }

    fun save(ctx: Context, l: Look) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString("chat_bg", l.chatBg).putString("chat_bg_photo", l.photoPath)
            .putInt("chat_bg_blur_pct", l.blurPct).putInt("chat_bg_dim_pct", l.dimPct)
            .putInt("bubble_opacity_pct", l.bubblePct).putString("accent", l.accent.id).apply()
    }

    // ───────── رنگ اصلی: جابه‌جایی فام طلایی (personalize.py → recolor)
    private const val GOLD_H = 36f / 360f * 255f

    /** یک پیکسل ARGB؛ آلفا دست نمی‌خورد. همان وزن «چقدر طلایی است» و همان نگاشت HSV پیش‌نمایش. */
    fun recolorPixel(argb: Int, a: Accent): Int {
        if (a == Accent.GOLD) return argb
        val r = (argb shr 16) and 255; val g = (argb shr 8) and 255; val b = argb and 255
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
        if (mx == 0) return argb
        val diff = (mx - mn).toFloat()
        val s = diff / mx
        if (s <= 0.12f) return argb
        var hDeg = when {
            diff == 0f -> 0f
            mx == r -> 60f * (g - b) / diff
            mx == g -> 120f + 60f * (b - r) / diff
            else -> 240f + 60f * (r - g) / diff
        }
        if (hDeg < 0) hDeg += 360f
        val h = hDeg * 256f / 360f
        val dh = abs(h - GOLD_H)
        val w = ((1f - (dh - 20f) / 10f).coerceIn(0f, 1f)) * (((s - 0.12f) / 0.15f).coerceIn(0f, 1f))
        if (w <= 0f) return argb
        var nh = a.hue / 360f * 255f + (h - GOLD_H) * 0.5f
        nh = ((nh % 256f) + 256f) % 256f
        val ns = (s * a.satMul).coerceIn(0f, 1f)
        val nv = (mx / 255f * a.valMul).coerceIn(0f, 1f)
        val outDeg = nh.toInt() * 360f / 256f
        // HSV → RGB (بدون JNI؛ برای هر پیکسل)
        val hh = outDeg / 60f; val i = hh.toInt() % 6; val f = hh - hh.toInt()
        val p = nv * (1 - ns); val q = nv * (1 - ns * f); val t = nv * (1 - ns * (1 - f))
        val (fr, fg, fb) = when (i) { 0 -> Triple(nv, t, p); 1 -> Triple(q, nv, p); 2 -> Triple(p, nv, t); 3 -> Triple(p, q, nv); 4 -> Triple(t, p, nv); else -> Triple(nv, p, q) }
        val oR = (r * (1 - w) + fr * 255f * w).roundToInt().coerceIn(0, 255)
        val oG = (g * (1 - w) + fg * 255f * w).roundToInt().coerceIn(0, 255)
        val oB = (b * (1 - w) + fb * 255f * w).roundToInt().coerceIn(0, 255)
        return (argb and -0x1000000) or (oR shl 16) or (oG shl 8) or oB
    }

    fun recolor(src: Bitmap, a: Accent): Bitmap {
        if (a == Accent.GOLD) return src
        val w = src.width; val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) { val p = px[i]; if ((p ushr 24) != 0) px[i] = recolorPixel(p, a) }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** رنگ اصلی برای خط‌ها و آیکون‌های برداری (طلایی پایه‌ی آیکون‌ها ۲۴۰،۱۹۶،۹۲) */
    fun color(a: Accent, base: Int = Color.rgb(240, 196, 92)): Int = recolorPixel(base or (0xFF shl 24), a)

    // ───────── کش هنرها
    private val mem = HashMap<String, Bitmap>()

    /** هنر vl_* با رنگ اصلی؛ رنگ‌آمیزی یک بار و ذخیره در cacheDir/accent/<accent>/ */
    @Synchronized fun art(ctx: Context, res: Int, a: Accent = load(ctx).accent): Bitmap {
        val name = try { ctx.resources.getResourceEntryName(res) } catch (_: Exception) { res.toString() }
        val key = "${a.id}/$name"
        mem[key]?.let { return it }
        val opts = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bm: Bitmap = if (a == Accent.GOLD) BitmapFactory.decodeResource(ctx.resources, res, opts) else {
            val f = File(ctx.cacheDir, "accent/${a.id}/$name.png")
            (if (f.exists()) BitmapFactory.decodeFile(f.path, opts) else null) ?: recolor(BitmapFactory.decodeResource(ctx.resources, res, opts), a).also { out ->
                try { f.parentFile?.mkdirs(); f.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) } } catch (_: Exception) {}
            }
        }
        mem[key] = bm
        return bm
    }

    @Synchronized fun clearMemory() { mem.clear() }

    /** همه‌ی هنرهای دو صفحه را برای این رنگ از پیش آماده می‌کند (در پس‌زمینه بعد از انتخاب رنگ). */
    val ALL_ART = intArrayOf(
        R.drawable.vl_bg_header, R.drawable.vl_bg_mid, R.drawable.vl_bg_swoosh, R.drawable.vl_btn_settings, R.drawable.vl_btn_chat,
        R.drawable.vl_emblem_brand, R.drawable.vl_emblem, R.drawable.vl_wordmark, R.drawable.vl_rule_l, R.drawable.vl_rule_r,
        R.drawable.vl_card_weather, R.drawable.vl_card_clock, R.drawable.vl_card_music, R.drawable.vl_card_alarm,
        R.drawable.vl_wx_moon, R.drawable.vl_wx_sun, R.drawable.vl_play_disc, R.drawable.vl_sc_msg, R.drawable.vl_sc_msg_label,
        R.drawable.vl_sc_alarm, R.drawable.vl_sc_alarm_label, R.drawable.vl_sc_music, R.drawable.vl_sc_music_label,
        R.drawable.vl_sc_call, R.drawable.vl_sc_call_label, R.drawable.vl_capsule, R.drawable.vl_ring, R.drawable.vl_glyph_mic,
        R.drawable.vl_pill, R.drawable.vl_chat_art
    )

    fun warm(ctx: Context, a: Accent) { ALL_ART.forEach { art(ctx, it, a) } }

    // ───────── پس‌زمینه‌ی گفت‌وگو
    fun presetBitmap(p: Preset, w: Int, h: Int): Bitmap {
        val bw = max(1, w / 4); val bh = max(1, h / 4)
        val px = IntArray(bw * bh)
        val rnd = java.util.Random(1)
        for (y in 0 until bh) for (x in 0 until bw) {
            val t = when (p.kind) {
                "solid" -> 0f
                "linear" -> ((y.toFloat() / bh) * 0.8f + (x.toFloat() / bw) * 0.2f).coerceIn(0f, 1f)
                else -> (Math.hypot(((x - bw * .7) / bw), ((y - bh * .25) / bh)).toFloat() * 1.4f).coerceIn(0f, 1f)
            }
            fun ch(sh: Int): Int {
                val a = (p.from shr sh) and 255; val b = (p.to shr sh) and 255
                return (a * (1 - t) + b * t + rnd.nextGaussian().toFloat() * 1.2f).roundToInt().coerceIn(0, 255)
            }
            px[y * bw + x] = Color.rgb(ch(16), ch(8), ch(0))
        }
        return Bitmap.createScaledBitmap(Bitmap.createBitmap(px, bw, bh, Bitmap.Config.ARGB_8888), w, h, true)
    }

    /** عکس کاربر: پر کردن قاب (cover)، محو (۰–۳۰dp)، تیرگی، و سایه‌ی ثابت بالا ۱۸٪ / پایین ۱۵٪ (هرگز رنگ‌آمیزی نمی‌شود). */
    fun photoBitmap(path: String, w: Int, h: Int, blurPct: Int, dimPct: Int, density: Float): Bitmap? {
        val src = try { BitmapFactory.decodeFile(path) } catch (_: Throwable) { null } ?: return null
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val k = max(w.toFloat() / src.width, h.toFloat() / src.height)
        val sw = (w / k).roundToInt(); val sh = (h / k).roundToInt()
        val sx = (src.width - sw) / 2; val sy = (src.height - sh) / 2
        val radius = blurPct / 100f * BLUR_MAX_DP * density
        if (radius > 0.5f) {
            // محو: کوچک کردن ← سه گذر جعبه‌ای ← بزرگ کردن (برابر Gaussian با سیگمای radius/2)
            val sigma = radius / 2f
            val f = max(1f, sigma / 3f)
            val dw = max(8, (w / f).roundToInt()); val dh = max(8, (h / f).roundToInt())
            val small = Bitmap.createBitmap(dw, dh, Bitmap.Config.ARGB_8888)
            Canvas(small).drawBitmap(src, Rect(sx, sy, sx + sw, sy + sh), Rect(0, 0, dw, dh), Paint(Paint.FILTER_BITMAP_FLAG))
            boxBlur(small, sigma / f)
            c.drawBitmap(small, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        } else c.drawBitmap(src, Rect(sx, sy, sx + sw, sy + sh), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        c.drawColor(Color.argb((255 * dimPct / 100f).roundToInt(), 0, 0, 0))
        val p = Paint()
        val t = (h * .18f)
        p.shader = android.graphics.LinearGradient(0f, 0f, 0f, t, Color.argb(115, 0, 0, 0), Color.TRANSPARENT, android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), t, p)
        val b0 = h * .85f
        p.shader = android.graphics.LinearGradient(0f, b0, 0f, h.toFloat(), Color.TRANSPARENT, Color.argb(128, 0, 0, 0), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, b0, w.toFloat(), h.toFloat(), p)
        return out
    }

    /** Gaussian تقریبی: سه گذر جعبه‌ای افقی و عمودی */
    fun boxBlur(bm: Bitmap, sigma: Float) {
        if (sigma < 0.5f) return
        val w = bm.width; val h = bm.height
        val px = IntArray(w * h); bm.getPixels(px, 0, w, 0, 0, w, h)
        val r = max(1, ((Math.sqrt(12.0 * sigma * sigma / 3 + 1) - 1) / 2).roundToInt())
        val tmp = IntArray(w * h)
        repeat(3) { pass(px, tmp, w, h, r, true); pass(tmp, px, w, h, r, false) }
        bm.setPixels(px, 0, w, 0, 0, w, h)
    }

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horiz: Boolean) {
        val n = if (horiz) w else h; val lines = if (horiz) h else w
        val win = 2 * r + 1
        for (l in 0 until lines) {
            var sa = 0; var sr = 0; var sg = 0; var sb = 0
            fun at(i: Int): Int { val j = i.coerceIn(0, n - 1); return if (horiz) src[l * w + j] else src[j * w + l] }
            for (i in -r..r) { val p = at(i); sa += p ushr 24; sr += (p shr 16) and 255; sg += (p shr 8) and 255; sb += p and 255 }
            for (i in 0 until n) {
                val o = if (horiz) l * w + i else i * w + l
                dst[o] = ((sa / win) shl 24) or ((sr / win) shl 16) or ((sg / win) shl 8) or (sb / win)
                val pin = at(i + r + 1); val pout = at(i - r)
                sa += (pin ushr 24) - (pout ushr 24); sr += ((pin shr 16) and 255) - ((pout shr 16) and 255)
                sg += ((pin shr 8) and 255) - ((pout shr 8) and 255); sb += (pin and 255) - (pout and 255)
            }
        }
    }

    /**
     * عکس انتخاب‌شده از Photo Picker را فوراً کپی و کوچک می‌کند (بلندترین ضلع ≤ ۱۴۴۰) تا مجوز URI منقضی شود و مهم نباشد.
     * ۲.۲۹.۳: هر بار نام یکتا (`chat_bg_<زمان>.jpg`) و حذف عکس قبلی ← `Look` عوض می‌شود، MainActivity دوباره ساخته می‌شود و
     * کلید کش پس‌زمینه‌ی گفت‌وگو (مسیر) تازه است؛ قبلاً همان `chat_bg.jpg` بازنویسی می‌شد و عکس دوم تا اجرای دوباره دیده نمی‌شد.
     * چرخش EXIF (عکس دوربین که «خوابیده» ذخیره شده) اعمال می‌شود.
     */
    fun importPhoto(ctx: Context, uri: Uri, now: Long = System.currentTimeMillis()): String? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1440) sample *= 2
        val bm = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
        if (bm == null) null else {
            val orientation = try { ctx.contentResolver.openInputStream(uri)?.use { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) } ?: 1 } catch (_: Throwable) { 1 }
            val rotated = applyExif(bm, orientation)
            val k = min(1f, 1440f / max(rotated.width, rotated.height))
            val scaled = if (k < 1f) Bitmap.createScaledBitmap(rotated, (rotated.width * k).roundToInt(), (rotated.height * k).roundToInt(), true) else rotated
            val f = File(ctx.filesDir, photoName(now))
            f.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            // عکس‌های قبلی (و chat_bg.jpg قدیمی) پاک شوند
            ctx.filesDir.listFiles()?.filter { it.name != f.name && isPhotoName(it.name) }?.forEach { try { it.delete() } catch (_: Throwable) {} }
            f.path
        }
    } catch (_: Exception) { null }

    fun photoName(now: Long) = "chat_bg_$now.jpg"
    fun isPhotoName(n: String) = n == "chat_bg.jpg" || Regex("chat_bg_\\d+\\.jpg").matches(n)

    /** ExifInterface.ORIENTATION_* ← [چرخش درجه، آینه‌ی افقی] (منطق خالص، با تست) */
    fun exifTransform(orientation: Int): Pair<Int, Boolean> = when (orientation) {
        2 -> 0 to true; 3 -> 180 to false; 4 -> 180 to true
        5 -> 90 to true; 6 -> 90 to false; 7 -> 270 to true; 8 -> 270 to false
        else -> 0 to false
    }

    fun applyExif(bm: Bitmap, orientation: Int): Bitmap {
        val (deg, flip) = exifTransform(orientation)
        if (deg == 0 && !flip) return bm
        val m = android.graphics.Matrix()
        // ترتیب مثل Glide/ExifInterface: اول چرخش، بعد آینه (TRANSPOSE=۵: ۹۰° + آینه، TRANSVERSE=۷: ۲۷۰° + آینه)
        if (deg != 0) m.postRotate(deg.toFloat())
        if (flip) m.postScale(-1f, 1f)
        return Bitmap.createBitmap(bm, 0, 0, bm.width, bm.height, m, true)
    }
}
