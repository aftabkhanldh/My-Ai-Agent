#!/usr/bin/env bash
set -euo pipefail

# RUAK AGENT Codespaces setup script
# Installs official coding agent CLIs and configures Bedrock helpers.
# SECURITY: Never writes secrets or API keys to disk, repo, or logs.

echo "[RUAK AGENT] Installing system utilities (tmux, jq, curl, ttyd)..."
sudo apt-get update -qq
sudo apt-get install -y -qq tmux jq curl ca-certificates || true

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
# Auth uses official remote OAuth URL + code loop (https://antigravity.google/docs/install/).
if ! command -v agy >/dev/null 2>&1 && [ ! -x "$HOME/.local/bin/agy" ]; then
  echo "[RUAK AGENT] Installing Google Antigravity CLI (agy)..."
  curl -fsSL https://antigravity.google/cli/install.sh | bash || \
    echo "[RUAK AGENT] Warning: agy install failed (retry inside terminal: curl -fsSL https://antigravity.google/cli/install.sh | bash)"
fi

# 2. Claude Code CLI — official Linux installer (fallback to npm)
# Auth uses CLAUDE_CODE_USE_BEDROCK=1 + AWS_BEARER_TOKEN_BEDROCK (https://code.claude.com/docs/en/amazon-bedrock).
if ! command -v claude >/dev/null 2>&1 && [ ! -x "$HOME/.local/bin/claude" ]; then
  echo "[RUAK AGENT] Installing Claude Code CLI..."
  if ! curl -fsSL https://claude.ai/install.sh | bash; then
    echo "[RUAK AGENT] Native installer failed; trying npm @anthropic-ai/claude-code..."
    npm install -g @anthropic-ai/claude-code || \
      echo "[RUAK AGENT] Warning: Claude Code install failed."
  fi
fi

# 3. OpenAI Codex CLI — official npm package (requires >= 0.128.0 for native Bedrock provider)
# Auth uses AWS_BEARER_TOKEN_BEDROCK + AWS_REGION (https://learn.chatgpt.com/docs/amazon-bedrock).
if ! command -v codex >/dev/null 2>&1; then
  echo "[RUAK AGENT] Installing OpenAI Codex CLI..."
  npm install -g @openai/codex@latest || \
    echo "[RUAK AGENT] Warning: Codex CLI install failed."
fi

# Configure Codex built-in Amazon Bedrock Runtime provider (no secrets written here!)
mkdir -p "$HOME/.codex"
if [ ! -f "$HOME/.codex/config.toml" ]; then
  CODEX_MODEL="${CODEX_BEDROCK_MODEL:-global.openai.gpt-6-sol}"
  cat > "$HOME/.codex/config.toml" <<EOF
# Configured for Amazon Bedrock Runtime (cross-Region inference).
# Authentication is read at runtime from the AWS_BEARER_TOKEN_BEDROCK and AWS_REGION Codespaces secrets.
model_provider = "amazon-bedrock-runtime"
model = "${CODEX_MODEL}"
web_search = "disabled"
EOF
fi

# Ensure ~/.local/bin is on PATH for login shells
if ! grep -q 'HOME/.local/bin' "$HOME/.bashrc" 2>/dev/null; then
  echo 'export PATH="$HOME/.local/bin:$PATH"' >> "$HOME/.bashrc"
fi

# Helper launchers that read Codespaces secrets strictly from runtime env (never echoing values)
sudo tee /usr/local/bin/ruak-claude >/dev/null <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
export PATH="$HOME/.local/bin:$PATH"
if [ -z "${AWS_BEARER_TOKEN_BEDROCK:-}" ]; then
  echo "Missing AWS_BEARER_TOKEN_BEDROCK Codespaces secret."
  echo "Add it at https://github.com/settings/codespaces and restart the Codespace."
  exit 1
fi
export CLAUDE_CODE_USE_BEDROCK=1
export AWS_REGION="${AWS_REGION:-us-east-1}"
exec claude "$@"
EOF
sudo chmod +x /usr/local/bin/ruak-claude

sudo tee /usr/local/bin/ruak-codex >/dev/null <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
export PATH="$HOME/.local/bin:$PATH"
if [ -z "${AWS_BEARER_TOKEN_BEDROCK:-}" ]; then
  echo "Missing AWS_BEARER_TOKEN_BEDROCK Codespaces secret."
  echo "Add it at https://github.com/settings/codespaces and restart the Codespace."
  exit 1
fi
export AWS_REGION="${AWS_REGION:-us-east-2}"
# Sync optional CODEX_BEDROCK_MODEL override only in user config (never prints keys)
if [ -n "${CODEX_BEDROCK_MODEL:-}" ] && [ -f "$HOME/.codex/config.toml" ]; then
  if [[ "$CODEX_BEDROCK_MODEL" =~ ^[A-Za-z0-9._:/-]+$ ]]; then
    sed -i "s|^model = .*|model = \"${CODEX_BEDROCK_MODEL}\"|" "$HOME/.codex/config.toml"
  else
    echo "Ignoring invalid CODEX_BEDROCK_MODEL format." >&2
  fi
fi
exec codex "$@"
EOF
sudo chmod +x /usr/local/bin/ruak-codex

sudo tee /usr/local/bin/ruak-agy >/dev/null <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
export PATH="$HOME/.local/bin:$PATH"
# Official remote/headless OAuth flow prints an auth URL to open in Chrome Custom Tab
exec agy "$@"
EOF
sudo chmod +x /usr/local/bin/ruak-agy

echo "[RUAK AGENT] Setup complete. Launchers ready: ruak-agy, ruak-claude, ruak-codex"
