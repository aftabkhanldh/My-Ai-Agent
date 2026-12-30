package me.rerere.rikkahub.agentv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private val PLAN = ToolSpec("task_plan_update", mapOf(
    "items" to Param(ParamType.ARRAY, required = true, itemType = ParamType.OBJECT, splitLines = true)))
private val READ = ToolSpec("fs_read_range", mapOf(
    "path" to Param(ParamType.STRING, required = true, aliases = listOf("file_path")),
    "start_line" to Param(ParamType.INTEGER), "end_line" to Param(ParamType.INTEGER)))

private fun ok(spec: ToolSpec, raw: String) = ToolArgsRepair.repair(spec, raw) as ArgsOutcome.Ok

class RepairParserTest {
    @Test fun stringifiedArrayFromTheOriginalBug() {
        val r = ok(PLAN, """{"items": "[{\"title\":\"fix\",\"done\":false}]"}""")
        assertEquals(1, (r.args["items"] as List<*>).size)
    }

    @Test fun plainTextPlanIsSplitIntoItems() {
        assertEquals(listOf("read save code", "patch it"), ok(PLAN, """{"items":"- read save code\n- patch it"}""").args["items"])
    }

    @Test fun fencesTrailingCommasRawNewlinesAndAliases() {
        val raw = "```json\n{'file_path': \"a\nb.gd\", start_line: \"42\", end_line: 50,}\n```"
        val r = ok(READ, raw)
        assertEquals("a\nb.gd", r.args["path"])
        assertEquals(42L, r.args["start_line"])
    }

    @Test fun booleanAndPythonLiterals() {
        val spec = ToolSpec("x", mapOf("a" to Param(ParamType.BOOLEAN), "b" to Param(ParamType.BOOLEAN)))
        assertEquals(mapOf("a" to true, "b" to false), ok(spec, """{"a":"true","b":False}""").args)
    }

    @Test fun truncatedJsonIsRejectedNotGuessed() {
        val r = ToolArgsRepair.repair(READ, """{"path": "a.gd""")
        assertTrue(r is ArgsOutcome.Invalid)
        assertTrue((r as ArgsOutcome.Invalid).modelMessage.startsWith("SCHEMA_ERROR fs_read_range"))
        assertFalse(r.modelMessage.contains("\n"))
    }

    @Test fun missingRequiredAndTwoRetriesMax() {
        assertTrue(ToolArgsRepair.repair(READ, "{}") is ArgsOutcome.Invalid)
        val t = SchemaRetryTracker()
        assertTrue(t.registerFailure("a")); assertTrue(t.registerFailure("a")); assertFalse(t.registerFailure("a"))
        t.registerSuccess("a"); assertTrue(t.registerFailure("a"))
    }
}

class SanitizerTest {
    private val tools = setOf("fs_read_range", "fs_write_file")

    @Test fun stripsXKiroArtifactsFromPaths() {
        val args = ProviderSanitizer.cleanArgs(mapOf("path" to "<value#94154d3a>core/save/save_schema.gd</value#94154d3a>"))
        assertEquals("core/save/save_schema.gd", args["path"])
        assertEquals("a/b.kt", ProviderSanitizer.cleanArgs(mapOf("path" to "<arg_value>.\\a\\\\b.kt</arg_value>"))["path"])
    }

    @Test fun keepsRealXmlInsideFileContent() {
        val xml = "<resources>\n  <value name=\"x\">1</value>\n</resources>"
        assertEquals(xml, ProviderSanitizer.cleanArgs(mapOf("content" to xml))["content"])
        assertEquals("hi", ProviderSanitizer.cleanArgs(mapOf("content" to "hi</arg_value></tool_call>"))["content"])
    }

    @Test(expected = ProviderSanitizer.UnsafePath::class)
    fun blocksTraversal() { ProviderSanitizer.normalizePath("src/../../etc/passwd") }

    @Test fun extractsQwenXml() {
        val text = "Reading.\n<tool_call>\n<function=fs_read_range>\n<parameter=path>\n<value#aa11bb22>a.gd\n</parameter>\n<parameter=start_line>\n3\n</parameter>\n</function>\n</tool_call>"
        val r = ProviderSanitizer.extract(text, tools)
        assertEquals(1, r.calls.size)
        assertEquals("Reading.", r.visibleText)
        assertEquals(3L, ok(READ, r.calls[0].rawArguments).args["start_line"])
    }

