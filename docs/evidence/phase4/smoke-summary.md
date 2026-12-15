# Phase 4 GUI 冒烟验收记录

环境：Minecraft 26.4 (未混淆) + Fabric Loader 0.20.1 + Loom 1.19.7 + Java 25，开发客户端 `./gradlew runClient`，并设 `AIML_GUI_SMOKE=1` 启用开发期冒烟支架（仅该环境变量为 1 时生效，正常游玩不触发）。

## 1. 修复前（启动崩溃）
- `runclient-smoke-crash-before-fix.log` / `crash-2026-12-15_23.14.57-client.txt`
- 根因：`AimlGuiClient` 构造函数为 `private`，Fabric `DefaultLanguageAdapter` 反射实例化 entrypoint（client / modmenu）时抛 `IllegalAccessException`。

## 2. 本轮修复
1. `AimlGuiClient()` 改为 `public`（entrypoint 必须 public 无参构造）。其余 entrypoint（`AiModLocalizer`、`AiModLocalizerClient`）为 public 类隐式 public 构造，无同类问题。
2. 截图核验发现的自绘文字全部不可见：26.4 `GuiGraphicsExtractor.text*` 使用 ARGB 并显式 `ARGB.alpha(color)==0 → return`，原代码传 `0xFFFFFF` 等 6 位 RGB（alpha=0）被整段丢弃。已将各 Screen / 条目的文字颜色统一改为 `0xFFRRGGBB`。
3. 布局修正：`ModManagementScreen.ModSelectionList` / `ModDetailScreen.DetailList` 覆写 `getRowWidth()` 放宽行宽（默认 220 导致文字与右侧按钮重叠、长键被截断）；`AISettingsScreen` 行高 24→22、TOP 40→32，避免底部按钮压住 Retry Count 输入框。
4. 冒烟支架：先等待启动加载覆盖层（`mc.gui.overlay() == null && mc.gui.screen() != null`，最多 30s 兜底）再开始，避免截图被 Mojang 标志遮挡；首个界面通过真实客户端命令分发器执行 `/aiml` 打开（标题界面尚未进入世界时 Fabric 的 `ClientCommandRegistrationCallback` 还未触发，故用同一 `registerCommands` 注册到临时分发器验证命令逻辑）。

## 3. 修复后（最终 runclient-smoke.log）
- 启动无崩溃、无 Mod 相关 ERROR；日志出现 6 张截图记录、`SMOKE COMPLETE - stopping client`、`BUILD SUCCESSFUL`、`EXIT=0`。
- `/aiml` → `result=1`，`mc.gui.screen()` 为 `ModManagementScreen`。
- 截图（`screenshots/2026-12-15_23.32.*.png`）：
  1. `23.32.06` ModManagementScreen：标题、顶部三按钮、Mod 列表（名称/ID/版本/覆盖率/状态 + 开始汉化/重新翻译/忽略/详情）清晰可读
  2. `23.32.07` TranslationTaskScreen：标题、「当前无翻译任务」、暂停/继续/取消（禁用态）/返回
  3. `23.32.08` AISettingsScreen：Provider/Base URL/API Key/Model ID/Temperature/Batch/Timeout/Retry 表单 + 测试连接/保存设置/删除凭据/返回，无重叠
  4. `23.32.09` ModDetailScreen（fabric-convention-tags-v2）：总计与命名空间明细、未译键样例、滚动列表
  5. `23.32.10` NewModPromptScreen：「发现未汉化 Mod」+ 名单 + 开始汉化/暂不处理/永久忽略
  6. `23.32.11` 返回 ModManagementScreen（全部页面切换成功）

## 4. 遗留
- `/aiml` 在真实世界内的聊天执行未自动冒烟（需进入存档/服务器后 Fabric 才触发客户端命令树回调）；本轮通过同一注册方法在临时分发器执行验证了命令逻辑本身。
- 超长 Mod 名在列表行内会贴到右侧按钮列（纯视觉细节，文字仍可读）。
- 测试默认无 key：`DeepSeekE2ETest` 跳过 1 个，其余 118 通过。

---

# Phase 4d 返工（独立审查后）记录 — 2026-12-15

