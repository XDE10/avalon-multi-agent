# 六名模型玩家，十局自动对局

当前默认 **五个模型 ID、六个独立 Agent**。#2 和 #6 共用 DeepSeek V4.1 Flash，但人格、会话、行动和私有信息分开；#1 是模型模拟的玩家，而不是真人。

Windows Git Bash / WSL：

```bash
bash scripts/build.sh
AVALON_REAL_GAMES=1 bash scripts/run_10_real_games.sh
bash scripts/run_10_real_games.sh
```

密钥由脚本安全隐藏输入（不写入项目）。每次运行预检六席位成功才能开始，产生 `./reports/<timestamp>/` 的 `events.jsonl`、`summary.json`、`review.md`。包括完成、真实模型成功/失败、离线回退和 Token 估算。`python scripts/prepare_share.py <审查目录> --public-only` 生成脱敏分享包。

正式 Go 端点仍需使用者本人网络/账户验证。请确保服务条款允许此类游戏流量。
