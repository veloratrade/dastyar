package ir.dastyar.agent

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private typealias D = TaskInterrupt.Decision

/** ۲.۲۴ — حرف کاربر وسط کار: اصلاح / لغو / صف / جواب (هرگز لغو پیش‌فرض) */
class TaskInterruptTest {

    private fun decide(text: String, running: String = "آهنگ شادمهر رو پخش کن", queue: List<String> = emptyList(), llm: suspend (String) -> String?) =
        runBlocking { TaskInterrupt.decide(text, running, queue, llm = llm) }

    private val noLlm: suspend (String) -> String? = { throw AssertionError("LLM must not be called") }

    // ─── چهار تصمیم
    @Test fun explicitCancelWordsAreLocalCancel() {
        for (t in listOf("ولش کن", "نه نمی‌خوام", "بس کن", "کنسل", "بیخیال", "ولش کن دیگه", "لغوش کن", "نه، نمیخوام", "stop")) {
            val v = decide(t, llm = noLlm)
            assertEquals(t, D.CANCEL, v.decision)
            assertEquals(t, "local", v.source)
            assertFalse(t, v.cancelAll)
        }
    }

    @Test fun cancelEverythingClearsQueueFlag() {
        val v = decide("همه رو کنسل کن", llm = noLlm)
        assertEquals(D.CANCEL, v.decision)
        assertTrue(v.cancelAll)
    }

    @Test fun correctionGoesToModelAndModifies() {
        var asked = ""
        val v = decide("نه، اون یکی آهنگ", llm = { p -> asked = p; "{\"action\":\"modify\"}" })
        assertEquals(D.MODIFY, v.decision)
        assertEquals("llm", v.source)
        // مدل شرح کار جاری و حرف تازه را می‌بیند
        assertTrue(asked.contains("آهنگ شادمهر رو پخش کن"))
        assertTrue(asked.contains("نه، اون یکی آهنگ"))
    }

    @Test fun recipientCorrectionIsNotTreatedAsAdditiveOrCancel() {
        // «نه» + «به رضا» اصلاح است: نه لغو محلی، نه صف محلی
        assertNull(TaskInterrupt.precheck("به علی نه، به رضا بفرست"))
        assertNull(TaskInterrupt.precheck("نه، به رضا هم بفرست"))
        val v = decide("به علی نه، به رضا بفرست", running = "به علی بنویس فردا میام", llm = { "{\"action\":\"modify\",\"reply\":\"\"}" })
        assertEquals(D.MODIFY, v.decision)
    }

    @Test fun additiveCuesEnqueueLocally() {
        for (t in listOf("یه تلگرام رو هم نگاه کن", "بعدش به مامان زنگ بزن", "بعد پیامامو بخون", "در ضمن ساعت هفت بیدارم کن")) {
            val v = decide(t, llm = noLlm)
            assertEquals(t, D.ENQUEUE, v.decision)
            assertEquals(t, "local", v.source)
        }
    }

    @Test fun questionIsAnsweredWithoutCancelling() {
        val v = decide("راستی پایتخت استرالیا کجاست؟", llm = { "{\"action\":\"answer\",\"reply\":\"کانبرا.\"}" })
        assertEquals(D.ANSWER, v.decision)
        assertEquals("کانبرا.", v.reply)
    }

    @Test fun modelCancelOnlyWhenModelSaysSo() {
        val v = decide("نه اصلا نمی‌خوام دیگه آهنگ بذاری", llm = { "{\"action\":\"cancel\",\"all\":false}" })
        assertEquals(D.CANCEL, v.decision)
        assertFalse(v.cancelAll)
    }

    // ─── خطای مدل: صف، هرگز لغو
    @Test fun llmFailureDefaultsToEnqueue() {
        assertEquals(D.ENQUEUE, decide("اینستاگرام چی شد", llm = { null }).decision)
        assertEquals("fallback", decide("اینستاگرام چی شد", llm = { null }).source)
        assertEquals(D.ENQUEUE, decide("اینستاگرام چی شد", llm = { throw RuntimeException("503") }).decision)
        assertEquals(D.ENQUEUE, decide("اینستاگرام چی شد", llm = { "I think the user wants…" }).decision)
        assertEquals(D.ENQUEUE, decide("اینستاگرام چی شد", llm = { "" }).decision)
    }

    @Test fun llmTimeoutDefaultsToEnqueue() {
        val v = runBlocking { TaskInterrupt.decide("اینستاگرام چی شد", "آهنگ پخش کن", emptyList(), timeoutMs = 50) { delay(2000); "{\"action\":\"cancel\"}" } }
        assertEquals(D.ENQUEUE, v.decision)
        assertEquals("fallback", v.source)
    }

    @Test fun parseIsLenient() {
        assertEquals(D.MODIFY, TaskInterrupt.parse("```json\n{\"action\": \"modify\"}\n```").decision)
        assertEquals(D.ANSWER, TaskInterrupt.parse("{\"action\":\"ANSWER\",\"reply\":\"باشه\"}").decision)
        assertEquals(D.CANCEL, TaskInterrupt.parse("cancel").decision)
        assertTrue(TaskInterrupt.parse("{\"action\":\"cancel\",\"all\":true}").cancelAll)
        // reply فقط برای answer
        assertEquals("", TaskInterrupt.parse("{\"action\":\"enqueue\",\"reply\":\"x\"}").reply)
    }

