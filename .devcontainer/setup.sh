#!/usr/bin/env bash
set -euo pipefail

# RUAK AGENT Codespaces setup script
# Installs all 3 coding agent CLIs (agy, claude, codex) by default and installs smart
# launcher scripts supporting BOTH Custom API (xKiro / FreeModel / Custom) and AWS Bedrock.
# SECURITY: Never writes secrets or API keys to disk, repo, or logs.

echo "[RUAK AGENT] Installing system utilities (tmux, jq, curl, python3, openssl, ttyd)..."
sudo apt-get update -qq
sudo apt-get install -y -qq tmux jq curl ca-certificates python3 openssl || true

# Install ttyd (private web terminal, bound to 127.0.0.1 only)
if ! command -v ttyd >/dev/null 2>&1; then
  sudo apt-get install -y -qq ttyd || {
    echo "[RUAK AGENT] apt ttyd unavailable; downloading official static ttyd release..."
    TTYD_ARCH="$(uname -m)"
    case "$TTYD_ARCH" in
      x86_64|aarch64)
        curl -fsSL "https://github.com/tsl0922/ttyd/releases/latest/download/ttyd.${TTYD_ARCH}" -o /tmp/ttyd \
          && chmod +x /tmp/ttyd \
          && sudo mv /tmp/ttyd /usr/local/bin/ttyd \
          || echo "[RUAK AGENT] Warning: ttyd install failed; Codespaces built-in browser terminal still works."
        ;;
      *)
        echo "[RUAK AGENT] Warning: unsupported arch $TTYD_ARCH for static ttyd."
        ;;
    esac
  }
fi

# 1. Google Antigravity CLI (agy) — official Linux installer
if ! command -v agy >/dev/null 2>&1 && [ ! -x "$HOME/.local/bin/agy" ]; then
  echo "[RUAK AGENT] Installing Google Antigravity CLI (agy)..."
  curl -fsSL https://antigravity.google/cli/install.sh | bash || \
    echo "[RUAK AGENT] Warning: agy install failed (retry inside terminal: curl -fsSL https://antigravity.google/cli/install.sh | bash)"
fi

# 2. Claude Code CLI — official Linux installer (fallback to npm)
if ! command -v claude >/dev/null 2>&1 && [ ! -x "$HOME/.local/bin/claude" ]; then
  echo "[RUAK AGENT] Installing Claude Code CLI..."
  if ! curl -fsSL https://claude.ai/install.sh | bash; then
    echo "[RUAK AGENT] Native installer failed; trying npm @anthropic-ai/claude-code..."
    npm install -g @anthropic-ai/claude-code || \
      echo "[RUAK AGENT] Warning: Claude Code install failed."
  fi
fi

# 3. OpenAI Codex CLI — official npm package
if ! command -v codex >/dev/null 2>&1; then
  echo "[RUAK AGENT] Installing OpenAI Codex CLI..."
  npm install -g @openai/codex@latest || \
    echo "[RUAK AGENT] Warning: Codex CLI install failed."
fi

# Ensure ~/.codex directory exists (config.toml is generated safely at launch by ruak-codex)
mkdir -p "$HOME/.codex"

# Ensure ~/.local/bin is on PATH for login shells
if ! grep -q 'HOME/.local/bin' "$HOME/.bashrc" 2>/dev/null; then
  echo 'export PATH="$HOME/.local/bin:$PATH"' >> "$HOME/.bashrc"
fi

# Smart launcher: ruak-claude [--custom|--bedrock] [claude args...]
sudo tee /usr/local/bin/ruak-claude >/dev/null <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
export PATH="$HOME/.local/bin:$PATH"

MODE=""
if [ $# -gt 0 ]; then
  case "$1" in
    --custom) MODE="custom"; shift ;;
    --bedrock) MODE="bedrock"; shift ;;
  esac
fi

