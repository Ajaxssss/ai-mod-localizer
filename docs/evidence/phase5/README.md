# Phase 5 — Automation and Incremental Translation 验收记录（含 5d 返工）

环境：MC 26.4 未混淆 + Fabric Loader 0.20.1 + Loom 1.19.7 + Java 25。基线：Phase 4d `30724f6`（149 测试）→ Phase 5 初版 `7ee3158`（209 测试）→ Phase 5d 返工（225 测试）。

## 1. 最终验证（5d 返工后）
- `./gradlew build`：BUILD SUCCESSFUL。
- `./gradlew test`：**tests=225, passed=224, skipped=1（DeepSeekE2ETest 无 key 自动禁用）, failures=0, errors=0**（`test-counts.txt` / `test-results/`）。`DpapiBlobCipherTest`(3) 在本机 Windows 真实调用 DPAPI 通过。
- `./gradlew runClient`（`AIML_GUI_SMOKE=1`，**干净 run 状态**：删除 `run/config/ai_mod_localizer/mod_state.json` 与 `credentials.dat`，保留 `translations/` 夹具）：EXIT=0、无崩溃、`SMOKE COMPLETE`。`runclient-smoke.log` + 7 张截图 `screenshots/2026-12-16_01.02.42~49.png`：
  - `01:02:37 [aiml-gui-worker] scan analysis | thread=aiml-gui-worker mods=55` —— Y4：扫描分析（读翻译输入/SHA-256/diff/有效翻译/待译计数）在后台 worker 线程计算；
  - `01:02:37 automation | 发现 5 个新 Mod 待处理（未自动弹窗；进入标题界面或输入 /aiml 打开 Mod 管理处理）` / `seeded 47 already-translated new mod(s) as done` / `mode=ASK new=52 ... candidates=5`——内置 minecraft/java 不计入候选（Y1；clean 初版曾为 6 个含 minecraft）；
  - 进标题且加载覆盖层消失后：`01:02:42 automation | pending prompt delivered at TitleScreen (mods=5)` → **自动弹出 NewModPromptScreen**（`01.02.42.png`：列出 Fabric Convention Tags v2 / Fabric Data Attachment / Fabric Mod Protocol / Fabric Registry Sync / Mod Menu，无 minecraft），**R1 验收通过**；
  - 其余截图：`01.02.44` Mod 管理（忽略名单/翻译任务/AI 设置/重新扫描 + 有效覆盖率 + 真实更新列）、`01.02.45` 任务页、`01.02.46` AI 设置（单一下拉 + 9 行可滚 + DPAPI 提示）、`01.02.47` Mod 详情（重新检查/忽略/返回、更新结论、待译样例）、`01.02.48` 询问屏（diff 驱动）、`01.02.49` 返回 Mod 管理。

