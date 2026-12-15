# 版本兼容调研存档（Phase 6a 结论 + 6b 落地）

> 来源：Phase 6a 调研（javap + 临时副本编译实测），Phase 6b 按此实现并验证。目的：为 1.0.0 的多版本档案与跨版本兼容层保留技术依据。

## 1. 版本矩阵（调研实测组合）

| 档案 | MC | Fabric Loader | Fabric API | Java | Mod Menu | depends minecraft | 产物后缀 |
|---|---|---|---|---|---|---|---|
| 26.4（默认） | 26.4 | 0.20.1 | 0.169.4+26.4 | 25 | 22.0.0-rc.1 | `~26.4` | （无） |
| 26.3 | 26.3 | 0.20.1 | 0.169.0+26.3 | 25 | 21.0.3 | `~26.3` | `-mc26.3` |
| 26.2 | 26.2 | 0.20.1 | 0.161.2+26.2 | 25 | 20.0.5 | `~26.2` | `-mc26.2` |
| 26.1.2 | 26.1.2 | 0.20.1 | 0.155.5+26.1.2 | 25 | 18.1.0-beta.2 | `~26.1.2` | `-mc26.1.2` |
| 26.1 | 26.1 | 0.20.1 | 0.145.1+26.1 | 25 | 18.1.0-beta.2 | `~26.1` | `-mc26.1` |

1.21.x 与当前代码使用的 26.x GUI/渲染器/资源包 API 差异过大，1.0.0 明确不支持，不建档案。

## 2. 26.4 vs 26.3/26.2/26.1.x 的 API 差异（调研结论）

1. **Screen 渲染入口签名**
   - 26.4：`Screen.extractRenderState(GuiGraphicsExtractor g)`
   - 26.3 / 26.2 / 26.1.x：`Screen.extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick)`
2. **AbstractWidget 渲染签名**
   - 26.4：`AbstractWidget.extractRenderState(GuiGraphicsExtractor g)`
   - 26.3 / 26.2 / 26.1.x：`AbstractWidget.extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick)`
3. **列表 Entry 内容签名**
   - 26.4：`extractContent(GuiGraphicsExtractor g, boolean hovered)`
   - 26.3 / 26.2 / 26.1.x：`extractContent(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean hovered, float partialTick)`
4. **26.1.x 的 Minecraft 客户端入口**
   - 26.4 / 26.3 / 26.2：`mc.gui.screen()` / `mc.gui.setScreen(screen)` / `mc.gui.overlay()`；`Screenshot.grab(Minecraft, boolean)` 存在
   - 26.1.x：`mc.gui` 无 `screen()/setScreen()/overlay()` → 改用 `mc.screen` 字段 / `mc.setScreen(Screen)` / `mc.getOverlay()`；`Screenshot.grab(Minecraft, boolean)` 不存在
5. 26.4 起游戏未混淆：无 mappings/remapJar；依赖使用 `implementation`，Loom 注入仓库。

## 3. 兼容层实现方案（已落地）

