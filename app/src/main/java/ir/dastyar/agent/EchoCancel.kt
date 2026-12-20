package ir.dastyar.agent

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * حذف پژواک صوتی (AEC) خالص کاتلین، برای وقتی که پخش‌کننده‌ی خود ولورا از بلندگو آهنگ پخش می‌کند.
 * ما خودمان PCM آهنگ را به AudioTrack می‌دهیم، پس «سیگنال مرجع» دقیق را داریم و می‌توانیم پژواک آن را از میکروفون کم کنیم،
 * بی‌آن‌که به AEC سخت‌افزاری گوشی (که معمولاً فقط برای تماس، نه موزیک، مرجع دارد) وابسته باشیم.
 *
 *  - [Fft]: FFT رادیکس-۲ درجا با جدول‌های از پیش ساخته (بدون تخصیص حافظه در هر قاب).
 *  - [BlockAec]: فیلتر تطبیقی بلوکی در حوزه‌ی فرکانس با بخش‌بندی (PBFDAF / MDF، overlap-save)،
 *    گام نرمال‌شده (NLMS) و کنترل گام «امن برای هم‌صحبتی» به روش Valin (تخمین نشت پژواک از همبستگی توان‌ها):
 *    وقتی کاربر هم‌زمان با آهنگ حرف می‌زند، خطا بزرگ ولی ناهمبسته با پژواک است، پس گام کوچک می‌شود و فیلتر خراب نمی‌شود.
 *  - [EchoSuppressor]: سرکوب پژواک باقی‌مانده (طیفی، با پنجره‌ی ریشه‌ی هنینگ و هم‌پوشانی ۵۰٪).
 *  - [DelayEstimator]: تخمین تأخیر میکروفون نسبت به مرجع با GCC-PHAT.
 *  - [AecStream]: همه با هم، روی جریان میکروفون با طول دلخواه هر خواندن (تأخیر ثابت دو بلوک).
 * همه منطق خالص‌اند و تست واحد دارند (EchoCancelTest).
 */
class Fft(val n: Int) {
    private val cosT = DoubleArray(n / 2)
    private val sinT = DoubleArray(n / 2)
    private val rev = IntArray(n)

    init {
        require(n >= 2 && (n and (n - 1)) == 0) { "n must be a power of two" }
        val bits = Integer.numberOfTrailingZeros(n)
        for (i in 0 until n / 2) { cosT[i] = cos(2 * PI * i / n); sinT[i] = sin(2 * PI * i / n) }
        for (i in 0 until n) rev[i] = Integer.reverse(i) ushr (32 - bits)
    }

    /** X[k] = Σ x[t]·e^(-2πikt/n) (بدون نرمال‌سازی) */
    fun forward(re: DoubleArray, im: DoubleArray) = transform(re, im, false)

    /** x[t] = (1/n)·Σ X[k]·e^(+2πikt/n) */
    fun inverse(re: DoubleArray, im: DoubleArray) {
        transform(re, im, true)
        val s = 1.0 / n
        for (i in 0 until n) { re[i] *= s; im[i] *= s }
    }

    private fun transform(re: DoubleArray, im: DoubleArray, inv: Boolean) {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) { val tr = re[i]; re[i] = re[j]; re[j] = tr; val ti = im[i]; im[i] = im[j]; im[j] = ti }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var i = 0
            while (i < n) {
                var k = 0
                for (j in i until i + half) {
                    val c = cosT[k]
                    val s = if (inv) sinT[k] else -sinT[k]
                    val l = j + half
                    val tr = re[l] * c - im[l] * s
                    val ti = re[l] * s + im[l] * c
                    re[l] = re[j] - tr; im[l] = im[j] - ti
                    re[j] += tr; im[j] += ti
                    k += step
                }
                i += size
            }
            size *= 2
        }
    }
}

/**
 * فیلتر تطبیقی بلوکی بخش‌بندی‌شده در حوزه‌ی فرکانس (overlap-save). طول دنباله‌ی پژواک = block × partitions نمونه
 * (۲۵۶ × ۱۶ در ۱۶ کیلوهرتز = ۲۵۶ میلی‌ثانیه).
 *
 * امنیت در هم‌صحبتی (کاربر هم‌زمان با آهنگ حرف می‌زند) با «دو فیلتر» (Ochiai/Speex): فیلتر پس‌زمینه همیشه با گام ثابت NLMS
 * یاد می‌گیرد (حتی نُت‌ها و بسامدهای تازه‌ی آهنگ را سریع)، و فقط وقتی چند بلوک پشت‌سرهم پژواک را بهتر از فیلتر اصلی حذف کرد
 * در فیلتر اصلی (خروجی) کپی می‌شود. وسط حرف کاربر، فیلتر پس‌زمینه خطای بیشتری دارد، پس فیلتر اصلی دست نمی‌خورد
 * و اگر پس‌زمینه منحرف شد، از روی فیلتر اصلی بازنشانی می‌شود.
 */
class BlockAec(val block: Int = 256, val partitions: Int = 16, private val step: Double = 0.5) {
    private val n = 2 * block
    private val fft = Fft(n)
    // فیلتر اصلی (خروجی) و پس‌زمینه (یادگیرنده)
    private val fRe = Array(partitions) { DoubleArray(n) }
    private val fIm = Array(partitions) { DoubleArray(n) }
    private val bRe = Array(partitions) { DoubleArray(n) }
    private val bIm = Array(partitions) { DoubleArray(n) }
    private val xRe = Array(partitions) { DoubleArray(n) }
    private val xIm = Array(partitions) { DoubleArray(n) }
    private var head = 0
    private val xTime = DoubleArray(n)
    private val power = DoubleArray(n)
    private val yRe = DoubleArray(n); private val yIm = DoubleArray(n)
    private val zRe = DoubleArray(n); private val zIm = DoubleArray(n)
    private val eRe = DoubleArray(n); private val eIm = DoubleArray(n)
    private val gRe = DoubleArray(n); private val gIm = DoubleArray(n)
    private val ePow = DoubleArray(n); private val yPow = DoubleArray(n)
    private val eSmooth = DoubleArray(n); private val ySmooth = DoubleArray(n)

    /** پژواک تخمینی فیلتر اصلی در همین بلوک (برای سرکوب پژواک باقی‌مانده) */
    val echoOut = DoubleArray(block)
    private val bgErr = DoubleArray(block)

    private var pey = 0.0
    private var pyy = 1.0
    /** سهم تخمینی پژواکی که فیلتر هنوز حذف نکرده (۰ تا ۱)، برای سرکوب پس‌ماند */
    var leak = 1.0
        private set
    private var better = 0
    private var constrainTurn = 0
    private var worse = 0
    /** چند بار فیلتر پس‌زمینه به فیلتر اصلی منتقل شد / از آن بازنشانی شد */
    var transfers = 0
        private set
    var restores = 0
        private set

    /** انرژی بلوک آخر: میکروفون، خروجی، مرجع، پژواک تخمینی */
    var lastMic = 0.0; private set
    var lastOut = 0.0; private set
    var lastRef = 0.0; private set
    var lastEcho = 0.0; private set

    fun reset() {
        for (k in 0 until partitions) {
            fRe[k].fill(0.0); fIm[k].fill(0.0); bRe[k].fill(0.0); bIm[k].fill(0.0); xRe[k].fill(0.0); xIm[k].fill(0.0)
        }
        xTime.fill(0.0); power.fill(0.0); eSmooth.fill(0.0); ySmooth.fill(0.0)
        pey = 0.0; pyy = 1.0; leak = 1.0; better = 0; worse = 0
        loaded = false
    }

    /**
     * ۲.۲۵.۲: هم‌صحبتی (DTD) تشخیص داده شد: فیلتر پس‌زمینه یاد نمی‌گیرد و چیزی به فیلتر اصلی منتقل نمی‌شود
     * (خروجی همان فیلتر اصلی است). وسط حرف کاربر NLMS «صدای کاربر» را پژواک یاد نمی‌گرفت ولی گام‌هایش هدر می‌رفت.
     */
    var freeze = false
    /** بلوک‌هایی که یادگیری به‌خاطر هم‌صحبتی متوقف بود */
    var frozenBlocks = 0
        private set
    /** فیلتر از یک ضبط قبلی (شروع گرم) آمده است */
    var loaded = false
        private set

    /** کپی فیلتر اصلی (برای شروع گرم ضبط بعدی) */
    fun snapshot(): Array<DoubleArray> = Array(2 * partitions) { if (it < partitions) fRe[it].copyOf() else fIm[it - partitions].copyOf() }

    /** شروع گرم: فیلتر اصلی و پس‌زمینه از [snap] */
    fun load(snap: Array<DoubleArray>) {
        if (snap.size != 2 * partitions || snap[0].size != n) return
        for (k in 0 until partitions) {
            System.arraycopy(snap[k], 0, fRe[k], 0, n); System.arraycopy(snap[partitions + k], 0, fIm[k], 0, n)
            System.arraycopy(snap[k], 0, bRe[k], 0, n); System.arraycopy(snap[partitions + k], 0, bIm[k], 0, n)
        }
        loaded = true
    }

