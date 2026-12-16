# AI Mod Localizer · 项目交接总览（新对话继续开发请先读这份）

> 生成时间：2026-12-17。下面每个数字/结论都来自仓库内实际文件与命令结果；细节以文中链接的文档为准。
> 仓库：https://github.com/Ajaxssss/ai-mod-localizer （私有，分支 `master`；最新提交 `991f2b9`）

---

## 1. 项目是什么

**AI Mod Localizer** —— Minecraft 26.4 的 Fabric 客户端模组：用用户自己的 AI（OpenAI 兼容接口，默认示例 DeepSeek）把模组里的英文文本翻译成简体中文（`zh_cn`），自动生成并启用资源包，在游戏内 GUI 里管理。

- 版本：`1.0.0`（MIT，Copyright (c) 2026 AI Mod Localizer Team）
- 基线：MC **26.4**（未混淆）/ Fabric Loader **0.20.1** / Fabric API **0.169.4+26.4** / Loom **1.19.7** / Gradle **9.8.2** / Java **25**
- 正式支持平台：Windows（DPAPI 凭据）/ MC 26.4；其他 26.x 仅「编译级兼容，未实机」；1.21.x 不支持
- 入口：`/aiml`（客户端命令）+ ModMenu 配置按钮（可选依赖）

核心原则（不可违反）：
- 只读 Mod 文件，**绝不修改原始 Mod**；
- 只写 `config/ai_mod_localizer/translations/<ns>/zh_cn.ai.json`（机器译文），**人工 `zh_cn.json` 永不改/删且最高优先**；
- 不把 API Key 写进日志/配置/仓库（Windows 走 DPAPI 存储 `credentials.dat`）；
- 扫描/哈希/网络/落盘都在后台线程，渲染线程只做 UI；
- 默认自动化模式「每次询问」，未同意不自动花钱。

---

## 2. 当前状态（截至 2026-12-17）

| 项 | 值 |
|---|---|
| 仓库 | https://github.com/Ajaxssss/ai-mod-localizer（private，master） |
| 最新提交 | `991f2b9`（本地与远端一致，工作区干净） |
| 测试 | `./gradlew clean build` → **243 tests：242 passed + 1 skipped（DeepSeekE2ETest 无 key）0 failed** |
| 正式产物 | `build/libs/ai-mod-localizer-1.0.0.jar`，325,399 B，sha256 `a4eba5978fca11cf3be880a243c4109ced836b093f9bed651e47e59d8eaf3382` |
| 低版本档案 | `-Pmc=26.3 / 26.2 / 26.1.2 / 26.1 build` 都通过（编译级，未实机） |
| 开发客户端冒烟 | `AIML_GUI_SMOKE=1 ./gradlew runClient` → EXIT=0、SMOKE COMPLETE、多张截图 |
| 凭证/隐私 | 无 key/credentials.dat 入库；`.gitignore` 覆盖 `run/`、`build-*/`、`*.dat`、`*.bak` 等 |
| 1.0.0 正式打 tag | **未打**（按甲方 P4：等真实整合包 8 条实测通过后再打；目前仍是 1.0.0 候选） |

已完成的问题修复（都在 1.0.0 候选内，提交在 `1f0db91` 之后）：
- `0d814cd`：①返回管理页列表不可见（`repositionElements` 4 参误用 `(w,h,x,y)`）②每 Mod 重载资源包 → 整队列完成只重载一次 ③翻译串行过慢 → 批次并发（默认并发 3，可调 1–8）+ `TranslationCache` 线程安全
- `991f2b9`：「翻译卡住」根因修复 —— JDK `HttpRequest.timeout` 只覆盖到响应头，body 慢不会超时 → 用整体超时覆盖响应体读取 + 超时对半拆批重试（不重复发大 batch）+ 任务页「正在等待模型响应：已等待 Ns」+ 请求级 INFO 日志 + 取消立即中止底层交换

---

## 3. 构建 / 运行命令（Git Bash）

```bash
export JAVA_HOME="C:/Users/Alfh/AppData/Roaming/.minecraft/runtime/java-runtime-epsilon"  # JDK 25，游戏自带 runtime
./gradlew clean build test --console=plain        # 全量：期望 242 passed + 1 skipped
./gradlew test --rerun-tasks --console=plain      # 独立重跑
./gradlew -Pmc=26.3 build                          # 低版本档案（输出 build-26.3/libs/，不动 26.4 的 build/libs）
AIML_GUI_SMOKE=1 ./gradlew runClient               # 26.4 开发客户端冒烟（自动切屏截图写入日志）
AIML_DEEPSEEK_API_KEY=... ./gradlew test --tests "*DeepSeekE2ETest*"  # 真实 API e2e（默认 skipped，key 只从环境变量读）
```

