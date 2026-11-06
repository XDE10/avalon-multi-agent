# P0｜事实核查与计划冻结（三角色逐项记录）

## 规划者 P
- [PASS] 明确旧工程 `avalon-v1.9.0-batch2c-minimal.zip` 是 Python+HTML+JS，不是 Java。
- [PASS] 单人版核心选择 Java 17；浏览器是本地静态界面；默认 127.0.0.1。
- [PASS] 需求为真人+五 AI、同一固定视角、抽牌直接获得合法身份情报、无黑夜主持、复用原有月亮/圣杯/星星/身份卡。
- [PASS] 定义 P0–P7、每阶段输入/输出、拒绝条件、保密边界、回滚与风险。

## 执行者 E
- [PASS] 原始 ZIP SHA256：`da0a4ee28020574ae55081fbf63070149e50ed968b80fb919ba7ded9ca16b647`。
- [PASS] 最新基图与 `web/assets/hall_final.png` 一致，SHA256：`cfa63ac32393505da6b54b4b9169100761418c4cf593f6d795861a75ae0ff968`；分辨率 1672×941。
- [PASS] 已复制旧版工程到单独目录 `avalon_singleplayer_work/avalon-v1.9.0/`，不修改原用户上传包。
- [PASS] 本机 OpenJDK 21，使用 `javac --release 17` 强制生成 Java 17 兼容字节码；未在 Java 17 专用运行时运行，需用户机器复核。
- [PASS] 现有新 Java 骨架包含 Game/BotAgent/Json/Server，UI 尚缺；资产目录已经复用月亮与圣杯等资源。

## 审查者 R
- [PASS] 计划文件真实存在、至少 200 行，覆盖规则、AI、安全、UI、测试、交付。
- [PASS] 列出 18 项高风险及验证策略，超出要求至少 10 项。
- [PASS] 明确三个职责是同一助手顺序履行，而不是独立 Pro 子代理。
- [PASS] 五小时定时验收与持续开发严格区分；不可伪报工时。
- [PASS] 明确禁用六机位联机、黑夜主持流程。
- [SKIP] 视觉设计是否符合最终用户审美，需实际网页预览及用户确认。

**P0 结论：PASS（进入 P1），保留视觉人工验收事项。**
