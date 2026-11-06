# R12.2–R14 最终执行清单 · 当前状态

**请区分：代码已经实现、离线环境验证、真实付费模型验证、浏览器可视化验收，不能相互替代。**

| 项目 | 状态 | 代码/证据 |
|---|---|---|
| R12.2-01 公开证据账本 | 已实现、回归覆盖 | PublicEvidenceLedger / Game.publicEvidence |
| R12.2-02 六 Agent 独立信念 | 已实现、回归覆盖 | AgentBeliefState / BotAgent |
| R12.2-03 讨论后复核/改选 | 已实现、回归覆盖 | BotAgent.reviewProposal / Game.OPEN_VOTE |
| R12.2-04 事实、言行一致性 | 已实现保守检测 | SpeechFactVerifier / conflict & warning audits |
| R12.2-05 DeepSeek 调用诊断 | 已实现但真实改善待检验 | ModelGateway finish_reason、正文/推理长度、输出预算 |
| R12.2-06 回放与边界测试 | 已实现、离线通过 | R122EvidenceTests 及现有规则测试 |
| R12.3-01 压力/Mock 十局 | 已在开发环境通过 | 1000/5000 规则与 10 Mock，非真实计费 |
| R12.3-02 真模型 1–2 局 | **未执行** | 待轮换 Key 后在用户 Windows 本机启动 |
| R12.3-03 真模型十局 | **未执行** | 待冒烟通过/预算确认后执行 |
| R13-01 Web 合并 | 已实现、Java 编译/HTTP 验证通过 | game/src/avalon/ 与 agent-tests 对齐 |
| R13-02 真人完整游戏 | HTTP 完赛；视觉验收待做 | game/scripts/test_web_e2e.py |
| R14-01 交付与课程说明 | 源码/文档/自动化测试已准备；最终现场展示未做 | docs、CI、scripts/verify_all.sh |

当前首批 10 局真实 API 与 R12.1 单局已作为历史比较基线，但不能代替 R12.2 实验。