    @Test fun extractsHermesJsonGlmAndInvokeStyles() {
        val hermes = """<tool_call>{"name":"fs_read_range","arguments":{"path":"a"}}</tool_call>"""
        val glm = "<tool_call>fs_read_range\n<arg_key>path</arg_key>\n<arg_value>b</arg_value>\n</tool_call>"
        val invoke = "<invoke name=\"fs_read_range\"><parameter name=\"path\">c</parameter></invoke>"
        for (t in listOf(hermes, glm, invoke)) assertEquals(t, 1, ProviderSanitizer.extract(t, tools).calls.size)
    }

    @Test fun extractsFencedJsonOnlyWhenItIsTheReply() {
        val call = "```json\n{\"name\":\"fs_read_range\",\"arguments\":{\"path\":\"a\"}}\n```"
        assertEquals(1, ProviderSanitizer.extract(call, tools).calls.size)
        val tutorial = "Here is how the tool protocol works. ".repeat(10) + call
        assertEquals(0, ProviderSanitizer.extract(tutorial, tools).calls.size)
    }

    @Test fun examplesInFencesAndUnknownToolsAreNotExecuted() {
        val fenced = "Example:\n```\n<tool_call>{\"name\":\"fs_write_file\",\"arguments\":{}}</tool_call>\n```"
        assertEquals(0, ProviderSanitizer.extract(fenced, tools).calls.size)
        assertNull(ProviderSanitizer.extract(fenced, tools).problem)
        assertNotNull(ProviderSanitizer.extract("<tool_call>{\"name\":\"rm\",\"arguments\":{}}</tool_call>", tools).problem)
        assertNotNull(ProviderSanitizer.extract("<tool_call><function=fs_write_file><parameter=path>a", tools).problem)
    }
}

class LoopGuardTest {
    private fun read(path: String) = mapOf<String, Any?>("path" to path)

    @Test fun duplicateReadIsAnsweredFromCache() {
        val g = LoopGuard().apply { startTurn() }
        assertTrue(g.beforeCall("fs_read_range", read("a")) is Verdict.Run)
        val v = g.beforeCall("fs_read_range", read("a"))
        assertEquals("Already read at step 1; use prior summary or specify new line range.", (v as Verdict.Skip).message)
    }

    @Test fun collapsedResultAllowsExactlyOneReread() {
        val g = LoopGuard().apply { startTurn() }
        g.beforeCall("fs_read_range", read("a"))
        assertTrue(g.beforeCall("fs_read_range", read("a")) { false } is Verdict.Run)
        assertTrue(g.beforeCall("fs_read_range", read("a")) { false } is Verdict.Skip)
    }

    @Test fun writeInvalidatesTheCache() {
        val g = LoopGuard().apply { startTurn() }
        g.beforeCall("fs_read_range", read("a"))
        g.beforeCall("fs_patch_file", read("a")); g.afterCall("fs_patch_file", read("a"), true)
        assertTrue(g.beforeCall("fs_read_range", read("a")) is Verdict.Run)
    }

    @Test fun fortyReadsCanNeverHappenAgain() {
        val g = LoopGuard(GuardLimits(maxStepsPerTurn = 40)).apply { startTurn() }
        var executed = 0
        var directive: String? = null
        for (i in 1..40) {
            when (val v = g.beforeCall("fs_read_range", read("f$i"))) {
                is Verdict.Run -> { executed++; if (v.directive != null) directive = v.directive }
                is Verdict.Skip -> {}
                is Verdict.Pause -> break
            }
        }
        assertEquals(6, executed)
        assertTrue(directive!!.contains("STOP reading"))
        assertTrue(g.step <= 9)
    }

    @Test fun shellCatCountsAsReadButBuildsDoNot() {
        assertTrue(LoopGuard.isReadOnlyCommand("cd src && cat a.kt | head -20 2>/dev/null"))
        assertTrue(LoopGuard.isReadOnlyCommand("git log --oneline | head"))
        assertFalse(LoopGuard.isReadOnlyCommand("sed -i 's/a/b/' x"))
        assertFalse(LoopGuard.isReadOnlyCommand("echo hi > x"))
        assertFalse(LoopGuard.isReadOnlyCommand("./gradlew assembleDebug"))
    }

