#!/usr/bin/env bash
set -euo pipefail

# Starts ttyd strictly bound to localhost (127.0.0.1:7681) backed by a persistent tmux session.
# Codespaces forwards port 7681 with visibility=private, so GitHub account auth protects access.
# Never bind 0.0.0.0 and never change port visibility to public.

if ! command -v ttyd >/dev/null 2>&1; then
  exit 0
fi

if pgrep -f "ttyd.*7681" >/dev/null 2>&1; then
  exit 0
fi

mkdir -p "$HOME/.local/state/ruak-agent"
nohup ttyd \
  --interface 127.0.0.1 \
  --port 7681 \
  --writable \
  tmux new-session -A -s ruak \
  >"$HOME/.local/state/ruak-agent/ttyd.log" 2>&1 &

echo "[RUAK AGENT] Private ttyd started on 127.0.0.1:7681 (tmux session: ruak)."
