# Phase 6b / 6d 证据索引（1.0.0 发布候选，26.4 默认档案）

> 本目录记录 26.4 正式支持版本的自动验证与 GUI 冒烟证据；26.1–26.3 仅编译级验证（见 `docs/version-compatibility.md`），甲方真实整合包 8 条实测见 `docs/release-acceptance-1.0.0.md`。

## 1. 构建 / 测试记录
| 项 | 命令 | 结果 | 日志/文件 |
|---|---|---|---|
| 默认 26.4 clean build + test | `./gradlew clean build --console=plain` | **BUILD SUCCESSFUL**；`tests=229, passed=228, skipped=1（DeepSeekE2ETest 无 key 自动禁用）, failures=0, errors=0` | `build-26.4.log`、`test-counts.txt`、`test-results/` |
| 26.3 编译级档案 | `./gradlew -Pmc=26.3 build --console=plain` | **BUILD SUCCESSFUL**（仅编译级，未实机运行） | `build-26.3.log`、`build-26.3/libs/ai-mod-localizer-1.0.0-mc26.3.jar` |
| 其他低版本档案（Phase 6b 时构建） | `-Pmc=26.2 / 26.1.2 / 26.1 build` | 均 BUILD SUCCESSFUL（编译级，未实机运行） | 见 `docs/version-compatibility-research.md` |
| 26.4 产物 | `build/libs/ai-mod-localizer-1.0.0.jar` | 313372 bytes；sha256 `1ef9cdd985b51334164ae0c2ef363f4390a0391a0b73473619cf46641bf4c280`；`build/libs/` 仅此一个 jar | `unzip -l` 可见 `META-INF/LICENSE`；无测试类/modmenu 库类/`.dat/.bak/.tmp` |
| fabric.mod.json（jar 内） | `unzip -p ... fabric.mod.json` | `"version": "1.0.0"`、`"license": "MIT"`、depends `fabricloader >=0.20.1 / minecraft ~26.4 / java >=25 / fabric-api *` | — |

## 2. GUI 冒烟（26.4，`AIML_GUI_SMOKE=1 ./gradlew runClient`）
冒烟前清理干净运行态：删除 `run/config/ai_mod_localizer/mod_state.json` 与 `credentials.dat`（保留 `run/config/ai_mod_localizer/translations/` 夹具）；结果 **EXIT=0、无崩溃、`SMOKE COMPLETE`**，日志见 `runclient-smoke.log`。关键日志：
- `[aiml-gui-worker] scan analysis | thread=aiml-gui-worker mods=55 (background, off render thread)`（后台预计算，渲染线程零哈希/零读盘）
- `automation | 发现 5 个新 Mod 待处理（未自动弹窗；进入标题界面或输入 /aiml 打开 Mod 管理处理）`、`seeded 47 already-translated new mod(s) as done`、`mode=ASK new=52 ... candidates=5 auto=false notify=true`（内置 minecraft/java 不计入候选）
- `automation | pending prompt delivered at TitleScreen (mods=5)`（默认「每次询问」进入标题界面后自动补弹询问屏，R1）
- `[smoke] SMOKE COMPLETE - stopping client`

### 截图用途（`screenshots/`，共 7 张）
| 文件 | 冒烟序号 | 内容 / 验证点 |
|---|---|---|
| `2026-12-16_01.48.10.png` | screenshot 0 | 干净启动后**标题界面自动弹出的 NewModPromptScreen**（R1 验收）：列出 5 个待处理 Fabric Mod（Fabric Convention Tags v2 / Data Attachment / Mod Protocol / Registry Sync / Mod Menu），**无 minecraft 等内置 Mod** |
| `2026-12-16_01.48.12.png` | screenshot 1 | `/aiml` 打开的 Mod 管理页：顶栏四按钮（忽略名单/翻译任务/AI 设置/重新扫描）、有效覆盖率与真实「更新」列；首启播种的 47 个已全译 Mod 当次显示「**更新: 无更新**」（N6 修复，v1.0.0） |
| `2026-12-16_01.48.13.png` | screenshot 2 | 翻译任务页：空闲态（当前无翻译任务）与暂停/继续/取消/返回按钮 |
| `2026-12-16_01.48.14.png` | screenshot 3 | AI 设置页：Provider 单一下拉「OpenAI 兼容」、Base URL/API Key/Model/Temperature/Batch/Timeout/Retry 对齐、滚轮滚动区域与滚动条、底栏按钮与提示行不重叠（含 Windows DPAPI 持久化提示；无 Key 时不显示「已加密保存」） |
| `2026-12-16_01.48.15.png` | screenshot 4 | Mod 详情页（fabric-convention-tags-v2）：更新结论、有效覆盖率、待译键样例；左对齐标题 + 右侧「重新检查 / 忽略 / 返回」不重叠；长行末尾省略号 |
| `2026-12-16_01.48.16.png` | screenshot 5 | NewModPromptScreen（由冒烟强制以真实 diff 打开）：diff 驱动文案与三按钮（开始汉化 / 暂不处理 / 永久忽略） |
| `2026-12-16_01.48.17.png` | screenshot 6 | 返回后的 Mod 管理页（页面切换往返正常、无残留消息） |

> 说明：冒烟在 Phase 6b 完成跨版本兼容层重构与 N6 修复后执行；Phase 6d 仅追加构建/文档小项（jar 内 `META-INF/LICENSE`、清残留空 if、provider 读取注释），不改功能逻辑，其后 `./gradlew clean build` 已再次全绿（见 `build-26.4.log`）。

## 3. 未覆盖 / 未实测（详见 `docs/known-issues.md` 与 `docs/release-acceptance-1.0.0.md`）
- 甲方真实整合包 8 条实测（含可选项 (0) 无 Mod Menu 启动、第 7 条自动翻译模式实际跑一次）待执行；
- 26.1–26.3 仅编译级验证，未实机运行；
- 测试素材准备最小操作与判读方法见 `docs/release-acceptance-1.0.0.md` §2.1。
