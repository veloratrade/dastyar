package ir.dastyar.agent

import android.content.Context
import android.os.Build

/**
 * 2.32.41 §136: the one place the app-knowledge store is read and written on the phone (file `files/app_knowledge.json`, app-private,
 * no backup of personal data because none is stored). Keeps, per task, which entries were learned/corrected (they get ✓/✗ from the task's
 * outcome) and which apps' blocks were already put in the prompt (once per app per task — every step's prompt pays for the block).
 */
object AppKnowledgeHub {
    @Volatile private var file: AppKnowledgeFile? = null
    @Volatile private var cache: AppKnowledge.Store? = null
    private val learnedThisTask = HashMap<String, MutableSet<String>>()
    private val shownThisTask = HashSet<String>()
    private val lock = Any()

    fun day(): Int = (System.currentTimeMillis() / 86_400_000L).toInt()

    private fun store(ctx: Context): AppKnowledge.Store = synchronized(lock) {
        cache ?: run {
            val f = file ?: AppKnowledgeFile(java.io.File(ctx.filesDir, "app_knowledge.json")).also { file = it }
            f.load().also { cache = it }
        }
    }

    private fun put(ctx: Context, s: AppKnowledge.Store) = synchronized(lock) {
        cache = s
        (file ?: AppKnowledgeFile(java.io.File(ctx.filesDir, "app_knowledge.json")).also { file = it }).save(s)
    }

    data class Ver(val label: String, val name: String, val code: Long)

    fun version(ctx: Context, pkg: String): Ver = try {
        val pm = ctx.packageManager
        val pi = pm.getPackageInfo(pkg, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        Ver(pi.applicationInfo?.loadLabel(pm)?.toString().orEmpty(), pi.versionName.orEmpty(), code)
    } catch (_: Exception) { Ver("", "", 0L) }

    fun newTask() = synchronized(lock) { learnedThisTask.clear(); shownThisTask.clear() }

    /**
     * The prompt block for [pkg] (empty when nothing is known). Put on every step while that app is on screen: older steps' observations are
     * cut by AgentRunner.trimmed, so only the newest one reliably carries it; zero cost for an app with no entries. Logged once per task.
     */
    fun block(ctx: Context, pkg: String): String {
        if (pkg.isBlank() || pkg == ctx.packageName || !pkg.contains('.')) return ""
        val first = synchronized(lock) { shownThisTask.add(pkg) }
        var s = store(ctx)
        val known = s.apps[pkg] ?: return ""
        if (first) {
            val v = version(ctx, pkg)
            if (v.code > 0 && known.vc != v.code) { s = AppKnowledge.seen(s, pkg, v.label, v.name, v.code, day()); put(ctx, s) }
        }
        val (b, shown) = AppKnowledge.block(s, pkg, day())
        if (first && b.isNotBlank()) AudioDiag.log("hands", "app knowledge (§136): $pkg v${s.apps[pkg]?.versionName} → ${shown.size} entries in the prompt")
        return b
    }

    fun learn(ctx: Context, pkg: String, kind: AppKnowledge.Kind, key: String, text: String, userTexts: List<String>, source: String = "model"): AppKnowledge.Result {
        val v = version(ctx, pkg)
        val r = AppKnowledge.learn(store(ctx), pkg, v.label, v.name, v.code, kind, key, text, day(), userTexts, source)
        if (r.outcome != AppKnowledge.Outcome.REFUSED) {
            put(ctx, r.store)
            // auto entries (a measured calibration) are re-checked every use; only what the model learned is judged by the task outcome
            if (source == "model") synchronized(lock) { learnedThisTask.getOrPut(pkg) { HashSet() }.add("${kind.id}:${AppKnowledge.normKey(key)}") }
        }
        AudioDiag.log("hands", "app knowledge (§136): learn ${kind.id} «${AppKnowledge.normKey(key)}» $pkg → ${r.outcome.name.lowercase()}${if (r.why.isNotBlank()) " (${r.why})" else ""}")
        return r
    }

    /** 2.32.46 §145: a stored entry (a tutorial workflow) was replayed in this task ⇒ it gets this task's ✓/✗ like a learned one. */
    fun used(pkg: String, kind: AppKnowledge.Kind, key: String) = synchronized(lock) { learnedThisTask.getOrPut(pkg) { HashSet() }.add("${kind.id}:${AppKnowledge.normKey(key)}") }

    /** 2.32.46 §145: the workflow entry [key] (or the best-matching one) of [pkg], or null. */
    fun workflow(ctx: Context, pkg: String, key: String): AppKnowledge.Entry? {
        val list = store(ctx).apps[pkg]?.entries?.filter { it.kind == AppKnowledge.Kind.WORKFLOW }.orEmpty()
        val k = AppKnowledge.normKey(key)
        return list.firstOrNull { it.key == k } ?: list.firstOrNull { k.isNotEmpty() && (it.key.contains(k) || k.contains(it.key)) } ?: list.singleOrNull()
    }

    fun wrong(ctx: Context, pkg: String, kind: AppKnowledge.Kind?, key: String, fix: String?, userTexts: List<String>): AppKnowledge.Result {
        val r = AppKnowledge.wrong(store(ctx), pkg, kind, key, fix, day(), userTexts)
        if (r.outcome != AppKnowledge.Outcome.REFUSED) put(ctx, r.store)
        AudioDiag.log("hands", "app knowledge (§136): wrong «${AppKnowledge.normKey(key)}» $pkg → ${r.outcome.name.lowercase()}${if (r.why.isNotBlank()) " (${r.why})" else ""}")
        return r
    }

    fun forget(ctx: Context, pkg: String?, key: String?) { put(ctx, AppKnowledge.forget(store(ctx), pkg, key)) }

    fun show(ctx: Context, pkg: String?): String = AppKnowledge.show(store(ctx), pkg, day())

    /** A measured calibration text («spp=…;b=…») remembered for this app, or null. */
    fun calibration(ctx: Context, pkg: String, key: String): String? =
        store(ctx).apps[pkg]?.entries?.firstOrNull { it.kind == AppKnowledge.Kind.CALIBRATION && it.key == AppKnowledge.normKey(key) }?.text

    /** Task end: entries learned/corrected in this task get ✓ (verified finish) or ✗ (failed finish). A question asked is no outcome. */
    fun taskEnd(ctx: Context, success: Boolean, asked: Boolean) {
        if (asked) return
        val learned = synchronized(lock) { learnedThisTask.mapValues { it.value.toSet() }.also { learnedThisTask.clear() } }
        if (learned.isEmpty()) return
        var s = store(ctx)
        for ((pkg, keys) in learned) s = AppKnowledge.outcome(s, pkg, keys, success, day())
        put(ctx, s)
        AudioDiag.log("hands", "app knowledge (§136): task ${if (success) "verified" else "failed"} → ${learned.values.sumOf { it.size }} entries ${if (success) "✓" else "✗"}")
    }
}
