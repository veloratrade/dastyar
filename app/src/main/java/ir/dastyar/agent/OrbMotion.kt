package ir.dastyar.agent

import kotlin.math.PI
import kotlin.math.sin

/**
 * 2.26 (#5): حالت‌های گوی (منطق خالص، با تست):
 *  - آرام (IDLE): حرکت آرام، نور کم؛
 *  - گوش دادن (LISTENING): روشن‌تر شدن و هلال نورانی لبه (با بلندی صدای میکروفون پررنگ‌تر)؛
 *  - فکر کردن (THINKING / WORKING): چرخش و ذره‌ها؛
 *  - حرف زدن (SPEAKING): تپش هم‌زمان با بلندی صدای TTS (OutputLevel).
 * [t] ثانیه از شروع؛ [mic] و [out] ۰..۱ (out < 0 یعنی بلندی پخش نامعلوم است).
 */
object OrbMotion {
    data class Frame(
        /** بزرگ‌نمایی گوی (۱ = اندازه‌ی عادی) */
        val scale: Float,
        /** چرخش آرت‌ورک (درجه) */
        val rotation: Float,
        /** نور گوی ۰..۱ (آلفای آرت‌ورک) */
        val brightness: Float,
        /** شدت هلال نورانی لبه ۰..۱ */
        val rim: Float,
        /** زاویه‌ی وسط هلال لبه (درجه) */
        val rimAngle: Float,
        /** تعداد ذره‌های چرخان */
        val particles: Int,
        /** فاز چرخش ذره‌ها (رادیان) */
        val particlePhase: Float,
        /** هاله‌ی پشت گوی ۰..۱ */
        val halo: Float
    )

    const val IDLE_BRIGHTNESS = 0.62f
    const val PARTICLES = 8

    private const val TAU = (2 * PI).toFloat()

    fun frame(mode: OrbView.Mode, t: Float, mic: Float = 0f, out: Float = -1f, reduced: Boolean = false, ambient: Boolean = false): Frame {
        val m = mic.coerceIn(0f, 1f)
        if (reduced) {
            // «حذف انیمیشن‌ها»: بی‌حرکت، فقط نور و هلال حالت را نشان می‌دهند
            return when (mode) {
                OrbView.Mode.LISTENING -> Frame(1f, 0f, 1f, 0.7f, -90f, 0, 0f, 0.6f)
                OrbView.Mode.SPEAKING -> Frame(1f, 0f, 0.92f, 0f, 0f, 0, 0f, 0.5f)
                OrbView.Mode.THINKING, OrbView.Mode.WORKING -> Frame(1f, 0f, 0.85f, 0f, 0f, 0, 0f, 0.4f)
                OrbView.Mode.ERROR -> Frame(1f, 0f, 0.9f, 0f, 0f, 0, 0f, 0.3f)
                OrbView.Mode.IDLE -> Frame(1f, 0f, if (ambient) 0.72f else IDLE_BRIGHTNESS, 0f, 0f, 0, 0f, 0.15f)
            }
        }
        return when (mode) {
            OrbView.Mode.IDLE -> Frame(
                scale = 1f + 0.012f * sin(t * TAU / 6f),
                rotation = 3f * sin(t * TAU / 14f),
                brightness = (if (ambient) 0.72f else IDLE_BRIGHTNESS) + 0.04f * sin(t * TAU / 6f),
                rim = 0f, rimAngle = 0f, particles = 0, particlePhase = 0f,
                halo = 0.15f + 0.05f * sin(t * TAU / 6f)
            )
            OrbView.Mode.LISTENING -> Frame(
                scale = 1.03f + 0.10f * m + 0.01f * sin(t * TAU / 2.5f),
                rotation = 4f * sin(t * TAU / 8f),
                brightness = 1f,
                rim = (0.55f + 0.45f * m).coerceAtMost(1f),
                rimAngle = -90f + 28f * sin(t * TAU / 5f),
                particles = 0, particlePhase = 0f,
                halo = 0.5f + 0.4f * m
            )
            OrbView.Mode.THINKING -> Frame(
                scale = 1f + 0.015f * sin(t * TAU / 2f),
                rotation = (t * 40f) % 360f,
                brightness = 0.85f,
                rim = 0f, rimAngle = 0f,
                particles = PARTICLES, particlePhase = (t * 0.9f) % TAU,
                halo = 0.35f
            )
            OrbView.Mode.WORKING -> Frame(
                scale = 1f + 0.01f * sin(t * TAU / 1.6f),
                rotation = (t * 60f) % 360f,
                brightness = 0.8f,
                rim = 0f, rimAngle = 0f,
                particles = PARTICLES / 2, particlePhase = (t * 1.4f) % TAU,
                halo = 0.3f
            )
            OrbView.Mode.SPEAKING -> {
                val o = if (out >= 0f) out.coerceIn(0f, 1f) else (0.35f + 0.25f * sin(t * 14f) + 0.15f * sin(t * 23f)).coerceIn(0f, 1f)
                Frame(
                    scale = 0.98f + 0.12f * o,
                    rotation = 3f * sin(t * TAU / 8f),
                    brightness = (0.85f + 0.15f * o).coerceAtMost(1f),
                    rim = 0f, rimAngle = 0f, particles = 0, particlePhase = 0f,
                    halo = 0.35f + 0.5f * o
                )
            }
            OrbView.Mode.ERROR -> Frame(1f + 0.01f * sin(t * TAU), 0f, 0.9f, 0f, 0f, 0, 0f, 0.3f)
        }
    }

    /** نرم کردن بلندی صدا (همان جواب سریع بالا رفتن، افت آرام‌تر) */
    fun smooth(prev: Float, target: Float): Float {
        val p = prev.coerceIn(0f, 1f); val x = target.coerceIn(0f, 1f)
        return if (x > p) p * 0.4f + x * 0.6f else p * 0.8f + x * 0.2f
    }
}
