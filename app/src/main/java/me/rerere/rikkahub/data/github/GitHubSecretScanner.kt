package me.rerere.rikkahub.data.github

/**
 * Scans staged edits/new files for accidental credential leaks before committing to GitHub.
 * Never returns the raw secret value in findings.
 */
object GitHubSecretScanner {
    private data class SecretRule(val name: String, val regex: Regex)

    private val RULES = listOf(
        SecretRule("GitHub Token", Regex("""\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}\b""")),
        SecretRule("GitHub Fine-Grained PAT", Regex("""\bgithub_pat_[A-Za-z0-9_]{22,}\b""")),
        SecretRule("OpenAI/Anthropic API Key", Regex("""\bsk-(?:proj-|ant-|live-|test-)?[A-Za-z0-9_-]{20,}\b""")),
        SecretRule("AWS Access Key ID", Regex("""\b(?:AKIA|ASIA)[0-9A-Z]{16}\b""")),
        SecretRule("Google API Key", Regex("""\bAIza[0-9A-Za-z_-]{35}\b""")),
        SecretRule("Slack Token", Regex("""\bxox[baprs]-[0-9A-Za-z-]{10,}\b""")),
        SecretRule("Private Key Block", Regex("""-----BEGIN (?:RSA |EC |DSA |OPENSSH |PGP )?PRIVATE KEY-----""")),
        SecretRule(
            "Hardcoded Secret Assignment",
            Regex(
                """(?i)\b(?:api_?key|secret_?access_?key|access_?token|auth_?token|password|client_?secret)\s*[:=]\s*["']([^"'\s]{12,})["']"""
            )
        ),
    )

    private val SAFE_VALUE_MARKERS = listOf(
        "example",
        "placeholder",
        "your_",
        "your-",
        "changeme",
        "replace_me",
        "dummy",
        "sample",
        "test_token",
        "fake_",
        "redacted",
        "\${{",
        "process.env",
        "system.getenv",
        "buildconfig.",
    )

    fun scanChanges(changes: List<GitHubStagedChange>): List<GitHubSecretFinding> =
        changes
            .filter { it.changeType != GitHubChangeType.DELETE }
            .flatMap { scanContent(it.path, it.newContent) }

    fun scanContent(path: String, content: String): List<GitHubSecretFinding> {
        val findings = mutableListOf<GitHubSecretFinding>()
        content.lineSequence().forEachIndexed { index, line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEachIndexed
            val lower = trimmed.lowercase()
            RULES.forEach { rule ->
                val match = rule.regex.find(line) ?: return@forEach
                val candidate = if (match.groupValues.size > 1 && match.groupValues[1].isNotEmpty()) {
                    match.groupValues[1]
                } else {
                    match.value
                }
                if (rule.name == "Hardcoded Secret Assignment" && isSafePlaceholder(candidate.lowercase(), lower)) {
                    return@forEach
                }
                findings.add(
                    GitHubSecretFinding(
                        path = path,
                        lineNumber = index + 1,
                        ruleName = rule.name,
                        redactedPreview = redactMatch(line, match.range),
                    )
                )
            }
        }
        return findings
    }

    private fun isSafePlaceholder(valueLower: String, lineLower: String): Boolean {
        if (SAFE_VALUE_MARKERS.any { valueLower.contains(it) }) return true
        if (lineLower.contains("secrets.") && valueLower.startsWith("secrets.")) return true
        if (valueLower.all { it == '*' || it == 'x' || it == '.' }) return true
        return false
    }

    private fun redactMatch(line: String, range: IntRange): String {
        val matched = line.substring(range)
        val mask = when {
            matched.length <= 8 -> "***"
            else -> "${matched.take(4)}***${matched.takeLast(2)}"
        }
        return (line.take(range.first) + mask + line.substring(range.last + 1)).trim().take(120)
    }
}
