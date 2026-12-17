# 开发文档（AI Mod Localizer 1.0.0）

## 1. 环境要求
- **JDK 25**（Loom 1.19.7 + MC 26.x 硬性要求；所有档案统一用 JDK 25 运行 Gradle，各档案通过 `options.release` 输出 Java 17/21/25 字节码）；执行 Gradle 前设置 `JAVA_HOME`，不要把本机路径写入仓库。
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
| `./gradlew mcProfile` | 打印当前版本档案摘要（MC/Loader/API/ModMenu/依赖/产物名/build 目录/loom kind/兼容层目录） |
| `AIML_GUI_SMOKE=1 ./gradlew runClient` | 开发客户端 + GUI 冒烟（仅该环境变量为 `1` 生效；仅 26.4 正式支持档案做过实机冒烟） |
| `./gradlew runClient` | 普通开发客户端（不自动退出） |
| `./gradlew -Pmc=26.3 build` | 构建指定 26.x 编译级档案（`build-26.3/libs/ai-mod-localizer-1.0.0-mc26.3.jar`） |
| `./gradlew -Pmc=1.20.1 build` | 构建 legacy 档案（fabric-loom-remap，`build-1.20.1/libs/ai-mod-localizer-1.0.0-mc1.20.1.jar`） |
| `./gradlew -Pmc=1.21.11 build` | 构建 legacy 档案（`build-1.21.11/libs/...-mc1.21.11.jar`） |
| `./gradlew -Pmc=<版本> mcProfile` | 查看该档案摘要 |
| `AIML_DEEPSEEK_API_KEY=... ./gradlew test` | 额外启用 `DeepSeekE2ETest` 真实 API 端到端测试（默认禁用/跳过；不要提交 key） |

`./gradlew test` 期望：全部通过，仅 `DeepSeekE2ETest` 在无 key 时 1 skipped。legacy 档案会自动排除 `DpapiBlobCipherTest`（3 条，Java 17/21 无 FFM DPAPI 实现）。

## 3. 版本配置档案（Phase 6b / Phase 7 扩围）
- 位置：`gradle/mc/<profile>.properties`，默认 `26.4`；`-Pmc=<profile>` 或 `gradle.properties` 里 `mc=<profile>` 切换。现存 24 个档案：1.20.1、1.20.2、1.20.3、1.20.4、1.20.5、1.20.6、1.21、1.21.1、1.21.2、1.21.3、1.21.4、1.21.5、1.21.6、1.21.7、1.21.8、1.21.9、1.21.10、1.21.11、26.1、26.1.1、26.1.2、26.2、26.3、26.4。
- 字段：`minecraft_version`、`loader_version`（开发构建依赖，当前全部档案统一 `0.20.1`）、`fabric_api_version`、`java_release`、`modmenu_version`、`minecraft_depends`、`java_depends`、`loader_depends`（产物 `fabric.mod.json` 的 `fabricloader` 下限；按档案对齐 Fabric API 的传递要求分别设置 0.14.22–0.20.1，26.4 保持 ≥0.20.1——见 `docs/version-compatibility.md` §2.1）、`artifact_suffix`、`loom_kind`（`modern`/`legacy`）、`version_layer`（`src/versions/<layer>/` 目录名）。
- Fabric Loader API 兼容下限：本模组用到的 Loader API（`FabricLoader.getConfigDir()/getGameDir()/getAllMods()`、`ModContainer.getOrigin()/getRootPaths()/getContainingMod()`、`ModMetadata.getType()` 等）自 Loader `0.13.0` 起签名一致；当前公共代码无版本分支、无反射回退。新增 Loader API 调用前请对照 `docs/fabric-loader-compat-matrix.md` 确认最低可用版本。
- `loom_version` 必须留在 `gradle.properties`（`plugins {}` 在脚本求值前读取）；`build.gradle` 的 plugins 块同时 `apply false` 声明 `net.fabricmc.fabric-loom` 与 `net.fabricmc.fabric-loom-remap`，读完档案后按 `loom_kind` 实际应用其一。
- **modern（26.x）**：无 mappings、`implementation`/`compileOnly`/`runtimeOnly` 依赖、无 remapJar；输出 `build/libs`（26.4）或 `build-<profile>/libs/`。
- **legacy（1.20.1–1.21.11）**：`mappings loom.officialMojangMappings()`、`modImplementation`/`modCompileOnly`/`modRuntimeOnly`、Loom 自动 `remapJar`；`jar` 任务产出 `-dev.jar`（devlibs），最终安装包是 `remapJar` 的 `ai-mod-localizer-<version><suffix>.jar`（`build-<profile>/libs/` 只保留这一个可安装 jar）。
- 非 26.4 档案把 `buildDir` 设为 `build-<profile>`，绝不覆盖 26.4 的 `build/libs/` 正式产物。
- `processResources` 展开 `fabric.mod.json` 的 `version / minecraft_depends / java_depends / fabricloader_depends`，已登记为任务输入。
- `modmenu_version` 为空时自动从 client 源集排除 `AimlModMenuEntry.java`（可选依赖降级）。仓库除 TerraformersMC 外，还包含 Nucleoid maven（1.20.4 的 ModMenu 9.2.0 传递依赖 `eu.pb4:placeholder-api`）。
- 主源集按 `loom_kind` 二选一挂载：modern → `src/modern/java`（`DpapiBlobCipher` 的 FFM 实现 + 现代 `PackFormatProvider`）；legacy → `src/versions/legacy-shared/java`（`DpapiBlobCipher` 降级 stub）+ `src/versions/<version_layer>/main/java`（该层 `PackFormatProvider`）。

