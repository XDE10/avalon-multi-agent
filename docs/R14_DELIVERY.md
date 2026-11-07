# R14 · 课程大作业交付、复现及演示

## 项目简介

Java 17 阿瓦隆多智能体非对称信息博弈：裁判驱动六 Agent 独立决策，AI 的感知（公开事实 + 私人知识）→ 思考（个体信念）→ 行动（组队、发言、投票、任务、刺杀）→ 反馈（真实游戏状态）闭环。单 Agent 课程雏形只用于理解理念；当前架构不强制回移植 Coding Agent 的文件与 Shell 工具。

## 工作目录与安全

Windows 工作根目录为 D:\Avalon\avalon-multi-agent。生成的报告、日志、临时文件、备份都应留在本项目及子工程根目录的 reports/ logs/ runtime/ backups/ 内，并受 Git 忽略；不写系统盘个人目录。不提交私密对局记录、API Key、.env 或旧压缩包。曾在聊天中粘贴的 OpenCode Go Key 必须到服务商后台轮换；新密钥放在仓库根目录本地 `.env`（由 `bash scripts/setup_env.sh` 创建），启动脚本自动读取。真实 `.env` 不提交，只有 `.env.example` 提交。

## 演示流程

1. Git Bash：cd /d/Avalon/avalon-multi-agent && bash scripts/verify_all.sh；报告自动定位并打印结尾。
2. 启动 game/scripts/run.sh，访问游戏本地地址，真人 #1 与 5 个 AI 开局；身份牌、阶段讨论、初次提名、队长听取质询后复核/改选、秘密投票、任务杯、刺杀和终局。可解释 Java 裁判对每个阶段和秘密信息的权限约束。
3. 先在仓库根目录创建并编辑 `.env`，确认 `AVALON_REAL_GAMES=1`，再运行 `cd agent-tests && bash scripts/run_10_real_games.sh` 做一局真实六模型冒烟；审查报告后才增加局数。
4. 用 R122EvidenceTests 展示第 4 轮成员 [1,2,6] 的权威事实与虚假发言对照，并展示每 Agent 独立的信念改变。
5. 展示离线压力测试、HTTP 对局、十局真实模型统计、成本与重试指标（只在确实运行且有数据时展示）。

## 严格验收

- 规则合法性和私密知识不泄漏。
- 公开事实不受 AI 发言篡改。
- AI 队长的讨论后改选由真实模型决策且只复核一次，真人队长可以修改队伍。
- Web HTTP 能在本地完赛；真正可视化截图和六浏览器联机还需在 Windows 浏览器实测，不可将 HTTP 检查冒称图形检查。
- OpenCode Go 真模型 1–2 局冒烟、十局验收是另外的外部步骤；没有付费日志不能写成通过。
- 代码变更通过 GitHub PR 与 CI，main 仅保留经过离线测试的版本。

本阶段提供工程可运行基线及测量框架；实验设计不代替实际实验数据，不伪造结果。
