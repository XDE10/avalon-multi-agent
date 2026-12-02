# 阿瓦隆 · 烛火议会（Java 17 单人版）

一个可运行的经典六人阿瓦隆课程项目：**1 名真人 + 5 个独立 AI**，单机本地浏览器界面。Java 17 负责任务规则、身份视野、AI 调度与 HTTP API；HTML/CSS/JavaScript 负责可视化。所有对局可以在没有模型密钥、没有互联网的情况下使用规则 Bot 完整进行。

> 开发/验收状态：已完成离线规则引擎、开局抽牌与私人情报、讨论/组队/投票/任务/刺杀/结算 UI，并完成自动化测试。真实 GLM 在线质量、真实 JDK 17 运行时、用户本机 UI 审美及长时间稳定性仍待进一步确认。**不要把这个版本表述为已经完成五小时连续开发或全场景正式验收**。

## R11：OpenCode Go 五个不同低成本模型（新增）

从 R11 起，配置 `AVALON_PROVIDER=opencode_go` 可令五个室友走五个**不同型号**的 OpenCode Go 模型，而非此前五人统一 GLM。原版离线规则 Bot 和旧版 `GLM_API_KEY` 模式不变。

| AI 席位 | 模型 ID | 接口类型 | 参考输入 / 输出费用（$/百万 Token） |
|---|---|---|---|
| #2 赵康 | `deepseek-v4.1-flash` | Chat Completions | $0.30 / $1.20（高峰）；非高峰 $0.15 / $0.60 |
| #3 赵晨兴 | `glm-5.3-flash` | Chat Completions | $0.15 / $0.50 |
| #4 秦鉴 | `qwen3.8-flash` | Anthropic Messages | $0.15 / $0.47 |
| #5 乔孟龙 | `minimax-m3` | Anthropic Messages | $0.30 / $1.20 |
| #6 朱泰宇 | `claude-haiku-5-5` | Anthropic Messages | $0.10 / $0.50（≤100K 上下文） |

价格为 2026-11-06 参考值，**以服务商账单为准**。OpenCode Go 有每模型独立额度和 5 小时／周／月滚动限制。其官方文档说明 Go 主要设计用于编程代理流量；把它用于非编程桌游智能体可能不属于服务商支持的典型用途，务必先确认该使用场景被允许。不保证请求能通过，也不会规避其限制。

### 网页接入

运行 `bash game/scripts/run.sh`，打开服务端输出的一次性私密启动链接。点击规则书右边的钥匙，选服务、输入自己的 API Key，再入席。OpenCode Go 每局把低价模型随机分给五位 AI。DeepSeek 使用 `deepseek-flash`，智谱使用 `glm-4.7-flash`。网页输入的 Key 存在本地 Java 进程里，重启服务后需要重填。对局中更换的配置从下一局生效。

### 可选：使用仓库根目录 `.env`

从仓库根目录执行一次：

```bash
cd /d/Avalon/avalon-multi-agent
bash scripts/setup_env.sh
```

编辑仓库根目录的 `.env`，填写 `OPENCODE_GO_API_KEY=你的新密钥`，并保留 `AVALON_PROVIDER=opencode_go`。然后启动网页游戏：

```bash
bash game/scripts/run.sh
```

Git Bash 和 PowerShell 启动器都会自动读取同一份仓库根目录 `.env`。真实 `.env` 已被 Git 忽略，只有 `.env.example` 会提交。不要把密钥放进源码、README、GitHub 或聊天；此前在聊天中粘贴过的密钥应先轮换。

可以通过 `AVALON_SEAT_2_MODEL` ... `AVALON_SEAT_6_MODEL` 逐个覆盖模型 ID，例如：

```bash
export AVALON_SEAT_5_MODEL=minimax-m3
export AVALON_AI_MAX_CALLS_PER_AGENT=60  # 每局单个 AI 最多远程请求数；之后离线回退
export AVALON_AI_TIMEOUT_SECONDS=15      # 每次远程请求超时，5～45 秒
```

注意：若覆盖为 GPT、Gemini 等其他 API 协议模型，当前路由不支持，必须先增加相应协议适配。默认五种模型的协议映射已测试。

本项目采用**两条独立端点**：
- OpenAI 兼容：`https://opencode.ai/inference/go/openai/v1/chat/completions`
- Anthropic 兼容：`https://opencode.ai/inference/go/anthropic/v1/messages`

