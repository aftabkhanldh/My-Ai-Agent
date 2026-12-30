---
name: ecc-autonomous-loop
description: >-
  Use a disciplined Plan, Read, Edit, Test, Review, Verify, and Self-Heal loop for coding tasks.
  Follow this skill when a request needs safe autonomous implementation, debugging, or repository changes.
tags: [engineering, autonomous, verification]
---

# ECC Autonomous Loop

Use this workflow for multi-step coding and maintenance requests. The goal is a small, reviewable change with evidence that it works, not a chain of speculative edits.

## 1. Plan

- Restate the requested outcome and identify the smallest useful deliverable.
- Inspect the current branch, working-tree status, project structure, and relevant tests before editing.
- Write a short plan: goal, affected paths, expected behavior, verification command, and rollback point.
- Ask for clarification only when a requirement is genuinely ambiguous or a destructive action needs approval.
- Prefer additive changes and existing project conventions over introducing a new framework or dependency.

## 2. Read

- Read the files that define the behavior, their callers, tests, and nearby documentation.
- Check existing helpers before writing parallel logic. Reuse established APIs and error handling.
- Record assumptions explicitly. Do not treat an unrun test or an unverified command as evidence.
- For large repositories, inspect only the relevant modules and keep generated build output out of the change.

## 3. Edit

- Make the smallest coherent edit. Keep unrelated formatting, renames, and refactors out of the patch.
- Preserve public contracts unless the request explicitly requires a change.
- Handle failures at the correct layer. Do not hide errors behind empty defaults or broad catches.
- Keep new code bounded for constrained devices: stream large inputs, cap allocations, and clean up resources.
- If a change expands scope, stop and reassess the plan before continuing.

## 4. Test

- Add or update tests that exercise the requested behavior and the most likely regression.
- Run the relevant existing test suite, not only a newly written test.
- Include a failure case where practical. A test that cannot fail proves very little.
- If the environment cannot run Android or JVM tests, say exactly which checks were not run.

## 5. Review

- Re-read the final diff for accidental files, secret material, broad exception handling, and unsafe path handling.
- Check that each edit maps to the plan and that no existing user work was overwritten.
- Look for resource leaks, unbounded reads, uncancelled coroutines, and missing cleanup.
- Verify that error messages are useful without exposing credentials or sensitive data.

## 6. Verify

- Run the focused tests and the closest feasible compile or static checks.
- Exercise the changed behavior once with realistic input, including an invalid input when relevant.
- Confirm that the working tree contains only intended source and asset changes.
- Report commands, results, remaining limitations, and any manual verification still needed.

## 7. Self-Heal

- When a check fails, read the actual failure and identify the smallest responsible change.
- Distinguish a code defect from a missing tool, stale build output, or an invalid test assumption.
- Revert only the change that caused the failure. Do not discard unrelated user edits.
- After a fix, repeat the focused test and review the diff again.
- If the same failure persists, stop rather than layering speculative changes; explain the blocker and the next safe step.

## Completion checklist

- [ ] The requested behavior is implemented at the smallest responsible layer.
- [ ] Relevant tests and feasible compile checks were run.
- [ ] Cleanup and cancellation paths were reviewed.
- [ ] No unrelated files or generated artifacts were included.
- [ ] The final report distinguishes verified results from unverified assumptions.
