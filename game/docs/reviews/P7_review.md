# P7｜交付包与课程演示验收

## 规划者 P
- 提供可复制命令、源代码、模型可选配置、完整规则说明、三角色审查记录、课程展示脚本、风险与已知限制。

## 执行者 E
- `README.md`、`docs/架构与保密边界.md`、`docs/课程展示与验收脚本.md`、`docs/已知限制与延期验收.md` 已完成。
- Bash 与 PowerShell 启动脚本可用；`test.sh` 在测试机完成 Java 编译、引擎测试、Bot 测试、静态素材检查。
- 通过单独目录生成新 Java 工程，不覆盖用户上传的旧项目 ZIP 或锁定的大厅基图。
- 打包目录及 SHA256 将在最终包创建后记录在项目根目录 `PACKAGE_SHA256.txt` 的外部交付清单。

## 审查者 R
- [PASS] 源码、网页、资产、测试、阶段审查与运行说明齐全。
- [PASS] 模型 API 密钥只作为运行时环境变量，无硬编码真实凭证。
- [PASS] 核心游戏不依赖 Python 或 Node.js；Python / Playwright 仅是开发测试工具。
- [SKIP] 暂未由用户在自己 Windows/WSL 中解压运行与验证。
- [SKIP] 未运行五小时真实持续工作/压力测试；不得向用户声称此项通过。
- [SKIP] 真实 GLM 上线效果与复杂博弈表现未测试；代码已经支持可选的结构化动作生成。

## P2-B 结构化决策增强后增量验收
- [PASS] 更新 README、架构、P2/P6 审查与变更单，保留完整源码和离线可玩能力。
- [PASS] 本地模拟 GLM 4 类结构化行动被接受/错误输入被回退，不依赖真实密钥。

## 打包审查发现及返工
- [FAIL → FIXED] 首次 ZIP 清洁解压后执行 `bash scripts/test.sh` 报 `scripts/build.sh: Permission denied`，原因是解压工具未恢复 Bash 执行权限；修复：`test.sh` 和 `run.sh` 均显式通过 `bash "$ROOT/scripts/build.sh"` 执行构建器，而非依赖文件 x 权限。
- [PASS] 修复后原工程重新执行 `bash scripts/test.sh` 成功。接下来必须在最终 ZIP **重新解压后**再次验证，不能复用第一次失败的结果。

**P7 结论：可交付的离线 Java 单人版 MVP，代码包制作通过；用户环境与更深的 LLM/长稳验收未完成，项目整体最终验收仍然是有条件状态。**

### 最终发布流程要求
- 每次修改 Java 行动逻辑后，必须更新 `docs/三角色阶段审查总览.md`，再执行 `bash scripts/test.sh` 与 `python scripts/mock_llm_test.py`；UI/API 变化还需执行真实 API + 浏览器受控转发测试。
- 最终 ZIP 必须通过独立目录清洁解压、Java17 字节码编译及 1000 局自动模拟，并记录 SHA256。未完成的真实模型、用户电脑与五小时长期验收不可冒充为 PASS。