可通过 `OPENCODE_GO_CHAT_ENDPOINT` / `OPENCODE_GO_MESSAGES_ENDPOINT` 修改为本地测试端点。对 Go 请求使用真实的 `User-Agent: avalon-singleplayer/1.0` 与每个 Agent 专属且稳定的 `x-opencode-session`，并不冒充 OpenCode 编程客户端。

**测试**（不消耗真实额度）：

```bash
bash scripts/test.sh
python3 scripts/opencode_go_mock_test.py
```

这可以证明五个模型 ID、两个协议、会话头、请求格式与结果处理均正常，但**不代表已用真实 OpenCode Go 密钥成功连通或允许用于桌游**。无密钥/服务商拒绝/限流/超时/响应格式错误时，仍会回退离线规则 Bot，保证规则引擎继续运行。当前 AI 耗时可能阻塞部分游戏状态读取，且尚未按服务器端真实计费报表做预算限制；本次只提供每 Agent 的请求次数硬上限。

---

## R4：五位虚构室友人格及桌游卡牌（新增）

五个 Agent 的**席位人格**已经与每局随机分配的 Avalon **秘密身份**分离：`config/roommates.json` 是唯一可编辑配置，`RoommateProfiles.java` 负责读取与校验。包含五位游戏化人物的推理风格、语速、口头习惯、信任偏好、争论方式、合理弱点，以及每个人分别抽到梅林、派西维尔、忠臣、莫甘娜、刺客时的打法。

这五套人格**并非对现实中同名室友的性格、逻辑能力或习惯的事实判断**。请在征得他们意见后自行修改。详情见 `docs/五位室友_虚构人格与身份策略总册.md`。

离线 Bot 的组队、投票、任务卡概率参数已经因人而异；连接 GLM 时也会把各自人格与身份策略单独传入，每名 AI 只持有自身合法情报。**真实模型的真人感依然需要在线调用和盲评；Mock API 与离线例句不能替代这项验收。**

视觉保留了上传包的全部白/黑月亮、金/黑圣杯、星章与完整卡牌，不重画；这轮让投票和任务操作区直接展示实体卡面并增加克制动效。浏览器实际截图保存在 `evidence/R3_*.png`，细节见 `docs/ui/R4_实体桌游卡牌与视觉资源验收.md`。

## 1. 安装与运行

需要 Java Development Kit（**JDK 17 或以上**）。不需要 Maven、Node.js、Python 服务、数据库或其他第三方 Java JAR。建议 Windows 11 + Temurin JDK 17；本项目测试机使用 JDK 21，并以 `javac --release 17` 编译以保证语言和字节码兼容。

**Windows PowerShell：**

```powershell
cd <解压后的文件夹>\avalon_singleplayer_java17
java -version
javac -version
.\scripts\run.ps1
```

或者在 WSL2 / Linux / Git Bash：

```bash
cd /path/to/avalon_singleplayer_java17
bash scripts/run.sh
```

运行后在浏览器打开服务端输出的**一次性私密启动链接**。启动完成后地址会恢复为 `http://127.0.0.1:8765/`。窗口只在本机回环地址监听，不公开到局域网。端口参数可选：`bash scripts/run.sh 8766` 或 `.\scripts\run.ps1 8766`。终止服务使用 `Ctrl+C`。

**不需要启动旧工程的** `server.py`。如果端口已经被占用，请关闭之前的 Java 服务进程，或指定另一个端口。

## 2. 如何玩

1. 点击“开始新的议会”。
2. 从六张背面牌里任意点一张；系统随机分配六角色，其余五张自动发给 AI。
3. 阅读你的身份卡及合法私人情报，点击“开始议事”。取消了黑夜主持唤醒，不再需要闭眼/睁眼 GIF。
4. 讨论按真实桌游进行（详见 `docs/GAMEPLAY.md`）：队长先公布名单（真人当队长也一样）；从队长下家开始顺时针每人发言一次，队长最后说，轮到你时界面会停下等你发言或选择不说；在自己发言后被别人点名质疑的人，各有一次回应机会（每次提名最多三人）；最后队长复核并给出理由，然后公投。可以单击“连续发言”自动播放 AI，轮到你时自动暂停。发言最多 70 字。
5. 使用白月亮/黑月亮选择赞成/反对，**可改选，点击确认后才真正投出**。赞成至少 4 票通过，否则换队长；连续五次否决算邪恶获胜。
6. 通过队伍执行匿名任务，好人只能交成功圣杯；邪恶可以选择失败圣杯。六人局任何一张失败卡都会导致任务失败。
7. 正义完成三次任务则进入刺杀；刺客刺中梅林时邪恶翻盘，否则正义胜利。结算显示全部身份。
8. 游戏期间可以通过右上角皇家典籍中的“重新开局”操作清空旧对局，再抽取新身份；为减少冗余，顶栏不单独显示重开按钮。

