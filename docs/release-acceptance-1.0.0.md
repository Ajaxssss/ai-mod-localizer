# AI Mod Localizer 1.0.0 验收报告（骨架）

- 版本：**1.0.0**（MIT；Copyright (c) 2026 AI Mod Localizer Team）
- 正式支持：**Minecraft 26.4**（Fabric Loader ≥ 0.20.1、Fabric API、Java ≥ 25，客户端 Mod；Mod Menu 可选）
- 产物：`ai-mod-localizer-1.0.0.jar`（sha256 见第 4 节）；编译级兼容档案产物另见 `docs/version-compatibility.md`（未实测，非正式支持）
- 状态：**自动验证已完成；甲方真实整合包 8 条实测待执行**（见第 2 节表格「待甲方」列）

## 1. 已自动验证部分（2026-12-16）
| 项 | 结果 | 证据 |
|---|---|---|
| `./gradlew clean build test`（默认 26.4） | BUILD SUCCESSFUL；**229 tests：228 passed + 1 skipped（DeepSeekE2ETest 无 key），0 failed** | `docs/evidence/phase6/test-counts.txt`、`test-results/` |
| `AIML_GUI_SMOKE=1 ./gradlew runClient`（26.4，干净 run 状态） | EXIT=0、无崩溃、`SMOKE COMPLETE`；后台 `aiml-gui-worker` 分析；默认 ASK：`pending prompt delivered at TitleScreen (mods=5)` 自动弹出询问屏（无内置 minecraft）；`seeded 47` 且当次列表显示「无更新」（N6）；7 张截图 | `docs/evidence/phase6/runclient-smoke.log`、`screenshots/2026-12-16_01.48.*.png` |
| 产物完整性 | `build/libs/` 仅 `ai-mod-localizer-1.0.0.jar`；`fabric.mod.json`：version=1.0.0、license=MIT、depends `>=0.20.1 / ~26.4 / >=25 / fabric-api *`；无测试类/无 modmenu 库类/无数据文件 | 第 4 节 |
| 低版本档案编译 | 26.3 / 26.2 / 26.1.2 / 26.1 均 `BUILD SUCCESSFUL`（仅编译级，未实机运行） | `docs/version-compatibility.md`、`version-compatibility-research.md` |
| 凭据 DPAPI | `DpapiBlobCipherTest`(3) 在本机 Windows 真实调用 crypt32 DPAPI 通过；`FileCredentialStoreTest`(8) 覆盖往返/重启读回/篡改隔离/落盘失败兜底 | 单元测试 |
| 429 限流恢复 | `TranslationManagerTest.recoversFrom429RateLimitRetryAndKeepsCompletedTranslations`：首次 429 → 重试 200 成功，已写入历史机译与两键译文均保留 | 单元测试 |
| 大规模性能 | `LargeScalePerformanceTest`：150 Mod × 2 namespace × 90 键 = 13500 键分析/规划在宽松秒级阈值内完成（本机实测远低于阈值） | 单元测试 |
| 自动化/增量/清理/续译场景 | 覆盖见 `docs/evidence/phase5/README.md` 第 3 节与 `ScanAnalysisTest`/`AutomationOrchestratorTest`/`TranslationCoordinatorTest`/`EffectiveTranslationsTest`/`IncrementalPlannerTest`/`AiTranslationStoreTest` | 单元测试 |

## 2. 甲方真实整合包 8 条实测清单
> 由甲方在真实整合包 + 真实 API Key 下勾选；本仓库开发客户端无法替代以下实测。

