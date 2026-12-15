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
| 1 | 启动不崩、自动发现 | 放入 `mods/`，启动 MC 26.4 整合包，停留在标题界面 | 正常进入标题；后台扫描完成后按当前模式弹询问屏/通知（默认「每次询问」）；不出现 minecraft/java 等内置候选 | ☐ 通过 ☐ 不通过：____ |
| 2 | AI 设置与连接测试 | `/aiml` → AI 设置：填 Base URL / Model ID / API Key → 测试连接 → 保存设置 | 连接成功提示；非法数值红字不保存；保存后配置落盘；Windows 重启后 Key 自动读回（无需重输） | ☐ 通过 ☐ 不通过：____ |
| 3 | 开始汉化并生效 | 询问屏/列表点「开始汉化」；翻译任务页观察进度；完成后看游戏内文本 | 进度/计数正常；`translations/<ns>/zh_cn.ai.json` 写入；资源包自动生成启用；游戏内对应文本变中文 | ☐ 通过 ☐ 不通过：____ |
| 4 | 增量：改 1 条英文只重译 1 条 | 使用一个更新过英文的 Mod（或本地改动测试）再启动/重扫 | 仅变化键进入翻译；未变键不重复请求；列表显示 `+a ~m -r` | ☐ 通过 ☐ 不通过：____ |
| 5 | 仅版本变化不重译 | 只改 Mod 版本号、语言文件不变 | 列表轻提示「仅版本更新（语言无变化）」，不弹屏/不调 AI | ☐ 通过 ☐ 不通过：____ |
| 6 | 人工译文保护 + 删键清理 | 自备 `translations/<ns>/zh_cn.json` 人工译文；更新 Mod 英文/删除某英文键 | 人工 `zh_cn.json` 不被改/删；英文变更后提示「可能过时」；删除键的失效机译从 `zh_cn.ai.json` 清理、人工失效只提示不删；同 namespace 其它 Mod 机译不被误删 | ☐ 通过 ☐ 不通过：____ |
| 7 | 自动化三模式 + 忽略管理 | 设置页切换三种模式并重启验证持久化；行内忽略（暂时跳过/永久忽略/取消忽略）、忽略名单页、重新检查 | 每次询问/自动翻译/仅通知行为符合文档；本次跳过重启会再问、永久忽略重启仍忽略；重新检查不解除忽略；取消忽略后恢复处理 | ☐ 通过 ☐ 不通过：____ |
| 8 | 中断恢复 / 失败保留 | 翻译一批后强制关闭游戏/取消/断开网络再启动 | 已成功写出的机译保留；重启只补没翻完的键；API 失败/超时仅影响当批并重试，不丢已完成译文 | ☐ 通过 ☐ 不通过：____ |

## 3. 待确认 / 说明
- 26.1–26.3 档案仅编译级验证，**未实测**；不列入正式支持。
- macOS / Linux 凭据不持久化（每次启动重输 Key），未做正式验收。
- 若整合包 Fabric API 版本与本模组声明不一致，请记录实际版本（`fabric-api: *` 只要求模块存在）。
- 真实 API Key 只由甲方本地持有，不得写入本仓库/报告/日志。

## 4. 产物校验
| 项 | 值 |
|---|---|
| 正式产物 | `build/libs/ai-mod-localizer-1.0.0.jar` |
| SHA-256 | `4789b72d675e09ec9ee9792e09c35af8895926c5301eb1aeddf0503b259afe56` |
| 大小 | 313079 bytes（以最终构建为准） |
| fabric.mod.json | `"version": "1.0.0"`, `"license": "MIT"`, depends `fabricloader >=0.20.1 / minecraft ~26.4 / java >=25 / fabric-api *` |
| 编译级档案 | 26.3: `build-26.3/libs/ai-mod-localizer-1.0.0-mc26.3.jar`；26.2: `...-mc26.2.jar`；26.1.2: `...-mc26.1.2.jar`；26.1: `...-mc26.1.jar`（均未实测） |
