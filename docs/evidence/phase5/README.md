# Phase 5 — Automation and Incremental Translation 验收记录

基线：commit `30724f6`（Phase 4d，149 测试）→ Phase 5 实现（见对应 commit）。环境：MC 26.4 未混淆 + Fabric Loader 0.20.1 + Loom 1.19.7 + Java 25。

## 1. 构建 / 测试 / 冒烟
- `./gradlew build`：BUILD SUCCESSFUL。
- `./gradlew test`：**tests=209, passed=208, skipped=1（DeepSeekE2ETest 无 key 自动禁用）, failures=0, errors=0**；详见 `test-counts.txt` / `test-results/`。其中 `DpapiBlobCipherTest` 3 项在本机 Windows 上真实调用 `crypt32.dll` DPAPI 通过。
- `./gradlew runClient`（`AIML_GUI_SMOKE=1`）：EXIT=0、无崩溃、`SMOKE COMPLETE`；`runclient-smoke.log` + 6 张截图 `screenshots/2026-12-16_00.40.*.png`。
  - 日志可见后台扫描线程 `[aiml-scan-worker/INFO] scan summary`（M1 扫描不占主线程）；
  - 启动自动化实测：`automation | 发现 6 个新 Mod待处理（未自动弹窗；输入 /aiml 打开 Mod 管理处理）`、`seeded 49 already-translated new mod(s) as done`（已全译 Mod 直接播种基线、不询问、不调 AI）；
  - 截图人工核验：Mod 管理页显示「忽略名单/翻译任务/AI 设置/重新扫描」、自动化通知横幅、真实「更新」结论与有效覆盖率、已译 Mod 显示「更新: 无更新」；AI 设置为单一下拉 + 9 行可滚动 + Windows DPAPI 持久化提示；Mod 详情页显示真实更新结论/有效覆盖率/待译键样例 +「重新检查（不解除忽略）/忽略/返回」；询问屏按 diff 展示新/更新摘要与三按钮。