其他：
- 版本档案：`gradle/mc/<profile>.properties`（默认 26.4；`-Pmc=` 或 `gradle.properties` 的 `mc=` 切换）。`loom_version` 必须在 `gradle.properties`。
- 详细开发手册：`docs/developing.md`（环境、命令、版本档案、兼容层规则、模块地图、数据文件、发布流程）。

---

## 4. 目录结构（源码地图）

```
src/main/java/com/aimodlocalizer/
  AiModLocalizer.java             main entrypoint
  scanner/                        Phase1 扫描：ScanEngine/LanguageExtractor/TranslationCoverage + model
  ai/                             Phase3 AI：AIConfig、TranslationManager、OpenAICompatibleProvider、
                                  TranslationValidator、TranslationCache、Throttler、PromptRules、
                                  CredentialStore/BlobCipher/DpapiBlobCipher/FileCredentialStore
  gui/                            纯 Java 逻辑：GuiState、IgnoreStore、AiSettingsStore/Form、
                                  ModStateStore、ModDiffs、EffectiveTranslations、IncrementalPlanner、
                                  ModFilters、ScanAnalysis、TranslationCoordinator、
                                  AutomationMode/Orchestrator、AiTranslationStore
  pack/                           Phase2 资源包：TranslationInputLoader、ResourcePackGenerator、
                                  PackFormatRegistry/Spec、PackMetadataWriter
src/client/java/com/aimodlocalizer/client/
  AiModLocalizerClient.java       后台 aiml-scan-worker 扫描 + CLIENT_STARTED 发布
  pack/ResourcePackPublisher.java 启用/重载/看门狗/RERUN 补发
  gui/AimlGuiClient.java          client entrypoint、/aiml 命令、后台分析缓存、自动化应用、冒烟支架
  gui/*Screen.java, ModListEntry  界面：ModManagementScreen / TranslationTaskScreen / AISettingsScreen /
                                  ModDetailScreen / NewModPromptScreen / IgnoreChoiceScreen /
                                  IgnoredModsScreen / AimlModMenuEntry（ModMenu 可选入口）
src/versions/<26.4|26.3|26.2|26.1.2|26.1>/java/.../client/version/
                                  AimlScreen / GuiCompat / GuiAccess / VersionSelectionEntry / VersionObjectEntry
src/test/java/                    32 个测试文件，243 tests
gradle/mc/*.properties            5 份版本配置档案
docs/                             见第 7 节
```

**跨版本兼容层规则**：公共 `src/client` 代码不得直接调 `mc.gui.*`、`Screenshot.grab`、`widget.extractRenderState(...)` 或覆写版本相关签名，一律通过 `src/versions/<profile>/java` 的 `AimlScreen` / `GuiCompat` / `GuiAccess` / `VersionSelectionEntry`。加新界面/条目时也照此走。

---

## 5. 数据流与运行期数据文件

```
启动: AiModLocalizerClient → aiml-scan-worker 后台 ModScanner.scan()
  → aiml-gui-worker 计算 ScanAnalysis（diff / 有效翻译 / 待译计数）
  → AutomationOrchestrator 评估（ASK/AUTO_TRANSLATE/NOTIFY_ONLY）→ 主线程 applyScanOutcome
  → 按模式弹询问屏 / 自动入队 / 通知横幅
翻译: TranslationCoordinator 顺序队列（aiml-translation-queue）
  → TranslationManager（单请求内按 batchSize 分批，默认并发 3）→ OpenAICompatibleProvider（整体超时）
  → 每批成功 → sink.merge → zh_cn.ai.json (+ .meta.json 记录 key→英文 sourceHash)
  → 队列结束/取消 → ResourcePackPublisher.publishAndActivate() 一次（生成 AI_Mod_Localizer 资源包并启用重载）
  → ModRunListener 全部成功后 → ModStateStore.markDone 推进基线
```

运行期文件（都在 `<gameDir>/config/ai_mod_localizer/`）：
- `ai_config.json`：非敏感 AI 配置 + `automationMode` + `concurrency`（**不含 API Key**）
- `ignored_mods.json`：永久忽略名单（临时/本次跳过只在内存 `sessionSkipped`）
- `mod_state.json`：已处理基线档案（version / 各 ns contentHash+keyHashes / 时间）
- `credentials.dat`：Windows DPAPI 密文凭据（`AIMLCRED1\n` + SHA-256 + 密文，坏文件隔离 `.corrupt.bak`）
- `translations/<ns>/zh_cn.json`（人工，最高优先，模组从不改）、`zh_cn.ai.json`（机译）、`zh_cn.ai.meta.json`（sidecar）
- `<gameDir>/resourcepacks/AI_Mod_Localizer/`：自动生成的资源包

