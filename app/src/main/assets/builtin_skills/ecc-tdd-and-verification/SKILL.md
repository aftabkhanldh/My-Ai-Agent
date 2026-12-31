---
name: ecc-tdd-and-verification
description: >-
  Apply test-first development, focused regression checks, and explicit verification for reliable code changes.
  Use when a bug fix or feature should be proven by tests before and after implementation.
tags: [testing, tdd, regression]
---

# ECC Test-Driven Development and Verification

Use test-first development when the expected behavior can be expressed as an observable result. Tests are the specification for the change, not a formality added after coding.

## Test-first workflow

1. **Define the observable behavior.** Write one sentence covering the input, expected output, and important boundary condition.
2. **Find the right test layer.** Use a unit test for pure logic, an integration test for storage or IPC, and a UI test only when interaction is the contract.
3. **Write a failing test.** Run it against the current implementation and record the actual failure. Do not write a test that already passes without investigating why.
4. **Implement the smallest change.** Keep the test intact unless the requirement itself was shown to be wrong.
5. **Run focused and neighboring tests.** Check callers and related suites for regressions.
6. **Review the evidence.** Distinguish a passing test from a compile check, manual check, or unrun check.

## Test design

- Cover the normal path, an empty or invalid input, and a boundary relevant to the change.
- Use deterministic data and avoid network access unless the test explicitly targets an integration contract.
- Prefer asserting behavior and meaningful state over implementation details.
- Keep test fixtures small. Stream large fixtures or generate them in a bounded way.
- Give tests descriptive names that state the behavior, not just the method name.

## Regression checks

- Run the test suite for the modified module and the suites for its direct consumers.
- Check both success and failure paths after error-handling changes.
- Verify that existing public signatures and serialized formats remain compatible unless a migration is intended.
- For asynchronous code, test cancellation and cleanup as well as successful completion.
- For file and archive code, verify invalid paths are rejected and valid files survive a round trip.

## When a test fails

- Read the assertion and the actual value before changing code.
- Determine whether the implementation, fixture, or expected behavior is wrong.
- Do not weaken an assertion merely to make a suite green.
- If the test was incorrect, document the corrected requirement and rerun both the corrected test and related coverage.

## Verification report

Include:

- The new or updated test names.
- The exact test and compile commands run.
- The result of neighboring regression suites.
- Any platform-specific check that still requires a device or emulator.
- A concise statement of residual risk.

## Definition of done

- [ ] A failing test demonstrated the defect or missing behavior before the fix.
- [ ] The implementation passes the focused test.
- [ ] Neighboring regression tests were run where feasible.
- [ ] No assertion was removed or weakened to hide a failure.
- [ ] Unrun checks are reported honestly.
