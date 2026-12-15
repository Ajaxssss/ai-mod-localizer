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
