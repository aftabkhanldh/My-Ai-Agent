#!/usr/bin/env bash
# One-shot installer and launcher for ruak_bridge.py inside a GitHub Codespace.
#
#   bash .ruak/bridge/setup_ruak_bridge.sh              # install + start
#   bash .ruak/bridge/setup_ruak_bridge.sh start        # start if not running (postStartCommand)
#   bash .ruak/bridge/setup_ruak_bridge.sh stop|status|restart|token|logs
#
# Env: RUAK_PORT (8787)  RUAK_TUNNEL (cloudflared|none)  RUAK_HOME (/workspaces/.ruak-state)
#      RUAK_BRIDGE_TOKEN (optional, e.g. from a Codespaces secret)
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BRIDGE="$SCRIPT_DIR/ruak_bridge.py"
PORT="${RUAK_PORT:-8787}"
TUNNEL="${RUAK_TUNNEL:-cloudflared}"
if [ -z "${RUAK_HOME:-}" ]; then
  # /workspaces survives container rebuilds and is outside the repository checkout.
  if [ -d /workspaces ] && [ -w /workspaces ]; then RUAK_HOME=/workspaces/.ruak-state; else RUAK_HOME="$HOME/.ruak"; fi
fi
export RUAK_HOME
SOCKET="ruak-svc"
SESSION="bridge"

# Lifecycle commands may run in a non-login shell without the Codespaces variables.
load_codespace_env() {
  local file=/workspaces/.codespaces/shared/.env key value
  [ -r "$file" ] || return 0
  while IFS='=' read -r key value || [ -n "$key" ]; do
    case "$key" in
      CODESPACE_NAME|GITHUB_TOKEN|GITHUB_REPOSITORY|GITHUB_CODESPACES_PORT_FORWARDING_DOMAIN)
        if [ -z "${!key:-}" ] && [ -n "$value" ]; then export "$key=$value"; fi ;;
    esac
  done <"$file"
}
load_codespace_env

say()  { printf '\033[1;33m[ruak]\033[0m %s\n' "$*"; }
die()  { printf '\033[1;31m[ruak]\033[0m %s\n' "$*" >&2; exit 1; }
have() { command -v "$1" >/dev/null 2>&1; }
as_root() { if [ "$(id -u)" = 0 ]; then "$@"; elif have sudo; then sudo -n "$@"; else return 1; fi; }

install_tmux() {
  have tmux && return 0
  say "installing tmux"
  if have apt-get; then
    as_root apt-get install -y -q tmux >/dev/null 2>&1 || { as_root apt-get update -q >/dev/null && as_root apt-get install -y -q tmux >/dev/null; }
  elif have apk; then as_root apk add --no-cache tmux >/dev/null
  elif have dnf; then as_root dnf install -y -q tmux >/dev/null
  fi
  have tmux || die "could not install tmux; install it manually and re-run"
}

install_cloudflared() {
  [ "$TUNNEL" = cloudflared ] || return 0
  have cloudflared && return 0
  [ -x "$RUAK_HOME/bin/cloudflared" ] && return 0
  local arch
  case "$(uname -m)" in
    x86_64) arch=amd64 ;;
    aarch64|arm64) arch=arm64 ;;
    *) die "unsupported CPU for cloudflared: $(uname -m)" ;;
  esac
  say "downloading cloudflared ($arch)"
  mkdir -p "$RUAK_HOME/bin"
  curl -fsSL --retry 3 -o "$RUAK_HOME/bin/cloudflared.part" \
    "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-$arch"
  chmod +x "$RUAK_HOME/bin/cloudflared.part"
  mv "$RUAK_HOME/bin/cloudflared.part" "$RUAK_HOME/bin/cloudflared"
}

python3_ok() {
  have python3 && python3 -c 'import asyncio, json, http.server, urllib.request' >/dev/null 2>&1
}

install_python3() {
  python3_ok && return 0
  say "python3 stdlib missing; installing full python3 package"
  if have apt-get; then
    as_root apt-get install -y -q python3 >/dev/null 2>&1 || { as_root apt-get update -q >/dev/null && as_root apt-get install -y -q python3 >/dev/null; }
  elif have apk; then as_root apk add --no-cache python3 >/dev/null
  elif have dnf; then as_root dnf install -y -q python3 >/dev/null
  fi
  python3_ok || die "python3 with stdlib (asyncio, json, http.server, urllib.request) is required; install full python3 and re-run"
}

