#!/usr/bin/env bash
# Installs affaan-m/ECC (MIT, (c) Affaan Mustafa) skills, agents, rules and hooks for
# Claude Code, Codex and Antigravity inside the Codespace. Nothing runs on the phone.
# Safe to re-run; a failure here never blocks the rest of the Codespace setup.
set -uo pipefail

ECC_COMMIT="e6e43109fa6c1226ccdfa479bb968d3fa311b21e"
ECC_SRC="$HOME/.ecc-src"
MARKER="$ECC_SRC/.ruak-installed-$ECC_COMMIT"

warn() { echo "[RUAK AGENT][ECC] Warning: $*" >&2; }

if [ -f "$MARKER" ]; then
  echo "[RUAK AGENT][ECC] Already installed."
  exit 0
fi
command -v git >/dev/null && command -v npm >/dev/null || { warn "git and npm are required"; exit 1; }

# Fetch exactly the reviewed commit, not whatever is on the default branch today.
mkdir -p "$ECC_SRC"
cd "$ECC_SRC" || exit 1
[ -d .git ] || git init -q
git fetch -q --depth 1 https://github.com/affaan-m/ecc "$ECC_COMMIT" || { warn "download failed"; exit 1; }
git checkout -q -f FETCH_HEAD || { warn "checkout failed"; exit 1; }
npm install --omit=dev --ignore-scripts --no-audit --no-fund >/dev/null || { warn "npm install failed"; exit 1; }

failed=0
./install.sh --target claude --profile core --enable-hooks >/dev/null || { warn "Claude Code install failed"; failed=1; }

# ECC's reference config.toml starts several MCP servers on every run; keep the user's own config.
CODEX_CONFIG="$HOME/.codex/config.toml"
BACKUP=""
if [ -f "$CODEX_CONFIG" ]; then BACKUP="$(mktemp)"; cp "$CODEX_CONFIG" "$BACKUP"; fi
./install.sh --target codex --profile core >/dev/null || { warn "Codex install failed"; failed=1; }
if [ -n "$BACKUP" ]; then mv "$BACKUP" "$CODEX_CONFIG"; else rm -f "$CODEX_CONFIG"; fi

./install.sh --target antigravity-home --profile core --enable-hooks >/dev/null || { warn "Antigravity install failed"; failed=1; }

# "minimal" keeps the safety hooks without the strict ones that stall headless runs.
if command -v sudo >/dev/null; then
  echo 'export ECC_HOOK_PROFILE="${ECC_HOOK_PROFILE:-minimal}"' | sudo tee /etc/profile.d/ruak-ecc.sh >/dev/null
fi
grep -q ECC_HOOK_PROFILE "$HOME/.profile" 2>/dev/null || \
  echo 'export ECC_HOOK_PROFILE="${ECC_HOOK_PROFILE:-minimal}"' >> "$HOME/.profile"

[ "$failed" -eq 0 ] && touch "$MARKER"
echo "[RUAK AGENT][ECC] Done."
exit "$failed"
