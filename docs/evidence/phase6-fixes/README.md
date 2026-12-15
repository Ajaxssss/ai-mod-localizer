# Phase 6-fixes 证据索引（甲方真实整合包试玩反馈的 3 个问题修复）

> 基线 commit `1f0db91`（1.0.0 发布候选，229 测试）。本轮只修 3 个实测问题 + 一个配套小项；版本号保持 1.0.0，未打 tag、未组装发布包。

## 问题 1：从其它界面「返回」Mod 管理页后列表不可见（Bug）

**根因（javap 核实 26.4）**：`Screen.init(width,height)` 对**已初始化过**的屏（返回时）只调 `repositionElements()`；而 `ModManagementScreen`/`ModDetailScreen`/`IgnoredModsScreen` 的 `repositionElements()` 写成了 4 参
`list.updateSizeAndPosition(width, height, 54, height)`。26.4 的 4 参语义是 `(width, height, x, y)`（内部 `setSize(w,h)` + `setPosition(x,y)`）→ 列表被 `setPosition(54, height)` 移到屏幕底部之外；3 参 `updateSizeAndPosition(width, height, y)` 才是内部转 `(w,h,0,y)`。所以从 AI 设置/翻译任务/详情/忽略名单返回后（以及窗口缩放时）列表跑出屏幕，看不见。

**修复**：三处 `repositionElements()` 改为 3 参调用（`(width,height,54)` / `(width,height,30)` / `(width,height,34)`），并把顶部按钮按新宽度重新定位（保持与 `init()` 相同锚点）；`init()` 内保持不变。未删除 override 以保留重建列表逻辑（避免滚动位置/选中态丢失）。

**验证**：
- 冒烟日志（`runclient-smoke.log`，02:57~03:03 两次运行一致）：
  - `[smoke] opened ModManagementScreen then ModDetailScreen for fabric-convention-tags-v2`（先打开管理页 → 再以该管理页实例为 parent 打开详情）
  - `[smoke] back-nav: after ESC from ModDetailScreen -> screen=ModManagementScreen`（经 `GuiAccess.pressEscape` 真实走 `Screen.keyPressed` ESC → `onClose` → `switchScreen(parent)`，返回的是**同一个已初始化过的**管理页实例，触发 `repositionElements` 分支）
  - `[smoke] back-nav: ModManagementScreen visible list rows after returning = 5`（`countVisibleListRows()` 统计 contentY 在窗口内的行数：5 行可见；修复前该值为 0，日志会打 `BUG1 REGRESSION`）
- 截图`2026-12-16_03.03.02_2.png`（screenshot 4b，返回后）：Mod 管理页列表正常可见（AI Mod Localizer / Fabric Advancement API / Fabric API / Fabric API Base / Fabric API Lookup API 各行含有效覆盖率、「更新: 无更新」与右侧 4 按钮）。人工看图确认。
- 顺带：`GuiAccess` 新增 `pressEscape(Screen)`（26.4 用 4 参 `KeyEvent(41,41,0,false)`；26.3/26.2/26.1.x 用 3 参 `KeyEvent(41,41,0)`，`input()==41` 即 `InputConstants.KEY_ESCAPE`）使冒烟在全部档案下可编译。

## 问题 2：每翻完一个 Mod 就重载一次资源包 → 改为整批队列结束后只重载一次

**修复**：`TranslationCoordinator.runLoop` 把 `onOutputPublished.run()`（`ResourcePackPublisher.publishAndActivate`）从 `for (ModInfo mod : mods)` 循环内部移到循环结束之后，只调用一次（条件：`!writtenByNs.isEmpty()`，即任一 namespace 有写盘——含取消/失败/部分写入也会发布一次，让已写出的译文进包）。`ModRunListener` 回调仍在每个 Mod 结束时触发（`markDone` 基线不受影响）。

**验证**：`TranslationCoordinatorTest.queueRunsModsInOrderAggregatesEntriesAndWritesEachNamespaceFile` 断言 `publishCount == 1`（原 2；2 个 Mod 共写出 4 个 namespace 文件仍只发布 1 次）；取消/失败用例 `publishCount == 1` 保持并更新注释。

## 问题 3：Mod 翻译过慢（批次严格串行）→ 同 namespace 内批次并发