if [ -z "$MODE" ]; then
  if [ -n "${CUSTOM_ANTHROPIC_API_KEY:-}" ] || [ -n "${XKIRO_API_KEY:-}" ]; then
    MODE="custom"
  elif [ -n "${AWS_BEARER_TOKEN_BEDROCK:-}" ]; then
    MODE="bedrock"
  else
    echo "No Claude Code credentials found in environment." >&2
    echo "Add Codespaces Secrets at https://github.com/settings/codespaces :" >&2
    echo "  Custom API (default): XKIRO_API_KEY (or CUSTOM_ANTHROPIC_API_KEY), optional CUSTOM_ANTHROPIC_BASE_URL, CUSTOM_CLAUDE_MODEL" >&2
    echo "  AWS Bedrock:          AWS_BEARER_TOKEN_BEDROCK, AWS_REGION" >&2
    exit 1
  fi
fi

case "$MODE" in
  custom)
    TOKEN="${CUSTOM_ANTHROPIC_API_KEY:-${XKIRO_API_KEY:-}}"
    if [ -z "$TOKEN" ]; then
      echo "Missing CUSTOM_ANTHROPIC_API_KEY or XKIRO_API_KEY for ruak-claude --custom." >&2
      exit 1
    fi
    unset CLAUDE_CODE_USE_BEDROCK AWS_BEARER_TOKEN_BEDROCK || true
    export ANTHROPIC_BASE_URL="${CUSTOM_ANTHROPIC_BASE_URL:-https://api.xkiro.com}"
    export ANTHROPIC_AUTH_TOKEN="$TOKEN"
    export ANTHROPIC_API_KEY="$TOKEN"
    export ANTHROPIC_MODEL="${CUSTOM_CLAUDE_MODEL:-qwen/qwen3.8-max:free}"
    echo "[ruak-claude] Launching in custom mode (base: ${ANTHROPIC_BASE_URL}, model: ${ANTHROPIC_MODEL})"
    exec claude "$@"
    ;;
  bedrock)
    if [ -z "${AWS_BEARER_TOKEN_BEDROCK:-}" ]; then
      echo "Missing AWS_BEARER_TOKEN_BEDROCK for ruak-claude --bedrock." >&2
      echo "Add it at https://github.com/settings/codespaces and restart the Codespace." >&2
      exit 1
    fi
    unset ANTHROPIC_BASE_URL ANTHROPIC_AUTH_TOKEN ANTHROPIC_API_KEY || true
    export CLAUDE_CODE_USE_BEDROCK=1
    export AWS_REGION="${AWS_REGION:-us-east-1}"
    echo "[ruak-claude] Launching in AWS Bedrock mode (region: ${AWS_REGION})"
    exec claude "$@"
    ;;
esac
EOF
sudo chmod +x /usr/local/bin/ruak-claude

# Smart launcher: ruak-codex [--custom|--bedrock] [codex args...]
sudo tee /usr/local/bin/ruak-codex >/dev/null <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
export PATH="$HOME/.local/bin:$PATH"

MODE=""
if [ $# -gt 0 ]; then
  case "$1" in
    --custom) MODE="custom"; shift ;;
    --bedrock) MODE="bedrock"; shift ;;
  esac
fi

if [ -z "$MODE" ]; then
  if [ -n "${CUSTOM_OPENAI_API_KEY:-}" ] || [ -n "${XKIRO_API_KEY:-}" ]; then
    MODE="custom"
  elif [ -n "${AWS_BEARER_TOKEN_BEDROCK:-}" ]; then
    MODE="bedrock"
  else
    echo "No Codex credentials found in environment." >&2
    echo "Add Codespaces Secrets at https://github.com/settings/codespaces :" >&2
    echo "  Custom API (default): XKIRO_API_KEY (or CUSTOM_OPENAI_API_KEY), optional CUSTOM_OPENAI_BASE_URL, CUSTOM_CODEX_MODEL" >&2
    echo "  AWS Bedrock:          AWS_BEARER_TOKEN_BEDROCK, AWS_REGION" >&2
    exit 1
  fi
fi

mkdir -p "$HOME/.codex"
CONFIG_FILE="$HOME/.codex/config.toml"