    /**
     * جابه‌جایی فیلتر به اندازه‌ی [blocks] بخش (منفی = پژواک زودتر در فیلتر). وقتی هم‌ترازی مرجع چند بلوک عوض می‌شود،
     * فیلتر یادگرفته به‌جای پاک شدن جابه‌جا می‌شود (پس‌ماند کمتر از نیم بلوک را خود NLMS سریع درست می‌کند).
     */
    fun shiftPartitions(blocks: Int) {
        if (blocks == 0) return
        if (kotlin.math.abs(blocks) >= partitions) { reset(); return }
        fun sh(a: Array<DoubleArray>) {
            val tmp = Array(partitions) { a[it].copyOf() }
            for (k in 0 until partitions) {
                val from = k + blocks
                if (from in 0 until partitions) System.arraycopy(tmp[from], 0, a[k], 0, n) else a[k].fill(0.0)
            }
        }
        sh(fRe); sh(fIm); sh(bRe); sh(bIm)
        better = 0; worse = 0
    }

    /**
     * جابه‌جایی دقیق فیلتر به اندازه‌ی [samples] نمونه (مثبت = پژواک زودتر در فیلتر، وقتی مرجع همان‌قدر قدیمی‌تر داده می‌شود):
     * پاسخ ضربه‌ی هر دو فیلتر در حوزه‌ی زمان جابه‌جا و دوباره بخش‌بندی می‌شود (فیلترهای قیددار، پس دقیق است).
     */
    fun shiftSamples(samples: Int) {
        if (samples == 0) return
        if (kotlin.math.abs(samples) >= block * partitions) { reset(); return }
        val total = block * partitions
        val r = DoubleArray(n); val i = DoubleArray(n)
        fun sh(wr: Array<DoubleArray>, wi: Array<DoubleArray>) {
            val h = DoubleArray(total)
            for (k in 0 until partitions) {
                System.arraycopy(wr[k], 0, r, 0, n); System.arraycopy(wi[k], 0, i, 0, n)
                fft.inverse(r, i)
                System.arraycopy(r, 0, h, k * block, block)
            }
            for (k in 0 until partitions) {
                for (t in 0 until block) { val src = k * block + t + samples; r[t] = if (src in 0 until total) h[src] else 0.0 }
                for (t in block until n) r[t] = 0.0
                i.fill(0.0)
                fft.forward(r, i)
                System.arraycopy(r, 0, wr[k], 0, n); System.arraycopy(i, 0, wi[k], 0, n)
            }
        }
        sh(fRe, fIm); sh(bRe, bIm)
        better = 0; worse = 0
    }

    /** محل قله‌ی پاسخ ضربه‌ی فیلتر اصلی (نمونه)؛ ‎-1 اگر فیلتر خالی است */
    fun peakTap(): Int {
        val h = impulseResponse()
        var best = 0.0; var at = -1
        for (i in h.indices) { val a = kotlin.math.abs(h[i]); if (a > best) { best = a; at = i } }
        return if (best < 1e-6) -1 else at
    }

    private fun filter(wr: Array<DoubleArray>, wi: Array<DoubleArray>, outRe: DoubleArray, outIm: DoubleArray) {
        outRe.fill(0.0); outIm.fill(0.0)
        for (k in 0 until partitions) {
            val p = (head + k) % partitions
            val ar = wr[k]; val ai = wi[k]; val br = xRe[p]; val bi = xIm[p]
            for (f in 0 until n) {
                outRe[f] += ar[f] * br[f] - ai[f] * bi[f]
                outIm[f] += ar[f] * bi[f] + ai[f] * br[f]
            }
        }
        fft.inverse(outRe, outIm)
    }

    /**
     * یک بلوک: [mic] سیگنال میکروفون، [ref] مرجع هم‌ترازشده (همان زمان)، [out] میکروفون منهای پژواک تخمینی.
     * همه به طول [block] (out می‌تواند همان mic باشد).
     */
    fun process(mic: DoubleArray, ref: DoubleArray, out: DoubleArray) {
        val b = block
        System.arraycopy(xTime, b, xTime, 0, b)
        var sx = 0.0
        for (i in 0 until b) { xTime[b + i] = ref[i]; sx += ref[i] * ref[i] }
        head = (head - 1 + partitions) % partitions
        val hr = xRe[head]; val hi = xIm[head]
        System.arraycopy(xTime, 0, hr, 0, n); hi.fill(0.0)
        fft.forward(hr, hi)

        filter(fRe, fIm, yRe, yIm)   // فیلتر اصلی
        filter(bRe, bIm, zRe, zIm)   // پس‌زمینه
        var sy = 0.0; var sf = 0.0; var sb = 0.0; var sd = 0.0
        for (i in 0 until b) {
            val d = mic[i]
            val y = yRe[b + i]
            val ef = d - y
            val eb = d - zRe[b + i]
            echoOut[i] = y
            bgErr[i] = eb
            sd += d * d; sy += y * y; sf += ef * ef; sb += eb * eb
            out[i] = ef
        }
        lastMic = sd; lastOut = sf; lastRef = sx; lastEcho = sy

        val ss = 0.35 / partitions
        for (f in 0 until n) {
            val xf = hr[f] * hr[f] + hi[f] * hi[f]
            power[f] = (1 - ss) * power[f] + ss * xf
        }
        val farActive = sx > b * 4.0

        // نشت پژواک فیلتر اصلی (Valin): همبستگی تغییرات توان خطا با توان پژواک تخمینی
        eRe.fill(0.0, 0, b); gRe.fill(0.0, 0, b)
        for (i in 0 until b) { eRe[b + i] = out[i]; gRe[b + i] = echoOut[i] }
        eIm.fill(0.0); gIm.fill(0.0)
        fft.forward(eRe, eIm); fft.forward(gRe, gIm)
        var ehyh = 0.0; var yhyh = 0.0
        for (f in 0 until n) {
            ePow[f] = eRe[f] * eRe[f] + eIm[f] * eIm[f]
            yPow[f] = gRe[f] * gRe[f] + gIm[f] * gIm[f]
            val eh = ePow[f] - eSmooth[f]
            val yh = yPow[f] - ySmooth[f]
            ehyh += eh * yh; yhyh += yh * yh
            eSmooth[f] = 0.65 * eSmooth[f] + 0.35 * ePow[f]
            ySmooth[f] = 0.65 * ySmooth[f] + 0.35 * yPow[f]
        }
        if (farActive) {
            val alpha = 0.05
            pey = (1 - alpha) * pey + alpha * ehyh
            pyy = (1 - alpha) * pyy + alpha * yhyh
            if (pyy < 1.0) pyy = 1.0
            if (pey < MIN_LEAK * pyy) pey = MIN_LEAK * pyy
            if (pey > pyy) pey = pyy
            leak = pey / pyy
        }
        if (!farActive) return   // بدون مرجع چیزی برای یاد گرفتن نیست
        if (freeze) { frozenBlocks++; better = 0; return }

        // انتقال/بازنشانی بین دو فیلتر
        if (sb < TRANSFER_RATIO * sf && sd > b * 100.0) {
            if (++better >= TRANSFER_BLOCKS) {
                for (k in 0 until partitions) { System.arraycopy(bRe[k], 0, fRe[k], 0, n); System.arraycopy(bIm[k], 0, fIm[k], 0, n) }
                for (i in 0 until b) { out[i] = bgErr[i]; echoOut[i] = mic[i] - bgErr[i] }
                lastOut = sb; better = 0; transfers++
            }
        } else better = 0
        if (sb > RESTORE_RATIO * sf && sb > sd) {
            if (++worse >= RESTORE_BLOCKS) {
                for (k in 0 until partitions) { System.arraycopy(fRe[k], 0, bRe[k], 0, n); System.arraycopy(fIm[k], 0, bIm[k], 0, n) }
                worse = 0; restores++
                return
            }
        } else worse = 0

        // یادگیری پس‌زمینه: NLMS با گام ثابت و قید (گرادیان فقط نیمه‌ی اول در حوزه‌ی زمان)
        eRe.fill(0.0, 0, b)
        for (i in 0 until b) eRe[b + i] = bgErr[i]
        eIm.fill(0.0)
        fft.forward(eRe, eIm)
        val mu = step / partitions
        constrainTurn = (constrainTurn + 1) % CONSTRAIN_EVERY
        for (k in 0 until partitions) {
            val p = (head + k) % partitions
            val br = xRe[p]; val bi = xIm[p]
            for (f in 0 until n) {
                val r = mu / (power[f] + POWER_FLOOR)
                gRe[f] = (br[f] * eRe[f] + bi[f] * eIm[f]) * r
                gIm[f] = (br[f] * eIm[f] - bi[f] * eRe[f]) * r
            }
            // قید گرادیان (حذف نیمه‌ی دوم در حوزه‌ی زمان) گران است: هر بلوک فقط برای بخشی از بخش‌ها، به نوبت (مثل Speex MDF)
            if ((k + constrainTurn) % CONSTRAIN_EVERY == 0) {
                fft.inverse(gRe, gIm)
                for (i in b until n) gRe[i] = 0.0
                gIm.fill(0.0)
                fft.forward(gRe, gIm)
            }
            val ar = bRe[k]; val ai = bIm[k]
            for (f in 0 until n) { ar[f] += gRe[f]; ai[f] += gIm[f] }
        }
    }