## 阻断项修复
- **R1 设置数值校验**：新增纯逻辑 `AiSettingsForm.parse(...)`（Batch Size 1~1000 / Timeout 1~3600 / Retry 0~20 / Temperature 0~2 / Base URL http(s) / Model ID 非空）；`AISettingsScreen` 保存与测试连接前先校验，非法时红字 `GuiState.setError(...)`，不落盘、不构造 `AIConfig`、不联网；`AiSettingsStore.Settings` 紧凑构造器对全部字段夹紧兜底（坏配置文件加载也不会让 `new AIConfig` 抛异常）。测试：`AiSettingsFormTest`(7)、`AiSettingsStoreTest`(+4)。
- **R2 译文落盘**：新增 `AiTranslationStore`（`<translationsDir>/<namespace>/zh_cn.ai.json`，UTF-8 扁平 JSON，旧键保留+同键覆盖，原子替换，损坏旧文件先备份 `.corrupt.bak`，不动 `zh_cn.json`，非法 namespace 拒绝）；新增 `TranslationCoordinator.planNamespaces` 按 `NamespaceInfo.namespace()` 逐个生成请求（不再用 `mod.id()` 当 namespace）；每个 namespace 完成后写盘并调用 `ResourcePackPublisher.publishAndActivate()`。测试：`AiTranslationStoreTest`(6)、`TranslationCoordinatorTest`。
- **R3 队列与取消**：`TranslationCoordinator` 顺序逐个 Mod 执行（单队列，同一时间仅一个），`GuiState` 聚合当前 Mod 全部 namespace 的总条目/完成/失败/批次；`TranslationManager` 移除 `doTranslate` 里的 `cancelled.set(false)`（改为显式 `reset()`，队列开始才 reset），队列中后续请求不会把取消清掉；取消停止后续 namespace/Mod，已成功部分仍写盘。测试：`TranslationCoordinatorTest`(8)、`TranslationManagerTest.cancelPersistsForQueuedRequestAndResetAllowsNewRun`。

## 明显瑕疵修复
- **Y1** Provider 仅列「OpenAI 兼容」一项（移除未实现选项，保存/构造固定 `OPENAI`）。
- **Y3** `ModListEntry` 第二行增加「更新: 未知」占位列（不联网）。
- **Y4** `ModListEntry` 名称与第二行按按钮列左侧可用宽度用「…」截断（`trimWithEllipsis`）。
- **Y5** `AISettingsScreen` 重写：表单区滚轮滚动 + scissor 裁剪 + 滚动条；底栏按钮固定；消息独立一行位于底栏上方，不再压住 Retry Count。
- **Y6** 新增 `AimlGuiClient.switchScreen(...)`：导航/返回清消息；错误与普通消息分色（`GuiState.setError/isErrorMessage`）。
- **Y10** ModMenu 入口拆为独立 `AimlModMenuEntry implements ModMenuApi`（fabric.mod.json `modmenu` entrypoint 指向它），`AimlGuiClient` 不再 implements ModMenuApi；更新 fabric.mod.json description 与 README Phase 4 说明。
- **蓝色项**：J1 任务页展示失败/错误明细（`GuiState.lastErrors`，最多 4 条）；J2 底栏常驻灰字「API Key 仅保存在本次运行内存中…」+ README 说明；J3 测试连接防重入 + 空 key 预检 + 关闭界面后丢弃过期结果；J4 清理无用 `translationCache()` 等；Y2 设置变更时旧任务继续用旧 manager 完成，`translationManager()` 重建前对仍在运行的旧 manager `cancel()`（防失联）；Y8 重新扫描防重入、仅对本次新增未汉化 Mod 弹窗（进入界面时快照 knownModIds）、单次最多 5 个、扫描完成时用户已切屏则不抢占、不覆盖非当前屏；Y9 任务页提示「暂停在当前批次结束后生效」。
- 未做：Y7 忽略名单的 unignore 入口/语义调整（蓝项，本轮未排期）。

## 最终验证
- `./gradlew build`：BUILD SUCCESSFUL。
- `./gradlew test`：tests=149，passed=148，skipped=1（DeepSeekE2ETest 无 key 禁用），failures=0，errors=0。
- `runClient`（`AIML_GUI_SMOKE=1`）：无崩溃、`/aiml -> result=1`、6 张截图（`screenshots/2026-12-15_23.56.31~36.png`）、`SMOKE COMPLETE`、`EXIT=0`；人工查看：Mod 管理显示「更新: 未知」且长名以「…」截断不压按钮；AI 设置为单一下拉 + 对齐表单 + 滚动条 + 底栏提示/按钮分离；任务页/详情页/询问屏正常。
