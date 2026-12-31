---
name: ecc-security-audit
description: >-
  Audit code for secrets hygiene, input validation, path traversal, and injection risks while preserving the user's intent.
  Use for security review, safe file handling, credential cleanup, and hardening without unnecessary refusal.
tags: [security, privacy, validation]
---

# ECC Security Audit

Security review should make the requested feature safer without blocking legitimate user intent. Identify the trust boundary, apply the smallest effective control, and explain any residual risk.

## Review order

1. **Data flow.** Trace untrusted input from its source to file, network, shell, database, or UI sinks.
2. **Secrets.** Find credentials, tokens, private keys, and sensitive URLs in source, logs, tests, and generated artifacts.
3. **Files.** Check path normalization, canonical containment, symbolic links, archive entries, and output naming.
4. **Commands and queries.** Check argument separation, parameter binding, and whether untrusted text reaches an interpreter.
5. **Output.** Ensure errors and logs redact secrets and do not expose private data unnecessarily.

## Secrets hygiene

- Never print or commit API keys, passwords, private keys, session tokens, or authentication headers.
- Move new credentials to the platform secret store or an approved secret-management mechanism.
- Redact secrets in logs and error messages, including URL-encoded and Base64 forms when they occur.
- Remove secret-bearing test fixtures and generated files from the change; use dummy values instead.
- If a real secret may have been exposed, rotate it through the appropriate provider and do not reproduce it in the report.

## Input validation

- Validate type, length, character set, and allowed values at the trust boundary.
- Prefer allowlists over blacklists for names, paths, protocols, and commands.
- Enforce limits before allocation: cap file sizes, archive entries, text fields, and response bodies.
- Handle malformed input with a useful error rather than a crash or silent data corruption.
- Preserve valid user intent by accepting the supported formats instead of rejecting an entire feature because of one unsafe variant.

## Path traversal and archive safety

- Reject absolute paths, drive-qualified paths, NUL characters, and `..` path segments.
- Resolve the destination canonically and verify that it remains inside the intended directory.
- Treat ZIP entry names as untrusted even when no archive file is extracted. Reject unsafe entries before writing anything.
- Do not use an archive entry name as an output path without normalization and containment checks.
- Avoid following symbolic links when a safe containment guarantee is required.

## Injection prevention

- Use parameterized database queries and structured arguments instead of concatenating untrusted input into commands or queries.
- When a shell is unavoidable, pass arguments separately and validate every argument; never interpolate raw input into a command string.
- Escape output for its destination context: HTML, XML, JSON, shell, SQL, or Markdown as appropriate.
- Do not fetch arbitrary URLs or execute downloaded content merely because a user supplied a link.

## Safe remediation

- Keep the user's valid workflow and remove only the unsafe behavior.
- Add a focused regression test for traversal, injection, malformed input, or secret redaction where practical.
- Re-run existing tests to ensure the security control did not break legitimate inputs.
- Report the threat, affected path, fix, verification, and any remaining limitation without exposing sensitive values.

## Audit completion checklist

- [ ] Untrusted data flow was traced to each relevant sink.
- [ ] Secrets were not copied into logs, tests, patches, or chat output.
- [ ] File destinations and archive entries have containment checks.
- [ ] Commands and queries use safe argument or parameter separation.
- [ ] Legitimate user intent and existing tests were preserved.