    /** ضرایب فیلتر اصلی در حوزه‌ی زمان (برای تست/تشخیص): طول block×partitions */
    fun impulseResponse(): DoubleArray {
        val out = DoubleArray(block * partitions)
        val r = DoubleArray(n); val i = DoubleArray(n)
        for (k in 0 until partitions) {
            System.arraycopy(fRe[k], 0, r, 0, n); System.arraycopy(fIm[k], 0, i, 0, n)
            fft.inverse(r, i)
            System.arraycopy(r, 0, out, k * block, block)
        }
        return out
    }

    companion object {
        const val MIN_LEAK = 0.005
        private const val POWER_FLOOR = 1e3
        /** پس‌زمینه این‌قدر بهتر، این‌همه بلوک پشت‌سرهم → انتقال به فیلتر اصلی */
        private const val TRANSFER_RATIO = 0.8
        private const val TRANSFER_BLOCKS = 2
        /** پس‌زمینه این‌قدر بدتر (منحرف شده، مثلاً وسط حرف کاربر) → بازنشانی از فیلتر اصلی */
        private const val RESTORE_RATIO = 4.0
        private const val RESTORE_BLOCKS = 6
        /**
         * قید گرادیان برای ۱ از هر چند بخش در هر بلوک. ۱ = همه (امن‌ترین). با ۴ پردازنده نصف می‌شد ولی وسط هم‌صحبتی
         * فیلتر پس‌زمینه گاهی بخشی از صدای کاربر را «حذف» می‌کرد و به فیلتر اصلی منتقل می‌شد (تست EchoCancelTest)؛ پس همه.
         */
        private const val CONSTRAIN_EVERY = 1
    }
}

/**
 * سرکوب پژواک باقی‌مانده (بعد از فیلتر خطی): در هر بسامد، بهره‌ی وینر با تخمین «پژواک باقی‌مانده = نشت × پژواک تخمینی».
 * پنجره‌ی ریشه‌ی هنینگ با هم‌پوشانی ۵۰٪ (بازسازی کامل)، یک بلوک تأخیر.
 */
class EchoSuppressor(val block: Int = 256, private val floor: Double = 0.12, private val overEstimate: Double = 2.0) {
    private val n = 2 * block
    private val fft = Fft(n)
    private val win = DoubleArray(n) { sqrt(0.5 - 0.5 * cos(2 * PI * it / n)) }
    private val ePrev = DoubleArray(block); private val yPrev = DoubleArray(block)
    private val tail = DoubleArray(block)
    private val eRe = DoubleArray(n); private val eIm = DoubleArray(n)
    private val yRe = DoubleArray(n); private val yIm = DoubleArray(n)
    private val gain = DoubleArray(n) { 1.0 }
    private val echoPsd = DoubleArray(n)
    /** میانگین بهره‌ی بلوک آخر (۱ = بدون سرکوب) */
    var lastGain = 1.0
        private set

    fun reset() { ePrev.fill(0.0); yPrev.fill(0.0); tail.fill(0.0); gain.fill(1.0); echoPsd.fill(0.0); lastGain = 1.0 }

    /** [e] خروجی فیلتر خطی، [y] پژواک تخمینی همان بلوک، [leak] نشت؛ [out] (یک بلوک تأخیر) */
    fun process(e: DoubleArray, y: DoubleArray, leak: Double, out: DoubleArray) {
        val b = block
        for (i in 0 until b) {
            eRe[i] = ePrev[i] * win[i]; eRe[b + i] = e[i] * win[b + i]
            yRe[i] = yPrev[i] * win[i]; yRe[b + i] = y[i] * win[b + i]
        }
        System.arraycopy(e, 0, ePrev, 0, b); System.arraycopy(y, 0, yPrev, 0, b)
        eIm.fill(0.0); yIm.fill(0.0)
        fft.forward(eRe, eIm); fft.forward(yRe, yIm)
        val lk = max(leak, 0.02)
        var gs = 0.0
        for (f in 0 until n) {
            val ep = eRe[f] * eRe[f] + eIm[f] * eIm[f]
            val yp = (yRe[f] * yRe[f] + yIm[f] * yIm[f]) * lk * overEstimate
            // پژواک پس‌ماند کمی دنباله دارد (طنین اتاق)
            echoPsd[f] = max(yp, 0.6 * echoPsd[f])
            var g = 1.0 - echoPsd[f] / (ep + 1e-3)
            if (g < floor) g = floor
            // هموارسازی برای جلوگیری از «نویز موزیکال»
            gain[f] = if (g < gain[f]) g else 0.6 * gain[f] + 0.4 * g
            gs += gain[f]
            eRe[f] *= gain[f]; eIm[f] *= gain[f]
        }
        lastGain = gs / n
        fft.inverse(eRe, eIm)
        for (i in 0 until b) {
            out[i] = tail[i] + eRe[i] * win[i]
            tail[i] = eRe[b + i] * win[b + i]
        }
    }
}

/**
 * تأخیر میکروفون نسبت به مرجع با GCC-PHAT (همبستگی متقابل وزن‌دار با فاز).
 * [estimate] برمی‌گرداند میکروفون چند نمونه دیرتر از مرجع است (منفی = زودتر)، یا null اگر قله‌ی مطمئنی نبود.
 */
class DelayEstimator(val window: Int = 8192, val maxLag: Int = 4800, val minLag: Int = -1600) {
    private val n = Integer.highestOneBit(window * 2 - 1) shl 1
    private val fft = Fft(n)
    private val aRe = DoubleArray(n); private val aIm = DoubleArray(n)
    private val bRe = DoubleArray(n); private val bIm = DoubleArray(n)
    /** نسبت قله به میانگین قدر مطلق همبستگی در آخرین تخمین */
    var lastConfidence = 0.0
        private set

    fun estimate(mic: DoubleArray, ref: DoubleArray, minConfidence: Double = 6.0): Int? {
        require(mic.size >= window && ref.size >= window)
        var er = 0.0; var em = 0.0
        for (i in 0 until window) {
            aRe[i] = mic[mic.size - window + i]; bRe[i] = ref[ref.size - window + i]
            em += aRe[i] * aRe[i]; er += bRe[i] * bRe[i]
        }
        for (i in window until n) { aRe[i] = 0.0; bRe[i] = 0.0 }
        aIm.fill(0.0); bIm.fill(0.0)
        lastConfidence = 0.0
        if (er < window * 25.0 || em < window * 4.0) return null
        fft.forward(aRe, aIm); fft.forward(bRe, bIm)
        for (f in 0 until n) {
            // M · conj(R)
            val r = aRe[f] * bRe[f] + aIm[f] * bIm[f]
            val i = aIm[f] * bRe[f] - aRe[f] * bIm[f]
            val m = sqrt(r * r + i * i) + 1e-9
            aRe[f] = r / m; aIm[f] = i / m
        }
        fft.inverse(aRe, aIm)
        var best = Double.NEGATIVE_INFINITY; var bestLag = 0; var sum = 0.0; var cnt = 0
        for (lag in minLag..maxLag) {
            val v = aRe[if (lag >= 0) lag else n + lag]
            sum += kotlin.math.abs(v); cnt++
            if (v > best) { best = v; bestLag = lag }
        }
        val mean = sum / max(cnt, 1)
        lastConfidence = if (mean > 0) best / mean else 0.0
        return if (lastConfidence >= minConfidence) bestLag else null
    }
}

/**
 * ۲.۲۵.۲: تشخیص هم‌صحبتی (double talk) به روش Geigel با ضریب جفت‌شدگی یادگرفته (منطق خالص، با تست).
 * پژواکِ تنها هرگز از «بیشینه‌ی مرجعِ دامنه‌ی فیلتر × جفت‌شدگی» خیلی بلندتر نیست؛ صدای کاربر هست. جفت‌شدگی (بیشینه‌ی میکروفون ÷
 * بیشینه‌ی مرجع) با صدک ۷۵ بلوک‌های اخیرِ بی‌هم‌صحبتی یاد گرفته می‌شود.
 * هم‌صحبتی = میکروفون بیش از [ratio] برابر پیش‌بینی، با [hangBlocks] بلوک مهلت.
 */
class GeigelDtd(private val ratio: Double = 2.0, private val hangBlocks: Int = 10, private val historyBlocks: Int = 190, private val minRef: Double = 300.0) {
    private val ratios = ArrayDeque<Double>()
    private var hang = 0
    private var sinceSort = 0
    private var cached = -1.0
    var dt = false
        private set

    /** جفت‌شدگی یادگرفته (صدک [PCT])؛ ‎-1 هنوز نامعلوم */
    fun coupling(): Double {
        if (ratios.size < 12) return -1.0
        if (cached < 0 || sinceSort >= 8) { cached = ratios.sorted()[(ratios.size * PCT).toInt().coerceAtMost(ratios.size - 1)]; sinceSort = 0 }
        return cached
    }

    private var micFloor = -1.0
    private var dtRun = 0

