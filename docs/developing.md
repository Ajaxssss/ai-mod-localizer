# 开发文档（AI Mod Localizer 1.0.0）

## 1. 环境要求
- **JDK 25**（Loom 1.19.7 + MC 26.x 硬性要求）；执行 Gradle 前设置 `JAVA_HOME`，不要把本机路径写入仓库。
- Git、可联网（首次会下载 Gradle/Loom/Minecraft 依赖）。
- 示例（Windows Git Bash，本机 JDK 路径按实际替换）：
  ```bash
  export JAVA_HOME="C:/Users/<you>/AppData/Roaming/.minecraft/runtime/java-runtime-epsilon"
  ```

## 2. 常用命令
| 命令 | 作用 |
|---|---|
| `./gradlew clean build test` | 默认 26.4 档案：编译 + 单测 + 打包（`build/libs/ai-mod-localizer-1.0.0.jar`） |
| `./gradlew test` | 仅单元测试（JUnit 5 / Jupiter 6；纯 Java，不启动游戏） |
| `./gradlew mcProfile` | 打印当前版本档案摘要（MC/Loader/API/ModMenu/依赖/产物名/build 目录/兼容层目录） |
| `AIML_GUI_SMOKE=1 ./gradlew runClient` | 开发客户端 + GUI 冒烟（仅该环境变量为 `1` 生效）：等待加载覆盖层消失 → 截自动询问屏 → `/aiml` → 依次打开任务/AI 设置/详情/询问屏并截图 → `mc.stop()`。截图在 `run/screenshots/`，日志在 `run/logs/`。正常游玩不触发 |
| `./gradlew runClient` | 普通开发客户端（不自动退出） |
| `./gradlew -Pmc=26.3 build` | 构建指定版本档案（26.3/26.2/26.1.2/26.1；输出到独立 `build-<profile>/libs/ai-mod-localizer-1.0.0-<suffix>.jar`） |
| `./gradlew -Pmc=26.3 mcProfile` | 查看该档案摘要 |
| `AIML_DEEPSEEK_API_KEY=... ./gradlew test` | 额外启用 `DeepSeekE2ETest` 真实 API 端到端测试（默认禁用/跳过；不要提交 key） |

`./gradlew test` 期望：全部通过，仅 `DeepSeekE2ETest` 在无 key 时 1 skipped。

## 3. 版本配置档案（Phase 6b）
- 位置：`gradle/mc/<profile>.properties`，默认 `26.4`；`-Pmc=<profile>` 或 `gradle.properties` 里 `mc=<profile>` 切换。
- 字段：`minecraft_version`、`loader_version`、`fabric_api_version`、`java_release`、`modmenu_version`、`minecraft_depends`、`java_depends`、`loader_depends`、`artifact_suffix`。
- `loom_version` 必须留在 `gradle.properties`（`plugins {}` 在脚本求值前读取）。
- 非 26.4 档案把 `buildDir` 设为 `build-<profile>`，绝不覆盖 26.4 的 `build/libs/` 正式产物。
- `processResources` 展开 `fabric.mod.json` 的 `version / minecraft_depends / java_depends / fabricloader_depends`，已登记为任务输入（改档案不会命中过期配置缓存）。
- `modmenu_version` 为空时自动从 client 源集排除 `AimlModMenuEntry.java`（可选依赖降级）。

## 4. 跨版本兼容层
- 源集挂载：`sourceSets.client.java.srcDir("src/versions/${mcProfileName}/java")`。
- 每个 `src/versions/<profile>/java/com/aimodlocalizer/client/version/` 含：
  - `AimlScreen`：Screen 基类；公共代码的界面类继承它并实现 `renderContent(g, mouseX, mouseY, partialTick)`，不再直接覆写 `extractRenderState`。AISettings 为滚动视口裁剪覆写 `renderWidgetsFirst()=false` 并在 scissor 内调 `extractWidgets(...)`。
  - `GuiCompat.renderWidget(widget, g, mouseX, mouseY, partialTick)`：统一按钮等组件绘制。
  - `GuiAccess.screen/setScreen/overlay/grabScreenshot`：统一 Minecraft 客户端入口（26.4–26.2：`mc.gui.*` + `Screenshot.grab`；26.1.x：`mc.screen/mc.setScreen/mc.getOverlay`，截图跳过）。
  - `VersionSelectionEntry<T>` / `VersionObjectEntry<T>`：列表条目基类，子类实现 `renderEntry(g, mouseX, mouseY, hovered, partialTick)`。
- **新增界面/条目的规则**：公共代码（`src/client`）不得直接调用 `mc.gui.*`、`Screenshot.grab`、`widget.extractRenderState(...)` 或覆写版本相关签名；一律通过上述兼容层。若使用新的 MC API，先在 26.4 与 26.3/26.1.x 差异上确认并放进版本目录。
- 26.4 变体把 `mouseX/mouseY/partialTick` 固定传 0，保持与重构前单参签名行为一致。

