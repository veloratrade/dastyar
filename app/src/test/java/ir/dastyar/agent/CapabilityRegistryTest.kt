package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 2.32.32 §119: the registry, the declarations the model sees and the handlers that run them are the same set of tools. */
class CapabilityRegistryTest {
    private val common = setOf("description", "risk")

    private fun declared(): Map<String, org.json.JSONObject> {
        val m = LinkedHashMap<String, org.json.JSONObject>()
        for (i in 0 until Tools.declarations.length()) Tools.declarations.getJSONObject(i).let { m[it.getString("name")] = it }
        for (i in 0 until Tools.quickDeclarations.length()) Tools.quickDeclarations.getJSONObject(i).let { m.putIfAbsent(it.getString("name"), it) }
        return m
    }

    private fun src(name: String): String {
        val root = listOf(File("src/main/java/ir/dastyar/agent"), File("app/src/main/java/ir/dastyar/agent")).first { it.isDirectory }
        return File(root, name).readText()
    }

    /** Branch labels of ActionExecutor.execute's `when (call.name)` («"tap", "long_press" ->», «"find_file" ->»). */
    private fun executorHandlers(): Set<String> {
        val s = src("ActionExecutor.kt")
        val start = s.indexOf("suspend fun execute(call: FunctionCall")
        val end = s.indexOf("else -> \"خطا: تابع ناشناخته", start)
        assertTrue("execute() when-block found", start > 0 && end > start)
        val label = Regex("(?m)^\\s{12}((?:\"[a-z_]+\"\\s*,\\s*)*\"[a-z_]+\")\\s*->")
        return label.findAll(s.substring(start, end)).flatMap { m -> Regex("\"([a-z_]+)\"").findAll(m.groupValues[1]).map { it.groupValues[1] } }.toSet()
    }

    @Test fun everyDeclaredToolHasOneEntryAndBack() {
        val names = declared().keys
        val reg = CapabilityRegistry.all.map { it.name }
        assertEquals("no duplicate entries", reg.size, reg.toSet().size)
        assertEquals("declared tools == registry", names, reg.toSet())
    }

    @Test fun inputsMatchTheSchema() {
        for ((name, d) in declared()) {
            val props = d.getJSONObject("parameters").getJSONObject("properties").keys().asSequence().toSet() - common
            assertEquals("inputs of $name", props, CapabilityRegistry.get(name)!!.inputs)
        }
    }

    @Test fun noToolWithoutAHandler() {
        val exec = executorHandlers()
        val reg = CapabilityRegistry.all
        for (c in reg.filter { it.handler == CapabilityRegistry.Handler.EXECUTOR }) assertTrue("${c.name}: no ActionExecutor branch", c.name in exec)
        // every executor branch is a registered tool (no hidden, unadvertised handler drifting from the registry)
        for (h in exec) assertTrue("executor branch «$h» not in the registry", CapabilityRegistry.get(h)?.handler == CapabilityRegistry.Handler.EXECUTOR)
        val runner = src("AgentRunner.kt")
        for (c in reg.filter { it.handler == CapabilityRegistry.Handler.RUNNER }) assertTrue("${c.name}: not handled in AgentRunner", runner.contains("\"${c.name}\""))
    }

    @Test fun nothingAdvertisedThatDoesNotWork() {
        for (name in declared().keys) assertTrue("$name is declared to the model but not usable", CapabilityRegistry.usable(name))
        for (q in Tools.QUICK_TOOLS) assertTrue("quick tool $q not registered", CapabilityRegistry.get(q) != null)
        // 2.32.35 §122: download_file is a real tool now; something that does not exist is still NOT_IMPLEMENTED
        assertEquals(CapabilityRegistry.Status.IMPLEMENTED, CapabilityRegistry.availability("download_file", 34))
        assertTrue(CapabilityRegistry.usable("download_file"))
        assertEquals(CapabilityRegistry.Status.NOT_IMPLEMENTED, CapabilityRegistry.availability("rename_file", 34))
        assertFalse(CapabilityRegistry.usable("rename_file"))
        assertEquals(CapabilityRegistry.Status.BLOCKED_BY_ANDROID, CapabilityRegistry.availability("tap", 25))
    }

    @Test fun permissionsAreInTheManifest() {
        val root = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val manifest = File(root, "AndroidManifest.xml").readText()
        for (c in CapabilityRegistry.all) for (p in c.permissions) assertTrue("${c.name}: $p not in AndroidManifest.xml", manifest.contains("android:name=\"$p\""))
    }

    @Test fun verificationIsHonest() {
        // opening a page only proves the intent started — GoalGate never counts it as a download (§118)
        assertEquals(CapabilityRegistry.Verify.INTENT_STARTED, CapabilityRegistry.get("open_url")!!.verify)
        assertEquals(CapabilityRegistry.Verify.AUDIO_PLAYING, CapabilityRegistry.get("play_media")!!.verify)
        assertEquals(CapabilityRegistry.Status.PARTIALLY_IMPLEMENTED, CapabilityRegistry.get("play_media")!!.status)
        // 2.32.35 §122: a download is verified on the file itself, never by a page that opened
        assertEquals(CapabilityRegistry.Verify.FILE_EXISTS, CapabilityRegistry.get("download_file")!!.verify)
        assertEquals(CapabilityRegistry.Verify.FILE_EXISTS, CapabilityRegistry.get("await_download")!!.verify)
        // every sensitive tool is one SafetyGuard/ConfirmPolicy knows (call, message, share, schedule)
        assertEquals(setOf("share_file", "place_call", "smart_call", "schedule_task", "send_message"),
            CapabilityRegistry.all.filter { it.risk == CapabilityRegistry.Risk.SENSITIVE }.map { it.name }.toSet())
    }
}