    /** [micMax] بیشینه‌ی قدر مطلق میکروفون در بلوک؛ [refMax] بیشینه‌ی مرجع در دامنه‌ی فیلتر. true = هم‌صحبتی */
    fun feed(micMax: Double, refMax: Double): Boolean {
        if (refMax < minRef) {
            // کف میکروفون فقط وقتی ولورا ساکت است
            micFloor = if (micFloor < 0 || micMax < micFloor) micMax else micFloor * 1.005
            hang = 0; dt = false; dtRun = 0; return false
        }
        val r = micMax / refMax
        val c = coupling()
        val now = c > 0 && r > ratio * c
        dtRun = if (now) dtRun + 1 else 0
        // فقط بلوک‌هایی که پژواک واقعاً رسیده (بالای کف میکروفون) یاد گرفته می‌شوند: اول هر جمله پژواک هنوز نرسیده و
        // نسبتِ ~۰ جفت‌شدگی را صفر و همه‌چیز را «هم‌صحبتی» می‌کرد. هم‌صحبتیِ بیش از [MAX_DT_RUN] بلوک = جفت‌شدگی کم تخمین زده شده.
        val audible = micMax > 3.0 * (if (micFloor < 0) 50.0 else maxOf(micFloor, 30.0))
        if (audible && (!now || dtRun > MAX_DT_RUN || ratios.size < historyBlocks / 2)) { ratios.addLast(r); while (ratios.size > historyBlocks) ratios.removeFirst(); sinceSort++ }
        if (now) hang = hangBlocks else if (hang > 0) hang--
        dt = now || hang > 0
        return dt
    }

    fun reset() { ratios.clear(); hang = 0; dt = false; cached = -1.0; dtRun = 0 }

    companion object {
        const val MAX_DT_RUN = 60
        /** صدک نسبت‌های «فقط پژواک» به‌عنوان جفت‌شدگی (پوش گفتار مرجع نوسان دارد؛ صدک پایین همه‌چیز را هم‌صحبتی می‌کرد) */
        const val PCT = 0.75
    }
}

/**
 * ۲.۲۵.۲: قفل پایدار تأخیر (منطق خالص، با تست). تخمین‌های GCC-PHAT گاهی روی بازتاب‌ها یا قله‌های کاذب می‌پرند (لاگ ۲.۲۵.۱:
 * ۳۶ → ۱۱۲ → ۵۴ میلی‌ثانیه). اصلاح فقط وقتی پذیرفته می‌شود که [need] تخمین پشت‌سرهم در ±[agree] نمونه هم‌خوان باشند؛
 * بعد از قفل، تغییر فقط اگر بیش از [hysteresis] نمونه با قفل فعلی فاصله داشته باشد (لرزش کوچک نادیده).
 */
class DelayLock(private val need: Int = 2, private val agree: Int = 48, private val hysteresis: Int = 320, private val relockNeed: Int = 3) {
    private val recent = ArrayDeque<Int>()
    /** تأخیر قفل‌شده (نسبت به هدف)؛ null = هنوز قفل نشده */
    var locked: Int? = null
        private set
    var changes = 0
        private set

    /** [off] انحراف تخمین تازه از جای فعلی پژواک؛ اصلاحی که باید اعمال شود یا null */
    fun feed(off: Int): Int? {
        if (kotlin.math.abs(off) <= hysteresis) { recent.clear(); if (locked == null) locked = 0; return null }
        recent.addLast(off); while (recent.size > 4) recent.removeFirst()
        val n = if (changes == 0) need else relockNeed
        if (recent.size < n) return null
        val last = recent.toList().takeLast(n)
        if (last.maxOrNull()!! - last.minOrNull()!! > 2 * agree) return null
        val med = last.sorted()[n / 2]
        recent.clear(); locked = 0; changes++
        return med
    }

    fun reset() { recent.clear(); locked = null; changes = 0 }
}

/**
 * ۲.۲۵.۲: تشخیص «صدای کاربر بالای پژواک» با ویژگی‌های طیفی، وقتی حذف خطی پژواک کار نمی‌کند (منطق خالص، با تست).
 *
 * لاگ ۲.۲۵.۱ (SM-A266B): ERLE ≈ ۰ dB (بلندگوی کوچک با بلندی کامل غیرخطی است و میکروفون نزدیک اشباع)؛ آستانه‌ی انرژی تا
 * ۵۰۰۰-۱۰۰۰۰ بالا رفت و حرف کاربر «below» رد شد. این‌جا در هر بلوک، انرژی ۸ باند میکروفون با «پژواکِ پیش‌بینی‌شده‌ی همان باند»
 * = جفت‌شدگی یادگرفته‌ی باند × بیشینه‌ی انرژی مرجع در چند بلوکِ هم‌تراز (تأخیر + طنین) مقایسه می‌شود. بلندگوی گوشی زیر ~۳۰۰ هرتز
 * تقریباً صدایی ندارد و صدای ولورا (زن) زیروبم دیگری دارد، پس حرف کاربر در چند باند بیش از ۶ dB از پژواک پیش‌بینی‌شده بالاتر است
 * حتی وقتی کل انرژی‌اش از پژواک کمتر است. جفت‌شدگی هر باند با ردیابی صدک (۸۵٪) در بلوک‌های بی‌حرف یاد گرفته می‌شود و
 * بین ضبط‌ها می‌ماند ([couplingSnapshot]/[loadCoupling]).
 */
class NearEndDetector(val block: Int = 256, private val fs: Int = 16000) {
    companion object {
        val EDGES = doubleArrayOf(80.0, 200.0, 400.0, 700.0, 1100.0, 1700.0, 2600.0, 4000.0, 6500.0)
        const val BANDS = 8
        /** ۲.۳۲.۸: ۱۶ → ۲۴ بلوک (۳۸۴ میلی‌ثانیه) تا پنجره‌ی پیش از قفل تأخیر، تأخیرهای واقعی این گوشی (۱۲۸ میلی‌ثانیه) را بپوشاند */
        const val HIST = 24
        /** باند «صدادار» اگر میکروفون بیش از این ضریبِ پژواک پیش‌بینی‌شده + نویز باشد (~۸ dB) */
        const val EXCESS = 6.0
        const val NEED_BANDS = 2
        /** بازه‌ی دوره‌ی زیروبم (نمونه در ۱۶ کیلوهرتز): ۶۰ تا ~۳۳۰ هرتز */
        const val PITCH_MIN = 48
        const val PITCH_MAX = 266
        const val PITCH_SCORE = 0.45
        const val BIN_EXCESS = 4.0
        const val BIN_SHARE = 0.5
        const val REF_ACTIVE = 1e5
        /** پژواک تا این‌همه بلوک بعد از جای هم‌ترازشده (طنین اتاق + خطای هم‌ترازی پیش از قفل تأخیر) */
        const val SPREAD = 6
        /** بلوک‌های یادگیری اولیه که بی‌توجه به تشخیص یاد گرفته می‌شوند */
        const val WARM = 30
    }
    private val n = 2 * block
    private val fft = Fft(n)
    private val win = DoubleArray(block) { 0.5 - 0.5 * cos(2 * PI * it / (block - 1)) }
    private val re = DoubleArray(n); private val im = DoubleArray(n)
    private val binLo = IntArray(BANDS) { (EDGES[it] * n / fs).toInt().coerceAtLeast(1) }
    private val binHi = IntArray(BANDS) { (EDGES[it + 1] * n / fs).toInt().coerceAtMost(n / 2) }
    private val refHist = Array(HIST) { DoubleArray(BANDS) }
    private var refPos = 0
    private val mic = DoubleArray(BANDS)
    private val refMax = DoubleArray(BANDS)
    /** ۲.۳۲.۸: بیشینه‌ی مرجع در پنجره‌ی پیش‌بینی (پهن پیش از قفل تأخیر) */
    private val refMaxW = DoubleArray(BANDS)
    /** ۲.۳۲.۸: بلوک آخر با پنجره‌ی پهن (تأخیر هنوز اندازه گرفته نشده) تصمیم گرفت */
    var wideLast = false
        private set
    private val coupling = DoubleArray(BANDS) { -1.0 }
    private val noise = DoubleArray(BANDS) { -1.0 }
    private var learned = 0
    /** بلوک‌های پشت‌سرهم «صدای کاربر» با مرجع فعال (اگر خیلی طول بکشد جفت‌شدگی کم تخمین زده شده) */
    private var nearRun = 0

    /** نتیجه‌ی بلوک آخر */
    var near = false
        private set
    var bandsOver = 0
        private set
    /** بیشترین «اضافه بر پژواک» در باندها (dB) */
    var excessDb = 0.0
        private set
    var refActive = false
        private set
    /** «اضافه بر پژواک» هر باند در بلوک آخر (نسبت توان) */
    val lastExcess = DoubleArray(BANDS)
    val ready: Boolean get() = learned >= WARM

    private val half = n / 2
    private val refBins = Array(HIST) { DoubleArray(half + 1) }
    private val micBins = DoubleArray(half + 1)
    private val noiseBins = DoubleArray(half + 1) { -1.0 }
    private val predBins = DoubleArray(half + 1)
    private val bandOf = IntArray(half + 1) { k -> var b = -1; for (i in 0 until BANDS) if (k >= binLo[i] && k < binHi[i]) b = i; b }
    /** سهم انرژی میکروفون (۱۲۵ تا ۳۵۰۰ هرتز) در بسامدهایی که بیش از ۶ dB بالای پژواک پیش‌بینی‌شده‌اند (۰ تا ۱) */
    var binShare = 0.0
        private set