## 5. 模块职责（源码地图）
| 包/目录 | 职责 |
|---|---|
| `src/main/java/com/aimodlocalizer/AiModLocalizer.java` | main entrypoint（日志/Mod id） |
| `src/main/java/com/aimodlocalizer/scanner/` | `ScanEngine/LanguageExtractor/TranslationCoverage` + 模型（真实扫描在 client 的 `ModScanner` 读取 Fabric 已加载 Mod 资源）；只读不改 Mod |
| `src/main/java/com/aimodlocalizer/ai/` | `AIConfig`、`TranslationManager`（分批/重试/超时/暂停取消/每批回调）、`OpenAICompatibleProvider`、`TranslationValidator`、`TranslationCache`、`Throttler`、`PromptRules`；凭据：`CredentialStore`、`BlobCipher`、`DpapiBlobCipher`（FFM DPAPI）、`FileCredentialStore`、`InMemoryCredentialStore` |
| `src/main/java/com/aimodlocalizer/gui/` | 纯 Java 逻辑：`GuiState`、`IgnoreStore`、`AiSettingsStore/Form`、`ModStateStore`、`ModDiffs`、`EffectiveTranslations`、`IncrementalPlanner`、`ModFilters`、`ScanAnalysis`、`TranslationCoordinator`、`AutomationMode/Orchestrator`、`AiTranslationStore`（`zh_cn.ai.json` + `.meta.json`） |
| `src/main/java/com/aimodlocalizer/pack/` | Phase 2 资源包：`TranslationInputLoader`、`NamespaceTranslations`、`ResourcePackGenerator`（声明即权威 + keepPrevious + 原子替换/回滚）、`PackFormatRegistry/Spec`、`PackMetadataWriter` |
| `src/client/java/com/aimodlocalizer/client/` | `AiModLocalizerClient`（后台 `aiml-scan-worker` 扫描 + `CLIENT_STARTED` 发布）、`pack/ResourcePackPublisher`（启用/重载/看门狗/RERUN 补发）、`pack/FallbackProbe`、`scanner/ModScanner` |
| `src/client/java/com/aimodlocalizer/client/gui/` | 界面：`AimlGuiClient`（entrypoint、/aiml、后台分析缓存、自动化应用、R1 挂起询问、冒烟支架）、`ModManagementScreen`、`ModListEntry`、`TranslationTaskScreen`、`AISettingsScreen`、`ModDetailScreen`、`NewModPromptScreen`、`IgnoreChoiceScreen`、`IgnoredModsScreen`、`AimlModMenuEntry`（ModMenu 可选入口） |
| `src/versions/<profile>/java/.../client/version/` | 跨版本兼容层（见第 4 节） |
| `src/test/java/` | 单元/集成测试（设置校验、状态/差异/全局口径/增量规划/编排器三模式、DPAPI/文件凭据、资源包、AI 管理器含 429/重试/取消、协调器每批落盘/续译/重试、150 Mod 性能等） |

## 6. 数据文件位置（运行期，均在 `config/ai_mod_localizer/`）
- `ai_config.json`：非敏感 AI 设置 + 自动化模式（不含 API Key）。
- `ignored_mods.json`：永久忽略名单（临时忽略/本次跳过只在内存）。
- `mod_state.json`：已处理基线档案（版本、各 ns 内容/键哈希、时间戳）。
- `credentials.dat`：Windows DPAPI 密文凭据（`AIMLCRED1\n` + SHA-256 + 密文；损坏/解密失败隔离为 `credentials.dat.corrupt.bak`）。
- `translations/<namespace>/zh_cn.json`（人工，最高优先，模组绝不改/删）、`zh_cn.ai.json`（机译，合并写盘）、`zh_cn.ai.meta.json`（机译源文哈希 sidecar）。
- 游戏目录：`resourcepacks/AI_Mod_Localizer/`（自动生成的资源包）。

## 7. 发布流程（1.0.0）
1. 更新 `gradle.properties` 的 `version` 与 `CHANGELOG.md`；
2. 清理 run 状态（仅本地，`run/` 不入库）：删除 `run/config/ai_mod_localizer/mod_state.json`、`credentials.dat` 后跑冒烟更干净；
3. `./gradlew clean build test`（26.4）确认全绿；`AIML_GUI_SMOKE=1 ./gradlew runClient` 冒烟；
4. 如需低版本档案产物：`./gradlew -Pmc=26.3 build` 等（各自 `build-<profile>/libs/`，标注编译级/未实测）；
5. 核对 `build/libs/` 仅一个 jar：无测试类、无 modmenu 库类、无 `*.dat/*.bak`；`unzip -p build/libs/ai-mod-localizer-<ver>.jar fabric.mod.json` 核对 version/license/depends；
6. 计算 `sha256sum` 记录到验收报告；提交 git。
