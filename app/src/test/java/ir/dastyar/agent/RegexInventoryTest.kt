package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * ۲.۳۰.۲ — علت ریشه‌ای کرش‌های ۲.۳۰.۱: الگوی `\{([^{}\n]{1,70})}` در StageDirections روی JVM درست بود ولی موتور regex اندروید
 * (ICU) «}» آزاد را نمی‌پذیرد؛ شیء StageDirections هنگام اولین استفاده (هر پیام گپ، هر جمله‌ی گفتاری، هر جواب) PatternSyntaxException
 * می‌داد و اپ بسته می‌شد. تست‌های JVM این را نمی‌دیدند.
 *
 * این تست هر regex برنامه را با [IcuRegexLint] (قاعده‌هایی که ICU سخت‌تر از جاواست) می‌سنجد:
 *  1. همه‌ی regexهای ثابت (فیلدهای static/object، داخل List/Set/Map/Array هم) با بازتاب؛
 *  2. همه‌ی الگوهای ثابتِ داخل کد (`Regex("…")`، `"…".toRegex()`) از روی سورس.
 * فهرست کامل هم در `build/regex-inventory.txt` نوشته می‌شود تا `skills/tools/icu_regex_check.py` با خود ICU بسنجد.
 */
class RegexInventoryTest {

    @Test fun lintRules() {
        assertEquals(null, IcuRegexLint.check("\\{([^{}\\n]{1,70})\\}"))
        assertTrue(IcuRegexLint.check("\\{([^{}\\n]{1,70})}") != null)   // همان الگوی کرش ۲.۳۰.۱
        assertTrue(IcuRegexLint.check("a{") != null)
        assertTrue(IcuRegexLint.check("{x") != null)
        assertEquals(null, IcuRegexLint.check("x{2}y{1,}z{0,3}"))
        assertEquals(null, IcuRegexLint.check("[{}]"))
        assertEquals(null, IcuRegexLint.check("\\p{L}+\\P{M}"))
        assertTrue(IcuRegexLint.check("(?<=a+)b") != null)
        assertEquals(null, IcuRegexLint.check("(?<=[.!?\\n])x(?<![*\\w])"))
        assertEquals(null, IcuRegexLint.check("\\Qa{b}\\E"))
    }