### 六位游戏角色

| 身份 | 阵营 | 开局私密信息 |
|---|---|---|
| 梅林 | 正义 | 看见两名坏人，但不区分刺客与莫甘娜 |
| 派西维尔 | 正义 | 看见梅林与莫甘娜两位候选，不知道哪位是真的 |
| 忠臣 ×2 | 正义 | 无额外私密信息 |
| 莫甘娜 | 邪恶 | 知道刺客是谁，负责假扮梅林 |
| 刺客 | 邪恶 | 知道莫甘娜是谁，正义三胜后可刺杀梅林 |

## 3. AI 模式

默认：**离线规则 Bot**。五个 AI 各自持有角色、合法情报、公共讨论历史、任务证据及独立的本地状态；不需要联网。请注意：规则 Bot 的台词和行动并不等于高水平的大模型推理，它是保证完整可玩与测试的兜底方案。

可选：使用 GLM 为五名独立 AI 生成圆桌发言及**结构化行动建议**（提名、投票、邪恶阵营任务卡、刺杀）。所有模型输出都经过 Java 的合法性校验；异常时回退本地规则策略。

**推荐：统一使用仓库根目录 `.env`，不必每次 export**

从仓库根目录执行一次：

```bash
cd /d/Avalon/avalon-multi-agent
bash scripts/setup_env.sh
```

编辑仓库根目录的 `.env`：使用 OpenCode Go 时填写 `OPENCODE_GO_API_KEY=你的新密钥` 并保留 `AVALON_PROVIDER=opencode_go`；使用 GLM 时填写 `GLM_API_KEY=你的密钥` 并将 `AVALON_PROVIDER=glm`。然后启动网页游戏：

```bash
bash game/scripts/run.sh
```

Git Bash 和 PowerShell 启动器都会自动读取同一份仓库根目录 `.env`。真实 `.env` 已被 Git 忽略，只有 `.env.example` 会提交。

可选：`GLM_ENDPOINT` 自定义兼容的聊天补全端点。默认是 `https://open.bigmodel.cn/api/paas/v4/chat/completions`。**公开发言按座次串行**，每次更新公开历史再调用下一名 AI；投票、匿名任务卡仍可并行，因为它们不能听到别人的秘密选择。模型调用默认约 8–9 秒超时。`AVALON_CONTEXT_CHARS` 控制公开历史输入的保守字符预算（默认 48000），不是精确 Token 计数：预算内优先传完整历史，超过才采用确定性公开事实摘录和最近完整事件；真实模型上线前还应监控 API usage 和输出预留。模型可以输出 `{"team":[1,2]}`、`{"approve":true}`、`{"fail":false}`、`{"target":4}` 等结构化建议；Java 会严格校验人数、角色权限、目标与类型，非法/超时/错误 JSON 都回退规则 Bot。每个 AI 的请求只包含本 AI 的合法私密观测与公共记录，**不把整张身份表发给模型**。

不要把真实 API Key 写到源码、文档、截图或 Git 仓库。课程项目演示可完全离线运行。

## 4. 项目结构

```text
src/avalon/
  Game.java         游戏规则和服务端状态机
  BotAgent.java     五 AI 行为、私密观察、角色策略、GLM 可选发言/行动、回退
  RoommateProfiles.java  从配置读取五位虚构人格以及每个随机身份的打法
  PersonaTests.java  5 x 6 身份策略、差异化参数与隐私断言
  PublicMemory.java 完整公开历史与超预算确定性摘录
  InteractionTests.java 顺时针轮流发言、回应环节、不可插话/跳过、公开投票与历史测试
  Json.java         JDK 原生无依赖 JSON 解析与序列化
  Server.java       本地回环 HTTP 服务、输入校验、安全响应头
  EngineTests.java  离线整局及边界测试
  BotTests.java     AI 视野和 JSON/回退测试
  LLMDecisionTests.java 结构化 AI 行动模型测试
config/
  roommates.json  可编辑人格总表，不需要重新编译就可改变语气和参数
web/
  index.html        基础布局和语义控件
  styles.css        暗金视觉系统、16:9 背景 contain 与响应式布局
  app.js            抽牌、对话、公投、圣杯、结算交互
  assets/           锁定大厅、牌面、月亮、圣杯和星星素材
scripts/
  build.sh, run.sh, run.ps1, test.sh, http_smoke.py, browser_smoke.py, mock_llm_test.py
/docs/              三角色规划、架构与阶段审查
/evidence/          真实测试日志与截图（仅作证据）
```

