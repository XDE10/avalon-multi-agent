# 阿瓦隆六模型十局测试：D 盘项目内日志与 R12 稳定性优化版

默认所有本次运行的测试数据、日志、报告、临时文件和备份全部保存在**当前项目根目录内部**，不再写入 `C:\Users\...` 下的用户目录或系统临时目录。只要将项目解压到 D 盘（例如 `D:\必应下载\avalon-go-6models\` 或 `D:\Avalon\test-v2\avalon-go-6models\`），所有输出均留在 D 盘项目目录内。

## 统一目录结构

```text
avalon-go-6models/
├── src/                  # Java 17 核心引擎与 R12 多智能体博弈源码
├── scripts/              # 编译、真实十局运行、日志审查、脱敏打包与回归测试脚本
├── config/               # 五位虚构室友人格与角色策略配置 (roommates.json)
├── docs/                 # 架构说明与十局真实 API 审查及 R12 整改文档
├── reports/              # 每次运行的独立时间戳目录 (如 reports/20261106_180805/)
├── logs/                 # 最近一次运行的实时终端日志与审查报告镜像
├── runtime/              # Java/Python 运行期项目内临时文件目录 (隔离 C 盘 Temp)
└── backups/              # 旧版真实测试日志备份存放目录
```

## R12 已完成的源码级修复（P0 + P1）

1. **P0 · 修复并发决策 Future 提前超时回退 (`Game.java`)**
   - 原因：旧版模型单次请求超时设为 20 秒，但投票 (`VOTE`) 与任务 (`revealQuest`) 的并发 `CompletableFuture.get()` 硬编码只等 9 秒，导致首轮十局出现 49 次 `future_timeout` 提前中断回退。
   - 修复：将 `AI_POOL` 线程池扩容至 12 线程，并引入 `Game.futureTimeoutMillis()` 动态批次截止时间（默认 65 秒，自动大于 `2 × 单次模型超时 + 重试缓冲`），五个并发席位共享批次截止时间且绝不提前掐断正常响应中的模型请求。
2. **P0 · 修复 DeepSeek 空响应、思考链干扰与结构化 JSON 解析 (`ModelGateway.java`, `Json.java`)**
   - 原因：DeepSeek（#2/#6）与推理型模型在较小的 `max_tokens`（150/230）下容易将额度消耗在内部思考中，或输出 `<think>...</think>` 标签、Markdown 代码块、尾随逗号、单引号及字符串格式席位号（如 `"#2"`），触发空响应或 JSON 解析失败。
   - 修复：上调 OpenCode Go 请求的 Token 下限（384～512+），自动剥离 `<think>...</think>` 思考块；新增 `Json.extractObject()` 容错提取器与类型安全转换（支持 `extractBoolean`、`extractSeatInt`、`extractSeatList`），并在 `ModelGateway.completeValid()` 内部完成 Schema 校验与自动重试自愈，单次自愈成功后计入正常在线调用而非失败。
3. **P0 · 改善 MiMo 请求超时与瞬态错误退避重试 (`ModelGateway.java`)**
   - 原因：MiMo-V2.6-Flash 在首轮出现 22 次超时，且旧版 `ModelGateway` 仅对空响应重试，不对 `timeout`、`io_error`、`http_502/503/504` 进行重试。
   - 修复：连接超时提升至 8 秒，针对 MiMo/DeepSeek 自动增加单次请求超时裕度；遇到网络超时或 5xx/429 瞬态错误时自动执行退避重试，并在重试时自动精简过长历史上下文、追加简明作答提示。
4. **P1 · 优化六个 Agent 的协调讨论 (`BotAgent.java`, `SeatOneModel.java`)**
   - 自动提取本轮最新发言者原话及针对当前席位的点名/提问，区分“本轮队长自辩”、“队内成员表态”与“队外成员质询”三种议事角色，促使六个 AI 围绕提名名单正面交锋、质疑与回应。
5. **P1 · 加入发言完整性与防复读检查 (`SpeechGuard` in `PublicMemory.java`)**
   - 自动清理思考标签、前缀与换行；对超过 160 字的发言按完整句号/分号边界智能截断（不再直接丢弃回退）；自动修复句尾悬空逗号、未闭合引号与截断连词；基于字符二元语法（Bigram）相似度拦截复读话术。
6. **P1 · 增强信念与行动一致性 (`BotAgent.java`, `SeatOneModel.java`)**
   - 构建实时《当前局势与信念摘要》（区分公开偏可信席位与失败任务高嫌疑席位），并在投票时注入本轮自身刚刚发表的公开立场提醒，确保队长自投赞成、第 5 次强制轮防崩盘、以及公开发言态度与实际投票/组队/刺杀高度一致。

## Windows Git Bash 运行指南

在解压后的项目目录运行：

```bash
# 1. 本地编译与离线故障注入回归测试（不消耗 API 额度）
bash scripts/build.sh
python scripts/test_10_game_runner.py
python scripts/test_r12_resilience.py

# 2. 先跑 1 局真实 API 验证配置与零回退表现
AVALON_REAL_GAMES=1 bash scripts/run_10_real_games.sh

# 3. 确认正常后运行完整 10 局真实 API 测试
bash scripts/run_10_real_games.sh
```

运行时终端会**实时**打印每局进度（`GAME 1/10 COMPLETE ...`），所有结果自动保存在 `./reports/YYYYMMDD_HHMMSS/`，同时同步最新日志到 `./logs/`。