| # | 验收项 | 操作步骤 | 期望结果 | 结果（甲方填写） |
|---|---|---|---|---|
| (0)（可选） | 无 Mod Menu 启动 | 临时把 `mods/` 下的 Mod Menu jar 移走，启动 MC 26.4 整合包；测完放回 | 正常进入标题界面、无崩溃、日志无 `NoClassDefFoundError`；`/aiml` 仍可打开 GUI（**可跳过，打了勾就更好**） | ☐ 通过 ☐ 跳过 ☐ 不通过：____ |
| 1 | 启动不崩、自动发现 | 放入 `mods/`，启动 MC 26.4 整合包，停留在标题界面 | 正常进入标题；后台扫描完成后按当前模式弹询问屏/通知（默认「每次询问」）；不出现 minecraft/java 等内置候选 | ☐ 通过 ☐ 不通过：____ |
| 2 | AI 设置与连接测试 | `/aiml` → AI 设置：填 Base URL / Model ID / API Key → 测试连接 → 保存设置 | 连接成功提示；非法数值红字不保存；保存后配置落盘；Windows 重启后 Key 自动读回（无需重输） | ☐ 通过 ☐ 不通过：____ |
| 3 | 开始汉化并生效 | 询问屏/列表点「开始汉化」；翻译任务页观察进度；完成后看游戏内文本 | 进度/计数正常；`translations/<ns>/zh_cn.ai.json` 写入；资源包自动生成启用；游戏内对应文本变中文 | ☐ 通过 ☐ 不通过：____ |
| 4 | 增量：改 1 条英文只重译 1 条 | 使用一个更新过英文的 Mod（或本地改动测试）再启动/重扫 | 仅变化键进入翻译；未变键不重复请求；列表显示 `+a ~m -r` | ☐ 通过 ☐ 不通过：____ |
| 5 | 仅版本变化不重译 | 只改 Mod 版本号、语言文件不变 | 列表轻提示「仅版本更新（语言无变化）」，不弹屏/不调 AI | ☐ 通过 ☐ 不通过：____ |
| 6 | 人工译文保护 + 删键清理 | 自备 `translations/<ns>/zh_cn.json` 人工译文；更新 Mod 英文/删除某英文键 | 人工 `zh_cn.json` 不被改/删；英文变更后提示「可能过时」；删除键的失效机译从 `zh_cn.ai.json` 清理、人工失效只提示不删；同 namespace 其它 Mod 机译不被误删 | ☐ 通过 ☐ 不通过：____ |
| 7 | 自动化三模式 + 忽略管理（**含切到「自动翻译」模式实际跑一次**） | 设置页切换三种模式并重启验证持久化；**切到「自动翻译」保存后，用待译/有更新 Mod 实际触发一次（不点开始汉化）**；行内忽略（暂时跳过/永久忽略/取消忽略）、忽略名单页、重新检查 | 每次询问/自动翻译/仅通知行为符合文档；自动翻译模式在有 Key 时自动入队并完成、无 Key/队列忙降级通知（该实际执行态未自动实测）；本次跳过重启会再问、永久忽略重启仍忽略；重新检查不解除忽略；取消忽略后恢复处理 | ☐ 通过 ☐ 不通过：____ |
| 8 | 中断恢复 / 失败保留 | 翻译一批后强制关闭游戏/取消/断开网络再启动 | 已成功写出的机译保留；重启只补没翻完的键；API 失败/超时仅影响当批并重试，不丢已完成译文 | ☐ 通过 ☐ 不通过：____ |

### 2.1 测试素材建议（最小操作 + 判读方法）

> 全部只在**测试环境/整合包副本**操作，先备份 `mods/` 下测试用 Mod 与 `config/ai_mod_localizer/`；不要改正式 Mod 本体（本模组自身也从不改原始 Mod 文件）。

