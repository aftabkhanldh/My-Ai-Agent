package me.rerere.rikkahub.codespace

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

/**
 * Long commands (agent turns, builds) run detached inside the Codespace and are polled, so no single
 * HTTP request has to stay open and a turn can be stopped.
 */
data class JobStatus(
    val done: Boolean,
    val exitCode: Int,
    val text: String,
    val sessionId: String?,
    val error: String,
    val steps: List<String>,
    val stderr: String,
)

private val JOB_ID = Regex("[A-Za-z0-9_-]{6,64}")

fun newJobId(): String = "j" + UUID.randomUUID().toString().replace("-", "").take(20)

internal fun isJobId(id: String) = JOB_ID.matches(id)

/** Writes [script] to the job folder and starts it in its own process group; stdin becomes the job's input. */
internal fun jobStartScript(jobId: String, script: String): String {
    require(isJobId(jobId))
    val end = "RUAK_END_$jobId"
    return listOf(
        "root=\"\$HOME/.ruak/jobs\"",
        "d=\"\$root/$jobId\"",
        "mkdir -p \"\$d\" || exit 1",
        "find \"\$root\" -mindepth 1 -maxdepth 1 -type d -mtime +2 -exec rm -rf {} + 2>/dev/null",
        "cat > \"\$d/input\"",
        "cat > \"\$d/run.sh\" <<'$end'",
        script,
        end,
        "setsid nohup bash -lc 'bash \"\$0/run.sh\" < \"\$0/input\" > \"\$0/out\" 2> \"\$0/err\"; " +
            "echo \$? > \"\$0/code\"' \"\$d\" >/dev/null 2>&1 < /dev/null &",
        "echo \$! > \"\$d/pid\"",
    ).joinToString("\n")
}

internal fun jobCancelScript(jobId: String): String {
    require(isJobId(jobId))
    return "d=\"\$HOME/.ruak/jobs/$jobId\"\n" +
        "[ -f \"\$d/code\" ] && exit 0\n" +
        "[ -f \"\$d/pid\" ] && kill -TERM -- \"-\$(cat \"\$d/pid\")\" 2>/dev/null\n" +
        "[ -d \"\$d\" ] && echo 130 > \"\$d/code\""
}

/** Reads a job's output and reduces agent JSON events to the reply, session id and recent actions. */
internal val JOB_POLL_PY = """
import json, os, sys
job, mode = sys.argv[1], sys.argv[2]
d = os.path.join(os.path.expanduser("~"), ".ruak", "jobs", job)

def read(name):
    try:
        with open(os.path.join(d, name), "rb") as f:
            return f.read().decode("utf-8", "replace")
    except OSError:
        return ""

def alive():
    try:
        os.kill(int(read("pid").strip()), 0)
        return True
    except (ValueError, OSError):
        return False

code = read("code").strip()
if not code and os.path.isdir(d) and read("pid").strip() and not alive():
    code = read("code").strip() or "-1"
if not os.path.isdir(d):
    code = "-1"
done = bool(code)
raw, err = read("out"), read("err")
messages, steps, session, error = [], [], None, ""

def obj(text):
    try:
        value = json.loads(text)
    except ValueError:
        return None
    return value if isinstance(value, dict) else None

if mode == "agent":
    events = [e for e in (obj(line.strip()) for line in raw.split("\n")) if e]
    if not events and done:
        whole = obj(raw[raw.find("{"):raw.rfind("}") + 1])
        events = [whole] if whole else []
    for e in events:
        kind = e.get("type")
        if kind == "thread.started":
            session = e.get("thread_id")
        elif kind in ("item.started", "item.completed"):
            item = e.get("item") or {}
            what = item.get("type")
            if what == "agent_message" and kind == "item.completed":
                messages.append(str(item.get("text", "")))
            elif what == "command_execution" and kind == "item.started":
                steps.append("$ " + str(item.get("command", "")))
            elif what == "file_change" and kind == "item.completed":
                steps.append("edit " + ", ".join(str(c.get("path", "")) for c in item.get("changes") or []))
            elif what == "web_search" and kind == "item.completed":
                steps.append("search " + str(item.get("query", "")))
        elif kind == "turn.failed":
            error = str((e.get("error") or {}).get("message", ""))
        elif kind == "error":
            error = str(e.get("message", ""))
        elif kind == "assistant":
            for part in (e.get("message") or {}).get("content") or []:
                if not isinstance(part, dict):
                    continue
                if part.get("type") == "tool_use":
                    args = part.get("input") or {}
                    hint = args.get("command") or args.get("file_path") or args.get("pattern") or args.get("query") or ""
                    steps.append(str(part.get("name", "tool")) + " " + str(hint))
                elif part.get("type") == "text" and isinstance(part.get("text"), str) and part.get("text").strip():
                    messages.append(part["text"])
        else:
            reply = e.get("result", e.get("response"))
            if isinstance(reply, str):
                messages = [reply]
                if e.get("is_error"):
                    error = reply
            elif e.get("is_error"):
                error = "; ".join(str(x) for x in e.get("errors") or [str(e.get("subtype", "error"))])
            session = e.get("session_id") or e.get("conversation_id") or session
    text = "\n\n".join(messages)
    if len(text) > 24000:
        text = "...\n" + text[-24000:]
else:
    text = raw[-24000:]

result = {
    "done": done,
    "exit_code": int(code) if code.lstrip("-").isdigit() else -1,
    "text": text,
    "session_id": session,
    "error": error[:2000],
    "steps": [s.replace("\n", " ")[:160] for s in steps[-8:]],
    "stderr": err[-(2000 if mode == "agent" else 12000):] if done else err[-1500:],
}
sys.stdout.buffer.write(json.dumps(result, ensure_ascii=False).encode("utf-8"))
""".trimIndent()