关键语义速查：
- **四类 diff**：无基线→NEW；有基线且有增/改/删/ns 变化→UPDATED；有基线、内容无变化但版本变了→VERSION_ONLY（轻提示不重译）；否则 UP_TO_DATE。
- **增量翻译**：`IncrementalPlanner` 只收 pending ∪ modified，且排除人工/jar 已译保护键；`EffectiveTranslations` 有效已译 = jar zh_cn ∪ human ∪ generated。
- **删键清理**：`AiTranslationStore.retainKeys(ns, 全局有效键并集)`；人工失效键只提示不删；`ResourcePackGenerator` 为「声明即权威」（已声明 ns 的旧包 generated 键不保留，未声明 ns 保留旧包），并有 keepPrevious 防坏输入清空。
- **中断恢复**：每批成功即落盘 `zh_cn.ai.json`；pending = en 键 − 有效已译；重启只补剩余。
- **忽略**：暂时跳过/暂不处理=内存、重启再问；永久忽略落盘；重新检查不解除忽略。
- **自动化**：ASK（默认）/AUTO_TRANSLATE（无 Key/队列忙降级通知）/NOTIFY_ONLY。

---

## 6. 各 Phase 历史（一眼看完）

| Phase | 内容 | 关键决策/结论 |
|---|---|---|
| 0 | 环境检测与项目搭建（Loom/Gradle/Java 25） | 本机 PATH Java 21 不可用，构建必须设 `JAVA_HOME` 到游戏自带 JDK 25；Gradle Wrapper 用腾讯云镜像 + 官方 SHA-256 |
| 1 | `scanner`：Fabric Mod 语言文件扫描与覆盖率 | 只读 jar，不改 Mod；覆盖率口径：zh 有值且非空白且 ≠ 英文 |
| 2 | `pack`：资源包生成/发布/启用/重载 | 版本化 `pack.mcmeta`（26.4/26.3/26.2/26.1.x）；原子替换+回滚；早期「旧包旧键保留」在 Phase 5 被改为「声明即权威」以支持删键清理 |
| 3 | `ai`：OpenAI 兼容 provider、分批/重试/超时/取消/限流、验证器、缓存 | 真实 DeepSeek 验收通过（`DeepSeekE2ETest`）；占位符顺序校验是真实模型必须项的教训（P2-1 返工）；`deepseek-chat` 曾路由 deepseek-flash |
| 4 | GUI 三界面 + 详情 + 询问弹窗（26.4 新渲染管线） | `GuiGraphicsExtractor`/`extractRenderState`、`ContainerObjectSelectionList` 等；/aiml + ModMenu 双入口 |
| 5 | 自动化与增量翻译：状态档案/四类 diff/有效口径/增量规划/DPAPI 凭据/三模式/每批落盘/忽略管理 | 甲方拍板 P1–P8（暂不处理下次再问、仅版本变化轻提示、人工 zh_cn.json 永不改、重新检查不解除忽略、默认每次询问、**P7=本机 DPAPI 持久化凭据**、中断恢复只补剩余） |
| 6 | 兼容与发布：1.0.0 发布物（MIT LICENSE、README 重写、文档全套、CHANGELOG）、MC 版本配置档案 + 跨版本编译兼容层、429/规模测试、1.0.0 验收表 | 甲方拍板：P1 仅 26.4 正式支持（其余 26.x 编译级标「未验证」）；P2 单仓库+版本配置档案；P3 本地发布包+MIT；P4 真实整合包实测后才标 1.0.0；P8 Windows 正式支持 |
| 实测修复 | `0d814cd` / `991f2b9`（见第 2 节） | 真实整合包试玩发现的 4 个问题：返回列表不可见、每 Mod 重载一次包、翻译慢、翻译卡住 |

详细过程都在 `WORK_NOTES.md`（很全，建议新增记录时继续按 `## 日期 - Phase` 追加）。

---

## 7. 文档索引

| 文件 | 内容 |
|---|---|
| `README.md` | 玩家向：是什么/安装/首次使用 5 步/自动化/隐私/排障/构建 |
| `docs/developing.md` | 开发者手册：环境、命令、版本档案、兼容层规则、模块地图、数据文件、发布流程 |
| `docs/version-compatibility.md` | 版本兼容列表（26.4 正式；26.1–26.3 编译级未实测；1.21.x 不支持；依赖要求） |
| `docs/version-compatibility-research.md` | 兼容性调研实证（javap 对比、逐版 API 差异、档案方案） |
| `docs/known-issues.md` | 已知问题与限制（未实测项、meta sidecar 退化、重新检查语义等） |
| `docs/release-acceptance-1.0.0.md` | 1.0.0 验收表（自动验证表 + 甲方 8 条实测清单 + 测试素材建议 + sha256） |
| `docs/acceptance-guide-1.0.0.md` | 给甲方的白话实测指引（准备/8 条怎么走/素材/排障/回填） |
| `docs/phase5-requirements.md`、`phase6-requirements.md` | 需求翻译文档（M/N/L + 拍板点） |
| `docs/environment-report.md`、`docs/version-matrix.md`、`docs/acceptance-report.md` | 历史文档（Phase 0–2 产物；acceptance-report 已标历史） |
| `CHANGELOG.md` | 1.0.0 变更摘要 |
| `WORK_NOTES.md` | 全 Phase 开发日志（含决策/问题/遗留） |
| `docs/evidence/phase*/` | 各阶段证据（测试计数、日志、截图、构建记录） |

