# Security

Never commit OpenCode Go credentials, private hidden-role conversations, raw API logs, or any real `.env` file.

The OpenCode Go key pasted into chat should be considered compromised and rotated at the provider. The local runner accepts `OPENCODE_GO_API_KEY` through an environment variable or its interactive, non-echoing prompt. **The OpenCode key is not a GitHub credential.**

Use `D:\Avalon\` as the local root. Store run outputs only inside project `reports/`, `logs/`, `runtime/`, and `backups/`, which Git ignores. GitHub Actions runs offline tests without provider secrets. Validate licenses before making repository assets public.