    private fun bands(x: DoubleArray, out: DoubleArray, bins: DoubleArray? = null) {
        for (i in 0 until block) { re[i] = x[i] * win[i]; im[i] = 0.0 }
        for (i in block until n) { re[i] = 0.0; im[i] = 0.0 }
        fft.forward(re, im)
        if (bins != null) for (k in 0..half) bins[k] = re[k] * re[k] + im[k] * im[k]
        for (b in 0 until BANDS) {
            var s = 0.0
            for (k in binLo[b] until binHi[b]) s += re[k] * re[k] + im[k] * im[k]
            out[b] = s
        }
    }

    /**
     * یک بلوک: [micB] میکروفون خام (پیش از AEC)، [refB] مرجعی که همین بلوک به AEC داده شد،
     * [lagBlocks] پژواکِ این مرجع چند بلوک بعد به میکروفون می‌رسد (هم‌ترازی AecStream).
     */
    /**
     * ۲.۳۲.۸: [aligned] = تأخیر پژواک در همین ضبط اندازه گرفته شده (قفل GCC). پیش از آن، پیش‌بینی پژواک بیشینه‌ی مرجع در کل بازه‌ی ممکن
     * (تا [HIST] بلوک) است، نه فقط [SPREAD] بلوک بعد از جای مُهرهای زمانی. لاگ ۱۹:۲۱:۰۴ ۲.۳۲.۷: تأخیر واقعی ۱۲۸ میلی‌ثانیه دیرتر از مُهرها
     * بود (قفل ۲ ثانیه بعد از تصمیم)، پژواک بیرون پنجره‌ی ۶ بلوکی افتاد و صدای خود ولورا «صدای کاربر» شد ⇒ قطع کاذب. یادگیری جفت‌شدگی
     * همان پنجره‌ی باریک قبلی را نگه می‌دارد (تا بعد از قفل پیش‌بینی کم‌تخمین نشود).
     */
    fun process(micB: DoubleArray, refB: DoubleArray, lagBlocks: Int, aligned: Boolean = true): Boolean {
        bands(refB, refHist[refPos], refBins[refPos]); System.arraycopy(refB, 0, refSamples[refPos], 0, block); refPos = (refPos + 1) % HIST
        bands(micB, mic, micBins)
        val hiK = if (aligned) (lagBlocks + SPREAD).coerceAtMost(HIST - 1) else HIST - 1
        wideLast = !aligned
        pitch(micB, lagBlocks, hiK)
        var refTot = 0.0
        for (b in 0 until BANDS) {
            var m = 0.0; var mw = 0.0
            for (k in (lagBlocks - 1).coerceAtLeast(0)..hiK) {
                val v = refHist[(refPos - 1 - k + 2 * HIST) % HIST][b]
                if (k <= lagBlocks + SPREAD && v > m) m = v
                if (v > mw) mw = v
            }
            refMax[b] = m; refMaxW[b] = mw; refTot += m
        }
        refActive = refTot > REF_ACTIVE * block
        // نویز: کمینه‌ی کندِ باندها
        for (b in 0 until BANDS) noise[b] = if (noise[b] < 0 || mic[b] < noise[b]) mic[b] else noise[b] * 1.01
        var over = 0; var maxEx = 0.0
        if (refActive && ready) {
            for (b in 0 until BANDS) {
                val pred = coupling[b] * refMaxW[b] + 2.0 * noise[b] + block * 4.0
                val ex = mic[b] / pred
                lastExcess[b] = ex
                if (ex > maxEx) maxEx = ex
                if (ex > EXCESS) over++
            }
        }
        // ۲.۲۵.۲: هر بسامد جدا (هارمونیک‌های صدای کاربر اغلب بین هارمونیک‌های صدای ولورا می‌افتند)
        binShare = 0.0
        for (k in 1..half) noiseBins[k] = if (noiseBins[k] < 0 || micBins[k] < noiseBins[k]) micBins[k] else noiseBins[k] * 1.01
        if (refActive && ready) {
            val lo = (125.0 * n / fs).toInt(); val hi = (3500.0 * n / fs).toInt()
            var tot = 0.0; var ex = 0.0
            for (k in lo..hi) {
                var m = 0.0
                for (j in (lagBlocks - 1).coerceAtLeast(0)..hiK) {
                    val r = refBins[(refPos - 1 - j + 2 * HIST) % HIST]
                    val v = maxOf(r[k - 1], r[k], r[k + 1])
                    if (v > m) m = v
                }
                val c = coupling[bandOf[k].coerceAtLeast(0)]
                val pred = c * m + 3.0 * noiseBins[k] + 1.0
                tot += micBins[k]
                if (micBins[k] > BIN_EXCESS * pred) ex += micBins[k]
            }
            binShare = if (tot > 0) ex / tot else 0.0
        }
        bandsOver = over
        excessDb = if (maxEx > 0) 10 * log10(maxEx) else 0.0
        near = refActive && ready && (over >= NEED_BANDS || binShare >= BIN_SHARE || (pitchScore >= PITCH_SCORE && (over >= 1 || binShare >= BIN_SHARE / 2)))
        if (refActive) learn(near)
        return near
    }

    private val warmRatios = Array(BANDS) { ArrayList<Double>() }

    // ─── زیروبم: تناوبِ میکروفون در دوره‌ای که مرجع (صدای ولورا) ندارد = صدای کاربر
    private val pfft = Fft(4 * block)
    private val pRe = DoubleArray(4 * block); private val pIm = DoubleArray(4 * block)
    private val micPrev = DoubleArray(block)
    private val refSamples = Array(HIST) { DoubleArray(block) }
    private val acMic = DoubleArray(PITCH_MAX + 1)
    private val acRef = DoubleArray(PITCH_MAX + 1)
    private val acTmp = DoubleArray(PITCH_MAX + 1)
    /** بیشترین (تناوب میکروفون − تناوب مرجع) در بازه‌ی زیروبم گفتار؛ ۰ تا ۱ */
    var pitchScore = 0.0
        private set
    /** زیروبمی که فقط در میکروفون است (هرتز)؛ ۰ نامعلوم */
    var nearPitchHz = 0.0
        private set

    /** خودهمبستگی نرمال‌شده‌ی [a]+[b] (دو بلوک پیوسته) برای تأخیرهای [PITCH_MIN]..[PITCH_MAX]؛ انرژی را برمی‌گرداند */
    private fun autocorr(a: DoubleArray, b: DoubleArray, out: DoubleArray): Double {
        val w = 2 * block
        for (i in 0 until block) { pRe[i] = a[i]; pRe[block + i] = b[i] }
        for (i in w until pRe.size) pRe[i] = 0.0
        pIm.fill(0.0)
        pfft.forward(pRe, pIm)
        for (k in pRe.indices) { pRe[k] = pRe[k] * pRe[k] + pIm[k] * pIm[k]; pIm[k] = 0.0 }
        pfft.inverse(pRe, pIm)
        val r0 = pRe[0]
        if (r0 <= 1e-9) { out.fill(0.0); return 0.0 }
        for (t in PITCH_MIN..PITCH_MAX) out[t] = (pRe[t] / r0 * w / (w - t)).coerceIn(-1.0, 1.0)
        return r0 / w
    }

    private fun pitch(micB: DoubleArray, lagBlocks: Int, hiK: Int = (lagBlocks + SPREAD).coerceAtMost(HIST - 1)) {
        val e = autocorr(micPrev, micB, acMic)
        System.arraycopy(micB, 0, micPrev, 0, block)
        pitchScore = 0.0; nearPitchHz = 0.0
        if (e < 1e4) return
        // تناوب مرجع در چند پنجره‌ی هم‌تراز (خطای هم‌ترازی و تغییر زیروبم): بیشینه
        acRef.fill(0.0)
        var k = (lagBlocks - 1).coerceAtLeast(1)
        while (k <= hiK) {
            val cur = refSamples[(refPos - 1 - k + 2 * HIST) % HIST]
            val prev = refSamples[(refPos - 2 - k + 2 * HIST) % HIST]
            if (autocorr(prev, cur, acTmp) > 1e3) for (t in PITCH_MIN..PITCH_MAX) if (acTmp[t] > acRef[t]) acRef[t] = acTmp[t]
            k += 2
        }
        var best = 0.0; var at = 0
        for (t in PITCH_MIN..PITCH_MAX) {
            // دوره‌ی تناوبِ میکروفون باید قله باشد (نه شیب قله‌ی کناری)
            if (acMic[t] < 0.4 || acMic[t] < acMic[t - 1] || acMic[t] < acMic[(t + 1).coerceAtMost(PITCH_MAX)]) continue
            // تناوب مرجع در همان دوره و همسایه‌هایش (±۲ نمونه)
            var rr = 0.0
            for (d in -2..2) { val q = (t + d).coerceIn(PITCH_MIN, PITCH_MAX); if (acRef[q] > rr) rr = acRef[q] }
            val sc = acMic[t] - maxOf(rr, 0.0)
            if (sc > best) { best = sc; at = t }
        }
        pitchScore = best
        nearPitchHz = if (at > 0) fs.toDouble() / at else 0.0
    }