| 场景 | 最小操作 | 判读方法 |
|---|---|---|
| **改 1 条英文**（第 4 条） | 复制一个测试 Mod jar（或自制最小 Fabric Mod）到 `mods/`，只改其 `assets/<ns>/lang/en_us.json` 中**某一键的英文**（其余键不动），可选改 `fabric.mod.json` 的 version，重打包后替换；游戏内点「重新扫描」或重启 | 列表该 Mod 显示「有更新 +0 新增 ~1 修改 -0 删除」；翻译任务页待译数=1、只请求 1 条；`config/ai_mod_localizer/translations/<ns>/zh_cn.ai.json` 仅该键变化、其它键原值保留；若该键在人工 `zh_cn.json` 有效 → 不入队，详情页提示「英文已更新但人工译文保留（可能已过时）」 |
| **只改版本号**（第 5 条） | 只把测试 Mod 的 `fabric.mod.json` 里 `version` 改大（并同步改名/重打包），**不动任何语言文件** | 列表显示「仅版本更新（语言无变化）」轻提示，不弹询问屏、翻译任务页无新任务、无 AI 请求；`mod_state.json` 该 Mod `version` 已更新、`lastTranslatedAt` 不变 |
| **中途强杀 / 重启续译**（第 8 条） | 选一个条目较多、能跨多个批次的 Mod（任务页可见「批次 x / y」「已完成 n / N」），翻译跑过若干批后直接关窗口或任务管理器结束 Minecraft 进程；重新启动，重扫并再次开始汉化（或 AUTO 模式） | 强杀后 `zh_cn.ai.json` 已含**已完成批次**的键（每批落盘，不必等全 Mod 完成）；重启后该 Mod 仍为候选（未 markDone），再次开始后任务页「已完成/总数」从剩余开始，请求只涉及剩余键（对照 `zh_cn.ai.meta.json`：已成功且对应当前英文的键不会重复请求）；最终 `zh_cn.ai.json` 合并完整、旧键不丢 |
| **人工译文保护 / 删键清理**（第 6 条） | 在 `config/ai_mod_localizer/translations/<ns>/zh_cn.json` 手写 `{"some.key": "人工译文"}`；另把一个英文键从测试 Mod 的 `en_us.json` 删掉并重打包 | 人工 `zh_cn.json` 内容全程不被改/删；有人工译文的键不进 AI 请求；英文改动后仅提示可能过时；被删英文键对应的 `zh_cn.ai.json` 旧机译被清掉；若人工 `zh_cn.json` 里也有该键则文件保留、仅提示失效；同 namespace 其它 Mod 键不受影响 |
| 通用判读 | 看 `logs/latest.log` 关键字：`[AI Mod Localizer] automation |`（候选/通知/自动触发）、`scan analysis |`（后台分析）、`pack publish |` / `pack reload |`（资源包发布/重载）；看 `config/ai_mod_localizer/mod_state.json`（version/lastTranslatedAt/keyHashes）与 `translations/<ns>/`（`zh_cn.json` 人工 / `zh_cn.ai.json` 机译 / `zh_cn.ai.meta.json` 英文哈希 sidecar） | 结果如实填上表「通过/不通过」；如不通过请记录日志片段与文件对比结果 |

## 3. 待确认 / 说明
- **无 Mod Menu 的整合包启动**与 **AUTO「自动翻译」模式实际执行态** 未实机实测（仅设计与逻辑级验证；对应可选项 (0) 与第 7 条，见 `docs/known-issues.md`）。
- 26.1–26.3 档案仅编译级验证，**未实测**；不列入正式支持。
- macOS / Linux 凭据不持久化（每次启动重输 Key），未做正式验收。
- 若整合包 Fabric API 版本与本模组声明不一致，请记录实际版本（`fabric-api: *` 只要求模块存在）。
- 真实 API Key 只由甲方本地持有，不得写入本仓库/报告/日志。

## 4. 产物校验
| 项 | 值 |
|---|---|
| 正式产物 | `build/libs/ai-mod-localizer-1.0.0.jar` |
| SHA-256 | `1ef9cdd985b51334164ae0c2ef363f4390a0391a0b73473619cf46641bf4c280` |
| 大小 | 313372 bytes（含 `META-INF/LICENSE`，按 MIT 合规；以最终 `./gradlew clean build` 产物为准） |
| fabric.mod.json | `"version": "1.0.0"`, `"license": "MIT"`, depends `fabricloader >=0.20.1 / minecraft ~26.4 / java >=25 / fabric-api *` |
| 许可文件 | jar 内 `META-INF/LICENSE`（MIT 全文，`unzip -l` 可见）；发布包根目录同时附 `LICENSE` |
| 编译级档案 | 26.3: `build-26.3/libs/ai-mod-localizer-1.0.0-mc26.3.jar`；26.2: `...-mc26.2.jar`；26.1.2: `...-mc26.1.2.jar`；26.1: `...-mc26.1.jar`（均未实测） |
