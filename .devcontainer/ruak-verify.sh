#!/usr/bin/env bash
# ruak-verify [dir] — runs the project's own build and tests, so "done" means verified.
# Exit code 0: every detected check passed. 1: a check failed. 2: nothing to check.
set -uo pipefail
cd "${1:-.}" || exit 1
ran=0
failed=0
run() {
  ran=1
  echo "== $*"
  "$@" || { echo "== FAILED: $*"; failed=1; }
}

if [ -x ./gradlew ]; then
  run ./gradlew test --console=plain
fi
if [ -f package.json ] && command -v npm >/dev/null; then
  [ -d node_modules ] || run npm install --no-audit --no-fund
  for script in lint typecheck build test; do
    if node -e "process.exit(require('./package.json').scripts?.['$script'] ? 0 : 1)"; then
      run npm run "$script"
    fi
  done
fi
if { [ -f pytest.ini ] || [ -f pyproject.toml ] || [ -d tests ]; } && command -v pytest >/dev/null; then
  if find . -name 'test_*.py' -not -path './node_modules/*' -print -quit | grep -q .; then
    run pytest -q
  fi
fi
if [ -f Cargo.toml ] && command -v cargo >/dev/null; then run cargo test; fi
if [ -f go.mod ] && command -v go >/dev/null; then run go test ./...; fi
if [ -f project.godot ] && command -v godot >/dev/null; then
  run godot --headless --import
fi

if [ "$ran" -eq 0 ]; then
  echo "No known build or test found in $(pwd)."
  exit 2
fi
if [ "$failed" -eq 0 ]; then
  echo "== All checks passed."
fi
exit "$failed"
