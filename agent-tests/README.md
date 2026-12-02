# 六智能体自动评测 · Six-agent evaluation

六个席位都由模型驱动。各座位的会话、角色视角和私人笔记独立。默认模型按下表分配，同型号的席位仍各自决策。

| 席位 | 默认模型 |
| --- | --- |
| 1 | `gpt-6-luna` |
| 2、6 | `deepseek-v4.1-flash` |
| 3、4 | `glm-5.3-flash` |
| 5 | `minimax-m3` |

## 离线复现

在仓库根目录执行，需要 JDK 17、Bash 和 Python 3.9 或更新版本。

```bash
bash agent-tests/scripts/build.sh
(cd agent-tests && python3 scripts/test_10_game_runner.py)
bash scripts/audit_1000.sh
```

十局对局使用本地模拟 API。原生工具协议、合法操作和规则模拟也可以用 [GitHub Actions](https://github.com/XDE10/avalon-multi-agent/actions) 复查。

## 可选的真实模型冒烟

真实模型会产生服务商用量。先在仓库根目录创建 `.env` 并填入自己的 OpenCode Go 密钥，再运行一局。

```bash
bash scripts/setup_env.sh
(cd agent-tests && AVALON_REAL_GAMES=1 bash scripts/run_10_real_games.sh)
```

启动器自动载入根目录配置，验证必要的文本和工具调用，再开始对局。已启用费用上限时，对局预算包含预检估算开销。估算依据本地配置的单价和服务商用量，实际费用以账单为准。

席位 2 和 6 可选用 Juflow 作为 DeepSeek 后备路由。需要时在根目录执行 `bash scripts/configure_juflow_fallback.sh`，或在 Windows PowerShell 中运行 `.\scripts\configure_juflow_fallback.ps1`。

输出位于 `agent-tests/reports/`、`agent-tests/logs/` 和 `agent-tests/runtime/`。统计包括完赛局数、模型调用、回退、Token 用量和估算费用。报告和包含身份信息的原始日志存放在本地。

[验证结果](../docs/RESULTS.md) · [返回首页](../README.md)
