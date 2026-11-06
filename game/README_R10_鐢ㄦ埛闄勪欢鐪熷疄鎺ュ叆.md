# R10 · 用户附件原图已接入实际游戏

本版本以 R9 Java17 游戏为基础，**没有重新生成大厅或人物**；仅将用户在对话中上传的五张图真正接入 `web/`。原始文件保存在 `web/assets/user-art/originals/`，所有切图在 `web/assets/user-art/`，索引见 `asset-manifest.json`。

## 资源映射

| 用户提供的素材 | 本工程实际使用的资源 | 使用场景 |
|---|---|---|
| 黑金生命树身份牌背面截图 | `identity-back-tree.png` | 六张背面抽牌、身份遮蔽，`CARD_BACK` |
| 两张金/黑圣杯截图 | `grail-success.png`、`grail-fail.png` | 任务提交、任务结果，`QUEST_CARD_*` / `GRAIL_*` |
| 五枚白/黑月亮投票图 | `moon-approve.png`、`moon-reject.png` | 公开投票揭晓、投票历史、个人票型，`MOON_*` |
| 组队示例 HUD 图 | `team-plus.png` | 真人队长“我加入队伍”按钮上的金色加号；不使用不匹配的参考头像 |
| 皇家典籍全幅素材板 | `royal-cover.png`、`royal-open-intro.png`、`royal-open-rules.png`、`royal-open-roles.png`、`royal-open-quests.png` | 右上规则入口、四组可翻阅的插画内页 |

## 修改代码

- `web/app.js`：身份背面、圣杯、月亮的文件引用；`renderRules()` 使用真实插画页，并保留准确可复制的文字版规则。
- `web/index.html`：右上书籍使用用户附件裁图，加载新样式；左下身份牌初始背面更新。
- `web/user-art.css`：专属比例、裁图视觉、简洁翻页和窄屏约束；不破坏 `heritage.css` 等现有工程样式。
- `scripts/import_user_assets.py`：从工程内保存的五张原图重建切片。只做裁切和蒙版，不进行生成式重绘。
- `scripts/r10_capture.py`：使用真实 Chromium 和正在运行的 Java API 验证资源确实出现在游戏界面，截图在 `evidence/R10/`。

## 启动

```bash
cd avalon_singleplayer_java17
bash scripts/run.sh
```

打开 `http://127.0.0.1:8765/`。若需看老身份背面/圣杯等的 A/B，访问 `http://127.0.0.1:8765/?cards=original`。

## 关于源素材的真实限制

- 你发来的圣杯、月亮、背面是**局部截图**，不是高清透明母版。圣杯切片原分辨率约 71×122，月亮约 40×39，放大不可能补回真实纹理。原始像素保存在工程里，**没有冒充高清修复**。
- 规则书素材板是整张排版插画而非可编辑书页；目前使用其实际封面和四张开页裁图，加上一套准确的文字版规则。切换页是前端过渡，不宣称已经恢复旧版完整 3D 翻书演出。
- 组队样例截图的人物头像与当前真实五个座位人物不一致，不直接把这些脸作为 AI 身份；只抽取真实的金色加号控件。这避免换脸／身份错配。

## 回归与浏览器截图

- `bash scripts/test.sh`：1,000 局规则模拟和现有 Agent/人格/静态检查通过；没有重新执行 50,000 局。
- Chromium 测试：身份背面、规则页翻页、真实月亮、真实圣杯、讨论与任务 UI、390px 窄屏，均有对应 `evidence/R10/` 截图。访问资源的 Java HTTP 返回 200。浏览器测试采用本机 API 转发而非替代 Java 逻辑。
- 设计状态：**R10 用户素材接入审阅版**，不等于所有 UI 和美术细节已经最终验收。
