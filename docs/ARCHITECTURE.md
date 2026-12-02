# 架构

## 规则与两个入口

`game/` 提供 Java HTTP 服务和无框架浏览器界面。浏览器由真人控制 1 号席位。 `agent-tests/` 使用同套规则并以 `SeatOneModel` 接管 1 号席位，支持六个独立模型代理的自动对局。

`Game` 是唯一能更新游戏状态的组件。它检查当前阶段、席位权限和参数，再接受合法的行动。 `PublicEvidenceLedger` 记录提名、揭晓的选票、任务结果与胜负。玩家发言可作为主张记录，不能更新裁判事实。

## 发言和行动

公开发言使用公开对局记录、当前局势和公开说话风格。行动请求可额外包含该代理合法可见的角色知识和自己的私人笔记。AI 队长复核后的公开理由由 Java 根据前后名单生成。

五种原生工具覆盖提名、队长复核、投票、任务卡及终局指认。 `ModelGateway` 支持 OpenAI Chat Completions、OpenAI Responses 和 Anthropic Messages。工具名称、参数结构、操作阶段和席位权限都由本地代码校验。模型调用失败时，规则机器人接管操作。

## 验证入口

- `bash scripts/verify_all.sh` 运行两套规则引擎、公开证据回归、十局模拟 API 和网页 HTTP 完赛检查。
- `bash scripts/audit_1000.sh` 运行额外的协议及参数检查。
- `tests/e2e/` 包含使用 pytest 的 HTTP 和源文件测试。 `tests/test_m3_*.js` 可用 Node.js 单独运行。

[验证结果](RESULTS.md) · [返回首页](../README.md)