running() { tmux -L "$SOCKET" has-session -t "=$SESSION" 2>/dev/null; }

start_bridge() {
  install_python3
  [ -f "$BRIDGE" ] || die "ruak_bridge.py not found next to this script"
  mkdir -p "$RUAK_HOME"; chmod 700 "$RUAK_HOME"
  if running; then say "bridge already running"; return 0; fi
  rm -f "$RUAK_HOME/url"
  # A private tmux server detaches the bridge from postStartCommand so it is not killed with it.
  # The environment (GITHUB_TOKEN, CODESPACE_NAME, ...) is inherited by this new tmux server.
  tmux -L "$SOCKET" new-session -d -s "$SESSION" \
    "exec python3 '$BRIDGE' --port $PORT --tunnel $TUNNEL --home '$RUAK_HOME' >>'$RUAK_HOME/bridge.log' 2>&1"
  for _ in $(seq 1 40); do
    if curl -fsS "http://127.0.0.1:$PORT/healthz" >/dev/null 2>&1; then say "bridge is up on port $PORT"; return 0; fi
    sleep 0.25
  done
  tail -n 30 "$RUAK_HOME/bridge.log" >&2 || true
  die "bridge did not start"
}

stop_bridge() { tmux -L "$SOCKET" kill-server 2>/dev/null || true; say "bridge stopped"; }

show_status() {
  if running; then say "running (port $PORT)"; else say "not running"; fi
  [ -f "$RUAK_HOME/url" ] && say "tunnel URL: $(cat "$RUAK_HOME/url")"
  if [ -n "${CODESPACE_NAME:-}" ]; then
    say "codespace URL (needs a forwarded port): https://${CODESPACE_NAME}-${PORT}.${GITHUB_CODESPACES_PORT_FORWARDING_DOMAIN:-app.github.dev}"
  fi
}

write_devcontainer() {
  local repo_root dc
  repo_root="$(git -C "$SCRIPT_DIR" rev-parse --show-toplevel 2>/dev/null || true)"
  [ -n "$repo_root" ] || return 0
  dc="$repo_root/.devcontainer/devcontainer.json"
  local rel="${SCRIPT_DIR#"$repo_root"/}"
  if [ ! -f "$dc" ] && [ ! -f "$repo_root/.devcontainer.json" ]; then
    mkdir -p "$repo_root/.devcontainer"
    cat >"$dc" <<JSON
{
  "image": "mcr.microsoft.com/devcontainers/universal:2",
  "forwardPorts": [$PORT],
  "portsAttributes": { "$PORT": { "label": "RUAK Bridge", "onAutoForward": "silent" } },
  "postStartCommand": "bash $rel/setup_ruak_bridge.sh start"
}
JSON
    say "created .devcontainer/devcontainer.json (commit it to auto-start the bridge)"
  elif ! grep -qs "setup_ruak_bridge.sh" "$dc" "$repo_root/.devcontainer.json"; then
    say "add this to your existing devcontainer.json so the bridge auto-starts:"
    printf '  "postStartCommand": "bash %s/setup_ruak_bridge.sh start"\n' "$rel"
  fi
}

print_pairing() {
  local token; token="$(python3 "$BRIDGE" --home "$RUAK_HOME" --print-token)"
  if [ "$TUNNEL" = cloudflared ]; then
    for _ in $(seq 1 60); do [ -f "$RUAK_HOME/url" ] && break; sleep 0.5; done
  fi
  echo
  say "PAIRING (only needed if automatic pairing is not set up in the app)"
  say "  URL   : $( [ -f "$RUAK_HOME/url" ] && cat "$RUAK_HOME/url" || echo "see: $0 status" )"
  say "  TOKEN : $token"
  say "Treat the token like a password: it grants a shell in this Codespace."
}

case "${1:-install}" in
  install) install_tmux; install_cloudflared; start_bridge; write_devcontainer; print_pairing ;;
  # 'start' runs on every Codespace start; its output lands in creation logs, so no token is printed.
  start)   install_tmux; install_cloudflared; start_bridge ;;
  stop)    stop_bridge ;;
  restart) stop_bridge; install_tmux; install_cloudflared; start_bridge; show_status ;;
  status)  show_status ;;
  token)   python3 "$BRIDGE" --home "$RUAK_HOME" --print-token ;;
  logs)    tail -n 80 "$RUAK_HOME/bridge.log" ;;
  *)       die "usage: $0 [install|start|stop|restart|status|token|logs]" ;;
esac