---

## 8. 未完成 / 待甲方实测 / 下一步建议

**待甲方实测（1.0.0 验收，`docs/release-acceptance-1.0.0.md` §2）：**
- 8 条：启动不崩/自动发现；AI 设置与连接测试（含 Windows 重启 Key 自动读回）；开始汉化并生效；改 1 条英文只重译 1 条；仅版本变化不重译；人工译文保护+删键清理；三模式+忽略管理（含 AUTO 模式实际跑一次）；中断恢复/失败保留。
- 可选项 (0)：临时移走 modmenu jar 的无 Mod Menu 启动实测。
- 实测用真机 + 真 Key（用户目前用 `qwen3.8-flash` via maas；大 batch 慢，建议 Batch Size 10–20）。
- 通过后：`git tag -a v1.0.0` + 组装 `release/ai-mod-localizer-1.0.0/`（jar + LICENSE + README + 文档 + `SHA256SUMS.txt`）—— 目前尚未做（未打 tag、未组装发布包）。

**已知遗留（`docs/known-issues.md`）：**
- 26.1–26.3 仅编译级未实机；mac/Linux 凭据仅内存；仅 zh_cn；无 ModMenu 与 AUTO 执行态未实机实测；
- 「重新检查」= 全量后台重扫 + 编排评估，不是单 Mod 局部扫描；
- `zh_cn.ai.meta.json` 删除/损坏 → 退化保守重译一次 modified 键；
- 占位 Provider 类未实现（只开放 OpenAI 兼容）；
- ResourcePackPublisher 30s 看门狗分支无真实复现；
- 未做后台定期巡检、未查上游新版本、无游戏内编辑单条译文。

**后续可做（原需求里划到「以后做」的）：**
- 1.21.x 支持（需另起旧混淆/remap 分支 + Java 21 + 旧 GUI 管线，独立工程）；
- 多目标语言（ja/zh_tw 等）；游戏内编辑译文并锁定为人工；联网查 Mod 新版本；mac/Linux 凭据持久化；定期巡检；Mac/Linux 验收；发布到 Modrinth/CurseForge（需甲方账号/contact 等）；
- 若要真机验收通过：回填验收表 → tag v1.0.0 → 组装 release/ 发布包 + SHA256SUMS。

---

## 9. 新开对话怎么接着干（可直接复制的开场）

> 项目：AI Mod Localizer，路径 `D:/WorkBuddyTemp/WorkTop/ai-mod-localizer/`，GitHub `Ajaxssss/ai-mod-localizer`（private/master，最新 commit `991f2b9`）。
> 先读 `docs/HANDOFF.md`（本文件）、`docs/developing.md`、`WORK_NOTES.md` 末尾、`docs/known-issues.md`、`docs/release-acceptance-1.0.0.md`。
> 基线：`./gradlew clean build` 应 243 tests（242 passed + 1 skipped），`JAVA_HOME` 用 `C:/Users/Alfh/AppData/Roaming/.minecraft/runtime/java-runtime-epsilon`。
> 下一步我想做：<在这里写，例如「甲方完成 8 条实测，回填验收表 → 打 tag v1.0.0 并组装发布包」或「实现 X」>。

**继续开发注意事项（踩过的坑）**：
- 任何改动先读 `docs/developing.md` §4 兼容层规则，公共 GUI 代码走版本兼容层；改完重跑 26.4 `clean build`（至少 242 passed + 1 skipped），再验 `-Pmc=26.3 build`。
- 真实整合包状态：`D:\MC\.minecraft\versions\Fabulously Optimized\mods\ai-mod-localizer-1.0.0.jar` 是用户测试装的那份（sha256 与 build/libs 对齐时即最新）；对用户游戏目录的改动要经用户同意。
- 不要提交 `run/`、`credentials.dat`、`*.bak`、API Key；`.gitignore` 已覆盖。
- 文档同步：改行为要更新 `README.md` / `docs/known-issues.md` / `docs/version-compatibility.md` / `CHANGELOG.md` 和 `WORK_NOTES.md`（追加）。
- `gh` 已装在 `C:\Users\Alfh\bin\gh.exe` 并登录 `Ajaxssss`；git remote `origin` 已配置，可直接 `git push`。
