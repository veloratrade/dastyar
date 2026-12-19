package ir.dastyar.agent

import kotlin.math.PI
import kotlin.math.cos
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
 * مرجع پخش برای [AecStream]: مرجع ۱۶ کیلوهرتز تک‌کاناله با اندیس پیوسته، و نگاشت زمان (System.nanoTime) به اندیس.
 */
interface EchoRefSource {
    /** اندیس نمونه‌ی مرجعی که در لحظه‌ی [nanos] از بلندگو پخش می‌شد؛ ‎-1 نامعلوم */
    fun refIndexAt(nanos: Long): Long
    /** کپی [n] نمونه از اندیس [index]؛ جاهای ناموجود صفر. */
    fun read(index: Long, dst: DoubleArray, n: Int)
}

/**
 * AEC روی جریان میکروفون: خواندن‌هایی با طول دلخواه، خروجی هم‌طول با تأخیر ثابت (۲ بلوک = ۳۲ میلی‌ثانیه).
 * هم‌ترازی: زمان ضبط هر بلوک → اندیس مرجع (مُهر زمانی پخش و ضبط) + اصلاح تأخیر با GCC-PHAT.
 * پژواک در فیلتر حدود [MARGIN] نمونه بعد از شروع آن قرار می‌گیرد تا خطای کوچک مُهرهای زمانی (منفی یا مثبت) جا شود.
 */
class AecStream(private val src: EchoRefSource, val block: Int = 256, partitions: Int = 16, private val suppress: Boolean = true) {
    val aec = BlockAec(block, partitions)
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
    private var pendingCorr: Int? = null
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
    var resyncs = 0
        private set
    /** تعداد تخمین‌های تأخیر موفق */
    var delayLocks = 0
        private set

    init { outLen = 2 * block } // تأخیر ثابت: همیشه خروجی کافی هست

    fun reset() {
        aec.reset(); res.reset(); inLen = 0; outFifo.fill(0.0); outLen = 2 * block; refCursor = -1
        histFill = 0; histPos = 0; sinceEstimate = 0; erleDb = 0.0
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
            src.read(refCursor, refB, block)
            refCursor += block
            aec.process(micB, refB, linB)
            if (suppress) res.process(linB, aec.echoOut, aec.leak, resB) else System.arraycopy(linB, 0, resB, 0, block)
            guardDivergence()
            if (outLen + block <= outFifo.size) { System.arraycopy(resB, 0, outFifo, outLen, block); outLen += block }
            track()
        }
    }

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
    private fun guardDivergence() {
        var eo = 0.0; var em = 0.0
        for (k in 0 until block) { eo += resB[k] * resB[k]; em += micB[k] * micB[k] }
        if (em > block * 100.0 && eo > em * DIVERGE_RATIO) {
            System.arraycopy(micB, 0, resB, 0, block)
            passthroughBlocks++
            if (++divergedRun >= DIVERGE_BLOCKS) { aec.reset(); res.reset(); divergenceResets++; divergedRun = 0; erleDb = 0.0 }
        } else divergedRun = 0
    }

    private fun alignRef(nanos: Long) {
        val predicted = if (nanos > 0) src.refIndexAt(nanos) else -1L
        if (predicted < 0) { if (refCursor < 0) refCursor = 0; return }
        val target = predicted + MARGIN - correction
        if (refCursor < 0) { refCursor = target; return }
        val diff = target - refCursor
        // لرزش مُهرهای زمانی نادیده؛ پرش واقعی (آهنگ تازه، جابه‌جایی، توقف) → هم‌ترازی دوباره
        if (kotlin.math.abs(diff) > RESYNC) {
            refCursor = target; resyncs++
            if (kotlin.math.abs(diff) > block) aec.reset()
        }
    }

    private fun track() {
        val sx = aec.lastRef; val sd = aec.lastMic; val se = aec.lastOut
        if (sx > block * 100.0 && sd > block * 100.0 && aec.lastEcho > 0.3 * sd) {
            val now = 10 * log10((sd + 1.0) / (se + 1.0))
            erleDb = 0.95 * erleDb + 0.05 * now
        }
        // تاریخچه برای GCC
        for (k in 0 until block) {
            micHist[histPos] = micB[k]; refHist[histPos] = refB[k]
            histPos = (histPos + 1) % hist
        }
        histFill = min(hist, histFill + block)
        sinceEstimate += block
        if (histFill >= 8192 && sinceEstimate >= 16000) {
            sinceEstimate = 0
            for (k in 0 until hist) { val p = (histPos + k) % hist; micLin[k] = micHist[p]; refLin[k] = refHist[p] }
            val lag = dly.estimate(micLin, refLin) ?: return
            delayLocks++
            val off = lag - MARGIN
            if (kotlin.math.abs(off) <= TOLERANCE) { pendingCorr = null; return }
            // دو تخمین پشت‌سرهم هم‌خوان لازم است
            val prev = pendingCorr
            if (prev != null && kotlin.math.abs(prev - off) <= 48) {
                correction += off
                pendingCorr = null
                refCursor -= off.toLong()
                aec.reset(); res.reset(); histFill = 0
            } else pendingCorr = off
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
        /** ۸ بلوک (۱۲۸ میلی‌ثانیه) واگرایی پیوسته → بازنشانی */
        const val DIVERGE_BLOCKS = 8
    }
}