    private fun learn(nearNow: Boolean) {
        nearRun = if (nearNow) nearRun + 1 else 0
        if (learned < WARM) {
            // شروع: صدک ۸۵ نسبت‌های [WARM] بلوک اول (ردیابی تدریجی از مقدار اولیه‌ی دلخواه خیلی کند بود)
            var any = false
            for (b in 0 until BANDS) if (refMax[b] >= block * 50.0) { warmRatios[b].add(mic[b] / refMax[b]); any = true }
            if (!any) return
            if (++learned == WARM) for (b in 0 until BANDS) {
                val l = warmRatios[b].sorted()
                coupling[b] = if (l.isEmpty()) 1.0 else l[((l.size - 1) * 0.85).toInt()]
                warmRatios[b].clear()
            }
            return
        }
        // «صدای کاربر» بیش از ۲ ثانیه با مرجع فعال: جفت‌شدگی کم تخمین زده شده؛ کند و با صدک ۵۰ بالا برود
        // بلوکی که حتی یک باندش بالای پژواک است یاد گرفته نمی‌شود (حرف کاربرِ تشخیص‌نداده جفت‌شدگی را بالا نبرد)
        val q = if (!nearNow) 0.85 else 0.5
        val eta = if (!nearNow) (if (bandsOver == 0) 0.015 else 0.0) else if (nearRun > 125) 0.02 else 0.0
        if (eta == 0.0) return
        for (b in 0 until BANDS) {
            if (refMax[b] < block * 50.0) continue
            val r = mic[b] / refMax[b]
            if (coupling[b] <= 0) { coupling[b] = r; continue }
            // ردیابی صدک در حوزه‌ی لگاریتم
            coupling[b] *= if (r > coupling[b]) exp(eta * q) else exp(-eta * (1 - q))
        }
    }

    fun couplingSnapshot(): DoubleArray? = if (ready) coupling.copyOf() else null

    fun loadCoupling(c: DoubleArray) { if (c.size == BANDS && c.all { it > 0 }) { System.arraycopy(c, 0, coupling, 0, BANDS); learned = WARM } }
}

/**
 * ۲.۲۵.۲: حافظه‌ی AEC بین ضبط‌ها (هر ضبط barge-in فقط ۱ تا ۵ ثانیه است و NLMS در این مدت همگرا نمی‌شد): فیلتر اصلی،
 * اصلاح تأخیر و جفت‌شدگی باندها برای هر مرجع (TTS / آهنگ) و مسیر (بلندگو و بلندی). فقط وقتی ERLE خوب بود ذخیره می‌شود.
 */
object AecMemory {
    class State(val filter: Array<DoubleArray>?, val correction: Int, val coupling: DoubleArray?, val erleDb: Double, val at: Long)
    private val map = HashMap<String, State>()
    /** حداقل ERLE برای ذخیره‌ی فیلتر (کمتر = فیلتر به درد شروع گرم نمی‌خورد) */
    const val MIN_ERLE_DB = 4.0
    const val TTL_MS = 30 * 60_000L

    @Synchronized fun get(key: String, now: Long = System.currentTimeMillis()): State? = map[key]?.takeIf { now - it.at < TTL_MS }

    /**
     * ۲.۲۵.۳: کدام اصلاح تأخیر برای ضبط بعد بماند. تا ۲.۲۵.۲ هر اصلاحی (حتی با ERLE=۰ و قفلِ غلط) ذخیره می‌شد.
     * خوب (ERLE ≥ ۳ dB، یا قفل GCC همین ضبط با ERLE مثبت) → همین؛ رد شده یا بی‌اثر روی پژواک کافی → ۰ (پیش‌بینی مُهرها)؛
     * وگرنه (پژواک کم دیده شد) همان قبلی.
     */
    fun keepCorrection(correction: Int, erleDb: Double, lockedHere: Boolean, farBlocks: Int, dropped: Boolean, prev: Int?): Int = when {
        erleDb >= 3.0 || (lockedHere && erleDb > 0.5) -> correction
        dropped -> 0
        farBlocks >= AecStream.WARM_DELAY_CHECK_BLOCKS && erleDb < AecStream.WARM_DELAY_MIN_ERLE -> 0
        else -> prev ?: correction
    }
    @Synchronized fun put(key: String, s: State) { map[key] = s }
    @Synchronized fun clear() = map.clear()
}

/**
 * مرجع پخش برای [AecStream]: مرجع ۱۶ کیلوهرتز تک‌کاناله با اندیس پیوسته، و نگاشت زمان (System.nanoTime) به اندیس.
 */
interface EchoRefSource {
    /** اندیس نمونه‌ی مرجعی که در لحظه‌ی [nanos] از بلندگو پخش می‌شد؛ ‎-1 نامعلوم */
    fun refIndexAt(nanos: Long): Long
    /** کپی [n] نمونه از اندیس [index]؛ جاهای ناموجود صفر. */
    fun read(index: Long, dst: DoubleArray, n: Int)
    /** ۲.۲۵.۳: نگاشت زمان از مُهر دقیق AudioTrack است (نه تخمین از موقعیت پخش) */
    val mappingPrecise: Boolean get() = true
    /** ۲.۲۵.۳: شماره‌ی دوره‌ی پخش (هر AudioTrack تازه) */
    val mappingEpoch: Int get() = 0
}

/**
 * AEC روی جریان میکروفون: خواندن‌هایی با طول دلخواه، خروجی هم‌طول با تأخیر ثابت (۲ بلوک = ۳۲ میلی‌ثانیه).
 * هم‌ترازی: زمان ضبط هر بلوک → اندیس مرجع (مُهر زمانی پخش و ضبط) + اصلاح تأخیر با GCC-PHAT.
 * پژواک در فیلتر حدود [MARGIN] نمونه بعد از شروع آن قرار می‌گیرد تا خطای کوچک مُهرهای زمانی (منفی یا مثبت) جا شود.
 */
