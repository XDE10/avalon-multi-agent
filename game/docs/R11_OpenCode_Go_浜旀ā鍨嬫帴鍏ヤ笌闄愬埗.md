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

### WSL / Git Bash：安全输入密钥（不会写入工程或命令历史）

```bash
export AVALON_PROVIDER=opencode_go
read -r -s -p 'OpenCode Go API Key: ' OPENCODE_GO_API_KEY; echo
export OPENCODE_GO_API_KEY
bash scripts/run.sh
```

API Key 只由 Java 进程读取环境变量。**不要写进 `.java`、`.json`、截图、README、Git 或导出的 ZIP。** 如密钥曾经在聊天中明文发送，建议在控制台轮换旧密钥再使用新密钥。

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

