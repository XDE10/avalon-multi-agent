# Security

Never commit OpenCode Go credentials, private hidden-role conversations, raw API logs, or any real `.env` file.

The OpenCode Go key previously pasted into chat should be considered compromised and rotated at the provider. Put the new key in the repository-root local `.env` as `OPENCODE_GO_API_KEY=...`; create it with `bash scripts/setup_env.sh`. Both launchers load it automatically. **The OpenCode key is not a GitHub credential.**

`.env` is ignored by Git; only `.env.example` is committed. Check with `git check-ignore -v .env`. Never force-add `.env`. The loader treats values as data and does not evaluate shell expressions. Existing exported environment variables override `.env` values.

Use `D:\Avalon\` as the local root. Store run outputs only inside project `reports/`, `logs/`, `runtime/`, and `backups/`, which Git ignores. GitHub Actions runs offline tests without provider secrets. Validate licenses before making repository assets public.