## 5. 测试

```bash
bash scripts/test.sh
```

该命令编译 Java 17 目标并运行 1,000 局完整自动对局、Bot 内存与 JSON 测试、新增的逐人辩论/记忆回归测试及关键素材存在性检查。另可执行 `python scripts/sequential_llm_qa.py`，通过**本地假 GLM** 检验后继请求是否真正收到前人的发言和真人插话；不需要真实模型密钥。

如已运行本机服务且尚未使用私密启动链接，还可执行：

```bash
AVALON_PRIVATE_URL='粘贴服务端输出的一次性链接' python3 scripts/http_smoke.py
```

22 项 HTTP 检查涵盖静态资产、错误方法、异常 Content-Type、负载上限、跨源提交阻断、能力令牌和抽牌前信息隔离等。

`mock_llm_test.py` 会在本机开启一个临时假模型 HTTP 服务，测试合法结构化行动被采纳、非法结构化行动被拒绝和规则回退（需要 Python）。

`browser_smoke.py` 在测试机使用 Chromium + Playwright；由于该测试机的 Chromium 管理策略阻断对 localhost 的直接浏览，它使用 Python 受控 HTTP 转发把浏览器 JavaScript 请求送至**实际 Java 服务端**。因此浏览器截图/交互已验证，但与用户本机通过 localhost 直接运行仍有差异。这个测试脚本还依赖 Python Playwright 与 Chromium，**运行游戏本身完全不需要它们**。

## 6. HTTP API

- 两个 API 都要求浏览器私密启动流程提供的进程级 `X-Avalon-Capability`；服务重启后旧值失效。
- `GET /api/state`：只返回真人可以看的状态。未抽牌不会出现真人身份；结算时才会出现全体角色。
- `POST /api/action`：`application/x-www-form-urlencoded`，`action=START|RESTART|DRAW|CONTINUE|SAY|PASS|PROPOSE|OPEN_VOTE|VOTE|MISSION|ASSASSINATE|NEXT_SPEAKER`（具体权限和阶段由 Java 校验）。
- `DRAW` 的额外字段 `slot=0..5`；`SAY` 为 `text=`；`PROPOSE` 为 `team=1,2`；`VOTE` 为 `approve=true|false`；`MISSION` 为 `fail=true|false`；`ASSASSINATE` 为 `target=2..6`。
- 所有行动均验证所处阶段与权限，错误响应返回 `ok=false` 并保留服务端状态。

详见 `docs/架构与保密边界.md`。

## 7. 已知限制与下一轮优化

- 现在已有丰富且可编辑的虚构游戏人格、证据笔记和浅层怀疑分数，但还没有完整的贝叶斯身份推理、可验证的承诺矛盾检测或跨局记忆。离线台词的真人感有限，GLM 真实在线表现尚未实测。
- 真实 GLM 在线效果未实测；当前验证了离线回退、错误端点降级及本地模拟 GLM 合法/非法结构化行动。
- 不是实时可自由行动的 3D 引擎；背景是固定的电影感图片，角色发言先以座位微光/文字提示，尚未把低帧率 GIF 硬贴到大厅中。
- UI 重点满足完整对局和辨识，特效、音效/序幕不作为现阶段硬依赖。
- 当前内存状态随 Java 进程关闭而清空，没有存档系统或联网多人大厅。
- 目前基图含旧游戏/第三方风格的参考元素；若公开发布或商用，应检查相应素材授权。
- 本轮完成了代码/本地浏览器测试和安全测试，但尚未做五小时真实持续开发、用户 Windows JDK17 环境实测或长期稳定性测试。

## 8. 原始素材与设计来源

来自用户提供的 v1.9 极简包及最终锁定的大厅图片。保留原有白/黑月亮、黄金/黑圣杯、结果星星及角色卡。未引入新的角色、摄像机、黑夜人物闭眼图或额外场景。

## R5：用户指定的 5,000 局压测与电影化 UI 精修

执行 `bash scripts/stress_5000.sh`：它运行两套不同的全局模拟。

- **基准测试** 5,000 局：固定规范人类策略、随机角色和随机 AI，检查每个状态跳转、非法操作拒绝、私人身份隔离、终局角色披露。
- **随机策略测试** 5,000 局：真人轮到自己时随机发言或不说、随机组队、赞成或反对、作为邪恶阵营可交失败卡、作为刺客选择目标；检查每局最终可结算、合法的任务轮次和提名次数、胜负及身份披露。此测试使用固定人类随机种子，游戏发牌由安全随机数决定。