    @Test fun stepBudgetAndContinue() {
        val g = LoopGuard(GuardLimits(maxStepsPerTurn = 5)).apply { startTurn() }
        repeat(5) { g.beforeCall("fs_write_file", mapOf("path" to "$it")); g.afterCall("fs_write_file", mapOf("path" to "$it"), true) }
        assertTrue(g.beforeCall("fs_write_file", mapOf("path" to "x")) is Verdict.Pause)
        g.resume()
        assertEquals(13, g.stepsLimit)
        assertTrue(g.beforeCall("fs_write_file", mapOf("path" to "x")) is Verdict.Run)
    }

    @Test fun costHardStopAndRepeatedFailingCall() {
        val g = LoopGuard(GuardLimits(maxCostUsdPerTurn = 0.10)).apply { startTurn() }
        assertNull(g.addUsage(1000, 0.05)); assertNotNull(g.addUsage(1000, 0.06))
        g.startTurn()
        val a = mapOf<String, Any?>("path" to "a")
        g.beforeCall("fs_patch_file", a); g.beforeCall("fs_patch_file", a)
        assertTrue(g.beforeCall("fs_patch_file", a) is Verdict.Skip)
    }
}

class LoopGuardRebuildTest {
    @Test fun sameTestCommandIsAllowedAgainAfterAnEdit() {
        val g = LoopGuard(GuardLimits(maxStepsPerTurn = 20)).apply { startTurn() }
        val build = mapOf<String, Any?>("cmd" to "./gradlew test")
        repeat(4) {
            assertTrue(g.beforeCall("shell_exec", build) is Verdict.Run)
            g.afterCall("shell_exec", build, true)
            val edit = mapOf<String, Any?>("path" to "a", "n" to it)
            g.beforeCall("fs_patch_file", edit); g.afterCall("fs_patch_file", edit, true)
        }
    }
}

class ContextHygieneTest {
    private fun conversation(turns: Int, size: Int = 5000): List<Msg> = (1..turns).flatMap { t ->
        listOf(Msg(Role.USER, "do $t", t),
            Msg(Role.ASSISTANT, "", t, listOf(CallRef("c$t", "fs_read_range", """{"path":"autoload/wallet$t.gd"}"""))),
            Msg(Role.TOOL, "line\n".repeat(size / 5), t, toolCallId = "c$t", toolName = "fs_read_range", step = t))
    }

    @Test fun capKeepsHeadTailAndNotes() {
        val capped = ContextHygiene.capToolOutput((1..5000).joinToString("\n") { "row $it" }, 2000)
        assertTrue(capped.length < 2200)
        assertTrue(capped.startsWith("row 1\n")); assertTrue(capped.endsWith("row 5000")); assertTrue("capped:" in capped)
    }

    @Test fun oldResultsCollapseAndPairsSurvive() {
        val h = conversation(8)
        val p = ContextHygiene.buildPayload(h, 8)
        assertEquals(h.size, p.size)
        assertEquals("[Collapsed: fs_read_range autoload/wallet1.gd, 1001 lines]", p[2].content)
        assertEquals(h.last().content, p.last().content)
    }

    @Test fun collapsesInsideOneRunawayTurn() {
        val h = (1..20).flatMap { i ->
            listOf(Msg(Role.ASSISTANT, "", 1, listOf(CallRef("c$i", "fs_write_file", """{"path":"f","content":"${"x".repeat(3000)}"}"""))),
                Msg(Role.TOOL, "y".repeat(3000), 1, toolCallId = "c$i", step = i))
        }
        val p = ContextHygiene.buildPayload(h, 1)
        assertTrue(ContextHygiene.estimateTokens(p) < ContextHygiene.estimateTokens(h) / 2)
        assertTrue("[collapsed 3000 chars]" in p[0].toolCalls[0].arguments)
        assertEquals(6, ContextHygiene.verbatimSteps(h, 1).size)
    }

    @Test fun compactionCutsOnTurnBoundary() {
        val h = conversation(6)
        assertNull(ContextHygiene.planCompaction(h, 6))
        val plan = ContextHygiene.planCompaction(h, 6, force = true)!!
        assertEquals(5, plan.toKeep.first().turn)
        val out = ContextHygiene.applyCompaction(plan, ContextHygiene.localStateBlock(plan.toSummarise), 5)
        assertEquals(7, out.size)
        assertTrue(out[0].content.startsWith("[STATE BLOCK"))
    }
}

