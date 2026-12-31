---
name: github-ci-fixer
description: Diagnose and fix failing GitHub Actions runs.
---

# github-ci-fixer

1. List recent workflow runs and open the failed one.
2. Read the logs and find the first real error, not the last line.
3. Read the failing file, then make the smallest fix on a feature branch.
4. Re-run, wait for the result and repeat. Stop and report after three failed attempts.
5. Never disable tests or checks to get a green run.