case "$MODE" in
  custom)
    if [ -n "${CUSTOM_OPENAI_API_KEY:-}" ]; then
      ENV_KEY="CUSTOM_OPENAI_API_KEY"
    elif [ -n "${XKIRO_API_KEY:-}" ]; then
      ENV_KEY="XKIRO_API_KEY"
    else
      echo "Missing CUSTOM_OPENAI_API_KEY or XKIRO_API_KEY for ruak-codex --custom." >&2
      exit 1
    fi
    BASE_URL="${CUSTOM_OPENAI_BASE_URL:-https://api.xkiro.com/v1}"
    MODEL="${CUSTOM_CODEX_MODEL:-qwen/qwen3.8-max:free}"
    if [[ ! "$MODEL" =~ ^[A-Za-z0-9._:/-]+$ ]]; then
      echo "Invalid CUSTOM_CODEX_MODEL format." >&2
      exit 1
    fi
    if [[ ! "$BASE_URL" =~ ^https?://[A-Za-z0-9._:/-]+$ ]]; then
      echo "Invalid CUSTOM_OPENAI_BASE_URL format." >&2
      exit 1
    fi
    cat > "$CONFIG_FILE" <<TOML
# Auto-generated by ruak-codex --custom (no API keys stored here)
model_provider = "custom"
model = "${MODEL}"
web_search = "disabled"

[model_providers.custom]
name = "Custom OpenAI-Compatible"
base_url = "${BASE_URL}"
env_key = "${ENV_KEY}"
wire_api = "responses"
TOML
    echo "[ruak-codex] Launching in custom mode (base: ${BASE_URL}, model: ${MODEL}, env_key: ${ENV_KEY})"
    exec codex "$@"
    ;;
  bedrock)
    if [ -z "${AWS_BEARER_TOKEN_BEDROCK:-}" ]; then
      echo "Missing AWS_BEARER_TOKEN_BEDROCK for ruak-codex --bedrock." >&2
      echo "Add it at https://github.com/settings/codespaces and restart the Codespace." >&2
      exit 1
    fi
    export AWS_REGION="${AWS_REGION:-us-east-2}"
    MODEL="${CODEX_BEDROCK_MODEL:-global.openai.gpt-6-sol}"
    if [[ ! "$MODEL" =~ ^[A-Za-z0-9._:/-]+$ ]]; then
      echo "Invalid CODEX_BEDROCK_MODEL format." >&2
      exit 1
    fi
    cat > "$CONFIG_FILE" <<TOML
# Auto-generated by ruak-codex --bedrock (no API keys stored here)
model_provider = "amazon-bedrock-runtime"
model = "${MODEL}"
web_search = "disabled"
TOML
    echo "[ruak-codex] Launching in AWS Bedrock mode (region: ${AWS_REGION}, model: ${MODEL})"
    exec codex "$@"
    ;;
esac
EOF
sudo chmod +x /usr/local/bin/ruak-codex

# Smart launcher: ruak-agy [agy args...]
sudo tee /usr/local/bin/ruak-agy >/dev/null <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
export PATH="$HOME/.local/bin:$PATH"
# Official remote/headless OAuth flow prints an auth URL to open in Chrome Custom Tab
exec agy "$@"
EOF
sudo chmod +x /usr/local/bin/ruak-agy

# 4. affaan-m/ECC skills, agents and hooks for all three CLIs, plus the project verify helper.
DEVCONTAINER_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
sudo install -m 0755 "$DEVCONTAINER_DIR/ruak-verify.sh" /usr/local/bin/ruak-verify || \
  echo "[RUAK AGENT] Warning: ruak-verify install failed."
bash "$DEVCONTAINER_DIR/ecc-setup.sh" || echo "[RUAK AGENT] Warning: ECC setup incomplete (re-run: bash .devcontainer/ecc-setup.sh)."

echo "[RUAK AGENT] Setup complete. All 3 launchers ready: ruak-agy, ruak-claude, ruak-codex"