## 2. 模块与实现落点
| 需求 | 实现 |
|---|---|
| P7 凭据持久化 | `ai/BlobCipher` + `ai/DpapiBlobCipher`（JDK 25 FFM：crypt32 `CryptProtectData/CryptUnprotectData` + kernel32 `LocalFree`；DATA_BLOB 布局 `JAVA_INT+padding(4)+ADDRESS`，VarHandle 带 `(seg,0L,v)`；固定熵；UI_FORBIDDEN；非 Windows/非 x64/符号缺失 `tryCreate()==null`）；`ai/FileCredentialStore`（`credentials.dat`=`AIMLCRED1\n`+SHA-256(密文)+DPAPI 密文；内存权威、原子写、篡改/解密失败隔离 `.corrupt.bak`、落盘失败内存兜底、`clear` 空删除）；`CredentialStore` 默认 `isPersistent/lastError/preload`；`AimlGuiClient` 后台 preload；`AISettingsScreen` 按 `isPersistent()` 与是否有 key 切换文案 |
| M2 状态档案 | `gui/ModStateStore`（`mod_state.json` schema 1；版本/时间/每 ns 内容哈希+键哈希；坏文件 `.corrupt.bak`、坏条目跳过、原子写；`markDone/bumpVersionOnly`，旧时间戳快照写入被忽略（Y5）；已删除死代码 `touchChecked`） |
| M3 更新检测 | `gui/ModDiffs`（NEW/UPDATED/VERSION_ONLY/UP_TO_DATE；added/modified/removed + namespaces 增删；`isDeletionOnly`、`modifiedKeysByNamespace`、`brief`） |
| 有效翻译口径 | `gui/EffectiveTranslations`（human zh_cn.json > jar zh_cn > 机译 zh_cn.ai.json；有效覆盖率、pending、staleAi/staleHuman/outdatedHuman；**5d**：`globalEnKeys(scan)` 全局并集判定 stale，避免共享 namespace 误报/误删（Y2）） |
| 增量规划 + Y1/Y3 | `gui/IncrementalPlanner`：只收 pending∪modified（force 收全部非保护键；人工/jar 保护键永不 AI）；**5d**：跳过内置 Mod（`metadataType=builtin` 或 id 为 minecraft/java/fabricloader）与受保护命名空间（minecraft/java/fabricloader）；modified 键依据机译 sidecar `zh_cn.ai.meta.json` 的英文 sourceHash 判断：已对应当前英文则不再重复请求（Y3） |
| 机译落盘/删键清理/元数据 | `gui/AiTranslationStore`：`mergeAndWrite(ns, tr, keySourceHashes)` 写 `zh_cn.ai.json` 并同步 `zh_cn.ai.meta.json`（扁平 key→英文 sourceHash；Phase 2 加载器不读它）；`retainKeys` 只保留交集、不新增不覆盖、不动人工 zh_cn.json，同步清 meta；**5d**：namespace 文件级写锁 + UUID 临时文件（Y5） |
| 资源包口径 | `ResourcePackGenerator`：声明的 namespace 以本次输入为权威（generated∪human，忽略旧包 prev；空则清该 ns 文件）；未声明 ns 保留旧包；`keepPreviousNamespaces` 保护坏输入涉及的 ns。`ResourcePackPublisher`：补齐「存在但为空的合法 ns 目录」为空声明、从 issues 提取 keepPrevious、single-flight 被跳过置 RERUN 并在释放锁时自动补发 |
| M1 后台扫描 | `AiModLocalizerClient`：`aiml-scan-worker` 后台单线程扫描（`rescanAsync/getScanFuture/isScanning`） |
| Y4 后台分析缓存 | `gui/ScanAnalysis`：一次扫描的预计算（读 translations/ 与 meta、全局英文键并集、每 Mod diff/有效翻译/plannedNormal/plannedForce）；`AimlGuiClient` 在后台 worker 计算并缓存 `lastAnalysis`，UI/提交检查只读缓存；日志 `scan analysis | thread=aiml-gui-worker` 可证 |
| P6/M7 自动化编排 | `gui/AutomationMode`（ASK 默认/AUTO_TRANSLATE/NOTIFY_ONLY）+ `AiSettingsStore.Settings` 第 9 字段（8 参兼容构造、缺字段默认 ASK）；`gui/AutomationOrchestrator`：`evaluate(ScanAnalysis, ...)` 复用预计算；自动无花费动作（VERSION_ONLY→bumpVersionOnly 轻提示、NEW 全译→markDone 播种、UPDATED 无需 AI→清理+发布+markDone、纯删除→静默清理）；ASK 需可弹屏否则**不登记去重**（R1）；AUTO 缺 key/队列忙降级通知；NOTIFY_ONLY 仅横幅；`markPromptDelivered` 由客户端真正弹屏时调用；**5d**：内置 Mod 跳过（Y1）、清理传全局 ns 键并集（Y2）、队列忙（`queueActive`）时清理/静默归档延后（Y5） |
| R1 挂起询问补弹 | `AimlGuiClient.PendingPrompt`（decisionId + 候选 diff）：ASK 评估时若当前不可弹屏/加载覆盖层未消失 → 挂起并显示通知横幅（不占 seen）；`ClientTick` 在进入 TitleScreen/空屏/ModManagement（且 `mc.gui.overlay()==null`、无翻译队列）时自动 `mc.gui.setScreen(new NewModPromptScreen(...))` 并 `markPromptDelivered`；`/aiml` 打开 Mod 管理页时也尝试补弹 |
| M8 每批落盘/续译 | `TranslationManager.BatchProgress` 带 `namespace` + 每批译文；`TranslationCoordinator` 每批经 `sink.merge(ns, translations, keySourceHashes)` 落盘（3 参默认回退 2 参兼容测试）、收尾幂等合并、`ModRunListener(ok)`、可注入 `JobPlanner` |
| Y5 并发 | namespace 文件级写锁 + 唯一临时文件名；`ModStateStore` 旧时间戳写入忽略；翻译队列在跑时扫描结果延后评估（`deferredScan`，空闲 tick 在后台重算并应用）；清理只在非队列忙时执行 |
| Y6 重新检查 | `ModDetailScreen` / `IgnoredModsScreen`：先显示「正在重新检查…」；完成后回调按最新后台缓存重建详情页/列表并显示「重新检查完成…（不解除忽略状态）」；忽略 Mod 仍被编排器跳过（P4） |
| GUI | `ModManagementScreen`（4 顶栏按钮、通知/扫描横幅、tick 按 `ScanAnalysis` 缓存刷新、更新列/有效覆盖率；内置 Mod 行标注「内置 Mod（不参与自动化/翻译）」且按钮禁用）；`ModListEntry`（去死表达式）；`IgnoreChoiceScreen`；`IgnoredModsScreen`；`NewModPromptScreen`（2 参构造，移除死参数 skippedCount）；`ModDetailScreen`（首行超长省略号）；`AISettingsScreen`（自动化模式下拉、保存为 AUTO 即评估、无 Key 时不显示「已加密保存」提示） |