## 4. 跨版本兼容层
- 源集挂载：`sourceSets.client.java.srcDir("src/versions/${version_layer}/java")`；legacy 另外挂 `src/versions/${version_layer}/main/java` 到 main。
- 兼容层按 **API 代际** 共享（不按每版本复制），当前层划分如下：
  | 层 | 覆盖 MC | 关键差异 |
  |---|---|---|
  | `26.1` | 26.1、26.1.1 | `extractRenderState(g,mx,my,pt)` / `mc.screen` 字段 / `ClientCommands` / 截图跳过 |
  | `26.1.2` | 26.1.2 | 同 26.1 渲染形态 + 截图跳过（现档案独立目录） |
  | `26.2` | 26.2 | `mc.gui.*` + `Screenshot.grab(mc,false)` / 四参渲染 |
  | `26.3` | 26.3 | 同 26.2 形态（现档案独立目录） |
  | `26.4` | 26.4（默认） | 单参 `extractRenderState(g)` / 单参 `extractContent(g,hovered)` |
  | `legacy-1.20.1` | 1.20.1 | `render(GuiGraphics,int,int,float)`；3 参 `mouseScrolled`；`renderBackground(GuiGraphics)` 单参；列表 6 参构造 + `updateSize(w,h,y0,y1)`；`AbstractWidget` 无 `setHeight`；无 `Screenshot.grab(Minecraft,boolean)` |
  | `legacy-1.20.2` | 1.20.2 | Screen 已是 4 参 `mouseScrolled`/`renderBackground(g,mx,my,pt)`；列表仍 6 参构造 + `updateSize(w,h,y0,y1)` |
  | `legacy-1.20.4` | 1.20.3、1.20.4 | 列表 5 参构造，无 `updateSize/updateSizeAndPosition`；布局更新用 `setX(0)/setY(y)/setSize(width,height-y)` |
  | `legacy-1.21.1` | 1.20.5、1.20.6、1.21、1.21.1、1.21.2、1.21.3、1.21.4、1.21.5 | Screen 4 参形态；列表 5 参构造 + `updateSizeAndPosition(w,h,y)`；`WorldVersion.getName()/getPackVersion()->int` |
  | `legacy-1.21.6` | 1.21.6、1.21.7、1.21.8 | 同 `legacy-1.21.1`，仅 `PackFormatProvider` 改用 `WorldVersion.name()/packVersion()->int` |
  | `legacy-1.21.9` | 1.21.9、1.21.10 | Entry 改 `renderContent(GuiGraphics,mx,my,hovered,partialTick)` 且原生有 `getContentX/Y/Right`；`keyPressed(KeyEvent(41,41,0))`；`PackFormatProvider` 用 `PackFormat`（`packVersion()->PackFormat`） |
  | `legacy-1.21.11` | 1.21.11 | 同 `legacy-1.21.9`，仅 `AimlWidgets` 改用 `CycleButton.builder(formatter, Supplier)` 两参（1.21.11 移除了单参重载） |
