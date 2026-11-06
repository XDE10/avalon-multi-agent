# P2｜五 AI 隔离、观察记忆与在线降级

## 规划者 P
- 目标：五个 AI 独立角色/合法情报/公共证据和个人记忆；无 GLM API Key 能游玩；模型异常不修改权威状态。
- 在线 API 只负责发言文本，不将结构化投票/组队决策直接交给未经审计的模型。

## 执行者 E
- 改造 `BotAgent.java`，加入每个 Bot 独立的公开任务怀疑度、个人发言历史和更有针对性的本地台词；梅林合法情报参与提名/公投策略。
- `Game.enterDiscussion` 用 `CompletableFuture` 并行请求五个独立角色的台词；超时退回本地发言，避免串行放大等待时间。
- `Json.java` 新增限制嵌套层数和字符处理的无依赖 JSON 解析器，避免使用 regex 解析复杂模型返回。
- `BotTests.java` 验证角色信息不包含主身份表、公开任务证据更新、无模型/非法地址回退、JSON 解析和畸形输入拒绝。
- 证据：`P2_bot_tests.log`、`P2_model_failure_fallback.log`、`P2_engine_after_ai.log`、`P2_engine_after_security.log`。

## P2-B 结构化行动增强（增量计划先行）
- 计划与门槛：`docs/P2_变更单_结构化LLM行动.md`，先规定 JSON 类型、合法性校验、回退与 mock 测试后执行。
- 执行：`BotAgent.java` 中 LLM 可以建议 `team`、`approve`、`fail`、`target`；五人投票与团队任务并行；`Game` 仍裁定人数、投票过半、任务失败与胜负。
- 证据：`evidence/P2B_structured_mock_llm.log`、`evidence/P2B_final_1000_games.log`；本地临时 HTTP 假 GLM 实际收到每次四类结构化行动请求，合法结果被采纳，非法队伍/字段类型/刺杀目标被拒绝且回退。

## 审查者 R
- [PASS] 五个 `BotAgent` 实例分别初始化，输入仅为自身角色、合法 knowledge、公共历史；源码未把整张 `roleBySeat` 传给聊天请求。
- [PASS] 1,000 局离线流程仍可完成（最终 P6 日志），模型并不是规则必需条件。
- [PASS] 伪 API key + 返回 404 的本地无效地址可触发非空文本回退，测试运行无崩溃。
- [PASS] 代码改为显式 JSON 结构解析，畸形 JSON 测试被拒绝。
- [PASS] 五人发言并行，单请求超时上限明确。
- [SKIP] 未持有用户真实 GLM API Key，未进行在线多人台词延迟/质量/成本的最终验收。
- [PASS] P2-B 已实现可选结构化 LLM 行动（提名、公投、邪恶任务卡、刺杀），本地 mock 验证合法采纳/非法回退；真实在线博弈质量仍未测试。

**P2 结论：离线与故障降级 PASS；真实 GLM 在线能力待验。**

### 第二次审查补记：发言与 JSON 指令冲突
- [FAIL → FIXED] 初版共用 `systemInfo()` 同时包含发言字数要求和 JSON 行动要求，可能影响在线模型结构化返回。
- [PASS] 将 `systemInfo()` 缩小为角色、合法情报与保密规则；`speak()` 单独加中文短句约束，`decision()` 单独加纯 JSON 约束。修复后本地假 GLM 的合法/非法四类决策均通过，1000 局离线模拟再次完成。
- [SKIP] 真实 GLM 在线响应仍需用户环境验证。