完整证据在 `evidence/R5_5000_engine_test.log`、`evidence/R5_random_5000_stress.log`；`docs/reviews/R5_交付审查与已知限制.md` 有明确边界。

**UI R5 改动：** 五位玩家姓名始终显示；当前 AI 的等待态显示三点气泡，发言完成有短暂标识；轻量局部烛光明暗变化；将真人插话和点名追问折叠收起；保留一帧静态主大厅，防止人物或桌面被动画重绘；新提名时清除旧队员选择，输入草稿不会因刷新界面丢失；修复视觉辅助文本意外露出。保留用户最后确认的黑金身份牌与原月亮/圣杯卡牌。

**屏幕实测：** `evidence/R5_visual_qa/` 包括真实 Chromium 的思考气泡、身份牌、五个姓名、规则、阅读及多种屏幕尺寸。调用 `scripts/ui_quality_qa.py` 需要已安装 Python Playwright 与 Chromium，且 Java 服务器已运行。检查时对 `NEXT_SPEAKER` 人为引入约 800 ms 网络等待，仅用来捕捉真实 UI 等待态，**不会改动正式游戏里的 AI 延迟**。

## R6 电影化 HUD 精修（2026-11-06）

本轮在 R5 上做 UI 减法：去掉重复计数框、姓名胶囊；身份牌在左下展示黑金正面，防窥眼只在悬停/键盘焦点/触屏点按后出现；缩减讨论操作、保留阅读入口；月亮与圣杯卡牌去重说明并保证投票确认可见；终局 6 张角色牌完整展示。运行、角色规则及模型配置保持不变。

本轮真实 Chromium 的截图在 `evidence/R6_final/`，身份牌悬停/遮蔽对比在 `evidence/R6_refinement/`，具体测试与已知限制见 `docs/reviews/R6_UI减法精修_审查与剩余问题.md`。


## R7：50,000 局报告逐项修复与场景化 UI（2026-11-06）

- **先提名再发言**：AI 队长讨论前公开初步队伍，全员围绕真队伍质疑；真人队长可点其他座位，也可在近景双手边点“＋我”。
- **修复等待时序**：NEXT_SPEAKER/REPLY 的头顶气泡只在真实请求中出现，结果回来后恢复下一位提示。
- **队伍和投票**：队长王冠/提名成员微光，队伍改选后必须重新确认；白月/黑月投票逐席贴在名牌旁，中央不再重复六枚月亮。圣杯先选卡，再确认献上。
- **Bot 博弈**：修复递增式错误怀疑、本人队伍否决、刺杀关键词偏置；利用公开投票与任务证据，梅林避免“知道答案式”反对票；双坏同队考虑隐蔽，但规则允许双黑杯。
- **可用性**：恢复队长及本轮人数、全名、刺杀二次确认、终局公共复盘；手机端改纵向连续排布，不再遗留大块纯黑空区。
- **模型健壮性**：带 JSON fenced 回答解析，按超时才启用兜底，专用 AI 请求池；公共记忆关键事实不接受普通玩家发言伪装。

**测试**：`bash scripts/stress_50000.sh` 在最终代码上分四批完成 50,000 局；`java -cp bin avalon.R7MetricsAudit 5000`、`java -cp bin avalon.R7RegressionTests`、`python scripts/mock_llm_test.py` 与两套 Chromium 界面测试通过。详细取舍、分母、边界见 `docs/reviews/R7_五万局审查_缺陷修复_UI验收_独立报告.md`。

**截图**：打开 `evidence/R7_逐阶段截图索引.html` 查看 16 张全对局截图和 9 张专项交互截图；`evidence/R7_十六阶段真实浏览器截图总览.jpg` 可以快速总览。截图由 Chromium 实际执行前端 JS，经本地受控中继向真实 Java 服务端请求获得。游戏不依赖中继。

**R7 暂未交付**：真实 GLM 多轮真人感实测、持续五小时稳定性、皇家典籍完整 3D 翻页，以及本机 Windows/WSL 视觉验收。

### R10：用户上传的书籍、身份背面、圣杯、月亮素材接入

本包已将对话中上传的五张原始附件裁切并接入可运行的网页。映射、局限性及浏览器截图见 [`README_R10_用户附件真实接入.md`](README_R10_用户附件真实接入.md) 与 `evidence/R10/`。原素材及派生图位于 `web/assets/user-art/`。
