# Phase 6-fixes2 证据索引（修复「翻译任务卡住」：整体超时 + 超时拆半重试 + 等待可见性）

> 基线 commit `c25a2f8`（1.0.0 发布候选，236 测试）。现场：`qwen3.8-flash` + batchSize=50 + timeout=60s，debugify 55 条（cached 5 + pending 50 → 1 批 50 条）长时间停在「批次 1/1 已完成 5/55 运行中」，线程栈停在 `future.get(62s)`。

## 根因（已实测复现）
JDK `HttpRequest.timeout` **只覆盖到「收到响应头」**：服务端返回 200 头后响应体（模型生成内容）慢/挂起时不会超时。证据探针（`build/scratch/TimeoutProbe.java`，仅本地实验不入库）：
`PROBE(plain HttpRequest.timeout=1s): completed status=200 in 5087ms len=42` —— 1s 超时在 body 延迟 5s 时完全没有触发。原实现 `sendAsync(...).handle(toResult)` 无整体 deadline，`TranslationManager` 的 `future.get(62s)` 超时后 `future.cancel(true)` 也中止不了底层 body 读取，且重试会原样重发同一份 50 条大 batch（重复计费）。

## 修复内容
### 1. 整体超时覆盖响应体 + 超时/取消真正中止底层交换（`OpenAICompatibleProvider`）
- `translateBatch` 改为显式 `CompletableFuture<TranslateBatchResult> out`：
  - `raw = httpClient.sendAsync(req, ofString())`；`raw.whenComplete((resp, err) -> { if (!out.isDone()) out.complete(toResult(resp, err)); })`；
  - `CompletableFuture.delayedExecutor(totalSeconds, SECONDS)` 到点 `out.complete(TranslateBatchResult.timeout("请求超时（整体 >Ns，含响应体读取）"))` 成功则 `raw.cancel(true)`（中止底层 HTTP 交换，关连接）；
  - `out.whenComplete((r,e) -> { if (out.isCancelled()) raw.cancel(true); })`：调用方 `cancel(true)` 立即完成（CancellationException）并连带中止底层交换；
  - `totalSeconds = request.timeout()` 秒（不再额外 +2；`TranslationManager` 的 `future.get(timeoutSeconds+2s)` 兜底保留）；
  - `HttpClient` 增加 `.followRedirects(NORMAL)`（保留 connectTimeout 30s）。
- `TranslateBatchResult.timeout(...)` 现在会真实返回 → `TranslationManager` 的 `timedOut` 分支可达。

### 2. 超时重试不再原样重发大 batch：对半拆批（`TranslationManager.translateBatchWithRetry`）
- 新增私有 `retrySplitInHalf`：当一次请求**超时**（`timedOut` 或 get 兜底 TimeoutException）且 `batch.size() > 1` 时，把该批按顺序对半拆成 `left/right` 两个子批，各自递归 `translateBatchWithRetry`（各自有完整重试/再拆分预算），合并结果返回；不再把同一份大 batch 原样重发。
- `batch.size()==1` 的超时仍按原重试逻辑重试单条；普通失败/校验失败重试行为不变；`maxRetries=0` 时（attempts=1）超时也立即拆半。
- 重试退避改为 `(attempt+1)*200ms`。
- 错误文案/重试计数保持：最终失败记 `超时（>Ns）` / `翻译失败: …` / `校验失败（重试 N 次后）: …`。

### 3. 「正在等待模型响应」可见性 + 日志
- `TranslationManager` 新增 `Activity(modId, namespace, batchIndex, batchCount, keys, attempt, maxAttempts, timeoutSeconds, phase)` 与 `ActivityListener`（`setActivityListener`）；phase ∈ `request/done/timeout/failed/retry/split/cancelled`；每次请求开始/完成/超时/失败/重试/拆批都发一次。
- 一行 INFO 日志（只含计数/耗时/简短错误，不含 key/响应体）：
  - `translate request | mod=… ns=… batch=…/… keys=… attempt=…/… timeout=…s`
  - `translate done | … took=…ms`、`translate timeout | … took=…ms error=…`、`translate failed | …`、`translate retry | …`、`translate split | … timeout on N keys -> retry as A + B`
- `GuiState`：`onModelRequest(timeoutSeconds)` / `onModelResponse()` / `isWaitingForModel()` / `waitingSeconds()` / `waitingTimeoutSeconds()`；`startTask`、`TranslationCoordinator.cancel()`、队列结束都会清除等待。
- `TranslationCoordinator`：`Translator` 新增 default `setActivityListener`（默认 no-op，兼容测试假实现）；生产适配器（`AimlGuiClient.ManagerTranslator`）转发到 `TranslationManager`；`runLoop` 中 phase=`request` → `state.onModelRequest(timeout)`，其余 → `state.onModelResponse()`。
- `TranslationTaskScreen`：等待中显示 `正在等待模型响应：已等待 Ns（单次超时 Xs） —— 模型生成整批译文需要时间；若持续超过单次超时，将自动重试/拆小批次`（进度条下移 12px 让位）；暂停态显示提示；底部提示补充「取消会立即中止在途请求」「译完一个 Mod 每批已自动落盘」。
- `AISettingsScreen`：Batch Size 标签下加小字「慢模型建议 10~20」、Timeout(s) 标签下加「超时自动拆批重试」（画在标签列下方，不与输入框重叠；截图 `screenshots/2026-12-16_03.39.58.png` 已人工确认）。
- `README.md` §3 + `docs/known-issues.md` §2：大 batch 慢模型建议调小 Batch Size（10~20）/ 加大 Timeout，超时自动拆半重试；测试数更新为 243。