class FallbackTest {
    private val a = ModelRef("p", "gpt-6.2-astra", "gpt-6.2-astra")
    private val q = ModelRef("x", "qwen-3.8-max", "Qwen 3.8 Max")

    @Test fun headerShowsTheExecutingModel() {
        var header = ""
        val c = FallbackController(a, listOf(q), FallbackPolicy.AUTO_TIGHT) { header = it.headerText }
        val action = c.onFailure(c.classify(429, """{"error":{"code":"insufficient_quota"}}""")) as FallbackAction.Switch
        assertEquals("Fallback Active: Qwen 3.8 Max", header)
        assertEquals(6, action.limits.maxStepsPerTurn)
        assertEquals(50_000L, action.limits.maxTokensPerTurn)
    }

    @Test fun askPolicyDoesNotSwitchSilently() {
        val c = FallbackController(a, listOf(q), FallbackPolicy.ASK)
        assertTrue(c.onFailure(ProviderFailure.QUOTA) is FallbackAction.AskUser)
        assertFalse(c.state.isFallback)
    }

    @Test fun authErrorNeverFallsBackAndRateLimitRetriesFirst() {
        val c = FallbackController(a, listOf(q), FallbackPolicy.AUTO_NORMAL)
        assertTrue(c.onFailure(ProviderFailure.AUTH) is FallbackAction.Fail)
        assertTrue(c.onFailure(ProviderFailure.RATE_LIMIT) is FallbackAction.Retry)
        assertTrue(c.onFailure(ProviderFailure.RATE_LIMIT) is FallbackAction.Retry)
        assertTrue(c.onFailure(ProviderFailure.RATE_LIMIT) is FallbackAction.Switch)
    }
}

class ArchiveAndTextTest {
    @Test fun classifiesByExtension() {
        assertEquals(AttachmentKind.ZIP, ArchiveInspector.classify("Game.ZIP", "application/octet-stream"))
        assertEquals(AttachmentKind.TAR_GZ, ArchiveInspector.classify("a.tar.gz", null))
        assertEquals(AttachmentKind.TEXT, ArchiveInspector.classify("player.gd", "application/octet-stream"))
        assertEquals(AttachmentKind.UNSUPPORTED, ArchiveInspector.classify("a.apk", null))
    }

    @Test fun streamsZipManifestAndFlagsSlip() {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { z ->
            z.putNextEntry(ZipEntry("a/readme.md")); z.write(ByteArray(3000))
            z.putNextEntry(ZipEntry("../evil")); z.write(1)
        }
        val m = ArchiveInspector.inspectZip(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals(2, m.totalEntries); assertEquals(3001L, m.totalBytes)
        assertTrue(m.entries[1].unsafe)
    }

    @Test fun readsTarGzHeaders() {
        val header = ByteArray(512)
        "src/main.py".toByteArray().copyInto(header, 0)
        "00000000005".toByteArray().copyInto(header, 124)
        header[156] = '0'.code.toByte()
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(header); it.write(ByteArray(512)); it.write(ByteArray(1024)) }
        val m = ArchiveInspector.inspectTarGz(ByteArrayInputStream(bytes.toByteArray()))
        assertEquals("src/main.py", m.entries.single().name); assertEquals(5L, m.totalBytes)
    }

    @Test fun chunkerStreamsSentencesAndSkipsCode() {
        val c = SentenceChunker()
        val out = ArrayList<String>()
        for (d in listOf("Maine wallet.gd check kiya. Ab v2.", "1 patch lagata hoon। Dekho:\n`", "``kotlin\nval x = 1.\n``", "`\nHo gaya")) out += c.feed(d)
        out += c.flush()
        assertEquals("Maine wallet.gd check kiya.", out[0])
        assertEquals("Ab v2.1 patch lagata hoon।", out[1])
        assertTrue(out.none { "val x" in it })
        assertEquals("Ho gaya", out.last())
    }

    @Test fun sgrColoursAndCarryOver() {
        val (spans, style) = SgrParser.parseLine("\u001B[1;38;5;214mgold\u001B[0m plain \u001B[38;2;1;2;3mrgb")
        assertEquals("gold", spans[0].text); assertEquals(214, spans[0].style.fg); assertTrue(spans[0].style.bold)
        assertEquals(" plain ", spans[1].text); assertNull(spans[1].style.fg)
        assertEquals(0x1010203, style.fg)
    }
}