**修复**：
- `AIConfig` 第 10 字段 `concurrency`（默认 3，夹紧 1..8；保留 9 参构造重载委托 canonical）；`AiSettingsStore.Settings` 第 10 字段 `concurrency`（旧 8/9 参构造兼容；旧配置文件缺字段/0 → 回落 3；越界夹紧）；`AiSettingsForm` 校验「并发请求数」1~8（含旧 8 参 parse 兼容，默认 3）；`AISettingsScreen` 新增「并发请求数」输入行（ROW_COUNT 9→10，可滚动）；`AimlGuiClient.translationManager()` 传入 `s.concurrency()`。
- `TranslationManager.doTranslateInternal`：`concurrency<=1 || batchCount<=1` 走原串行路径（行为不变）；否则 `Executors.newFixedThreadPool(min(concurrency,batchCount))`（daemon `aiml-ai-batch`）+ `Semaphore(concurrency)` 背压：每批提交前 `awaitIfPaused()` + `permits.acquire()` + cancelled 检查，task 内 `translateBatchWithRetry` → 写 `outputMap`（ConcurrentHashMap，最后按输入 key 顺序组装 LinkedHashMap）/ `cache.put` / `AtomicInteger aiCount/failedCount` / `errors` 同步列表；`completedBatches.incrementAndGet()` 作为 `BatchProgress.batchIndex`（1..batchCount 单调），`completedKeys = cached + aiCount.get()`、`failedKeys = failedCount.get()`、`translations` = 本批译文（语义与串行一致，`TranslationCoordinator` 聚合逻辑无需改）；取消：`cancel()` 照旧 cancel 在途 future + 置标志，循环检查 cancelled 不再提交新批；暂停：批间生效。
- `TranslationCache`：`get/put/isManualLocked/markManualLocked/size/clear/toJson` 全部 `synchronized`（`entries` 是 LinkedHashMap，并发 `put` 必须保护）。

**验证（`TranslationManagerTest`，mock 服务器记录在途峰值并发 `peakConcurrency()`，已改为多线程 HttpServer 避免人为串行化）**：
| 用例 | 结果 |
|---|---|
| `parallelBatchesRunConcurrentlyAndAreFasterThanSerial`（并发 3、3 批×300ms） | 实测 `elapsedMs=305`（串行基线 900ms）、`peakServerConcurrency=3`、3 键全译出、errors 空、进度回调 3 次、batchIndex 覆盖 1..3、completed 最大 3 |
| `concurrencyOneStaysStrictlySerial`（并发 1、3 批×120ms） | 实测 `elapsedMs=374`（>=360ms 串行下限）、`peakServerConcurrency=1` |
| `parallelBatchesDoNotLoseCacheEntries`（并发 3 写同一 TranslationCache） | `cache.size()==3`，二次翻译 0 次新请求、3 次缓存命中 |
| `concurrencyIsClampedToRange` | 默认 3；0/-5 → 3（<1 回落默认）；99 → 8；5 → 5 |
| `parallelBatchesCancelStopsSubmittingNewBatchesAndKeepsCompleted`（并发 2、5 批） | 取消后结果 `cancelled=true`，未把 5 批全部发出（requestCount ≤ 4），保留成功译文数 = translatedKeys |
| 既有 `pauseHaltsBetweenBatchesAndResumeContinues` / `cancelWhilePausedTerminates` / `reportsProgressPerBatch` | 显式并发度=1（串行语义用例），保持通过 |
| `AiSettingsStoreTest.concurrencyDefaultsToThreeWhenMissingFromOldConfigAndClamps`、`AiSettingsFormTest.concurrencyFieldIsValidatedAndParsed` | 通过 |

`[perf-evidence]` 日志（`test-results/TEST-com.aimodlocalizer.ai.TranslationManagerTest.xml`）：
`concurrency=3 batches=3 keys=3 reqDelayMs=300 elapsedMs=305 peakServerConcurrency=3 serialBaselineMs=900`；
`concurrency=1 batches=3 keys=3 reqDelayMs=120 elapsedMs=374 peakServerConcurrency=1`。

## 构建 / 测试记录（最终）
| 项 | 命令 | 结果 | 日志 |
|---|---|---|---|
| 26.4 clean build+test | `./gradlew clean build --console=plain` | **BUILD SUCCESSFUL**；tests=**236**，passed=**235**，skipped=1（DeepSeekE2ETest 无 key），failures=0，errors=0 | `build-26.4.log`、`test-results/` |
| 26.4 GUI 冒烟 | `AIML_GUI_SMOKE=1 ./gradlew runClient` | EXIT=0、`SMOKE COMPLETE`、无崩溃；返回管理页列表 5 行可见 | `runclient-smoke.log`、`screenshots/2026-12-16_03.02.57 ~ 03.03.04.png`（8 张） |
| 26.3 / 26.2 / 26.1.2 / 26.1 档案 | `./gradlew '-Pmc=<v>' build` | 均 BUILD SUCCESSFUL（编译级，未实机） | `build-26.3.log` / `build-26.2.log` / `build-26.1.2.log` / `build-26.1.log` |
| 产物 | `build/libs/ai-mod-localizer-1.0.0.jar` | 317772 bytes；sha256 `497ba0ee16843a67286ff1156a1c9fbf0d5f281a9102f065a534654b7dae0e7c`；`build/libs/` 仅此一个 jar | — |

注：本轮 `clean build` 期间 `ResourcePackGeneratorTest.repeatedPublishOfSameInputProducesIdenticalPack` 曾偶发一次 Windows `AccessDeniedException`（临时目录旧包移动被占用，非本轮改动路径；重跑即过，属偶发环境抖动，单独记录备查）。
