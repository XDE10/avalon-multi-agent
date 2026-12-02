[简体中文](#阿瓦隆烛火议会) · [English](#avalon-multi-agent)

# 阿瓦隆烛火议会

一个在本机浏览器运行的 Java 17 多智能体社交推理游戏。真人掌控 1 号席位，与五名拥有独立记忆和角色视角的 AI 同桌。

- Java 裁判维护公开证据、私密信息和游戏阶段，校验组队、投票、任务及终局操作。
- 无需密钥即可使用离线规则机器人。接入模型后，AI 通过供应商原生工具调用提交行动。
- 离线验收覆盖 6,500 局规则模拟与十局六智能体模拟 API 对局。详见[验证结果](docs/RESULTS.md)。

## 快速开始

安装 JDK 17，从仓库根目录执行。Windows 可使用 PowerShell，也可在 WSL 中运行 Bash 命令。

```bash
git clone https://github.com/XDE10/avalon-multi-agent.git
cd avalon-multi-agent
bash game/scripts/run.sh
```

```powershell
.\game\scripts\run.ps1
```

打开终端打印的一次性启动链接，点击「入席」。游戏只在本机回环地址监听。停止服务用 Ctrl+C。

## 配置与复现

- [玩法和模型配置](game/README.md)涵盖网页端接入和密钥设置。
- [六智能体评测](agent-tests/README.md)包含无需密钥的复现命令和可选的付费模型运行方式。
- [架构](docs/ARCHITECTURE.md)介绍角色视角、公开证据和工具调用。

完整离线验收需要 Bash、JDK 17 和 Python 3.9 或更新版本。

```bash
bash scripts/verify_all.sh
```

## 许可与署名

项目自有代码采用 [MIT 许可证](LICENSE)。阿瓦隆桌游由 Don Eskridge 设计。用户提供的美术素材见[素材清单](game/web/assets/user-art/asset-manifest.json)，第三方素材沿用各自权利与许可。模型服务受各供应商条款约束。

# Avalon Multi-Agent

A Java 17 multi-agent social deduction game that runs in a local browser. A human controls seat 1 and plays with five AI players, each with its own memory and role perspective.

- The Java engine manages public evidence, private information, and game phases. It validates nominations, votes, quests, and endgame actions.
- Offline rule-based bots work without API keys. Connected models submit actions through provider-native tool calls.
- Offline verification covers 6,500 rules simulations and ten six-agent games using a mock API. See the [verification results](docs/RESULTS.md).

## Quick start

Install JDK 17 and run these commands from the repository root. On Windows, use PowerShell or run the Bash commands in WSL.

```bash
git clone https://github.com/XDE10/avalon-multi-agent.git
cd avalon-multi-agent
bash game/scripts/run.sh
```

```powershell
.\game\scripts\run.ps1
```

Open the one-time launch link printed in the terminal and select 入席 to take your seat. The game listens on the local loopback interface. Press Ctrl+C to stop it.

## Configuration and reproducibility

- [Gameplay and model configuration](game/README.md) covers browser setup and API keys.
- [Six-agent evaluation](agent-tests/README.md) provides credential-free reproduction commands and an optional paid-provider run.
- [Architecture](docs/ARCHITECTURE.md) covers role perspectives, public evidence, and tool calling.

The full offline suite requires Bash, JDK 17, and Python 3.9 or later.

```bash
bash scripts/verify_all.sh
```

## License and credits

The project's original code is licensed under the [MIT License](LICENSE). The Avalon tabletop game was designed by Don Eskridge. See the [asset manifest](game/web/assets/user-art/asset-manifest.json) for user-supplied art. Third-party assets retain their respective rights and licenses, and model services are subject to their providers' terms.