    @Test fun staticRegexesAreIcuSafe() {
        val classesDir = listOf("build/tmp/kotlin-classes/debug", "build/tmp/kotlin-classes/release").map { File(it) }.firstOrNull { it.exists() } ?: return
        val out = StringBuilder(); val bad = ArrayList<String>(); var n = 0
        fun collect(v: Any?, sink: MutableList<String>, depth: Int = 0) {
            if (v == null || depth > 3) return
            when (v) {
                is Regex -> sink.add(v.pattern)
                is java.util.regex.Pattern -> sink.add(v.pattern())
                is Map<*, *> -> { v.keys.forEach { collect(it, sink, depth + 1) }; v.values.forEach { collect(it, sink, depth + 1) } }
                is Iterable<*> -> v.forEach { collect(it, sink, depth + 1) }
                is Array<*> -> v.forEach { collect(it, sink, depth + 1) }
                is Pair<*, *> -> { collect(v.first, sink, depth + 1); collect(v.second, sink, depth + 1) }
            }
        }
        classesDir.walkTopDown().filter { it.isFile && it.name.endsWith(".class") }.forEach { f ->
            val name = f.relativeTo(classesDir).path.removeSuffix(".class").replace(File.separatorChar, '.')
            val cls = try { Class.forName(name, false, javaClass.classLoader) } catch (_: Throwable) { return@forEach }
            for (fld in try { cls.declaredFields } catch (_: Throwable) { emptyArray() }) {
                if (!java.lang.reflect.Modifier.isStatic(fld.modifiers) || fld.type.isPrimitive || fld.type == String::class.java) continue
                val v = try { fld.isAccessible = true; fld.get(null) } catch (_: Throwable) { null } ?: continue
                val pats = ArrayList<String>(); collect(v, pats)
                for (p in pats) {
                    n++
                    out.append(name).append('#').append(fld.name).append('\t').append(p.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")).append('\n')
                    IcuRegexLint.check(p)?.let { bad.add("$name#${fld.name}: $it  «${p.take(120)}»") }
                }
            }
        }
        File("build/regex-inventory.txt").writeText(out.toString())
        assertTrue("static regexes found: $n", n > 30)
        assertTrue("ICU-incompatible regexes:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun sourceRegexLiteralsAreIcuSafe() {
        val src = File("src/main/java").takeIf { it.exists() } ?: return
        val bad = ArrayList<String>(); var n = 0
        src.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.forEach { f ->
            val text = f.readText()
            for (lit in KotlinRegexLiterals.find(text)) {
                if (lit.templated) continue                       // ${…} / $name: الگوی پویا، از روی سورس سنجیدنی نیست
                val pat = if (lit.raw) lit.body else IcuRegexLint.unescapeKotlin(lit.body)
                n++
                IcuRegexLint.check(pat)?.let { bad.add("${f.name}:${text.substring(0, lit.start).count { c -> c == '\n' } + 1}: $it") }
            }
        }
        assertTrue("literals found: $n", n > 100)
        assertTrue("ICU-incompatible regex literals:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun literalScannerHandlesLongAndNestedStrings() {
        val long = "x".repeat(200_000)
        val src = "val a = Regex(\"$long\")\nval b = \"\\\\d+\".toRegex()\n// Regex(\"{\")\nval c = Regex(\"\"\"a{2}\"\"\", RegexOption.IGNORE_CASE)\n" +
            "val d = Regex(\"a\${f(\"}\")}b\")\nval e = '\"'\nval g = Regex(\"q\" + h)\n/* Regex(\"}\") */"
        val lits = KotlinRegexLiterals.find(src)
        assertEquals(4, lits.size)
        assertEquals(long, lits[0].body)
        assertEquals("\\\\d+", lits[1].body)
        assertTrue(lits[2].raw); assertEquals("a{2}", lits[2].body)
        assertTrue(lits[3].templated)
    }
}

/**
 * ۲.۳۱ — پیمایشگر نویسه‌به‌نویسه‌ی رشته‌های Kotlin برای یافتن `Regex("…")`، `Regex("""…""")` و `"…".toRegex()`.
 * جایگزین regex قبلی که روی رشته‌های بلند (تکرارِ `(?:[^"\\]|\\.)*`) StackOverflowError می‌داد.
 * توضیح‌ها (`//`، `/* */`) و نویسه‌های تکی (`'"'`) رد می‌شوند؛ قالب‌های `${…}` با رشته‌های تودرتو دنبال می‌شوند.
 */
object KotlinRegexLiterals {
    class Lit(val start: Int, val body: String, val raw: Boolean, val templated: Boolean)

    fun find(t: String): List<Lit> {
        val out = ArrayList<Lit>()
        var i = 0
        while (i < t.length) {
            val c = t[i]
            when {
                c == '/' && t.startsWith("//", i) -> { val e = t.indexOf('\n', i); i = if (e < 0) t.length else e + 1 }
                c == '/' && t.startsWith("/*", i) -> { val e = t.indexOf("*/", i + 2); i = if (e < 0) t.length else e + 2 }
                c == '\'' -> i = skipChar(t, i)
                c == '"' -> {
                    val s = i
                    val raw = t.startsWith("\"\"\"", i)
                    val (bodyEnd, end, templated) = if (raw) readRaw(t, i) else readEsc(t, i)
                    val body = t.substring(s + (if (raw) 3 else 1), bodyEnd)
                    val viaCtor = precededByRegexCtor(t, s) && followedBy(t, end, ',', ')')
                    val viaExt = t.startsWith(".toRegex()", end) && !raw
                    if (viaCtor || viaExt) out.add(Lit(s, body, raw, templated))
                    i = end
                }
                else -> i++
            }
        }
        return out
    }

    private fun precededByRegexCtor(t: String, quote: Int): Boolean {
        var j = quote - 1
        while (j >= 0 && t[j].isWhitespace()) j--
        return j >= 5 && t.regionMatches(j - 5, "Regex(", 0, 6)
    }

    private fun followedBy(t: String, from: Int, vararg cs: Char): Boolean {
        var j = from
        while (j < t.length && t[j].isWhitespace()) j++
        return j < t.length && t[j] in cs
    }

    private fun skipChar(t: String, i: Int): Int {
        // 'x'  '\n'  '\u0041' — اگر نویسه‌ی تکی معتبر نبود فقط از «'» رد شو
        if (i + 1 < t.length && t[i + 1] == '\\') { val e = t.indexOf('\'', i + 2); return if (e < 0 || e - i > 8) i + 1 else e + 1 }
        return if (i + 2 < t.length && t[i + 2] == '\'') i + 3 else i + 1
    }

    /** رشته‌ی خام `"""…"""`: (پایان بدنه، اندیس بعد از رشته، قالب‌دار؟) */
    private fun readRaw(t: String, i: Int): Triple<Int, Int, Boolean> {
        var j = i + 3; var templated = false
        while (j < t.length) {
            if (t.startsWith("\"\"\"", j)) {
                var k = j + 3; while (k < t.length && t[k] == '"') k++   // """" در پایان: نقل‌قول‌های اضافه جزو بدنه‌اند
                return Triple(k - 3, k, templated)
            }
            if (t[j] == '$' && j + 1 < t.length && (t[j + 1] == '{' || t[j + 1].isLetter() || t[j + 1] == '_')) {
                templated = true
                if (t[j + 1] == '{') { j = skipTemplate(t, j + 1); continue }
            }
            j++
        }
        return Triple(t.length, t.length, templated)
    }

    /** رشته‌ی عادی `"…"` با گریز: (پایان بدنه، اندیس بعد از رشته، قالب‌دار؟) */
    private fun readEsc(t: String, i: Int): Triple<Int, Int, Boolean> {
        var j = i + 1; var templated = false
        while (j < t.length) {
            val c = t[j]
            when {
                c == '\\' -> j += 2
                c == '"' -> return Triple(j, j + 1, templated)
                c == '\n' -> return Triple(j, j, templated)              // رشته‌ی ناتمام؛ نباید رخ دهد
                c == '$' && j + 1 < t.length && t[j + 1] == '{' -> { templated = true; j = skipTemplate(t, j + 1) }
                c == '$' && j + 1 < t.length && (t[j + 1].isLetter() || t[j + 1] == '_') -> { templated = true; j++ }
                else -> j++
            }
        }
        return Triple(t.length, t.length, templated)
    }

    /** از `{` تا `}` هم‌تراز، با رد کردن رشته‌های تودرتو. */
    private fun skipTemplate(t: String, open: Int): Int {
        var j = open + 1; var depth = 1
        while (j < t.length && depth > 0) {
            when (t[j]) {
                '{' -> { depth++; j++ }
                '}' -> { depth--; j++ }
                '\'' -> j = skipChar(t, j)
                '"' -> j = if (t.startsWith("\"\"\"", j)) readRaw(t, j).second else readEsc(t, j).second
                else -> j++
            }
        }
        return j
    }
}

/** قاعده‌هایی که موتور regex اندروید (ICU) سخت‌تر از java.util.regex می‌گیرد. null = سالم. */
object IcuRegexLint {
    private val quant = Regex("\\{\\d+(,\\d*)?\\}")

    fun check(p: String): String? {
        var i = 0; var inClass = 0
        val lookbehindStarts = ArrayList<Int>(); val groupStack = ArrayList<Boolean>()
        while (i < p.length) {
            val c = p[i]
            if (c == '\\') {
                if (i + 1 < p.length && p[i + 1] == 'Q') { val e = p.indexOf("\\E", i + 2); i = if (e < 0) p.length else e + 2; continue }
                if (i + 1 < p.length && (p[i + 1] == 'p' || p[i + 1] == 'P') && i + 2 < p.length && p[i + 2] == '{') { val e = p.indexOf('}', i); i = if (e < 0) p.length else e + 1; continue }
                if (i + 1 < p.length && (p[i + 1] == 'x' || p[i + 1] == 'N') && i + 2 < p.length && p[i + 2] == '{') { val e = p.indexOf('}', i); i = if (e < 0) p.length else e + 1; continue }
                i += 2; continue
            }
            if (inClass > 0) {
                if (c == '[') inClass++ else if (c == ']') inClass--
                i++; continue
            }
            when (c) {
                '[' -> { inClass = 1; i++; if (i < p.length && p[i] == '^') i++; if (i < p.length && p[i] == ']') i++; continue }
                '{' -> {
                    val m = quant.matchAt(p, i) ?: return "unescaped '{' at $i (not a {n,m} quantifier)"
                    if (groupStack.lastOrNull() == true && m.groups[1] != null && m.groups[1]!!.value == ",") return "unbounded {n,} inside look-behind at $i"
                    i = m.range.last + 1; continue
                }
                '}' -> return "unescaped '}' at $i"
                '(' -> { val lb = p.startsWith("(?<=", i) || p.startsWith("(?<!", i); groupStack.add(lb || groupStack.lastOrNull() == true); i++; continue }
                ')' -> { if (groupStack.isNotEmpty()) groupStack.removeAt(groupStack.lastIndex); i++; continue }
                '*', '+' -> { if (groupStack.lastOrNull() == true) return "unbounded '$c' inside look-behind at $i"; i++; continue }
            }
            i++
        }
        return null
    }

    fun unescapeKotlin(s: String): String {
        val b = StringBuilder(); var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'u' -> { b.append(s.substring(i + 2, i + 6).toInt(16).toChar()); i += 6; continue }
                    'n' -> b.append('\n'); 't' -> b.append('\t'); 'r' -> b.append('\r'); 'b' -> b.append('\b')
                    else -> b.append(n)
                }
                i += 2; continue
            }
            b.append(c); i++
        }
        return b.toString()
    }
}
