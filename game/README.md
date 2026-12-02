# 网页试玩 · Browser game

在本机用浏览器游玩。你是 1 号玩家，另外五个席位由 AI 控制。Java 裁判推进提名、发言、投票、任务和终局。

## 启动

在仓库根目录安装并确认 JDK 17 可用，执行其一。

```bash
bash game/scripts/run.sh
```

```powershell
.\game\scripts\run.ps1
```

打开终端打印的一次性启动链接。浏览器同一标签页刷新时保留会话。需要在新会话中打开游戏时，重启服务以获取新链接。端口默认 8765，可以作为启动命令的第一个参数传入，例如 `bash game/scripts/run.sh 8766`。

## 对局流程

点击「入席」并抽取身份牌。随后按操作面板提示提名、发言、投票或执行任务。提名讨论后，队长可以复核并调整队伍。投票同时揭晓，任务只公布失败卡总数。对局结束后可查看复盘。

## 模型接入

离线模式开箱可玩。要使用模型，点击大厅中的「AI 接入」，选择 OpenCode Go、DeepSeek Flash 或 GLM Flash，填入本地密钥。界面配置保存在当前 Java 进程中，在下一次抽取角色时生效。

要让启动脚本加载同一份配置，执行 `bash scripts/setup_env.sh`，再编辑仓库根目录的 `.env`。模板说明了变量和默认值。密钥仅保存在本地。导出的环境变量优先于 `.env`。

## 开发验证

```bash
bash game/scripts/test.sh
python3 game/scripts/test_web_e2e.py
```

HTTP 测试使用本地模拟服务。直接调用游戏 API 的本地工具需使用一次性启动页提供的会话凭据，修改游戏状态时还需发送与游戏地址一致的 `Origin`。测试夹具示例见 [test_web_e2e.py](scripts/test_web_e2e.py)。

[返回首页 · Project home](../README.md)
