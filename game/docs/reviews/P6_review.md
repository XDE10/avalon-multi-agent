# P6｜自动化、API 与响应式安全回归

## 规划者 P
- 硬门槛：1,000 局快速模拟、6 个真人身份覆盖、核心非法操作不改变状态、HTTP 安全与完整 UI 路径无阻塞。

## 执行者 E
- `scripts/test.sh` 通过：1,000 局完整模拟、73,995 项断言，最长 49 步，六种真人身份均有样本；包含 5 次否决专项测试、对局中重开清除信息测试。
- `scripts/http_smoke.py` 通过：21 项检查，含静态页面、月亮/圣杯图片、目录遍历阻断、405/415/413、跨域 POST 阻断、抽牌前身份隐藏。
- `scripts/browser_smoke.py` 通过：真实 Chromium 执行 HTML/CSS/JS、与真实 Java API 交互、包含 390px 移动截屏与水平溢出检查。
- `node --check web/app.js` 通过。
- 证据：`P6_1000_games.log`、`P6_after_restart.log`、`P6_http_smoke_final.log`、`P4_browser_smoke_final.log`、`P4_mobile_discussion.png`。

## P2-B 之后复审附记
- [PASS] 结构化 AI 行动引入后重新跑 1,000 局离线回归，记录在 `evidence/P2B_final_1000_games.log`，仍全部终局。
- [PASS] `scripts/mock_llm_test.py` 用本地 HTTP 假 GLM 验证四类合法动作与非法值域/字段类型回退。
- [SKIP] P2-B 实时模型并发延迟/成本和用户真实凭证仍未线上测试。

## 审查者 R
- [PASS] 1000 局均到达终局，没有无限等待或未知状态。
- [PASS] 主要非法行为、任务约束、真人角色视野以及六人投票/组队规则有测试覆盖。
- [PASS] HTTP 安全检查 21 项通过；绑定 127.0.0.1，限制跨站 POST 和请求大小；静态路径不可遍历。
- [PASS] 浏览器 UI 至少一条完整对局路径通过；桌面与移动尺寸均生成截图。
- [SKIP] 用户 Windows + JDK17 运行时真实测试；测试机为 JDK21 用 Java17 目标字节码。
- [SKIP] 实际 GLM API 的时延、费用和行为；未取得外部模型访问授权。
- [SKIP] 真实五小时压力测试/长期内存增长测量；当前是快速自动化模拟。
- [SKIP] 由于 Chromium 管理策略，未执行直接 localhost 的 Chromium 网页加载；HTTP/API 已由 urllib 单独测试。

**P6 结论：离线快速规则/API/UI 回归 PASS；线上模型、真实 JDK17、五小时压力与本机端到端仍待验收。**