internal fun parseJobStatus(json: JSONObject): JobStatus {
    val steps = json.optJSONArray("steps")
    return JobStatus(
        done = json.optBoolean("done"),
        exitCode = json.optInt("exit_code", -1),
        text = json.optString("text"),
        sessionId = if (json.isNull("session_id")) null else json.optString("session_id").ifBlank { null },
        error = json.optString("error"),
        steps = List(steps?.length() ?: 0) { steps!!.optString(it) },
        stderr = json.optString("stderr"),
    )
}

private fun execBody(cmd: String) = JSONObject().put("cmd", cmd).put("max_output_chars", 60000)

suspend fun BridgeClient.startJob(jobId: String, script: String, input: String, env: JSONObject? = null) {
    val body = execBody(loginShell(jobStartScript(jobId, script))).put("stdin", input).put("timeout_s", 120)
    env?.let { body.put("env", it) }
    val response = post("/api/exec", body)
    check(response.optInt("exit_code", -1) == 0) {
        "Failed to start command: " + response.optString("stderr").takeLast(600)
    }
}

suspend fun BridgeClient.jobStatus(jobId: String, agentOutput: Boolean): JobStatus {
    require(isJobId(jobId)) { "invalid job id" }
    val mode = if (agentOutput) "agent" else "raw"
    val response = post("/api/exec", execBody("python3 -I - $jobId $mode").put("stdin", JOB_POLL_PY).put("timeout_s", 60))
    val json = runCatching { JSONObject(response.optString("stdout")) }.getOrNull()
        ?: error("Could not read job status: " + response.optString("stderr").takeLast(600))
    return parseJobStatus(json)
}

suspend fun BridgeClient.cancelJob(jobId: String) {
    post("/api/exec", execBody(loginShell(jobCancelScript(jobId))).put("timeout_s", 60))
}

/** Waits for a job; cancelling the coroutine also stops the job in the Codespace. */
suspend fun BridgeClient.awaitJob(
    jobId: String,
    agentOutput: Boolean,
    timeoutMs: Long,
    pollMs: Long = 2000,
    onProgress: (JobStatus) -> Unit = {},
): JobStatus {
    val started = System.currentTimeMillis()
    var failures = 0
    try {
        while (true) {
            delay(pollMs)
            val status = try {
                jobStatus(jobId, agentOutput).also { failures = 0 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A flaky mobile network must not lose a running turn.
                if (++failures > 20) throw e
                continue
            }
            onProgress(status)
            if (status.done || System.currentTimeMillis() - started > timeoutMs) return status
        }
    } catch (e: CancellationException) {
        withContext(NonCancellable) { runCatching { cancelJob(jobId) } }
        throw e
    }
}

private val MISSING_SESSION = Regex("No conversation found|no rollout found|conversation .{0,80}not found", RegexOption.IGNORE_CASE)
private val SIGNED_OUT = Regex("Not logged in|/login|401 Unauthorized|not signed in|authentication_error", RegexOption.IGNORE_CASE)
private const val TURN_TIMEOUT_MS = 30 * 60_000L

/** A saved session disappears when the Codespace is rebuilt. Nothing ran, so it is safe to start fresh. */
internal fun isMissingSession(status: JobStatus) =
    status.done && status.steps.isEmpty() && status.exitCode != 0 &&
        MISSING_SESSION.containsMatchIn(status.error + "\n" + status.stderr)

internal fun replyFrom(agent: ChatAgent, status: JobStatus): AgentReply {
    if (status.text.isNotBlank()) {
        val hint = if (status.error.isNotBlank() && SIGNED_OUT.containsMatchIn(status.text)) {
            "\n\nPlease sign in to ${agent.label} in the Agents tab."
        } else ""
        return AgentReply((if (status.error.isNotBlank()) "Error: " else "") + status.text + hint, status.sessionId)
    }
    val details = (status.error + "\n" + status.stderr).trim().takeLast(2000)
    val reason = when {
        !status.done -> "Timed out after 30 minutes and was stopped"
        SIGNED_OUT.containsMatchIn(details) -> "Not signed in — open the Agents tab to sign in"
        else -> "exit ${status.exitCode}"
    }
    error("${agent.label}: $reason\n$details")
}

/** Runs one chat turn of a CLI agent. */
suspend fun BridgeSessionManager.runAgentTurn(
    agent: ChatAgent,
    prompt: String,
    sessionId: String?,
    autoRun: Boolean,
    api: AgentApiConfig = AgentApiConfig(),
    onProgress: (List<String>) -> Unit = {},
): AgentReply {
    val client = getOrRestoreClient()
        ?: error("Codespace is not connected. Connect it from the Codespace panel first.")
    if (!agentTurnMutex.tryLock()) {
        val current = activeTurnAgent.value?.label ?: "another CLI agent"
        error("Codespace is busy: $current is currently running. Wait for it to finish or tap Stop first.")
    }
    setActiveTurnAgent(agent)
    try {
        // "api_key" is masked by the request logger.
        val env = if (api.enabled) JSONObject().put("api_key", api.apiKey) else null

        suspend fun turn(session: String?): JobStatus {
            val jobId = newJobId()
            client.startJob(jobId, agentScript(agent, session, autoRun, api), prompt, env)
            val status = client.awaitJob(jobId, agentOutput = true, timeoutMs = TURN_TIMEOUT_MS) { onProgress(it.steps) }
            if (!status.done) client.cancelJob(jobId)
            return status
        }

        var status = turn(sessionId)
        if (sessionId != null && isMissingSession(status)) status = turn(null)
        return replyFrom(agent, status)
    } finally {
        setActiveTurnAgent(null)
        agentTurnMutex.unlock()
    }
}