## 3. 5d 返工逐条与测试映射
| 条目 | 修复 | 测试/证据 |
|---|---|---|
| R1 阻断：默认 ASK 真实启动从不弹 | 挂起 `PendingPrompt` + ClientTick 在 TitleScreen/空屏/ModMgmt 补弹；编排器不为未交付的挂起询问登记去重，`markPromptDelivered` 真正弹屏时才登记 | `AutomationOrchestratorTest.deferredAskPromptIsNotConsumedByDedupeUntilActuallyDelivered`；干净 run 冒烟日志 `pending prompt delivered at TitleScreen (mods=5)` + 截图 `01.02.42.png` |
| Y1 内置 minecraft 当新 Mod | `ModFilters`（builtin/内置 id/受保护 ns）；编排器跳过；规划器拒绝；清理跳过；列表标注内置 | `AutomationOrchestratorTest.builtinModsAreExcludedFromCandidatesNoticesAndState`、`ScanAnalysisTest.builtinModsAndProtectedNamespacesAreNeverPlanned`、`IncrementalPlannerTest.builtinModAndMinecraftNamespaceAreNeverPlanned`；干净冒烟 `candidates=5` 且询问屏无 minecraft |
| Y2 共享 namespace 清理误删 | `EffectiveTranslations.globalEnKeys` 全局英文键并集用于 stale 判定；清理钩子 3 参传全局并集并由生产实现按全局键集 retain | `AutomationOrchestratorTest.sharedNamespaceCleanupUsesGlobalUnionAndDoesNotDeleteOtherModKeys`、`EffectiveTranslationsTest.sharedNamespaceGlobalKeysPreventFalseStaleAcrossMods`、`ScanAnalysisTest.sharedNamespaceStaleAiJudgedByGlobalUnionNotPerMod` |
| Y3 modified 失败重试重复请求 | `zh_cn.ai.meta.json` sidecar 记录 key→英文 sourceHash；`IncrementalPlanner` 对 modified 且有有效机译的键比较 meta 哈希，匹配当前英文则跳过；coordinator 通过 3 参 sink 在每批/收尾写入 meta | `TranslationCoordinatorTest.modifiedRetryAfterPartialSuccessOnlyRequestsFailedKey`（k1 成功/k2 失败 → 重试只请求 k2）、`IncrementalPlannerTest.modifiedKeyAlreadyTranslatedForCurrentEnglishIsSkippedUsingMetaHashes`、`ScanAnalysisTest.modifiedKeysAlreadyTranslatedForCurrentEnglishAreNotPlannedAgain`、`AiTranslationStoreTest.metaSidecarTracksSourceHashPerWrittenKeyAndCleansRemovedKeys` |
| Y4 渲染线程算哈希/读译文 | `ScanAnalysis` 后台预计算 + `AimlGuiClient.lastAnalysis` 缓存；UI/`submitTranslations` 只读缓存；`planJobs` 只在队列后台线程运行 | 冒烟日志 `[aiml-gui-worker] scan analysis | thread=aiml-gui-worker`；`ScanAnalysisTest.plannedCountReadsCachedAnalysisForForceAndNormal` 等 |
| Y5 并发写盘竞争 | 文件级锁 + 唯一 tmp；旧状态快照忽略；队列忙时评估延后/清理跳过 | `AiTranslationStoreTest.concurrentMergesAndRetainsOnSameNamespaceStayValid`、`AutomationOrchestratorTest.cleanupAndSilentArchiveAreDeferredWhileTranslationQueueIsActive`、`ModStateStoreTest.staleSnapshotMarkDoneDoesNotOverwriteNewerRecord` |
| Y6 重新检查提示过早/详情不刷新 | 忙碌文案→完成回调重建当前详情/列表并显示完成；`rescanAndRunAutomation(busyMessage, onDoneUi)` | 代码核对 `ModDetailScreen.recheck` / `IgnoredModsScreen`「全部重新检查/重新检查」；冒烟 7 张截图无异常 |
| J1/J3/J4 文案与清理 | 通知空格「发现 N 个新 Mod 待处理」；ModListEntry 死表达式移除；无 Key 时不显示已加密保存；详情首行省略号；`NewModPromptScreen` 去掉死参数 skippedCount；`ModStateStore.touchChecked` 删除；本 README 已按最终干净 run 重写（旧版误引二次启动日志） | 测试与代码核对 |

