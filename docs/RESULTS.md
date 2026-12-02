# 验证结果 · Verification results

下表使用仓库中的离线入口。对局结果验证规则、协议和集成行为，实盘模型质量需要真实服务商对局另行测量。

| 范围 | 基线或配置 | 数量 | 指标与种子 |
| --- | --- | ---: | --- |
| 规则引擎 | 网页版与评测版的本地规则机器人 | 6,000 局 | 完赛与规则断言。角色分配由引擎随机生成 |
| 随机操作压力 | 网页版规则机器人 | 500 局 | 完赛及状态不变量。种子 `20261107` |
| 六智能体协议 | 本地模拟 OpenCode Go。模型路由见[评测配置](../agent-tests/README.md) | 10 局 | 完赛、模拟模型调用与回退。种子由评测启动时生成 |

复现命令和参数见 [verify_all.sh](../scripts/verify_all.sh)。查阅 GitHub Actions 中 `offline-tests` 与 `deep-audit` 的原始执行记录。付费模型的历史日志含私有对局上下文，保存在本地。[GitHub Actions](https://github.com/XDE10/avalon-multi-agent/actions)

[返回首页](../README.md)