## 2. 模块与实现落点
| 需求 | 实现 |
|---|---|
| P7 凭据持久化 | `ai/BlobCipher` + `ai/DpapiBlobCipher`（JDK 25 FFM：`CryptProtectData/CryptUnprotectData/LocalFree`，DATA_BLOB 布局 `JAVA_INT+padding(4)+ADDRESS`，VarHandle 带 `(seg,0L,v)`，固定熵 `ai_mod_localizer/credential-store/v1`，flags `UI_FORBIDDEN`，非 Windows/非 x64/符号缺失 `tryCreate()` 返回 null）；`ai/FileCredentialStore`（`credentials.dat` = `AIMLCRED1\n` + SHA-256(ciphertext) + ciphertext；密文内为凭据 JSON 数组；内存为权威副本；`.tmp`+原子替换；损坏/解密失败 → `.corrupt.bak` + 内存清空 + `lastError`；`clear` 空时删除文件）；`CredentialStore` 默认方法 `isPersistent/lastError/preload`；`AimlGuiClient` 后台 preload + `AISettingsScreen` 文案按 `isPersistent()` 切换 |
| M2 状态档案 | `gui/ModStateStore`（`mod_state.json` schemaVersion 1，ModRecord{version,lastTranslatedAt,lastCheckedAt,namespaces{contentHash,keyHashes}}；逐条容错、坏文件 `.corrupt.bak`、原子写；`markDone/bumpVersionOnly/touchChecked/flush`；哈希 = `TranslationCache.sourceHash`） |
| M3 更新检测 | `gui/ModDiffs`（NEW/UPDATED/VERSION_ONLY/UP_TO_DATE；键级 added/modified/removed + namespace 增删；`isDeletionOnly`、`modifiedKeysByNamespace`） |
| 有效翻译口径 | `gui/EffectiveTranslations`（人工 zh_cn.json > jar zh_cn > 机译 zh_cn.ai.json；有效覆盖率、pendingKeys、staleAiKeys、staleHumanKeys、outdatedHumanKeys；不改 Phase 1 扫描语义） |
| M4/M8 增量与续译 | `gui/IncrementalPlanner`（force=false 只收 pendingKeys ∪ modifiedKeys；force=true 收全部非保护键；人工/jar 有效译文键永不进入 AI）；`TranslationCoordinator.planJobs` 接入（真实 namespace + 基线 modified）；`TranslationManager.BatchProgress` 增加 `namespace` 与 `translations`，协调器每批 `merge` 落盘 + 收尾幂等合并 |
| M4/P5 删键清理 + 资源包口径 | `AiTranslationStore.retainKeys(ns, validKeys)`（只保留交集、不新增不覆盖、不动 zh_cn.json）；`ResourcePackGenerator` 改为「声明的 namespace 以本次输入为权威（generated ∪ human，忽略旧包 prev；空则清掉旧 ns 文件）、未声明的 namespace 保留旧包、keepPreviousNamespaces 保护坏输入」；`ResourcePackPublisher` 补齐「存在但为空的合法 ns 目录」为空声明、从 issues 提取 keepPrevious、single-flight 被跳过时置 RERUN 并在释放锁时自动补发 |
| M1 启动自动扫描 | `AiModLocalizerClient`：扫描移到 daemon 单线程 `aiml-scan-worker`，`rescanAsync()/getScanFuture()/isScanning()`；`AimlGuiClient` 在 `CLIENT_STARTED` 后组合扫描 future 触发自动化 |
| P6 / M7 自动化与编排 | `gui/AutomationMode`（ASK 默认 / AUTO_TRANSLATE / NOTIFY_ONLY，宽松解析）；`AiSettingsStore.Settings` 第 9 字段 `automationMode`（旧 8 参构造与缺字段均回落 ASK）；`gui/AutomationOrchestrator`（自动无花费：VERSION_ONLY→bumpVersionOnly 轻提示、NEW 全译→播种 markDone、UPDATED 无需 AI→清理+发布+markDone、纯删除→静默清理；候选按模式分流：ASK 仅标题/空屏/Mod 管理页可弹否则横幅、AUTO 需有 key 且队列空闲否则降级通知、NOTIFY_ONLY 只横幅；决策指纹去重；P1 sessionSkipped 仅内存） |
| GUI 入口补齐 | `ModManagementScreen`（忽略名单/翻译任务/AI 设置/重新扫描、扫描中/通知横幅、tick 自动刷新、真实更新列、有效覆盖率）；`IgnoreChoiceScreen`（暂时跳过/永久忽略/取消）；`IgnoredModsScreen`（本次跳过 + 永久忽略两段，取消忽略 / 重新检查不解除忽略）；`ModDetailScreen`（重新检查不解除忽略、忽略/取消忽略、更新结论、有效覆盖率、失效/过时提示）；`NewModPromptScreen`（按 diff 显示新/更新摘要；开始汉化=整批增量入队；暂不处理=sessionSkipped；永久忽略落盘）；`AISettingsScreen`（自动化模式下拉，保存为 AUTO_TRANSLATE 后立即评估；DPAPI 文案）；`GuiState` 增 scanning/notice/错误分色 |