## 4. 既有验收场景覆盖（Phase 5 初版保留）
- 新增 Mod / 更新 Mod(+a ~m -r) / 仅版本变化轻提示不重译 / 改 1 条英文只重译 1 条 / 删键清理且人工原样 / 人工译文保护（含「可能过时」提示）/ 翻一半中断重启只补剩余 / API 失败保留已完成 / 忽略管理（P1 内存跳过、永久忽略、取消忽略、重新检查不解除忽略）/ 三模式 / 线程：见各测试类：`ModDiffsTest`、`AutomationOrchestratorTest`、`IncrementalPlannerTest`、`EffectiveTranslationsTest`、`AiTranslationStoreTest`、`TranslationCoordinatorTest`、`TranslationManagerTest`、`FileCredentialStoreTest`、`DpapiBlobCipherTest`、`ResourcePackGeneratorTest`。

## 5. 遗留 / 说明
- 干净启动时被「播种 markDone」的 47 个已全译新 Mod 在当次列表里仍显示「新 Mod」（缓存 diff 为播种前结论）；重扫/下次启动后显示「无更新」。不影响候选/翻译/基线正确性。
- 「重新检查」复用全量后台重扫+评估；被忽略 Mod 仍被编排器跳过（不解除忽略）。
- `zh_cn.ai.meta.json` 为 Phase 5d 新增 sidecar（每 ns 目录），Phase 2 `TranslationInputLoader` 不读取；删除/损坏它会退化为对 modified 键保守重译一次（不丢译文）。
- 翻译队列运行中的扫描结果延后到队列空闲后的客户端 tick 再评估（`deferredScan`）；`/aiml` 进世界后的真实聊天执行仍未自动冒烟（同 Phase 4）。