## 测试证据（新增 7 项；`./gradlew clean build` 后 `test-results/` 归档）
| 用例（类.方法） | 断言/证据 |
|---|---|
| `OpenAICompatibleProviderTest.slowBodyAfter200HeadersIsStillTimedOutByOverallDeadline`（timeout=1s，mock 200 头后 body 延迟 6000ms） | `[timeout-evidence] slowBodyAfter200Headers timeout=1s bodyDelay=6000ms elapsedMs=1000 timedOut=true`；断言 timedOut、error 含「超时」、`800 <= elapsed < 4000ms`、requestCount=1 |
| `OpenAICompatibleProviderTest.cancelDuringSlowBodyReturnsImmediately`（timeout=30s，body 延迟 8s） | `cancel(true)` < 500ms 返回、`future.get` 立即抛 CancellationException（不等待 30s） |
| `TranslationManagerTest.slowBodyAfter200HeadersTimesOutOverallAndDoesNotHang`（timeout=1s、maxRetries=0、body 延迟 8000ms、2 键） | `[timeout-evidence] manager slowBody timeout=1s bodyDelay=8000ms elapsedMs=1001 failedKeys=2 errors=[超时（>1s）]`；断言 elapsed < 4500ms |
| `TranslationManagerTest.timeoutOnMultiKeyBatchSplitsInHalfInsteadOfResendingWholeBatch`（3 键一批、timeout=1s、maxRetries=1；mock：≥3 条走慢 body 4s，≤2 条立即成功） | `[timeout-evidence] splitRetry bigAttempts=1 smallRequests=2 elapsedMs=1007 translated=3`：整批只发 1 次，超时后拆为 2+1 两个子批，3 键全部译出、errors 空 |
| `TranslationManagerTest.cancelDuringSlowBodyReturnsImmediatelyFromManager`（timeout=30s、body 延迟 9s） | `[timeout-evidence] cancelDuringSlowBody elapsedMs=0 cancelled=true`：manager.cancel() 后 future 立刻以 cancelled 返回 |
| `TranslationManagerTest.activityListenerReportsRequestStartAndCompletion`（并发 3、batchSize 1、3 键） | request:1:30 ×3、done:1:30 ×3 |
| `GuiStateTest.waitingForModelTracksStartAndClearsOnResponse` | onModelRequest(60) → isWaiting=true/timeout=60；onModelResponse()/startTask 清除 |
| 既有 `cancelStopsInFlightRequest`、`pauseHaltsBetweenBatchesAndResumeContinues`、`cancelWhilePausedTerminates`、`timesOutOnSlowServer` 等 | 全部保留通过（`TranslationManagerTest`/`OpenAICompatibleProviderTest` 连续 3 次 `--rerun-tasks` 稳定通过） |

## 构建 / 冒烟记录（最终）
| 项 | 命令 | 结果 | 日志/产物 |
|---|---|---|---|
| 26.4 clean build+test | `./gradlew clean build --console=plain` | **BUILD SUCCESSFUL**；tests=**243**，passed=**242**，skipped=1（DeepSeekE2ETest 无 key），failures=0，errors=0 | `build-26.4.log`、`test-results/` |
| 26.4 GUI 冒烟 | `AIML_GUI_SMOKE=1 ./gradlew runClient` | EXIT=0、`SMOKE COMPLETE`；R1 自动弹屏、返回管理页列表 5 行可见 | `runclient-smoke.log`、`screenshots/2026-12-16_03.39.54 ~ 03.40.01.png`（8 张） |
| 26.3 编译级档案 | `./gradlew -Pmc=26.3 build` | BUILD SUCCESSFUL | `build-26.3.log`、`build-26.3/libs/ai-mod-localizer-1.0.0-mc26.3.jar` |
| 产物 | `build/libs/ai-mod-localizer-1.0.0.jar` | 325399 bytes；sha256 `a4eba5978fca11cf3be880a243c4109ced836b093f9bed651e47e59d8eaf3382`；`build/libs/` 仅此一个 jar | — |

## 说明 / 遗留
- 并发度确认：`AimlGuiClient.translationManager()` 已传 `s.concurrency()`（旧配置缺字段回 3）。现场未出现 `aiml-ai-batch` 线程是因为 pending=50、batchSize=50 → 只有 1 批（`batchCount<=1` 走串行路径），属预期；把 Batch Size 调小到 10~20 后 50 条会拆成 3~5 批并按 并发 3 并行。
- 拆半重试只在**超时**时触发；普通网络失败/校验失败仍按原逻辑重试同一批（不拆）。
- 26.1–26.3 仍仅编译级验证，未实机；本轮仅重验了 26.3。