## 3. 验收场景 → 测试映射
| 场景 | 覆盖测试 |
|---|---|
| 新增 Mod（四类 diff / 询问 / 已全译直接播种） | `ModDiffsTest.noBaselineIsNewWithAllKeysAdded`、`AutomationOrchestratorTest.askModePromptsForNewUntranslatedModWhenScreenAllows`、`newModAlreadyTranslatedIsSeededDoneWithoutPrompt` |
| 更新 Mod（+a ~m -r） | `ModDiffsTest.addedModifiedRemovedKeysAreClassified` / `namespaceAdded…`、`AutomationOrchestratorTest.updatedModWithAddedModifiedRemovedGoesThroughModeAndReportsStaleHuman` |
| 仅版本变化（轻提示不重译） | `ModDiffsTest.versionOnlyChangeIsDetectedWithoutContentChange`、`AutomationOrchestratorTest.versionOnlyBumpsBaselineWithLightNoticeAndNoAiOrPrompt` |
| 改 1 条英文只重译 1 条 | `IncrementalPlannerTest.incrementalPlanOnlyIncludesPendingAndModifiedKeys`（k2 modified 即使旧机译存在也重译；未变有效机译 k4 跳过）、`EffectiveTranslationsTest` |
| 删键后生成包不再输出该机译且人工 zh_cn.json 原样 | `AiTranslationStoreTest.retainKeys*`（3 项）、`ResourcePackGeneratorTest.declaredEmptyNamespaceClearsOldEntries` / `undeclaredNamespaceFromPreviousIsKeptWhileDeclaredOneIsAuthoritative` / `keepPreviousNamespacesProtectsNamespaceWithBadInput`、`AutomationOrchestratorTest.updatedDeletionOnlySilentlyCleansStaleAiAndMarksDone` |
| 人工译文保护 | `EffectiveTranslationsTest.effectivePriorityHumanThenJarThenGenerated`、`IncrementalPlannerTest.humanTranslationProtectionAppliesEvenWhenEnglishModified`、`outdatedHumanKeysFlaggedWhenEnglishChangedVersusBaseline`、`ResourcePackGeneratorTest.humanOverridesGenerated`、`AiTranslationStoreTest.humanZhCnFileIsNeverTouched` |
| 翻一半中断重启只补剩余 | `TranslationCoordinatorTest.perBatchWritePersistsProgressWhenTaskCancelledMidwayAndRestartTranslatesOnlyRemaining`（第一批落盘→取消→重载磁盘有效翻译→重启只请求剩余 k2/k3 合并保留 k1）、`TranslationManagerTest.batchProgressCarriesNamespaceAndBatchTranslationsForPerBatchPersistence` |
| API 失败保留已完成 | `TranslationCoordinatorTest.failedModIsNotReportedAsOkAndKeepsExistingAiTranslations` / `failedNamespaceStillWritesPartialTranslationsAndCollectsErrors` |
| 忽略管理（P1/P4） | `AutomationOrchestratorTest.sessionSkipIsMemoryOnlyAndHonoredUntilCleared` / `ignoredModsAreExcludedFromDiffAndCleanup`；`IgnoreChoiceScreen`（暂时跳过=内存 / 永久忽略=落盘 / 取消）、`IgnoredModsScreen`（取消忽略 / 重新检查不解除忽略）、`ModDetailScreen`「重新检查不解除忽略」 |
| 三模式（P6） | `AutomationOrchestratorTest.notifyOnlyModeNeverPromptsOrAutoTranslates` / `autoTranslateStartsWhenKeyPresentAndQueueIdle`（新 Mod 与更新旧 Mod 均生效）/ `autoTranslateFallsBackToNoticeWhenNoKeyOrQueueBusy` / `askModeDoesNotStealScreenAndFallsBackToBanner` / `sameDecisionIsNotPromptedOrAutoSubmittedTwice`、`automationModeParseDefaultsToAsk`、`AiSettingsStoreTest.automationModeDefaultsToAskWhenMissingFromOldConfig` / `automationModePersistsAcrossReload` |
| 线程（不卡主线程） | 扫描 `aiml-scan-worker`（冒烟日志线程名可见）、队列 `aiml-translation-queue`、落盘在队列/每批回调线程、UI 动作 `mc.execute` |
| P7 凭据持久化 | `FileCredentialStoreTest`（8：往返/重启读回/文件无明文/篡改隔离/解密失败隔离/落盘失败内存兜底/多账号/降级）、`DpapiBlobCipherTest`（3：真实 DPAPI 往返/篡改拒绝/tryCreate 安全） |

## 4. 遗留 / 说明
- 冒烟中询问屏为强制打开（真实启动 ASK 模式下因 CLIENT_STARTED 时当前界面非标题/空屏/Mod 管理页，按规格不抢屏而走顶部通知横幅，日志已记录）。
- 「重新检查」（IgnoredModsScreen / ModDetail）复用全量后台重扫 + 自动化评估，被忽略 Mod 仍被编排器跳过（不解除忽略）；未做单 Mod 局部扫描优化。
- 存在极短窗口：翻译刚好完成时触发重新扫描，`ModStateStore` 基线与 `zh_cn.ai.json` 由队列线程/UI 线程分别写盘（均为原子替换，最坏多译少量键，不损坏文件）。
- `/aiml` 真实进世界后的聊天执行仍未自动冒烟（同 Phase 4 说明）。
