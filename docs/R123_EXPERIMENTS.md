# R12.3 · 真实实验与复现方案

## 验收先后

1. R122EvidenceTests：第 4 轮 [1,2,6] 反例、权威事实、防篡改、六 Agent 记忆隔离、合法初提名/改选/确认、未揭晓投票和终局权限。
2. agent-tests 和 game 各自 Java 编译、原有 InteractionTests 和 R7RegressionTests。
3. 1000 + 5000 局离线规则压力测试、10 局本地 Mock API 六 Agent 对局。
4. 1–2 局真实 OpenCode Go 冒烟测试。
5. 经确认预算后第二批 10 局真实 API，对比第一批十局与 R12.1 单局。

## 本地命令（Windows Git Bash）

在 D:\Avalon\avalon-multi-agent 中运行：
~~~bash
bash scripts/verify_all.sh
cat reports/r122_latest_status.txt
cd agent-tests
# 运行前轮换此前出现在聊天中的 Key；启动脚本会交互隐藏读取。
AVALON_REAL_GAMES=1 bash scripts/run_10_real_games.sh
bash scripts/watch_progress.sh --games 1
# 冒烟无异常、用量与预算核对后：
bash scripts/run_10_real_games.sh
python3 scripts/analyze_r122.py
~~~

监控器应在第二个 Git Bash 窗口启动。不要将原始私有日志上传 GitHub，不要在命令行中显式书写密钥。运行前理解 OpenCode Go 的实际计费与额度；模型 ID 和替代模型以启动脚本预检实际返回为准。

## 指标

记录：真实完赛/严格全在线局数、逻辑调用 vs 物理 HTTP 尝试、每个模型重试与规则回退、已知/缺失 Token、finish_reason、延迟中位与 P95、发言错引权威历史次数、公开表态与秘密投票不一致数、AI 队长复核及改选次数。不要把 Mock API 全在线写成真实模型全在线；明确未知用量与不可观察的语义错误。

**尚未运行本版本真实付费 API 冒烟或十局测试**，因为执行环境不具备用户本地有效秘密和可用的 OpenCode Go 网络。仅提供复现脚本，不能把它们写作通过。
