# RUAK AGENT Cloud Lab (GitHub Codespaces)

Runs **Google Antigravity (`agy`)**, **Claude Code (`claude`)**, and **OpenAI Codex CLI (`codex`)** inside a private GitHub Codespace — ideal when coding from a 32-bit Android phone.

## Security Model
- **Private ports only:** Port `7681` (`ttyd`) binds strictly to `127.0.0.1` and is marked `"visibility": "private"` in `devcontainer.json`. GitHub requires your account login to reach `https://<codespace-name>-7681.app.github.dev`.
- **No secrets in repo or logs:** Add your keys under **GitHub → Settings → Codespaces → Secrets** (never commit `.env` or API keys).

## Recommended Codespaces Secrets
| Secret | Required for | Notes |
| --- | --- | --- |
| `AWS_BEARER_TOKEN_BEDROCK` | Claude Code & Codex | Amazon Bedrock API key (short-term preferred) |
| `AWS_REGION` | Claude Code & Codex | e.g. `us-east-1` or `us-east-2` |
| `ANTHROPIC_MODEL` | Claude Code (optional) | e.g. `us.anthropic.claude-sonnet-4-6` |
| `CODEX_BEDROCK_MODEL` | Codex (optional) | Default: `global.openai.gpt-6-sol` |

## Agent Launchers
- **Antigravity:** `ruak-agy` (uses official remote OAuth flow: open the printed URL in Chrome Custom Tab, sign in with Google, paste the code back).
- **Claude Code (Bedrock):** `ruak-claude` (exports `CLAUDE_CODE_USE_BEDROCK=1` using `AWS_BEARER_TOKEN_BEDROCK` and `AWS_REGION`).
- **Codex (Bedrock Runtime):** `ruak-codex` (uses built-in `model_provider = "amazon-bedrock-runtime"` and `web_search = "disabled"` in `~/.codex/config.toml`).

## Why No Plain SSH?
GitHub Codespaces does **not** expose raw TCP port 22 directly to the internet; `gh codespace ssh` connects through GitHub's encrypted Dev Tunnels relay. From Android, use:
1. Codespaces Web / Private `ttyd` URL (`7681`) opened in Chrome Custom Tab, or
2. Your own SSH server configured inside **Extensions → Workspaces → SSH** (reuses the native terminal UI).
