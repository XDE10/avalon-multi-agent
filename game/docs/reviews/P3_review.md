# P3｜固定大厅、抽牌与即时私人情报

## 规划者 P
- 使用用户最新唯一背景（五人+第一人称双手）；取消所有黑夜/主持人口令；六张背面牌→抽牌→私人身份情报→议事。
- 角色卡、背景、座位编号来自可复用原资产，不生成其他角色/相机。

## 执行者 E
- 建立 `web/index.html`、`web/styles.css`、`web/app.js`，默认 16:9 contain，深棕/暗金视觉，右侧操作区与精简阅读面板。
- Java `/api/state` + `/api/action` 驱动；六张牌面点击后服务端分配身份，弹窗只显示真人合法情报；直接进入 DISCUSSION。
- 每一张图片都是本地 URL，最终大厅 SHA256 `cfa63ac32393505da6b54b4b9169100761418c4cf593f6d795861a75ae0ff968`。
- 证据：`P3_lobby.png`、`P3_private_intel.png`、`P4_browser_smoke_final.log`、`P4_mobile_discussion.png`。

## 审查者 R
- [PASS] 实际 Chromium 页面与源码基图相符：月亮、五名人物和自身手套仍在；桌子未拉伸或重画。
- [PASS] 点击开始，出现六张牌；抽牌后显示角色卡与合法情报；没有黑夜主持步骤。
- [PASS] 390px 移动视口页面无横向滚动溢出；摄影底图仍保持比例。
- [PASS] 对话文本用 `textContent` 创建，防止把用户输入变成 HTML。
- [SKIP] Chromium 由环境管理策略阻止直接访问 localhost；UI 验证通过受控 HTTP 转发执行真实 Java API。Windows 用户实际浏览器连接仍待验证。

**P3 结论：UI 功能与视觉基图 PASS；用户本机直接浏览器验收待做。**
