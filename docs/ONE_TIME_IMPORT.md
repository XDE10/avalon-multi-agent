# One-time GitHub source import

The GitHub repository can be initialized from the connected GitHub integration, but that integration cannot directly read the locally generated binary art and 200+ source files. A **one-time** local push is therefore necessary; future changes can be managed through Git commits and PRs.

1. Extract the provided import bundle **directly to `D:\Avalon`**. It contains `D:\Avalon\avalon-multi-agent-import\`.
2. Open Git Bash inside `D:\Avalon\avalon-multi-agent-import\`.
3. Run `bash import_to_github.sh`.
4. If asked to authenticate GitHub, use Git Credential Manager or `gh auth login`, not your OpenCode Go key.
5. The script clones the private repository into `D:\Avalon\avalon-multi-agent`, imports reviewed source and art, performs secret scans and requests confirmation before pushing.
6. After import, your single working directory is `D:\Avalon\avalon-multi-agent`; use `git pull` to sync.

Never commit `.env`, raw logs, local reports, credentials, private transcripts or huge archive history. See [SECURITY.md](../SECURITY.md).