class AecStream(private val src: EchoRefSource, val block: Int = 256, partitions: Int = 16, private val suppress: Boolean = true,
                /** ۲.۲۵.۲: کلید حافظه‌ی بین ضبط‌ها ([AecMemory])؛ null = بدون شروع گرم (تست‌ها) */
                private val memKey: String? = null,
                /** ۲.۲۵.۲: تشخیص صدای کاربر با ویژگی‌ها ([NearEndDetector]) فقط برای گفت‌وگوی هم‌زمان (هزینه‌ی پردازش) */
                private val features: Boolean = true) {
    val aec = BlockAec(block, partitions)
    /** ۲.۲۵.۲: هم‌صحبتی (Geigel) → یادگیری NLMS متوقف */
    val dtd = GeigelDtd()
    /** ۲.۲۵.۲: صدای کاربر بالای پژواک با ویژگی‌های طیفی (وقتی ERLE کم است) */
    val nearEnd = NearEndDetector(block)
    private val lock = DelayLock()
    private val refMaxRing = DoubleArray(partitions)
    private var refMaxPos = 0
    /** شروع گرم از ضبط قبلی بود */
    var warm = false
        private set
    /** بلوک‌های اخیر که صدای کاربر (ویژگی‌های طیفی) دیده شد */
    var nearBlocks = 0
        private set
    var farBlocks = 0
        private set
    private var poorRun = 0
    private var freezeRun = 0
    private var forceLearn = 0
    private var erleNum = 0.0
    private var erleDen = 0.0
    /** هم‌صحبتی در بلوک آخر (هر سه نشانه) */
    var doubleTalk = false
        private set
    // بهترین فیلتر همین ضبط (برای شروع گرم ضبط بعدی، حتی اگر آخر ضبط ERLE افت کرد)
    private var bestSnap: Array<DoubleArray>? = null
    private var bestErle = 0.0
    private var sinceSnap = 0
    private val res = EchoSuppressor(block)
    private val inFifo = DoubleArray(block * 64)
    private var inLen = 0
    private val outFifo = DoubleArray(block * 64)
    private var outLen = 0
    private val micB = DoubleArray(block); private val refB = DoubleArray(block)
    private val linB = DoubleArray(block); private val resB = DoubleArray(block)
    // زمان ضبط: اندیس نمونه‌ی ورودی ↔ nanoTime
    private var inCount = 0L
    private var processed = 0L
    private var baseIdx = 0L
    private var baseNanos = 0L
    private var refCursor = -1L
    /** اصلاح تأخیر (نمونه) که GCC-PHAT پیدا کرد: پژواک واقعی چقدر دیرتر از پیش‌بینی مُهرهای زمانی است */
    var correction = 0
        private set
    // حلقه‌ی تخمین تأخیر
    private val hist = 16384
    private val micHist = DoubleArray(hist); private val refHist = DoubleArray(hist)
    private var histPos = 0
    private var histFill = 0
    private var sinceEstimate = 0
    private val dly = DelayEstimator(window = 8192, maxLag = MARGIN + 4800, minLag = MARGIN - 1600)
    private val micLin = DoubleArray(hist); private val refLin = DoubleArray(hist)

    /** ERLE هموارشده (dB) در بلوک‌هایی که مرجع فعال و پژواک غالب است */
    var erleDb = 0.0
        private set
    /** تأخیر تخمینی پژواک نسبت به پیش‌بینی مُهرهای زمانی (میلی‌ثانیه) */
    val delayMs get() = correction / 16.0
    /** ۲.۳۲.۸: تأخیر پژواک در همین ضبط با GCC اندازه گرفته شد (هم‌خوان با جای فعلی یا اصلاح‌شده) */
    val delayKnown: Boolean get() = lock.locked != null
    var resyncs = 0
        private set
    /** فیلتر شروع گرم که به مسیر نمی‌خورد و پاک شد */
    var warmResets = 0
        private set
    /** تعداد تخمین‌های تأخیر موفق */
    var delayLocks = 0
        private set

    /** ۲.۲۵.۳: اصلاح تأخیرِ حافظه که در همین ضبط با ERLE کم رد شد و به پیش‌بینی مُهرها (۰) برگشت */
    var warmDelayDrops = 0
        private set
    /** ۲.۲۵.۳: پرش‌های نگاشت زمان (تخمینی ↔ دقیق) که فیلتر به‌جای پاک شدن جابه‌جا شد */
    var mappingShifts = 0
        private set
    private var corrFromMemory = false
    private var lastPrecise: Boolean? = null
    private var lastEpoch = Int.MIN_VALUE

    init {
        outLen = 2 * block // تأخیر ثابت: همیشه خروجی کافی هست
        memKey?.let { AecMemory.get(it) }?.let { m ->
            correction = m.correction
            corrFromMemory = m.correction != 0
            m.filter?.let { f -> aec.load(f); warm = true }
            m.coupling?.let { c -> nearEnd.loadCoupling(c) }
        }
    }

    /** ۲.۲۵.۲: پایان ضبط: فیلتر (اگر ERLE خوب بود)، اصلاح تأخیر و جفت‌شدگی باندها برای ضبط بعدی */
    fun save() {
        val k = memKey ?: return
        if (farBlocks < 20) return
        val prev = AecMemory.get(k)
        val goodFilter = erleDb >= AecMemory.MIN_ERLE_DB
        AecMemory.put(k, AecMemory.State(
            filter = if (goodFilter) aec.snapshot() else bestSnap ?: prev?.filter?.takeIf { erleDb > 0 && !divergedLately() },
            correction = AecMemory.keepCorrection(correction, erleDb, lock.changes > 0, farBlocks, warmDelayDrops > 0, prev?.correction),
            coupling = nearEnd.couplingSnapshot() ?: prev?.coupling,
            erleDb = erleDb, at = System.currentTimeMillis()))
    }

    private fun divergedLately() = divergenceResets > 0 || passthroughBlocks > 20

    fun reset() {
        aec.reset(); res.reset(); inLen = 0; outFifo.fill(0.0); outLen = 2 * block; refCursor = -1
        histFill = 0; histPos = 0; sinceEstimate = 0; erleDb = 0.0; erleNum = 0.0; erleDen = 0.0; dtd.reset(); lock.reset(); freezeRun = 0; forceLearn = 0; doubleTalk = false
    }

    /**
     * [pcm] در جا پاک‌سازی می‌شود. [firstSampleNanos] زمان ضبط نمونه‌ی اول این خواندن (System.nanoTime؛ ۰ = نامعلوم، ادامه‌ی قبلی).
     */
    fun process(pcm: ShortArray, len: Int, firstSampleNanos: Long) {
        if (firstSampleNanos > 0) { baseIdx = inCount; baseNanos = firstSampleNanos }
        var i = 0
        while (i < len) {
            val take = min(len - i, inFifo.size - inLen)
            for (k in 0 until take) inFifo[inLen + k] = pcm[i + k].toDouble()
            inLen += take; i += take
            inCount += take
            drain()
        }
        // خروجی: len نمونه از ابتدای outFifo
        val n = min(len, outLen)
        for (k in 0 until n) {
            val v = outFifo[k]
            pcm[k] = (if (v > 32767.0) 32767.0 else if (v < -32768.0) -32768.0 else v).toInt().toShort()
        }
        for (k in n until len) pcm[k] = 0
        System.arraycopy(outFifo, n, outFifo, 0, outLen - n)
        outLen -= n
    }

    private fun drain() {
        while (inLen >= block) {
            System.arraycopy(inFifo, 0, micB, 0, block)
            System.arraycopy(inFifo, block, inFifo, 0, inLen - block)
            inLen -= block
            val startIdx = processed
            processed += block
            val nanos = if (baseNanos > 0) baseNanos + (startIdx - baseIdx) * 62_500L else 0L
            alignRef(nanos)
            // ۲.۲۵.۳: پیش از اولین نگاشت زمان، مرجع نامعلوم است (نه اندیس ۰ ِ حلقه که PCM کهنه بود)
            if (refCursor < 0) refB.fill(0.0) else { src.read(refCursor, refB, block); refCursor += block }
            var mm = 0.0; var rm = 0.0
            for (k in 0 until block) { val a = kotlin.math.abs(micB[k]); if (a > mm) mm = a; val r = kotlin.math.abs(refB[k]); if (r > rm) rm = r }
            refMaxRing[refMaxPos] = rm; refMaxPos = (refMaxPos + 1) % refMaxRing.size
            var span = 0.0
            for (v in refMaxRing) if (v > span) span = v
            val geigel = dtd.feed(mm, span)
            // ۲.۳۲.۸: تا تأخیر پژواک در همین ضبط اندازه گرفته نشده (قفل GCC)، تشخیص صدای کاربر با پنجره‌ی پهن (NearEndDetector.process)
            if (features) { nearEnd.process(micB, refB, MARGIN / block, aligned = delayKnown); if (nearEnd.near) nearBlocks++ }
            // ۲.۲۵.۲: هم‌صحبتی = Geigel، یا ته‌مانده‌ی بلوک قبل خیلی بدتر از ERLE همگراشده (≥ ۶ dB افت؛ صدای تازه‌ای که پژواک
            // نیست)، یا ویژگی‌های طیفی صدای کاربر را دیدند. یادگیری متوقف؛ اگر بیش از [MAX_FREEZE] بلوک ادامه یافت مسیر پژواک
            // عوض شده (نه هم‌صحبتی) و [FORCE_LEARN] بلوک یاد گرفته می‌شود.
            val residualJump = erleDb > 6.0 && aec.lastMic > block * 100.0 && aec.lastOut > aec.lastMic * Math.pow(10.0, -(erleDb - 6.0) / 10.0)
            doubleTalk = geigel || residualJump || (features && nearEnd.near)
            if (adaptHold > 0) { adaptHold--; aec.freeze = true; freezeRun = 0 }
            else if (forceLearn > 0) { forceLearn--; aec.freeze = false }
            else {
                freezeRun = if (doubleTalk) freezeRun + 1 else 0
                if (freezeRun > MAX_FREEZE) { freezeRun = 0; forceLearn = FORCE_LEARN }
                aec.freeze = doubleTalk && forceLearn == 0
            }
            aec.process(micB, refB, linB)
            if (suppress) res.process(linB, aec.echoOut, aec.leak, resB) else System.arraycopy(linB, 0, resB, 0, block)
            guardDivergence()
            if (outLen + block <= outFifo.size) { System.arraycopy(resB, 0, outFifo, outLen, block); outLen += block }
            // ۲.۳۲.۱۰ §12: آشکارساز صدای نزدیک روی خروجی پاک‌شده + مرجع هم‌تراز (OwnPlaybackListen)
            blockTap?.invoke(resB, refB)
            track()
        }
    }

    /** ۲.۳۲.۱۰ §12: هر بلوک (خروجی پاک‌شده، مرجع هم‌تراز) */
    var blockTap: ((DoubleArray, DoubleArray) -> Unit)? = null
    private var adaptHold = 0
    /** ۲.۳۲.۱۰: لحظه‌ی عوض شدن بهره‌ی پخش: یادگیری فیلتر چند بلوک متوقف (ناهم‌زمانی کوتاه بهره‌ی بلندگو و مرجع یاد گرفته نشود) */
    fun holdAdaptation(blocks: Int) { adaptHold = maxOf(adaptHold, blocks) }

    /** بلوک‌هایی که خروجی AEC از ورودی بلندتر بود و خود میکروفون جایش رفت */
    var passthroughBlocks = 0
        private set
    /** بازنشانی فیلتر به‌خاطر واگرایی پیوسته */
    var divergenceResets = 0
        private set
    private var divergedRun = 0

    /**
     * ۲.۲۵: محافظ واگرایی. حذف پژواک فقط می‌تواند انرژی کم کند؛ خروجیِ بلندتر از میکروفون یعنی فیلتر غلط است (لاگ ۱۲:۱۹:۰۷:
     * ERLE≈−۱۰ dB). آن بلوک خودِ میکروفون می‌رود (هرگز بدتر از بی‌AEC نیست) و اگر [DIVERGE_BLOCKS] بلوک پشت‌سرهم ادامه داشت
     * فیلتر و سرکوب از نو شروع می‌کنند.
     */
    private val micPrevB = DoubleArray(block)

    private fun guardDivergence() {
        // ۲.۲۵.۲: خروجی سرکوب پژواک یک بلوک تأخیر دارد؛ با میکروفونِ همان بلوک (قبلی) مقایسه و جایگزین می‌شود. تا ۲.۲۵.۱ با بلوک
        // فعلی مقایسه می‌شد: هر افت ناگهانی صدا (پایان هجا) «واگرایی» حساب می‌شد و بلوکِ نابه‌جا جای خروجی می‌رفت.
        val ref = if (suppress) micPrevB else micB
        var eo = 0.0; var em = 0.0
        for (k in 0 until block) { eo += resB[k] * resB[k]; em += ref[k] * ref[k] }
        // ۲.۲۵.۲: فقط برای میکروفون شنیدنی (RMS ≥ ۳۰۰)؛ در دنباله‌ی آرام پژواک بعد از جمله، خطای کوچک فیلتر «واگرایی» نیست
        if (em > block * DIVERGE_MIN_RMS * DIVERGE_MIN_RMS && eo > em * DIVERGE_RATIO) {
            System.arraycopy(ref, 0, resB, 0, block)
            passthroughBlocks++
            if (++divergedRun >= DIVERGE_BLOCKS) { aec.reset(); res.reset(); divergenceResets++; divergedRun = 0; erleDb = 0.0; erleNum = 0.0; erleDen = 0.0 }
        } else divergedRun = 0
        if (suppress) System.arraycopy(micB, 0, micPrevB, 0, block)
    }

    private fun alignRef(nanos: Long) {
        val predicted = if (nanos > 0) src.refIndexAt(nanos) else -1L
        if (predicted < 0) return
        val target = predicted + MARGIN - correction
        val precise = src.mappingPrecise; val ep = src.mappingEpoch
        if (refCursor < 0) { refCursor = target; lastPrecise = precise; lastEpoch = ep; return }
        val diff = target - refCursor
        // لرزش مُهرهای زمانی نادیده؛ پرش → هم‌ترازی دوباره
        if (kotlin.math.abs(diff) > RESYNC) {
            refCursor = target; resyncs++
            // ۲.۲۵.۳: پرشِ «نگاشت» (تخمین ↔ مُهر دقیق، یا جابه‌جایی نگاشت تخمینی در همان دوره) مسیر پژواک را عوض نکرده:
            // فیلتر همان‌قدر جابه‌جا می‌شود. پرشِ «واقعی» (دوره‌ی تازه، گیر کردن پخش با مُهر دقیق) هم مسیر پژواک را عوض نکرده
            // و فیلتر همان می‌ماند. تا ۲.۲۵.۲ هر پرش بیش از یک بلوک فیلتر را صفر می‌کرد: هر جمله‌ی Live که با track=false
            // شروع و وسطش track=true می‌شد، فیلترِ گرم را از دست می‌داد (لاگ: resyncs=2–3، transfers=0، ERLE=۰).
            if (ResyncPolicy.isMappingJump(ep == lastEpoch, lastPrecise, precise)) { aec.shiftSamples(-diff.toInt()); mappingShifts++ }
        }
        lastPrecise = precise; lastEpoch = ep
    }

    private fun track() {
        val sx = aec.lastRef; val sd = aec.lastMic; val se = aec.lastOut
        // ۲.۲۵.۲: ERLE در همه‌ی بلوک‌های «فقط پژواک» (مرجع فعال، بی‌هم‌صحبتی)، نه فقط وقتی خود فیلتر پژواکی تخمین می‌زند
        // (فیلترِ همگرانشده هیچ‌وقت ERLE را به‌روز نمی‌کرد و عدد ثابت ~۰ می‌ماند)
        if (sx > block * 100.0 && sd > block * 100.0 && !doubleTalk) {
            farBlocks++
            // ERLE = نسبت انرژی‌های هموارشده (نه میانگین dB هر بلوک، که لبه‌های هجا را بیش از حد وزن می‌داد)
            erleNum = 0.93 * erleNum + sd; erleDen = 0.93 * erleDen + se
            erleDb = 10 * log10((erleNum + 1.0) / (erleDen + 1.0))
            // فیلترِ شروع گرم به این مسیر نمی‌خورد (گوشی جابه‌جا شد/بلندی عوض شد): از صفر
            if (++sinceSnap >= 30 && erleDb >= AecMemory.MIN_ERLE_DB && erleDb > bestErle + 1.0) { bestSnap = aec.snapshot(); bestErle = erleDb; sinceSnap = 0 }
            if (aec.loaded && farBlocks > 40) { poorRun = if (erleDb < -1.0) poorRun + 1 else 0; if (poorRun > 20) { aec.reset(); res.reset(); poorRun = 0; erleDb = 0.0; erleNum = 0.0; erleDen = 0.0; warmResets++ } }
            // ۲.۲۵.۳: تأخیرِ حافظه که این‌جا هیچ پژواکی حذف نمی‌کند (و GCC هنوز قفل تازه‌ای نداده) غلط است: برگشت به پیش‌بینی
            // مُهرها. لاگ ۲.۲۵.۲ (۱۵:۱۶–۱۵:۱۷): «delay 108.9ms from the last capture» + ERLE=0.0dB در ۱۰ ضبط پشت‌سرهم.
            if (corrFromMemory && lock.changes == 0 && farBlocks == WARM_DELAY_CHECK_BLOCKS && erleDb < WARM_DELAY_MIN_ERLE && correction != 0) {
                val fix = -correction
                correction = 0
                refCursor -= fix.toLong()
                aec.shiftSamples(fix)
                corrFromMemory = false
                warmDelayDrops++
            }
        }
        // تاریخچه برای GCC
        for (k in 0 until block) {
            micHist[histPos] = micB[k]; refHist[histPos] = refB[k]
            histPos = (histPos + 1) % hist
        }
        histFill = min(hist, histFill + block)
        sinceEstimate += block
        // ۲.۲۵.۳: تا اولین قفل هر ~۲۵۶ میلی‌ثانیه یک تخمین (قفل اول ۲ تخمین هم‌خوان می‌خواهد؛ با فاصله‌ی ۱ ثانیه قفل اول بعد از
        // ~۱٫۵ ثانیه صدا می‌آمد و بیشتر جمله‌ها/قطع‌ها کوتاه‌تر بودند)
        if (histFill >= 8192 && sinceEstimate >= (if (delayLocks == 0) 8192 else if (lock.changes == 0) 4096 else 16000)) {
            sinceEstimate = 0
            for (k in 0 until hist) { val p = (histPos + k) % hist; micLin[k] = micHist[p]; refLin[k] = refHist[p] }
            val lag = dly.estimate(micLin, refLin) ?: return
            delayLocks++
            val off = lag - MARGIN
            // ۲.۲۵.۲: قفل پایدار (DelayLock): اصلاح فقط با تخمین‌های پشت‌سرهم هم‌خوان و بیش از [TOLERANCE]؛ فیلتر یادگرفته
            // به‌جای پاک شدن به اندازه‌ی همان اصلاح جابه‌جا می‌شود
            val fix = lock.feed(off) ?: return
            correction += fix
            refCursor -= fix.toLong()
            aec.shiftSamples(fix)
            res.reset(); histFill = 0
        }
    }

    companion object {
        /** جای پژواک در فیلتر (نمونه): ۳۲ میلی‌ثانیه */
        const val MARGIN = 512
        /** خطای مجاز تأخیر پیش از اصلاح (نمونه) */
        const val TOLERANCE = 320
        /** لرزش مُهر زمانی که نادیده گرفته می‌شود (نمونه) */
        const val RESYNC = 96
        /** خروجی بیش از ~۱ dB بلندتر از ورودی = واگرا */
        const val DIVERGE_RATIO = 1.26
        const val DIVERGE_MIN_RMS = 300.0
        /** ۸ بلوک (۱۲۸ میلی‌ثانیه) واگرایی پیوسته → بازنشانی */
        const val DIVERGE_BLOCKS = 8
        /** ۲.۲۵.۲: سقف توقف پیوسته‌ی یادگیری به‌خاطر هم‌صحبتی (~۱ ثانیه) و بلوک‌های یادگیری اجباری بعد از آن */
        const val MAX_FREEZE = 60
        const val FORCE_LEARN = 20
        /** ۲.۲۵.۳: بعد از این‌قدر بلوک پژواک (~۰٫۶ ثانیه) تأخیرِ حافظه با ERLE کمتر از [WARM_DELAY_MIN_ERLE] رد می‌شود */
        const val WARM_DELAY_CHECK_BLOCKS = 40
        const val WARM_DELAY_MIN_ERLE = 1.0
    }
}

/** ۲.۲۵.۳: پرش نگاشت زمانِ مرجع (منطق خالص، با تست) */
object ResyncPolicy {
    /**
     * پرشِ نگاشت (نه پخش): همان دوره‌ی پخش، و نگاشت تخمینی بود یا همین الان بین تخمینی/دقیق عوض شد. آن‌وقت مسیر پژواک نسبت
     * به مرجعِ واقعی همان است و فیلتر باید همان‌قدر جابه‌جا شود. پرش با مُهر دقیقِ پایدار یا در دوره‌ی تازه، خودِ پخش پریده است.
     */
    fun isMappingJump(sameEpoch: Boolean, wasPrecise: Boolean?, isPrecise: Boolean): Boolean =
        sameEpoch && (wasPrecise != isPrecise || !isPrecise)
}
