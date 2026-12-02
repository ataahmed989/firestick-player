package app.fireplayer.live.stalker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * T7: a source scan of the portal code. Every `Log.` call there is the tag plus literals and allowed names (counts,
 * ms, codes, fixed words, the playlist id, a class's simple name); no call hands Log a throwable; and no exception is
 * built from a string template or another exception's message. The portal URL, MAC, token, commands, links and
 * answers must never reach the log (BUILD-SPEC §0 rule 4).
 */
class StalkerLogPrivacyTest {

    // ---- The rules ------------------------------------------------------------------------------------------------

    /** Names a log line may show: the last part of a name (`listing.listMs` → `listMs`). */
    private val allowed = setOf(
        "ms", "code", "kind", "word", "simpleName", "count", "n", "id", "playlistId", "bytes", "listMs", "readMs",
        "size", "removed",
    )

    /** Never in a log line, at any position of a name. */
    private val denied = setOf(
        "url", "uri", "spec", "mac", "token", "cmd", "link", "endpoint", "login", "password", "serial", "device",
        "deviceId", "deviceId2", "signature", "body", "message", "localizedMessage", "e", "t", "source", "host", "base",
        "cfg", "headers", "answer", "root", "js", "text", "opened", "current", "target", "placeholder",
    )

    private val logCall = Regex("""\bLog\.(v|d|i|w|e|wtf)\(""")
    private val exceptionCall = Regex("""\b(\w*(Exception|Failure|Error))\(""")

    /** Problems in [src] (one line each), [name] for the messages; [onlyPortalLines] keeps lines naming the portal. */
    private fun scan(name: String, src: String, onlyPortalLines: Boolean = false): List<String> {
        val out = ArrayList<String>()
        for (m in logCall.findAll(src)) {
            val open = m.range.last
            val (args, end) = callArgs(src, open)
            val call = src.substring(m.range.first, end)
            if (onlyPortalLines && !call.contains("portal", ignoreCase = true)) continue
            val where = "$name:${lineOf(src, m.range.first)}"
            if (args.size != 2) {
                out += "$where: Log call with ${args.size} arguments (a throwable overload?): $call"
                continue
            }
            if (args[0].trim() != "TAG") out += "$where: tag isn't TAG: $call"
            out += messageProblems(args[1]).map { "$where: $it in $call" }
        }
        if (onlyPortalLines) return out
        for (m in exceptionCall.findAll(src)) {
            // A declaration (class or function), not a construction.
            if (Regex("""(class|fun)\s+$""").containsMatchIn(src.substring(maxOf(0, m.range.first - 20), m.range.first))) continue
            val open = m.range.last
            val (args, end) = callArgs(src, open)
            val call = src.substring(m.range.first, end)
            val where = "$name:${lineOf(src, m.range.first)}"
            for (a in args) {
                if (Regex("""\.(message|localizedMessage)\b""").containsMatchIn(a)) {
                    out += "$where: an exception built from another's message: $call"
                }
                for (lit in literals(a)) {
                    if (templates(lit).isNotEmpty()) out += "$where: an exception message from a template: $call"
                }
            }
            if (m.groupValues[1] == "PortalIOException" && args.size == 1) {
                val a = args[0].trim()
                if (a != "kind" && !a.endsWith(".simpleName") && a != "simpleName") {
                    out += "$where: PortalIOException takes a class name or a fixed word only: $call"
                }
            }
        }
        return out
    }

    /** What's wrong with a log message argument: `"literal $ok" + ok + "…"`. */
    private fun messageProblems(arg: String): List<String> {
        val out = ArrayList<String>()
        for (piece in splitTop(arg, '+')) {
            val p = piece.trim()
            if (p.startsWith("\"")) {
                for (t in templates(p)) if (!exprOk(t)) out += "\"\$$t\" isn't allowed"
            } else if (!exprOk(p)) {
                out += "\"$p\" isn't allowed"
            }
        }
        return out
    }

    /** An allowed expression: allowed names (and numbers) with arithmetic, a class's simple name, or a log word. */
    private fun exprOk(expr: String): Boolean {
        val e = expr.trim().removePrefix("{").removeSuffix("}").trim()
        if (Regex("""^StalkerSync\.logWord\([\w.]+\)$""").matches(e)) return true
        if (Regex("""^\(?[\w.?: ]+\)?\.javaClass\.simpleName$""").matches(e)) return true
        if (Regex("""[^\w.\s+\-*/()]""").containsMatchIn(e)) return false
        val names = Regex("""[A-Za-z_][\w.]*""").findAll(e).map { it.value }.toList()
        if (names.isEmpty()) return true
        return names.all { n ->
            val parts = n.split('.')
            parts.none { it in denied } && parts.last() in allowed
        }
    }

    // ---- A little Kotlin reading ----------------------------------------------------------------------------------

    private fun lineOf(src: String, at: Int) = src.substring(0, at).count { it == '\n' } + 1

    /** Index after the string literal starting at [i0] (its opening quote). */
    private fun skipString(s: String, i0: Int): Int {
        val raw = s.startsWith("\"\"\"", i0)
        var i = i0 + if (raw) 3 else 1
        while (i < s.length) {
            if (raw && s.startsWith("\"\"\"", i)) return i + 3
            val c = s[i]
            if (!raw && c == '\\') { i += 2; continue }
            if (!raw && c == '"') return i + 1
            if (c == '$' && i + 1 < s.length && s[i + 1] == '{') { i = skipBraces(s, i + 1); continue }
            i++
        }
        throw IllegalStateException("unterminated string")
    }

    private fun skipChar(s: String, i0: Int): Int {
        var i = i0 + 1
        if (s[i] == '\\') i++
        while (i < s.length && s[i] != '\'') i++
        return i + 1
    }

    /** Index after the `}` matching the `{` at [i0]. */
    private fun skipBraces(s: String, i0: Int): Int {
        var depth = 0
        var i = i0
        while (i < s.length) {
            when (s[i]) {
                '"' -> { i = skipString(s, i); continue }
                '\'' -> { i = skipChar(s, i); continue }
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) return i + 1 }
            }
            i++
        }
        throw IllegalStateException("unbalanced braces")
    }

    /** The top-level arguments of the call whose `(` is at [open], and the index after its `)`. */
    private fun callArgs(s: String, open: Int): Pair<List<String>, Int> {
        val args = ArrayList<String>()
        var depth = 0
        var start = open + 1
        var i = open
        while (i < s.length) {
            when (s[i]) {
                '"' -> { i = skipString(s, i); continue }
                '\'' -> { i = skipChar(s, i); continue }
                '(', '[', '{' -> depth++
                ')', ']', '}' -> {
                    depth--
                    if (depth == 0) {
                        val last = s.substring(start, i)
                        if (last.isNotBlank() || args.isNotEmpty()) args += last
                        return args to i + 1
                    }
                }
                ',' -> if (depth == 1) { args += s.substring(start, i); start = i + 1 }
            }
            i++
        }
        throw IllegalStateException("unbalanced call")
    }

    /** [s] split on [sep] outside strings and brackets. */
    private fun splitTop(s: String, sep: Char): List<String> {
        val out = ArrayList<String>()
        var depth = 0
        var start = 0
        var i = 0
        while (i < s.length) {
            when (s[i]) {
                '"' -> { i = skipString(s, i); continue }
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth--
                sep -> if (depth == 0) { out += s.substring(start, i); start = i + 1 }
            }
            i++
        }
        out += s.substring(start)
        return out
    }

    /** The string literals in [s]. */
    private fun literals(s: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < s.length) {
            if (s[i] == '"') {
                val end = skipString(s, i)
                out += s.substring(i, end)
                i = end
            } else {
                i++
            }
        }
        return out
    }

    /** The templates in string literal [lit]: `$name` as `name`, `${expr}` as `{expr}`. */
    private fun templates(lit: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < lit.length) {
            val c = lit[i]
            if (c == '\\') { i += 2; continue }
            if (c == '$' && i + 1 < lit.length) {
                if (lit[i + 1] == '{') {
                    val end = skipBraces(lit, i + 1)
                    out += lit.substring(i + 1, end)
                    i = end
                    continue
                }
                val m = Regex("""^[A-Za-z_]\w*""").find(lit.substring(i + 1))
                if (m != null) {
                    out += m.value
                    i += 1 + m.value.length
                    continue
                }
            }
            i++
        }
        return out
    }

    // ---- The scan -------------------------------------------------------------------------------------------------

    private fun mainDir(): File {
        for (c in listOf("src/main/java", "app/src/main/java")) {
            val f = File(c)
            if (File(f, "app/fireplayer/live/stalker").isDirectory) return f
        }
        throw AssertionError("can't find the app's sources from ${File(".").absolutePath}")
    }

    @Test fun `portal code logs nothing secret`() {
        val main = mainDir()
        val files = File(main, "app/fireplayer/live/stalker").listFiles { f -> f.name.endsWith(".kt") }!!.sorted() +
            File(main, "app/fireplayer/playback/PortalLinkDataSource.kt")
        assertTrue("the portal sources are there", files.size >= 8)
        val problems = files.flatMap { scan(it.name, it.readText()) }
        assertEquals(problems.joinToString("\n"), 0, problems.size)
        // The scan did see the log lines (a broken scan would pass everything).
        val calls = files.sumOf { f -> logCall.findAll(f.readText()).count() }
        assertTrue("log calls found: $calls", calls >= 8)
    }

    @Test fun `the update's portal log lines log nothing secret`() {
        val f = File(mainDir(), "app/fireplayer/live/LiveSync.kt")
        val src = f.readText()
        val problems = scan(f.name, src, onlyPortalLines = true)
        assertEquals(problems.joinToString("\n"), 0, problems.size)
        assertTrue(logCall.findAll(src).count { src.substring(it.range.first).substringBefore('\n').contains("portal") } >= 3)
    }

    @Test fun `the scan catches what it must`() {
        fun bad(src: String) = assertTrue(src, scan("x", src).isNotEmpty())
        fun good(src: String) = assertEquals(src, emptyList<String>(), scan("x", src))
        good("""Log.i(TAG, "Live: portal link in ${'$'}ms ms")""")
        good("""Log.i(TAG, "Live: portal refused a link (${'$'}code)")""")
        good("""Log.i(TAG, "Playlist ${'$'}{p.id}: portal lists ${'$'}{listing.bytes / 1024} KB")""")
        good("""Log.w(TAG, "failed: ${'$'}{StalkerSync.logWord(t)}")""")
        good("""Log.w(TAG, "failed: ${'$'}{e.javaClass.simpleName}")""")
        good("""Log.w(TAG, "fixed " + count)""")
        good("""throw PortalIOException(e.javaClass.simpleName)""")
        good("""throw PortalIOException(kind)""")
        for (name in listOf("url", "uri", "spec", "mac", "token", "cmd", "link", "endpoint", "login", "password",
            "serial", "device", "body", "message", "e", "t")) {
            bad("""Log.i(TAG, "x ${'$'}$name")""")
            bad("""Log.i(TAG, "x ${'$'}{$name}")""")
            bad("""Log.i(TAG, "x " + $name)""")
        }
        bad("""Log.i(TAG, "x ${'$'}{source.url}")""")
        bad("""Log.i(TAG, "x ${'$'}{cfg.mac.length}")""")
        bad("""Log.w(TAG, "failed", e)""")
        bad("""Log.w(TAG, "failed: ${'$'}{t.message}")""")
        bad("""Log.w(TAG, "failed: ${'$'}e")""")
        bad("""Log.w(TAG, "a ${'$'}{s.link(cmd, 1)}")""")
        bad("""throw IOException("no portal at ${'$'}url")""")
        bad("""throw IllegalStateException("bad ${'$'}{answer}")""")
        bad("""throw IOException(e.message)""")
        bad("""throw PortalIOException(url)""")
    }
}