- **版本配置档案**：`gradle/mc/<profile>.properties`（`minecraft_version / loader_version / fabric_api_version / java_release / modmenu_version / minecraft_depends / java_depends / loader_depends / artifact_suffix`）。`gradle.properties` 只保留 `loom_version`（plugins{} 块需在脚本求值前读取）与 `version=1.0.0`。`build.gradle` 通过 `providers.fileContents(...)` 读取选中档案（配置缓存输入），非默认档案把 `layout.buildDirectory` 隔离到 `build-<profile>`，`processResources` 展开 `fabric.mod.json` 的依赖占位符并登记为输入，`jar.archiveFileName` 带后缀，另提供 `mcProfile` 摘要任务。
- **兼容层源集**：`sourceSets.client.java.srcDir("src/versions/${mcProfileName}/java")`；每个档案目录含 5 个类（包 `com.aimodlocalizer.client.version`）：
  - `AimlScreen`：统一基类，子类实现 `renderContent(g, mouseX, mouseY, partialTick)`；26.4 版本覆写单参 `extractRenderState(g)` 传 0 值，低版本覆写 4 参签名传真实鼠标/partialTick；提供 `extractWidgets(...)`（AISettings 滚动视口内 scissor 裁剪时手动调用）与 `renderWidgetsFirst()` 开关。
  - `GuiCompat.renderWidget(widget, g, mouseX, mouseY, partialTick)`：26.4 忽略后三参调用单参，低版本传四参。
  - `GuiAccess.screen/setScreen/overlay/grabScreenshot`：26.4/26.3/26.2 走 `mc.gui` + `Screenshot.grab`；26.1.x 走 `mc.screen/mc.setScreen/mc.getOverlay`，截图能力不存在 → 冒烟跳过截图（返回 false，不影响任何功能逻辑）。
  - `VersionSelectionEntry<T>` / `VersionObjectEntry<T>`：包装 `ContainerObjectSelectionList.Entry` / `ObjectSelectionList.Entry` 的 `extractContent` 签名，子类实现 `renderEntry(g, mouseX, mouseY, hovered, partialTick)`。
- **公共代码零版本分支**：`src/client` 与 `src/main` 不出现版本判断；调用点统一换成 `GuiAccess.*`、`GuiCompat.renderWidget(...)`、`extends AimlScreen`、`extends Version*Entry`。
- 26.4 行为保持：26.4 兼容层将 mouseX/mouseY/partialTick 固定为 0（与原单参签名调用一致），所有 225+ 单测与干净 runClient 冒烟（EXIT=0）在重构后全部通过。

## 4. 验证结果（Phase 6b）

| 命令 | 结果 |
|---|---|
| `./gradlew clean build test`（26.4 默认） | BUILD SUCCESSFUL；229 tests（228 passed + 1 skipped DeepSeekE2ETest，0 failed）；产物 `build/libs/ai-mod-localizer-1.0.0.jar` |
| `AIML_GUI_SMOKE=1 ./gradlew runClient`（26.4） | EXIT=0、7 张截图、R1 自动弹屏；证据 `docs/evidence/phase6/` |
| `./gradlew -Pmc=26.3 build` | BUILD SUCCESSFUL → `build-26.3/libs/ai-mod-localizer-1.0.0-mc26.3.jar` |
| `./gradlew -Pmc=26.2 build` | BUILD SUCCESSFUL → `build-26.2/libs/ai-mod-localizer-1.0.0-mc26.2.jar` |
| `./gradlew -Pmc=26.1.2 build` | BUILD SUCCESSFUL → `build-26.1.2/libs/ai-mod-localizer-1.0.0-mc26.1.2.jar` |
| `./gradlew -Pmc=26.1 build` | BUILD SUCCESSFUL → `build-26.1/libs/ai-mod-localizer-1.0.0-mc26.1.jar` |

**结论**：26.3 / 26.2 / 26.1.2 / 26.1 = 编译级已验证（未实机运行）→ 标注「未验证（编译级）/ 非正式支持」；仅 26.4 正式支持。

## 5. 合规 / 发布清单（调研落盘）

- [x] 默认 26.4 编译/测试/冒烟不回归；非默认档案独立 `build-<profile>`，不污染 26.4 正式 jar。
- [x] `fabric.mod.json` 依赖按档案展开（默认展开结果与 1.0.0 前一致：`>=0.20.1` / `~26.4` / `>=25`）。
- [x] `LICENSE`（MIT，Copyright (c) 2026 AI Mod Localizer Team）、`fabric.mod.json` `license: MIT`、`version: 1.0.0`。
- [x] 产物唯一 `build/libs/ai-mod-localizer-1.0.0.jar`（无 sources jar、无测试类、无 modmenu 库类、无凭据/数据文件）。
- [x] 低版本仅声明「编译级已验证，未实测」，不冒充正式支持。
- [x] `.gitignore` 排除 `build-*/`、`*.dat`、`*.bak`、`*.tmp`、`.env`、`credentials*`、`local.properties`。