    @Test fun promptCarriesQueue() {
        val p = TaskInterrupt.prompt("آهنگ پخش کن", listOf("تلگرام رو ببین", "به مامان زنگ بزن"), "ساعت چنده")
        assertTrue(p.contains("تلگرام رو ببین") && p.contains("به مامان زنگ بزن"))
        val q = p.substring(p.indexOf("Pending queue"))
        assertTrue(q.indexOf("تلگرام رو ببین") < q.indexOf("به مامان زنگ بزن"))
        assertTrue(TaskInterrupt.prompt("x", emptyList(), "y").contains("(empty)"))
    }

    // ─── صف
    @Test fun queueIsFifoAndModifyJumpsAhead() {
        val q = RequestQueue<String>()
        q.add("تلگرام رو هم نگاه کن"); q.add("بعدش به مامان زنگ بزن")
        q.addFirst("نه، اون یکی آهنگ")
        assertEquals(listOf("نه، اون یکی آهنگ", "تلگرام رو هم نگاه کن", "بعدش به مامان زنگ بزن"), q.snapshot())
        assertEquals("نه، اون یکی آهنگ", q.poll())
        assertEquals("تلگرام رو هم نگاه کن", q.poll())
        assertEquals("بعدش به مامان زنگ بزن", q.poll())
        assertNull(q.poll())
        assertTrue(q.isEmpty)
    }

    @Test fun queueDropsOnlyStaleOrExplicitClear() {
        val q = RequestQueue<String>(ttlMs = 1000)
        q.add("قدیمی", now = 0); q.add("تازه", now = 5000)
        assertEquals(1, q.dropStale(now = 5500))
        assertEquals(listOf("تازه"), q.snapshot())
        assertEquals(1, q.clear())
        assertEquals(0, q.size)
    }

    @Test fun queuedTurnLabel() {
        assertEquals("تلگرام", QueuedTurn("تلگرام").label())
        assertTrue(QueuedTurn(null, AudioCapture.Result(ByteArray(4))).label().isNotBlank())
    }

    @Test fun notesAndAcks() {
        assertTrue(DuplexNote.queued("آهنگ پخش کن").contains("آهنگ پخش کن"))
        assertTrue(DuplexNote.queued("آهنگ پخش کن").contains("قطع"))
        assertTrue(DuplexNote.enqueueAck(1).first.contains("بعدش"))
        assertTrue(DuplexNote.cancelAck(true, 2).first.contains("همه"))
        assertFalse(DuplexNote.cancelAck(false, 0).first.contains("همه"))
    }

    // ─── مثال آهنگ + تلگرام (شبیه‌سازی جریان نوبت‌ها)
    @Test fun songThenTelegramRunsInOrderAndMusicKeepsPlaying() = runBlocking {
        val queue = RequestQueue<QueuedTurn>()
        val log = mutableListOf<String>()
        var musicPlaying = false
        var cancelled = false
        val running = "آهنگ هایده رو پخش کن"
        val task = launch {
            log.add("task:$running")
            delay(150)                       // باز کردن پخش‌کننده و جست‌وجو
            musicPlaying = true; log.add("music started")
        }
        delay(40)
        // کاربر وسط کار حرف زد
        val heard = "یه تلگرام رو هم نگاه کن"
        val v = TaskInterrupt.decide(heard, running, queue.snapshot().map { it.label() }) { throw AssertionError("local cue should decide") }
        when (v.decision) {
            D.ENQUEUE -> queue.add(QueuedTurn(heard, note = DuplexNote.queued(running)))
            D.CANCEL, D.MODIFY -> { task.cancel(); cancelled = true }
            D.ANSWER -> {}
        }
        assertTrue("task keeps running", task.isActive)
        task.join()
        assertFalse(cancelled)
        assertTrue(musicPlaying)
        // بعد از کار جاری، درخواست صف
        val next = queue.poll()!!
        log.add("task:${next.text}")
        assertEquals(listOf("task:$running", "music started", "task:یه تلگرام رو هم نگاه کن"), log)
        assertTrue(next.note.contains(running))
        assertTrue(musicPlaying)            // هیچ‌چیز آهنگ را قطع نکرد
        assertTrue(queue.isEmpty)
    }

    // ─── مرز امن: نیمه‌تایپ رها نمی‌شود
    @Test fun cancelWaitsForTypingStepToFinish() = runBlocking {
        val typed = StringBuilder()
        var afterStep = false
        val job = launch {
            StepGuard.run("type_text") { for (c in "سلام رضا") { typed.append(c); delay(10) } }
            afterStep = true
        }
        delay(25)
        assertTrue(StepGuard.busyNow)
        job.cancel(); job.join()
        assertEquals("سلام رضا", typed.toString())   // کامل تایپ شد
        assertFalse(afterStep)                        // قدم بعدی اجرا نشد
        assertFalse(StepGuard.busyNow)
    }

    @Test fun nonAtomicStepCancelsImmediately() = runBlocking {
        var finished = false
        val job = launch { StepGuard.run("wait") { delay(500); finished = true } }
        delay(20); job.cancel(); job.join()
        assertFalse(finished)
    }
}