- 每层 `src/versions/<layer>/java/com/aimodlocalizer/client/version/` 含：`AimlGraphics`、`AimlScreen`、`GuiCompat`、`GuiAccess`、`AimlCommands`、`AimlWidgets`、`AimlSelectionList`、`AimlObjectSelectionList`、`VersionSelectionEntry`、`VersionObjectEntry`；legacy 层另在 `main/java/com/aimodlocalizer/pack/PackFormatProvider.java` 放对应版本的资源包格式解析。
- **公共代码（`src/client`）零版本分支规则**：
  - 自绘文字/矩形/裁剪一律走 `AimlGraphics`（`text`/`centeredText`/`fill`/`enableScissor`/`disableScissor`）；
  - 界面继承 `AimlScreen` 并实现 `renderContent(AimlGraphics,...)`；滚轮交互覆写 `onScroll(mouseX,mouseY,scrollY)`，不要直接覆写 `mouseScrolled`；
  - 按钮等组件手动绘制用 `GuiCompat.renderWidget(widget, g, mouseX, mouseY, partialTick)`；
  - 列表继承 `AimlSelectionList` / `AimlObjectSelectionList`，用 `replaceAll(...)` 与 `updateLayout(width,height,y)`，不要直接调用 `replaceEntries`/`updateSizeAndPosition`/`setHeight`；
  - 列表条目继承 `VersionSelectionEntry` / `VersionObjectEntry` 并实现 `renderEntry(AimlGraphics,...)`；
  - 命令字面量走 `AimlCommands.literal(...)`；`CycleButton` 构造走 `AimlWidgets.cycleButtonBuilder(formatter, initialValue)`；
  - Minecraft 客户端入口走 `GuiAccess.screen/setScreen/overlay/grabScreenshot/pressEscape`；
  - 资源包格式走 `PackFormatProvider.resolveCurrent()`（各档案自行提供实现）。
- **新增 MC 版本的流程**：先在 `gradle/mc/<版本>.properties` 建档案并选最接近的现有 `version_layer` → `./gradlew -Pmc=<版本> build` → 若编译报错定位差异：只影响少数字符串/签名就新建层目录（复制最接近层再改差异文件），并在本表登记。
- 26.4 行为保持：26.4 兼容层将 mouseX/mouseY/partialTick 固定为 0（与原单参签名调用一致）；资源包装配 1.20.1 时 `PackMetadataWriter` 只写 `pack_format`（不写 1.20.2 才引入的 `supported_formats`）。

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
| `src/versions/<layer>/java/.../client/version/` | 跨版本兼容层（见第 4 节；26.x 为每档案目录，legacy 按代际共享） |
| `src/versions/<layer>/main/java/.../pack/PackFormatProvider.java` | legacy 各层的资源包格式解析（`getName/getPackVersion`、`name/packVersion`、`PackFormat` 三种变体） |
| `src/versions/legacy-shared/java/.../ai/DpapiBlobCipher.java` | legacy 凭据降级 stub（`tryCreate()` 返回 null → 内存凭据） |
| `src/modern/java/` | modern 专属主源：`DpapiBlobCipher`（JDK 25 FFM）与现代 `PackFormatProvider` |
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
4. 如需其他版本档案产物：`./gradlew -Pmc=<版本> build`（各自 `build-<profile>/libs/`，26.1–26.3 与 legacy 均标注编译级/未实测）；
5. 核对 `build/libs/` 仅一个 jar：无测试类、无 modmenu 库类、无 `*.dat/*.bak`；`unzip -p build/libs/ai-mod-localizer-<ver>.jar fabric.mod.json` 核对 version/license/depends；
6. 计算 `sha256sum` 记录到验收报告；提交 git。
