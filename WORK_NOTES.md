# AI Mod Localizer · 开发记录（WORK_NOTES）

> 由总监统乾坤汇总维护；每条记录引用对应成员的输入与产出。

## 2026-12-15 - Phase 0 需求沟通与翻译

- **Phase**：Phase 0（需求沟通与翻译，负责：译言者 communication-officer）
- **做了什么**：把甲方原始需求整理为结构化需求文档：一句话结论、三级功能清单（必须做 / 最好做 / 以后做，每项带甲方预期效果）、硬约束清单、可勾选验收条目、待甲方拍板点。
- **关键决策**：本期只搭 Fabric 客户端 Mod 地基并验真；AI / 翻译 / GUI 明确不做。首发 Minecraft 版本由甲方拍板，技术团队只给推荐。
- **遇到的问题**：甲方所述"正式版26.4 / Fabric 0.20.1"与游戏目录的对应关系待技术核实 → 在 Phase 1a 实测确认一致。
- **待办/遗留**：待甲方确认首发版本。

## 2026-12-15 - Phase 1a 环境检测

- **Phase**：Phase 1a（环境检测，负责：总监统乾坤实测）
- **做了什么**：只读检测本机 Java / Gradle / Git / 网络，以及甲方游戏目录 `D:\MC\.minecraft\versions\Fabulously Optimized` 的版本 JSON 与 `mods/`。产出 `docs/environment-report.md`。
- **关键决策**：
  - 游戏目录实测为 Minecraft 26.4 正式版（releaseTime 2026-12-08）+ Fabric Loader 0.20.1 + Java 25 运行时；"正式版26.4 / Fabric 0.20.1"含义确认。
  - 默认 PATH 上是 Zulu JDK 21（不能编 26.x）；改用游戏自带 `java-runtime-epsilon`（Microsoft OpenJDK 25.0.5.1，含 `javac`）作为 Gradle JVM。
  - Gradle：本机无安装，预下载 9.8.2 到 `D:\WorkBuddyTemp\_gradle_dist`，用 JDK 25 实测 `gradle --version` 成功。
  - 网络：Gradle 官方下载会 307 跳 GitHub Releases 导致本机超时 → 用腾讯云镜像。
- **遇到的问题**：`services.gradle.org`、Adoptium API 直连超时；`mirrors.cloud.tencent.com`、`downloads.gradle.org` 可用。
- **待办/遗留**：可选——日后安装独立 JDK 25（非阻塞）。

## 2026-12-15 - Phase 1b 版本矩阵与首发版本推荐

- **Phase**：Phase 1b（版本调研，负责：万鉴识 mc-dev-advisor）
- **做了什么**：从 Fabric Meta / Maven、Mojang 版本 JSON、官方示例仓库、Fabric 博客与文档核实 26.4 / 26.3 / 26.2 / 26.1.x 与 1.21.11 / 1.21.1 的 Java、Loader、Fabric API、Loom、Gradle 版本矩阵；整理 26.1+ 与更早版本的 Loom 配置差异；产出 `docs/version-matrix.md`。
- **关键决策**：
  - 推荐首发 26.4（首选）、26.3（备选）、26.1.2（再备选）；不推荐 26.4.1-rc-2（RC）、1.21.11/1.21.1（旧 remap 体系 + Java 21）。
  - 26.1+：插件 id `net.fabricmc.fabric-loom`，无 mappings、无 remapJar、依赖用 `implementation`；≤1.21.11：`net.fabricmc.fabric-loom-remap` + `mappings` + `modImplementation` + `remapJar`。
  - 固定 Loom `1.19.7` 正式版（官方示例写 `1.19-SNAPSHOT`，当前解析为同一构建）；Gradle 9.8.2；Fabric API `0.169.4+26.4`。
  - 多版本策略：26.1～26.4 共用一套构建模型，后续按 MC 版本开 Git 分支；不拆多模块；1.21.11 等旧体系单独分支。
- **存在的问题**：Loom 1.20.2（maven `<release>`）对 26.4 兼容性未核实 → 首发不用，列为观察项；`0.169.4+26.4.1` 是否引用 26.4.1 新符号未核实 → 不首选。
- **待办/遗留**：甲方确认首发版本。

## 2026-12-15 - Phase 1c 方案翻译与甲方确认

- **Phase**：Phase 1c（方案回译与确认，负责：译言者 communication-officer + 总监）
- **做了什么**：把环境检测与推荐方案翻译成大白话汇报，给出 A/B/C 三个首发版本选项及对甲方的实际影响。
- **关键决策**：甲方通过选项确认 **首发 Minecraft 版本 = 26.4**。版本自此锁定。
- **遇到的问题**：无。
- **待办/遗留**：进入 Phase 2 搭建项目。

## 2026-12-15 - Phase 2 项目搭建、构建与开发客户端验证

- **Phase**：Phase 2（负责：程序元 java-mod-engineer）
- **做了什么**：
  - 在 `D:/WorkBuddyTemp/WorkTop/ai-mod-localizer` 创建标准 Fabric 客户端 Mod 项目：`settings.gradle`、`build.gradle`、`gradle.properties`、完整 Gradle Wrapper（9.8.2）、`src/main`（`AiModLocalizer`）、`src/client`（`AiModLocalizerClient`）、`fabric.mod.json`、`icon.png`、`README.md`、`.gitignore`。
  - `./gradlew build` 成功（首次 15m28s，主要耗时在 Loom 下载 MC 26.4 客户端/服务端与依赖；加图标后增量 1s）。
  - 产物：`build/libs/ai-mod-localizer-0.1.0.jar`（9114 字节，sha256 `c29ed6fe23b21d55a520fd5e36492cfe092fd5eb6bc7903e7b77a2488d5cb89f`）；`ai-mod-localizer-0.1.0-sources.jar`（9291 字节）。jar 含已展开版本号的 `fabric.mod.json`、两个入口点 class、图标，**不含 ModMenu**。
  - `./gradlew runClient` 启动成功进入标题界面并正常退出（`BUILD SUCCESSFUL in 42s`）：日志 `Loading 55 mods:` 含 `- ai_mod_localizer 0.1.0`；两条 entrypoint 日志打出；`Sound engine started`。
- **关键决策**：
  - Wrapper 文件取自官方 `FabricMC/fabric-example-mod@26.4`，仅把 `distributionUrl` 改为腾讯云镜像并加注释（官方地址本机超时），`gradlew.bat` 规范为 CRLF。
  - 为满足"Mod 能在 Fabric Mod 列表显示"的 UI 级验证，`build.gradle` 增加**仅开发运行期** `runtimeOnly "com.terraformersmc:modmenu:22.0.0-rc.1"`（与甲方整合包内版本一致，仓库 `maven.terraformersmc.com`）；不进编译类路径、不进产物 jar、不写进 `fabric.mod.json` depends；README 写明如何移除。
  - 实测确认原版 Fabric（无 ModMenu）标题界面没有 Mod 列表按钮 → 因此引入 ModMenu 做 UI 取证；截图存 `docs/evidence/`。
  - 首次无 icon 时 ModMenu 报 "broken icon" 警告 → 补 128×128 图标与 `icon` 字段后警告消失。
- **遇到的问题**：
  - 首次构建耗时约 12 分钟（Loom 首次拉取 MC 26.4 与依赖）——正常，已写进 README。
  - 加入 ModMenu 后一次 `Could not GET libraries.minecraft.net` 瞬时 DNS 失败，重试即成功。
  - 良性警告：runClient 日志第 1 行 `Class path entries reference missing files: ...\build\resources\client`（`splitEnvironmentSourceSets()` 下 `src/client/resources` 为空、`:processClientResources NO-SOURCE`），实测无影响，未处理。
  - `gradle.properties` 未写 `org.gradle.java.home`（避免把本机路径入库），使用前需自行设置 `JAVA_HOME` 指向 JDK 25，README 已写明。
- **待办/遗留**：
  - 未把产物 jar 拷入甲方整合包的 `mods/`（未获授权改游戏目录）。
  - 仅验证到标题界面与 Mod 列表，未进入世界；未测 `runServer`（本 Mod 声明 client 环境）。
  - 待 Phase 3 审查结果。

## 2026-12-15 - Phase 3 审查、返工与复验

- **Phase**：Phase 3（测试与审查 + 返工，负责：万鉴识 mc-dev-advisor、品鉴行 quality-evaluator；修改：程序元 java-mod-engineer）
- **做了什么**：
  - 技术审查（万鉴识，只读）：结论 **0 项 🔴 阻断**；🟡 建议——wrapper 补官方 `distributionSha256Sum`、补 LICENSE 与 contact；🔵 `.gitkeep` 消告警、收紧 API 约束。核对：构建配置符合 26.4 最佳实践；`environment: client` + `main`+`client` 入口拆分安全；产物 jar 可装入甲方整合包（无 id 冲突、不捆绑 ModMenu、`depends` 均满足整合包 Loader 0.20.1 / Fabric API 0.169.3+26.4.1）。
  - 体验审查（品鉴行，只读）：结论 **0 项 🔴 阻断 / 7 项 🟡 / 7 项 🔵**；5 条验收在开发环境证据范围内 5/5 满足；「拷进整合包后实际显示/启动」标注需甲方实测。主要 🟡：`-sources.jar` 同含 `fabric.mod.json` 有误装成重复 Mod 的风险、README 缺安装章节与 Windows JDK 25 写法、描述为开发者措辞、硬编码版本日志、API 口径、首次欢迎页未写明、ARR 许可证说明。
  - 总监裁定并下派返工（程序元执行）：
    1. `gradle-wrapper.properties` 增加 `distributionSha256Sum=21bd5da2de49b642904077f38c0efdc7778e92b3ed0889392dca61b97e389607`（总监用本机已下载 zip 实算并与官方 `.sha256` 核对；实测全新 GRADLE_USER_HOME 下 Wrapper 从腾讯镜像下载并校验通过）。
    2. 删除 `withSourcesJar()`，`build/libs/` 只保留一个可安装 jar；新增 `src/client/resources/.gitkeep` 并在 `jar{}` 中 `exclude '.gitkeep'`。
    3. `fabric.mod.json` 的 `description` 改为玩家向文案；`AiModLocalizer` 日志去掉硬编码版本号。
    4. README 补「安装到整合包」、Git Bash / PowerShell / CMD 三种 JDK 25 写法、首次 Narrator 欢迎页、Fabric API 口径、纯客户端联机说明、整合包更新提醒、wrapper SHA-256 说明。
  - 未采纳项（记入遗留）：LICENSE 文件与许可证选择、`contact` 链接（属项目所有者决定）；`"fabric-api"` 约束保持 `*`。
- **最终复验结果（程序元实跑，总监复核）**：
  - `./gradlew clean build` → `BUILD SUCCESSFUL in 8s`；`build/libs/` 仅 `ai-mod-localizer-0.1.0.jar`，**9084 字节**，sha256 `6e6f736d97391befa8b531f086e00708010a9272250cb9ecb0a10b672963b5b8`；jar 内含 `fabric.mod.json`（version `0.1.0`、新 description）、`AiModLocalizer.class`、`AiModLocalizerClient.class`、`icon.png`；不含 ModMenu、不含 `.gitkeep`、无 sources 包。
  - `./gradlew runClient` → 进入标题界面并正常退出（`BUILD SUCCESSFUL in 1m 1s`）：日志 `Loading Minecraft 26.4 with Fabric Loader 0.20.1`、`Loading 55 mods:` 含 `- ai_mod_localizer 0.1.0`；main 日志 `[AI Mod Localizer] main entrypoint initialized (mod id: ai_mod_localizer)`；client 日志 `[AI Mod Localizer] client entrypoint initialized (environment: CLIENT)`；`Sound engine started`；`Stopping!`；`missing files` 警告计数 0。
  - Mod Menu 截图（`docs/evidence/modmenu-list-ai-mod-localizer.png`）显示 `AI Mod Localizer [Client] v0.1.0 / By AI Mod Localizer Team` 与新描述；标题截图 `docs/evidence/title-55mods.png` 显示 `Minecraft 26.4 (55 Mods)` 与 Mods 按钮。
  - `./gradlew --stop` 已执行，无残留 java / Minecraft 进程。
- **关键决策**：
  - 去掉 sources jar 而非仅靠文档提醒（消除误装成重复 Mod 的失败模式）；`.gitkeep` 只为消除开发期告警，打包时排除。
  - 许可证与 `contact` 不在本期替所有者拍板，作为发布前待定项列入验收报告。
- **遇到的问题**：
  - 加 `.gitkeep` 后 Loom 首次把该空文件并入 jar（9224 字节）→ 用 `jar { exclude '.gitkeep' }` 排除，产物 9084 字节。
  - 既有旧截图中的描述文案已过时 → 最终轮重新截图并覆盖 `docs/evidence/`。
- **待办/遗留**：
  - 需甲方实测：把 `ai-mod-localizer-0.1.0.jar` 拷入 `D:\MC\.minecraft\versions\Fabulously Optimized\mods\` 后启动，确认 Mod 列表中可见并与整合包现有 38 个模组共存（未获授权由团队修改游戏目录）。
  - 发布前待定：许可证（当前 `All-Rights-Reserved`）、`contact`（homepage / sources）。
  - 下一阶段（AI / 翻译 / GUI）启动前：先定入口（Mod Menu 配置入口/快捷键）、首次无 API Key 引导、文本覆盖范围与隐私说明、`lang` 文件、Fabric API 版本对齐策略。

## 2026-12-15 - Phase 1 Fabric Mod Scanner（首轮中断后补做完成）

- **Phase**：Phase 1（负责：译言者 communication-officer 需求翻译、万鉴识 mc-dev-advisor API 调研、程序元 java-mod-engineer 实现与验证）
- **做了什么**：
  - 需求翻译：产出结构化需求（必须做 7 项、硬约束、可验证验收条目、4 个口径待定项）。
  - API 调研（只读，javap loader 0.20.1）：`FabricLoader.getAllMods()`、`ModContainer#getRootPaths/getContainingMod/getOrigin`、`ModOrigin.Kind{PATH,NESTED,UNKNOWN}`、`ModMetadata` 字段与缺失默认值；dev 环境 root 是目录、生产单 jar/嵌套 jar root 是 ZipFileSystem 根；嵌套 jar 由 Loader 解到 `run/.fabric/processedMods/`。
  - 实现（纯 Java 内核 `src/main/java/com/aimodlocalizer/scanner/`，Fabric 适配层 `src/client/java/com/aimodlocalizer/scanner/`）：
    - 模型：`ModInfo`、`NamespaceInfo`、`LanguageEntry`、`TranslationStatus`（COMPLETE/PARTIAL/UNTRANSLATED/NO_ENGLISH/NO_LANGUAGE_FILES）、`ScanIssue`、`ModInput`、`ScanResult`（统一扫描结果，供 GUI）。
    - `TranslationCoverage`（纯函数）、`LanguageExtractor`（多 namespace、逐 root/逐文件 try/catch、Gson 解析 + 嵌套扁平化、严格 UTF-8、只读不关 FS）、`ScanEngine`（逐 Mod 失败隔离、排序、聚合、计时）、`ModScanner`（Fabric 适配）、`ScanLogger`（summary / mod / namespace / issue 四类日志行）。
    - `AiModLocalizerClient` 初始化时执行扫描，保存 `getLastScanResult()` 供后续 GUI/Phase 2 使用；整段 try/catch(Throwable) 保底不崩游戏。
    - `build.gradle` 增加 JUnit 6.1.3 测试依赖与 `useJUnitPlatform()`；Gson 由 MC 传递提供（2.15.0），未新增运行期依赖。
- **覆盖率口径（总监拍板）**：分母 = en_us 扁平化键数；`translated` = zh_cn 有该键 && 值非空白 && 值 ≠ 英文值；`untranslated = en − translated`（细分 missing / empty / sameAsEnglish）；zh_cn 多余键只计 `extraChinese` 不进分母；coverage = translated / en，en=0 时为 N/A。**不得仅凭 zh_cn.json 存在判定**。
- **实测结果（程序元实跑，总监复核）**：
  - `./gradlew test`：`LanguageExtractorTest` 12 + `ScanEngineTest` 7 + `TranslationCoverageTest` 9 = **28 tests / 0 failures / 0 errors / 0 skipped**。
  - `./gradlew build`：`BUILD SUCCESSFUL`；`build/libs/` 仅 `ai-mod-localizer-0.1.0.jar`（44572 字节，sha256 `7fa6ee04b5414b28d839ea732bbbc1545fa6a3af155d0121724e39fb856ecbaf`）；jar 内不含 junit / gson / modmenu / 测试类。
  - `./gradlew runClient`：`scan summary | mods=55 (types={builtin=2, fabric=53}, origins={NESTED=1, PATH=54}) withLanguage=9 namespaces=9 enKeys=9559 translated=661 untranslated=8898 coverage=6.91% issues=0 duration=106ms`；55 行 `scan mod`、9 行 `scan namespace`。
  - 实测覆盖 6 类样本：内置 `minecraft 26.4` / `java 25`；`fabricloader 0.20.1`；fabric-api 各模块；普通 jar `modmenu 22.0.0-rc.1`（en=170、translated=148、sameAsEnglish=22、coverage=87.06%）；嵌套 jar `placeholder-api 3.2.0+26.3`（origin=NESTED，parent=modmenu）；开发目录 Mod `ai_mod_localizer 0.1.0`。
  - 独立对账（Python zipfile+json，独立实现扁平化/口径）：`modmenu` 与 `fabric-convention-tags-v2` 的 en/translated/missing/empty/sameAsEnglish/extraChinese/coverage 与扫描日志逐项一致。
  - 说明：`minecraft` 内置容器 dev 两个 jar 里 `assets/minecraft/lang/` 仅 `en_us.json`（8805 键）与 `deprecated.json`，无 zh_cn，按口径为 UNTRANSLATED；`fabric-creative-tab-api-v1` 的 namespace 为 `fabric`，印证 namespace 取自 `assets/` 目录名而非 modid。
- **关键决策**：
  - 内核（main，纯 Java）与 Fabric 适配（client）分层，JUnit 只测内核；多 root 同名文件 first-wins。
  - 覆盖率规则落为纯函数 + 28 个单测；失败隔离在内核引擎与适配层双层 try/catch。
- **遇到的问题**：
  - 第一次派发的实现工作因会话中断未落盘（`src` 下无 scanner 文件）→ 总监重新派发后一次性完成。
  - 真实环境本轮 0 issue，`scan issue |` 日志行仅由代码与单测覆盖（未在真实日志出现）。
- **待办/遗留**：
  - 真实 Mod 中带语言的 9 个 Mod 均只有 1 个 namespace，「单 Mod 多 namespace」仅由单测夹具覆盖。
  - `minecraft` 内置容器只扫 jar 根（dev jar 无 zh_cn）；如需纳入资源索引中的正式语言文件需另行设计。
  - 扫描在客户端初始化渲染线程同步执行（106ms）；未做异步化。
  - Phase 1 的独立审查并入 Phase 2 审查环节（由万鉴识/品鉴行一并复核）。

## 2026-12-15 - Phase 2 Resource Pack Generator

- **Phase**：Phase 2（负责：译言者 communication-officer 需求翻译、万鉴识 mc-dev-advisor 资源包机制调研与技术审查、程序元 java-mod-engineer 实现/返工/验证、品鉴行 quality-evaluator 体验审查）
- **需求翻译**：结构化需求（必须做 8 项、硬约束、14 条验收、口径推荐：人工译文不被覆盖、本期只以外部 zh_cn.json 为输入、生成日志/清单、F3+T 或重进游戏验收重载）。
- **调研（只读，javap 本机 26.4 client jar + Fabric API + Wiki）**：
  - 26.4 资源包格式 `104.0`；`pack.mcmeta` 必须写 `min_format`/`max_format`（旧写法 `pack_format` 只对格式 ≤64 有效），`description` 必填，UTF-8 无 BOM。
  - 版本→格式注册表：1.21.1→34、1.21.4→46、1.21.5→55、1.21.6→63、1.21.7/1.21.8→64（Legacy：`pack_format`+`supported_formats`）；1.21.9/1.21.10→69.0、1.21.11→75.0、26.1/26.1.1/26.1.2→84.0、26.2→88.0、26.3→97.1、26.4→104.0（Modern：`min_format`/`max_format`）。
  - 运行时：`SharedConstants.getCurrentVersion().name()`、`.packVersion(PackType.CLIENT_RESOURCES)`（`PackFormat.major()/minor()`）。
  - 目录包 id = `file/AI_Mod_Localizer`；`options.resourcePacks` **越靠后优先级越高**（UI 显示相反）→ 置顶 = 放末尾。覆盖链：vanilla → Fabric/mod 资源包 → 用户资源包。语言：en_us 先加载、zh_cn 逐键覆盖，缺键自动回退 en_us；`zh_cn.json` 文件名不变。
  - 重载：`Minecraft.reloadResourcePacks()` → `CompletableFuture<Void>`，须渲染线程；失败时游戏 `rollbackResourcePacks` 会清空 `options.resourcePacks`；`Options.resourcePacks`/`updateResourcePacks`/`loadSelectedResourcePacks`/`save`、`Minecraft.getResourcePackRepository()`（`reload/addPack/removePack/...`）可用。
- **实现**：
  - 内核 `src/main/java/com/aimodlocalizer/pack/`：`PackFormatSpec`（Legacy/Modern）、`PackFormatRegistry`（含 26.x 补丁前缀回退，未知返回 empty）、`PackMetadataWriter`、`NamespaceTranslations`、`TranslationInputLoader`、`ResourcePackGenerator`（合并优先级 **新 human > 旧包已有 > 新 generated**，旧键/旧 namespace 保留；暂存 `.aiml-staging-*` 在 resourcepacks 外；回读校验；旧包移 `.aiml-backup-*` 后换入、失败回滚；失败返回 success=false 不抛）。
  - 客户端 `src/client/java/com/aimodlocalizer/pack/`：`PackFormatProvider`（注册表未收录时按运行时 PackFormat 兜底 + WARN）、`FallbackProbe`、`ResourcePackPublisher`（启动时读 `config/ai_mod_localizer/translations`，发布到 `resourcepacks`，维护 `options.resourcePacks` 把 `file/AI_Mod_Localizer` 放末尾并剔除 required 内置包，save 后 `reloadResourcePacks()`；无 translations 目录则 no-op；失败只记 error）。`AiModLocalizerClient` 注册 `ClientLifecycleEvents.CLIENT_STARTED` 挂载。
  - 输入约定：`<gameDir>/config/ai_mod_localizer/translations/<namespace>/zh_cn.json`（人工，最高优先）+ 可选 `zh_cn.ai.json`（机器/AI，低优先），扁平 JSON；输出：`<gameDir>/resourcepacks/AI_Mod_Localizer/`（`pack.mcmeta` + `assets/<ns>/lang/zh_cn.json`，只写有译文的键）。README 已写明。
- **关键决策**：
  - 26.4 只写 `min_format:[104,0]` + `max_format:104`（整数=104.*）；Legacy 版本写 `pack_format`+`supported_formats:[n,n]`；两族由 `PackFormatSpec` 独立管理。
  - 实测发现 `options.updateResourcePacks(repo)` 会把 Fabric 的 required 内置包 `vanilla` 写进 `options.resourcePacks`（污染）→ 改为直接维护 `options.resourcePacks`（保留用户普通包、剔除 `pack.isRequired()` 内置包、去旧 `file/AI_Mod_Localizer` 后追加到末尾）→ `loadSelectedResourcePacks(repo)` → `save()` → `reloadResourcePacks()`。
  - 人工/机器双文件与合并优先级（human > prev > generated）作为「保留已有人工翻译 + 支持更新」的落地口径；未译键不写入生成文件，由游戏回退 en_us。
  - 自动流程以「translations 目录存在」为触发条件，不存在则完全 no-op（不影响既有行为）。
- **实测结果（程序元实跑，总监复核）**：
  - 第 1 版：55/0/0/0 测试；jar 87732B；两轮 runClient：第 1 轮 Mods 界面标题「模组【测试】」；第 2 轮标题「模组【测试·第2轮】」+ Mod 菜单描述「【AI】用于查看已安装模组列表的模组菜单。」（来自 zh_cn.ai.json），旧键 search 保留、generated 未覆盖人工；`options.txt` 干净 `["file/AI_Mod_Localizer"]`；回退探针 `equalsEnglish=true`；modmenu jar sha256 全程 `5ab6a8f3…` 未变；原始证据 `docs/evidence/phase2/`。
  - Phase 2d 返工后：测试 **60/0/0/0**（新增 5 个：回滚路径 seam 注入失败后旧包逐字节恢复+无残留、备份清理失败仍成功、max_format 数组规则等）；`clean build` 两次一致，jar **90755 字节** sha256 `47de8c8e98a9836f7a9247869b3030856d08c7439179b6e28693971885a814e2`；runClient 复验：probe 行含 `lang=zh_cn … equalsEnglish=true`，重载完成 87s 后检查（`pack reload success=true` 21:42:56 → `Stopping!` 21:44:23）无 timeout 行，正常退出，`options.txt` 保持干净。
  - 终批返工（体验审查 🟡 + 🔵-5/11）：`ResourcePackPublisher` 增加 skipped INFO 日志（`translations-dir-missing [note=existing-pack-remains-enabled]` / `no-usable-inputs`）、看门狗与 `whenComplete` 用 `compareAndSet` 抢占避免双日志、`reloadResources()` javadoc 标注不参与 single-flight；README 补 4 条日常行为（每次启动重新置顶启用、重建只保留 `pack.mcmeta` 与 `zh_cn.json`、删 translations 后旧包仍启用及清理方法、启动后约 4s 额外重载）。最终：测试仍 **60/0/0/0**；`clean build` 两次一致，jar **90930 字节** sha256 `556320944fef45dc3cd19d069501be19138c5337636aaa6d45087543e71d63c0`；runClient 正常流程（publish/activate/reload success/probe lang=zh_cn）与无 translations 流程（`skipped reason=translations-dir-missing note=existing-pack-remains-enabled`，不重载，正常进出标题界面）均通过；`options.txt` 仍为 `["file/AI_Mod_Localizer"]`、`lang:zh_cn`；夹具已还原。
- **技术审查（万鉴识）**：**通过，无阻断**。已采纳并返工：重载超时 watchdog（30s）+ single-flight；生成器回滚路径补测 + `PackFileOps` seam；`FallbackProbe` 排除 builtin、带 `lang=` 并处理无候选；`Modern.maxMinor` 与 writer 一致；README 纠正过时表述。登记未做：非 26.4 版本注册表实机抽测、builtin 是否计入全局覆盖率口径（现按全部已加载 Mod 汇总）、多 root 同名文件 first-wins 边缘情况。
- **遇到的问题**：
  - `options.updateResourcePacks` 污染（见关键决策）。
  - 第 1 轮 runClient 运行期间桌面外部操作打开了资源包选择界面，触发额外一次 reload 并把 `vanilla` 写回 options（外部干扰，非本模组逻辑）；第 2 轮无干扰，作为最终干净证据。
  - F3+T 热重载未取到证据（合成按键 GLFW 无响应）；以两轮启动各自动重载成功 + 第 1 轮外部误触发的额外重载未崩作为重载证据。
  - 第 1 轮实现被会话中断未落盘（`src` 无 `pack/`），重新派发后完成。
- **待办/遗留**：
  - `runClient` 实测只在 dev `run/` 进行；甲方真实整合包 `D:\MC` 未动（需甲方实测）。
  - single-flight 跳过分支与 30s 超时分支无法在正常流程自然触发，仅经代码路径审查与正常路径验证。
  - Phase 2d 体验审查（品鉴行）：**0 阻断、4 🟡、8 🔵**；逐条复核技术返工的 5 项均通过（watchdog、single-flight、回滚 seam 单测、probe 带 `lang=`/排除 builtin、README 修正），证据链数字与归档文件逐字节一致。🟡 均为不阻断的文档/日志项：发布侧 no-op 静默无日志、删除 translations 后旧包仍启用未说明、每次启动重新置顶追加与重建只保留 pack.mcmeta + zh_cn.json 未写明、证据目录缺测试计数汇总。🔵 中已顺手处理的：看门狗与完成回调竞态（`compareAndSet` 抢占）、`reloadResources()` javadoc 标注不参与 single-flight；其余登记（部分翻译 ns 不参与回退探针、失败分支仅代码+单测覆盖、启动后约 4s 额外重载、非 26.4 注册表版本未实机抽测等）。

## 2026-12-15 - Phase 3 AI Translation Engine

- **Phase**：Phase 3（负责：译言者 communication-officer 需求翻译、程序元 java-mod-engineer 实现/返工、品鉴行 quality-evaluator 独立审查；总监统乾坤做规格决策与验收）
- **需求翻译**：结构化需求——统一 `AIProvider` 接口（`OpenAICompatibleProvider` 首发 + 三个 stub）、可配置 provider/Base URL/API Key/模型/温度/Max Tokens/超时/重试/批大小；`TranslationManager`（分批/异步/队列/取消/重试/超时/限流/进度，绝不在主线程网络 IO）；提示词规则（简体中文、只翻值保留 key、保留 `§` 码/`%s`/`%1$s` 占位符/换行、只输出 JSON）；`TranslationValidator`（key 集合一致、占位符一致、失败重试不覆盖官方译文）；`TranslationCache`（modId/namespace/key/源 hash/模型/提示词版本，跳过已译、源变重译、保护手工编辑）；安全（key 不落日志/明文、DPAPI 凭据库、超时、不上传无关文件）；真实 API 验收 + mock 验收。
- **Phase 3a 调研替代**：原计划 mc-dev-advisor 远程调研因子代理命中 HTTP 429 限流失败；经甲方拍板跳过远程重跑，由总监基于需求文档 + 已掌握环境事实（Java 25 自带 `java.net.http.HttpClient`/`jdk.httpserver`、本机无任何 API 凭据）直接产出实现规格，用本地 mock 服务器做确定性验收。
- **实现（`src/main/java/com/aimodlocalizer/ai/`，16 文件，未改动 Phase 0/1/2）**：`AIProvider`（异步接口）+ `AIProviderType`（OPENAI/ANTHROPIC/GEMINI）+ `AIConfig`（toString 脱敏 apiKey）+ `OpenAICompatibleProvider`（完整，JDK HttpClient 异步/超时/取消）+ 三个 stub + `PromptRules`（内建提示词 + PROMPT_VERSION 入缓存键）+ `TranslateBatchRequest/Result` + `TranslationValidator` + `TranslationCache`（SHA-256 源 hash、JSON 落盘）+ `TranslationManager`（daemon 线程池、分批、cancel、重试、限流、进度回调）+ `CredentialStore`/`InMemoryCredentialStore`（DPAPI 接入点注释）+ `Throttler`。
- **测试（`src/test/java/com/aimodlocalizer/ai/`）**：33 个；含 `MockOpenAiServer`（JDK HttpServer 起本地 OpenAI 兼容端点）驱动 `TranslationManagerTest` 集成测试——真实 HTTP 往返、key/占位符保留、失败重试、超时、cancel、缓存命中不二次联网。
- **关键决策**：
  - Phase 3a 不重跑远程调研（429 限流 + 事实已掌握），直接进实现；真实 API 验收（#20）阻塞，甲方选择「先 mock 验收、真实 DeepSeek API 后补」。
  - 首轮提交因项目原先无 `.git` 仓库，实现者 `git init` 做了初始提交（含全部既有文件 + 新代码），属唯一额外动作，已确认无害。
- **Phase 3d 独立审查（品鉴行 quality-evaluator）**：核心功能/主线程约束/安全主路径/缓存语义均成立，93 测试全绿可信；报 2 项 P2 需返工：① `TranslationValidator` 占位符只比对多重集合不校验顺序，`%s %d`→`%d %s` 会放行，与 PromptRules「顺序一致」矛盾；② `OpenAICompatibleProvider` 用 `.handle()` 折叠超时为普通 failure，导致 `TranslationManager` 的 TimeoutException 分支不可达（死代码）。总监决策方向 a（收紧 validator）+ 让 provider 带可识别超时标记。
- **返工（commit 64650e3）**：P2-1 新增 `INDEXED_PLACEHOLDER(%N$X)`/`UNINDEXED_PLACEHOLDER(%X)` 两个 pattern，无索引占位符按序比对、有索引可重排、`%%` 按数量；PromptRules 措辞对齐、PROMPT_VERSION v1→v2。P2-2 `TranslateBatchResult` 新增 `timedOut` 字段 + `timeout()` 工厂，provider 检测 `HttpTimeoutException` 返回 timeout 结果，manager 按 `result.timedOut()` 分流「超时（>Ns）」vs「翻译失败」。顺手补 `ThrottlerTest`(3)、`AIConfigTest`(2)。终态 **103/103 测试全绿**（总监独立重跑核验：0 失败 0 错误）。
- **遇到/遗留**：
  - P3 未处理（登记后续）：非 2xx 响应体清洗（防网关错误回显请求头泄漏 apiKey）、cancel 排队竞态（`cancelled.set(false)` 会清掉排队期 cancel）、`TranslationCache` entries 线程安全文档化、Throttler disabled 路径、校验失败重试集成测试、`get` 兜底超时路径测试。

## 2026-12-15 - Phase 3c 真实 DeepSeek API 验收

- **Phase**：Phase 3c（真实 API 验收；甲方提供 DeepSeek API Key，总监统乾坤先 curl 冒烟、后注入 key 跑项目 e2e；程序元 java-mod-engineer-2 编写/修复 e2e 测试）
- **curl 冒烟（总监）**：`POST https://api.deepseek.com/chat/completions`（`deepseek-chat`）→ HTTP 200；中文输出正确（Game→游戏、Diamond→钻石、Teleported %s to %s→已将%s传送至%s）；key 保留、`%s`/`%1$s` 占位符保留、只输出 JSON。观察：请求 `deepseek-chat` 被路由到 `deepseek-flash`（该 key 关联模型），功能正常。
- **e2e（`DeepSeekE2ETest.java`，commit be51956 → 修复 73063e2）**：用项目真实代码 `OpenAICompatibleProvider` + `TranslationManager` 连真实 DeepSeek，断言 success、中文输出、key 集合一致、占位符/格式码/换行保留（复用 `TranslationValidator`）、缓存命中（二次不联网）。key 只从环境变量 `AIML_DEEPSEEK_API_KEY` 读，`@EnabledIfEnvironmentVariable` 默认 disabled（缺 key 不失败）；baseUrl/model 无凭据。
- **关键发现（有价值）**：首轮 e2e 因测试键 `"Kill %s with %d damage"` 同句混排两个不同类型无索引占位符（%s + %d），真实 DeepSeek 翻译成中文时交换顺序（输出 %d 在前 %s 在后），**被 TranslationValidator 正确拦截**（重试 2 次后失败、errors 记录「占位符不一致」）——实证 P2-1 返工（收紧顺序校验）在真实模型下确实必要且生效。修复：把易错键换成 5 个稳定键（单个 %s / 单个 %d / 有索引 %1$s %2$s / §x 格式码 / \n 换行），e2e 只验证端到端翻译与保留物，顺序一致性拦截交由 `TranslationValidatorTest` 确定性单测覆盖。
- **终态验收结果**：注入真实 key 重跑 e2e → `tests=1 failures=0 errors=0`，真实 HTTP 往返 1.038s，5 键全译成功、校验通过、缓存命中。默认 `./gradlew test` 103 passed + 1 skipped（e2e disabled），0 失败 0 错误。
- **关键决策/结论**：真实 API 端到端（项目程序路径兼容 DeepSeek OpenAI 兼容协议）验收通过；key 全程仅经环境变量传递，未落盘/未进 git/未进日志。
- **遗留**：API Key 由甲方持有，本仓库与日志未存任何凭据；`deepseek-chat` 实际路由到 `deepseek-flash` 需甲方留意（如需指定模型可在配置里改 model）。

## 2026-12-15 - Phase 4d GUI 返工（审查后修复）

- **返工范围**：R1 设置校验（客户端崩溃）、R2 译文落盘（核心闭环）、R3 多 Mod 队列/取消失效 3 阻断 + Y1/Y3/Y4/Y5/Y6/Y10 必改 + J1/J2/J3/J4/Y2/Y8/Y9 蓝项；Y7 未做。
- **新增（main）**：`gui/AiSettingsForm`（表单纯校验）、`gui/AiTranslationStore`（zh_cn.ai.json 合并写盘/损坏备份/原子替换）、`gui/TranslationCoordinator`（按 namespace 规划 + 多 Mod 顺序队列 + 聚合进度 + 取消停止队列 + 失败/取消仍写成功部分）；`TranslationManager` 去掉 doTranslate 隐式清 cancelled、新增显式 `reset()`；`GuiState` 增错误消息标志与 lastErrors；`AiSettingsStore.Settings` 紧凑构造器全字段夹紧。
- **新增（client）**：`gui/AimlModMenuEntry`（ModMenuApi 独立入口，避免无 ModMenu 时 NoClassDefFoundError）；`AimlGuiClient` 改为委托翻译队列（submitTranslations/pause/resume/cancelTranslation、switchScreen 清消息），不再 implements ModMenuApi；`AISettingsScreen` 重写（单 Provider、校验、滚轮滚动、底栏提示）；`ModListEntry` 更新列+截断；`ModManagementScreen` 重扫防重入/只弹新增；`TranslationTaskScreen` 取消走队列并展示错误明细；`NewModPromptScreen` 一次提交整批并显示消息。
- **测试**：119 → 149（+30）：AiSettingsFormTest 7、AiTranslationStoreTest 6、TranslationCoordinatorTest 8、AiSettingsStoreTest +4、GuiStateTest +2、TranslationManagerTest +1、其余 +2 计入（详见 docs/evidence/phase4/test-counts.txt）。最终 `./gradlew test`：tests=149, passed=148, skipped=1, failures=0；build 成功；runClient 冒烟 EXIT=0。
- **遗留**：Y7 unignore 入口未做；`/aiml` 真实世界聊天执行仍未自动冒烟（标题界面仅验证同一 registerCommands 逻辑）。

## 2026-12-15 - Phase 4 Minecraft GUI（三界面 + 详情 + 询问弹窗）

- **Phase 4.0 需求翻译（译言者 communication-officer）**：结构化需求文档（必须做：三页 + 询问弹窗 + 通用 UI 约束；验收 12 条）+ 6 项待拍板。**甲方拍板**：① GUI 入口 = 客户端命令 `/aiml` + ModMenu 配置按钮双入口；②「是否存在更新」= 本期占位「未知/待定」，联网查询后置。
- **Phase 4a GUI 技术调研（万鉴识 mc-dev-advisor，本机 javap 反编译 26.4 client jar，未联网）**：**26.4 渲染管线大改**——无 `GuiGraphics`/`DrawContext`，改为 `GuiGraphicsExtractor` + `extractRenderState(GuiGraphicsExtractor)`；组件/Entry 的 `render` 改为 `extractContent`；`init(int,int)` 为 final 覆写 `init()`；按钮 `Button.builder(...).bounds(...).build()`；文本框 `EditBox`；滑块 `AbstractSliderButton`；下拉 `CycleButton`；滚动列表 `ContainerObjectSelectionList`；`ConfirmScreen(BooleanConsumer,...)`；打开入口 `/aiml`（ClientCommandRegistrationCallback）+ ModMenu `ModMenuApi`（需 compileOnly）；后台更新用 `mc.execute`。
- **Phase 4b 实现（程序元 java-mod-engineer，commit b41eaf9 / 返工 30724f6）**：
  - client GUI：`AimlGuiClient`（入口/命令/单例）、`ModManagementScreen`、`ModListEntry`、`TranslationTaskScreen`、`AISettingsScreen`、`ModDetailScreen`、`NewModPromptScreen`、`AimlModMenuEntry`（ModMenu 独立入口）。
  - main 逻辑：`GuiState`、`IgnoreStore`、`AiSettingsStore`、`AiSettingsForm`、`AiTranslationStore`、`TranslationCoordinator`；`TranslationManager` 扩展 pause/resume/force + 显式 reset。
  - 构建/资源：`build.gradle` 加 `compileOnly modmenu`；`fabric.mod.json` 加 client+modmenu entrypoints（modmenu → AimlModMenuEntry）。
- **Phase 4c 冒烟（runClient，AIML_GUI_SMOKE=1）**：6 张截图 23.56.31~36 依次 Mod管理 → 翻译任务 → AI 设置 → 详情 → 询问弹窗 → 返回；`/aiml` result=1；SMOKE COMPLETE / BUILD SUCCESSFUL / EXIT=0。证据 `docs/evidence/phase4/`。
- **Phase 4d 独立审查（品鉴行 quality-evaluator）**：结论**需返工**（3 阻断 🔴 + 10 🟡 + 5 🔵）。→ 返工（30724f6）修复：R1 设置数值校验 + 坏配置夹紧；R2 译文落盘 `<config>/ai_mod_localizer/translations/<ns>/zh_cn.ai.json`（按 `NamespaceInfo.namespace()` 分组、合并写、原子替换、损坏备份）+ 调 `ResourcePackPublisher.publishAndActivate()`；R3 `TranslationCoordinator` 多 Mod 顺序队列 + 聚合进度 + 取消停队列 + 失败仍写成功部分；Y1 单 Provider「OpenAI 兼容」；Y3「更新：未知」列；Y4 长名截断；Y5 设置页滚动/消息不压输入框；Y6 切屏清消息；Y10 拆 `AimlModMenuEntry` 避免无 ModMenu 的 NoClassDefFoundError（description 同步更新）；J1-J4/Y2/Y8/Y9 一并修。Y7 unignore 入口未做。
- **独立核验（总监统乾坤）**：`./gradlew test --rerun-tasks` → **tests=149, passed=148, skipped=1（DeepSeekE2ETest 无 key）, failures=0, errors=0**；commit `30724f6` 存在、工作区干净；抽查 R1/R2/R3/Y10 代码均落实 + publishAndActivate 调用在；截图人工核验：Mod 管理显示「更新: 未知」、长名省略号不压按钮、长列表可滚；AI 设置单一下拉、API Key 显示「未设置」不回显、提示「仅保存在本次运行内存中」、有滚动条、底栏按钮不压输入框。
- **关键决策**：
  - 渲染/UI 全部按 26.4 新管线（`extractRenderState`/`GuiGraphicsExtractor`/ARGB 文字色 `0xFFRRGGBB`）。
  - GUI 与后台翻译：翻译走 `TranslationCoordinator` 队列（daemon 线程），UI 只读 `GuiState` 快照、`mc.execute` 回主线程；译文落盘 `zh_cn.ai.json` 后调 `ResourcePackPublisher.publishAndActivate()` 实现「点完即生效」。
  - 安全：API Key 不回显（占位/「未设置」）、不落盘（内存凭据，重启重输）；`AiSettingsStore` JSON 无 apiKey。
- **遇到的问题与解决**：
  - `AimlGuiClient` 构造函数初为 private → Fabric entrypoint 反射 `IllegalAccessException` 崩溃 → 改 public（修复后冒烟通过）。
  - 26.4 `GuiGraphicsExtractor.text` 要求 ARGB（alpha=0 直接丢弃）→ 原 `0xFFFFFF` 导致所有自绘文字不可见 → 全部改 `0xFFRRGGBB`。
  - 审查发现「汉化结果不落地/多任务错乱/设置崩」→ 按 3 阻断返工修复。
- **遗留**：Y7 unignore 入口未做；`/aiml` 在真实世界聊天内执行需进入存档（标题界面仅验证同一 registerCommands 逻辑），待甲方实测；无 ModMenu 的生产整合包启动风险已拆类规避但仍建议实测；`/aiml` 与 ModMenu 入口在真实整合包的实测待甲方；API Key 仅内存（重启需重输）为已知权衡。

## 2026-12-16 - Phase 5 实现（自动化与增量翻译）

- **范围**：P1–P8 + M1–M9（P7 改为本机 DPAPI 持久化；P5 输入即权威口径）。新增 main 9 个类、client 3 个类、测试 8 个类；改 149 → 209 测试全绿（208 passed + 1 skipped DeepSeekE2ETest，0 failed）；build 成功；runClient 冒烟 EXIT=0（含启动自动化日志与 6 张截图，见 docs/evidence/phase5）。
- **关键设计**：`EffectiveTranslations` 有效翻译口径（human > jar > generated）不改 Phase 1 扫描语义；`IncrementalPlanner` 只收 pending ∪ modified、排除人工/jar 保护键；`AutomationOrchestrator` 纯逻辑 DI（无花费动作自动做、三模式分流、决策去重、sessionSkipped 仅内存）；`TranslationManager.BatchProgress` 带 namespace + 每批译文实现每批落盘；`ResourcePackGenerator/PackPublisher` 改为声明即权威 + keepPrevious 坏输入保护 + 单飞 RERUN 补发。
- **遗留**：见 docs/evidence/phase5/README.md 第 4 节。


## 2026-12-16 - Phase 5d 返工（独立审查后修复）

- **阻断 R1**：ASK 默认在真实启动路径从不弹询问 → `AimlGuiClient` 引入 `PendingPrompt` 挂起 + 通用 `ClientTick` 在 TitleScreen/空屏/ModManagement（且无加载覆盖层/无翻译队列）补弹并 `markPromptDelivered`；编排器不再为未交付的挂起询问登记去重。干净 run 冒烟：`automation | pending prompt delivered at TitleScreen (mods=5)` + 自动弹屏截图 `docs/evidence/phase5/screenshots/2026-12-16_01.02.42.png`。
- **Y1**：`ModFilters` 排除内置（metadataType=builtin / minecraft/java/fabricloader）与受保护命名空间（minecraft/java/fabricloader）；（clean run 候选 6→5，不含 minecraft）。
- **Y2**：`EffectiveTranslations.globalEnKeys(scan)` 全局英文键并集用于 stale 判定；清理钩子 3 参传全局并集，共享 namespace 不误删他 Mod 机译。
- **Y3**：`zh_cn.ai.meta.json` sidecar（key→英文 sourceHash）+ `IncrementalPlanner` meta 判定，modified 键已对应当前英文不再重复请求；coordinator 3 参 sink 每批/收尾写 meta。
- **Y4**：`ScanAnalysis` 后台预计算（读输入/SHA-256/diff/有效翻译/planned），`AimlGuiClient` 缓存 `lastAnalysis`，UI/提交只读缓存；日志 `aiml-gui-worker scan analysis` 为证。
- **Y5**：`AiTranslationStore` namespace 文件锁 + UUID tmp；`ModStateStore` 旧时间戳快照忽略；队列忙时扫描延后评估且编排器延后清理/静默归档；并发测试通过。
- **Y6**：重新检查忙碌文案→完成回调重建详情/列表并提示完成。
- **J**：通知空格、死表达式/死参数/死方法清理、无 Key 文案、详情首行省略、证据 README 按最终干净 run 重写。
- **测试**：209 → 225（224 passed + 1 skipped DeepSeekE2ETest，0 failed）；build 成功；build+test+clean runClient 全绿（EXIT=0，7 张截图）。详见 docs/evidence/phase5/README.md 第 3 节。

## 2026-12-16 - Phase 5 自动化与增量翻译（整体汇总）

- **Phase 5.0 需求翻译（译言者 communication-officer）**：`docs/phase5-requirements.md`——M1–M9 必须做 / N1–N6 最好做 / L1–L6 以后做 + P1–P8 待拍板 + 验收勾选表 + 技术参考。
- **甲方拍板**：P1 暂不处理=下次启动再问（内存 sessionSkipped）；P2 仅版本号变化=轻提示不重译；P3 人工 zh_cn.json 唯一权威、永不自动改；P4 重新检查不解除忽略；P5 删键清 zh_cn.ai.json、人工失效只提示不删；P6 默认每次询问、三模式同管新 Mod 与变化旧 Mod；**P7 本机持久化凭据（DPAPI）**；P8 中断恢复=接着翻没翻完的、不重复花钱。
- **Phase 5a 技术调研（万鉴识 mc-dev-advisor，本机实测）**：**JDK 25 FFM 直调 crypt32.dll DPAPI 实测通过**（零第三方依赖；PowerShell 子进程 300ms–1.5s 不建议；`DpapiBlobCipher` FFM 骨架 + ⚠️ 偏移/LocalFree/Throwable 等坑）；`mod_state.json` 只存 DONE 基线（SKIPPED 内存 / IGNORED 走 IgnoreStore）；四类 diff 基线语义；**`ResourcePackGenerator` 必须改「输入即权威」**（现 prev 覆盖 generated + 旧键保留会让删键/重译失效）；每批落盘缺失；single-flight 吞发布；`EffectiveTranslations` 不改 Phase 1 扫描语义。
- **Phase 5b 实现（程序元 java-mod-engineer，commit 7ee3158）**：`ai/BlobCipher`、`ai/DpapiBlobCipher`、`ai/FileCredentialStore`；`gui/ModStateStore`、`gui/ModDiffs`、`gui/EffectiveTranslations`、`gui/IncrementalPlanner`、`gui/AutomationMode`、`gui/AutomationOrchestrator`；`TranslationManager.BatchProgress` 带译文 → `TranslationCoordinator` 每批落盘；`AiTranslationStore.retainKeys`、`ResourcePackGenerator` 声明权威 + keepPrevious、`ResourcePackPublisher` 补空 ns + RERUN 补发；`AiSettingsStore` 第 9 字段 automationMode；GUI `IgnoreChoiceScreen`/`IgnoredModsScreen` + 更新列真实 diff + 有效覆盖率；`AiModLocalizerClient` 扫描后台 `aiml-scan-worker`。测试 149 → 209（+60）。
- **Phase 5d 独立审查（品鉴行 quality-evaluator）**：**需返工**（1 🔴 + 5 🟡 + 若干 🔵）：R1 默认 ASK 真实启动从不弹询问屏；Y1 builtin `minecraft` 被当新 Mod（AUTO 会覆盖官方中文）；Y2 共享 namespace 清理误删别家机译；Y3 modified 重试重复请求；Y4 UI 线程算哈希；Y5 并发写盘竞争；Y6 重新检查提示过早。
- **返工（commit 3ffb200）**：R1 `PendingPrompt` 独立挂起 + ClientTick 在 TitleScreen/空屏/ModManagement 补弹（不占去重，markPromptDelivered）；Y1 `ModFilters` 排除 builtin/受保护 ns；Y2 `globalEnKeys` 全局并集；Y3 `zh_cn.ai.meta.json` sidecar（key→英文 sourceHash）让 modified 已译不重复；Y4 `ScanAnalysis` 后台预计算缓存；Y5 `FILE_LOCKS` + UUID tmp + 队列忙延后清理/旧快照忽略；Y6 busy 文案+完成回调重建；J1-J4 文案/死代码/README 重写。测试 209 → **225**（224 passed + 1 skipped e2e）。
- **独立核验（总监统乾坤）**：`./gradlew test --rerun-tasks` → **tests=225, passed=224, skipped=1, failures=0, errors=0**；commit `3ffb200` 存在工作区干净；抽查 R1 `PendingPrompt`/Y1 `ModFilters`/Y3 meta/Y5 锁/Y4 ScanAnalysis 均落实；截图人工核验 `2026-12-16_01.02.42.png` 标题界面自动弹出「发现未汉化 Mod」询问屏列 5 个 Mod（不含 minecraft）、`44` Mod 管理更新列「新 Mod」、`46` AI 设置 DPAPI 提示/未设置 Key。
- **遗留**：干净启动被播种 markDone 的 47 个已全译新 Mod 当次仍显示「新 Mod」（下次重扫恢复「无更新」）；「重新检查」复用全量后台重扫；`/aiml` 真实世界聊天执行未自动冒烟（同 Phase 4）；P7 真实重启读回凭据仍需甲方实测；运行态/忽略名单页/AUTO 执行态截图需甲方实测。

## 2026-12-16 - Phase 6b 实现（1.0.0 发布物 / 版本档案 / 跨版本兼容层 / 测试补充）

- **版本配置档案（P2）**：新增 `gradle/mc/{26.4,26.3,26.2,26.1.2,26.1}.properties`；`gradle.properties` 移除 MC/Loader/API 版本、保留 `loom_version`、`version=1.0.0`；`build.gradle` 读档案（providers.fileContents + 输入登记）、非默认 buildDir 隔离 `build-<profile>`、processResources 展开依赖占位符、jar 带 artifact_suffix、新增 `mcProfile` 任务、modmenu 为空时排除入口、`sourceSets.client` 挂载 `src/versions/<profile>/java`。
- **跨版本兼容层**：`src/versions/<profile>/java/com/aimodlocalizer/client/version/`（每档案 5 文件：AimlScreen / GuiCompat / GuiAccess / VersionSelectionEntry / VersionObjectEntry）；26.4 = 单参 extractRenderState + mc.gui + Screenshot.grab；26.3/26.2 = 4 参 extractRenderState/extractContent + mc.gui；26.1/26.1.2 = 4 参 + mc.screen/mc.setScreen/mc.getOverlay + 截图跳过；公共 client 代码全部改为 AimlScreen/renderContent、GuiCompat.renderWidget、GuiAccess.*、Version*Entry.renderEntry。
- **发布物**：LICENSE(MIT 2026 AI Mod Localizer Team)、fabric.mod.json license=MIT + depends 占位符、version=1.0.0、README 重写（玩家向 10 节）、docs/{version-compatibility, version-compatibility-research, known-issues, developing, release-acceptance-1.0.0}.md、CHANGELOG.md、acceptance-report 历史标注、.gitignore 补 build-*/、*.dat、*.bak、*.tmp、.env、credentials*、local.properties。
- **测试**：225 → 229（228 passed + 1 skipped，0 failed）：429 限流恢复（TranslationManagerTest，首次 429→重试成功且保留历史/已完成译文）、大规模性能（LargeScalePerformanceTest：150 Mod×2 ns×90 键 分析与规划秒级）、N6 首启播种当次显示（ScanAnalysis.withModsDone + Decision.seededModIds/cleanedModIds，冒烟截图列表显示「更新: 无更新」）。
- **验证**：`./gradlew clean build test` 成功；`runClient`（AIML_GUI_SMOKE=1）EXIT=0 7 张截图（docs/evidence/phase6）；`-Pmc=26.3/26.2/26.1.2/26.1 build` 全部 BUILD SUCCESSFUL（编译级，未实测）；`build/libs/ai-mod-localizer-1.0.0.jar` sha256=4789b72d675e09ec9ee9792e09c35af8895926c5301eb1aeddf0503b259afe56。
- **遗留**：低版本仅编译级未实机；甲方真实整合包 8 条实测待执行（docs/release-acceptance-1.0.0.md 表格）；见 docs/known-issues.md。

## 2026-12-16 - Phase 6d 小收尾（文档补标 + jar 内 LICENSE）

- `docs/known-issues.md` 增「无 Mod Menu 的整合包启动未实机实测（含临时移走 modmenu jar 验法）」「AUTO 自动翻译模式实际执行态未实机实测」。
- `docs/release-acceptance-1.0.0.md`：增可选项 (0) 无 Mod Menu 启动；第 7 条注明含「切自动翻译模式实际跑一次」；新增 §2.1 测试素材建议（改 1 条英文 / 只改版本号 / 中途强杀续译 / 人工译文与删键清理最小操作 + 判读）；§3 注未实测项；§4 更新 sha256/大小/许可文件行。
- `build.gradle`：`jar { from('LICENSE') { into 'META-INF' } }`（产物内含 `META-INF/LICENSE`）；`mcProfileFile` 改为统一 `providers.fileContents(...).get()` try/catch（不再 `.asFile.exists()`）；删除 `test` 任务残留空 if 块。
- `README.md` §5「重启游戏自动读回」加「（实机重启读回见验收表第 2 条）」；新增 `docs/evidence/phase6/README.md` 索引 + `build-26.4.log` / `build-26.3.log`。
- 验证：`./gradlew clean build` BUILD SUCCESSFUL（229 tests / 228 passed / 1 skipped / 0 failed）；`-Pmc=26.3 build` BUILD SUCCESSFUL；`build/libs/` 仅 `ai-mod-localizer-1.0.0.jar`（313372 bytes，sha256 `1ef9cdd985b51334164ae0c2ef363f4390a0391a0b73473619cf46641bf4c280`），`META-INF/LICENSE` 可见；未打 tag、未组装发布包（待甲方 8 条实测后按流程发布）。

## 2026-12-17 - Phase 7 多版本兼容扩展（Minecraft 1.20.1 – 26.4）

- **Phase**：Phase 7（需求翻译：译言者 communication-officer；版本调研：万鉴识 mc-dev-advisor；实现与构建验证：程序元 java-mod-engineer；独立评测评鉴行 quality-evaluator；编排/文档/复核：总监统乾坤）
- **需求翻译（译言者）**：产出 `docs/phase7-multiversion-requirements.md`——一句话结论、大白话影响、8 条硬约束（26.4 零回归/测试不降/AI 翻译零回归/不谎报兼容/无 Key 泄漏/不改用户游戏目录/产物互不污染/改动收敛）、必须做 M1–M8 与最好做 N1–N6、以后做 L1–L7、D1–D8 待拍板点、可勾选验收清单、建议验证范围。
- **总监拍板（D1–D8）**：D1 覆盖 1.20.1–26.4 Fabric 全量正式 release 共 24 个档案；D2 legacy 统一「编译级兼容（未实机验证/非正式支持）」，26.4 保持唯一正式支持；D3 legacy（Java 17/21）API Key 仅本次运行内存 + GUI/文档明示，26.4 Windows DPAPI 不变；D4 版本号保持 `1.0.0`（避免破坏 1.0.0 既定产物名与验收证据），默认 26.4 仍 `ai-mod-localizer-1.0.0.jar`，其余 `-mc<版本>` 后缀；D5 Loader 统一 ≥0.20.1（Meta 全版本推荐），各 MC 对齐 Fabric API/ModMenu；D6 自动验证覆盖全部档案构建/测试，旧版真实客户端与 1.0.0 遗留项列入需甲方实测；D7 只本地提交、不擅自 push 远端；D8 单 `build.gradle` 双 Loom 插件按 `loom_kind` 条件应用、JDK 25 统一执行 Gradle、`options.release` 输出 17/21/25 字节码、按 API 代际建兼容层。
- **版本调研（万鉴识）**：产出 `docs/version-matrix-1.20-26.4.md`（实查 Fabric Maven/ModMenu 50 个 jar/Mojang mappings/version.json/官方示例）：确认 Loader 0.20.1 对 1.20.1–26.4 均可；Loom 1.19.7 + Gradle 9.8.2 下 legacy 用 `fabric-loom-remap` + officialMojangMappings + `modImplementation`/`modCompileOnly` + remapJar；Java 17（1.20.1–1.20.4）/21（1.20.5–1.21.11）/25（26.x）；pack_format 表（1.20.1=15 … 1.21.9=69.0 … 26.3=97.1、26.4=104.0）；ModMenu 版本映射；API 断点：1.20.1（3 参 mouseScrolled/单参 renderBackground/6 参列表/无 setHeight/无 getFont/无 Screenshot.grab）、1.20.2（Screen 4 参形态但列表仍 6 参）、1.20.4（5 参列表但无 updateSizeAndPosition）、1.20.5+（updateSizeAndPosition）、1.21.6（WorldVersion.name()/packVersion()->int）、1.21.9（Entry renderContent+原生 getContentX/Y/Right、KeyEvent 3 参、PackFormat）、1.21.11（CycleButton.builder 仅两参重载）、26.1/26.x 既有形态。
- **实现（程序元）**：
  - `build.gradle`：plugins 同时 `apply false` 声明 `net.fabricmc.fabric-loom` 与 `net.fabricmc.fabric-loom-remap`，读档案后按 `loom_kind` 应用；档案新增 `loom_kind`/`version_layer`；legacy 使用 mappings + modImplementation/modCompileOnly/modRuntimeOnly + remapJar（jar→`-dev.jar` 仅进 devlibs，最终 jar 在 `build-<profile>/libs/` 且唯一）；`src/modern/java` 放 modern 专属 `DpapiBlobCipher`（JDK25 FFM）与 `PackFormatProvider`；`src/versions/legacy-shared/java` 只留 `DpapiBlobCipher` 降级 stub；各 legacy 层 `main/java` 放该层 `PackFormatProvider`；仓库新增 Nucleoid maven（1.20.4 ModMenu 9.2.0 的 placeholder-api 传递依赖）。
  - 档案：`gradle/mc/` 共 24 个（1.20.1 / 1.20.2 / 1.20.3 / 1.20.4 / 1.20.5 / 1.20.6 / 1.21 / 1.21.1 / 1.21.2 / 1.21.3 / 1.21.4 / 1.21.5 / 1.21.6 / 1.21.7 / 1.21.8 / 1.21.9 / 1.21.10 / 1.21.11 / 26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 / 26.4）；legacy `minecraft` 依赖用精确区间（如 `>=1.20.1 <1.20.2`），26.1/26.1.1/26.1.2 也改为精确区间（`>=26.1 <26.1.1` 等）。
  - 兼容层分层（`src/versions/`）：26.1 / 26.1.2 / 26.2 / 26.3 / 26.4（每档案独立）、`legacy-1.20.1`、`legacy-1.20.2`（1.20.2）、`legacy-1.20.4`（1.20.3、1.20.4）、`legacy-1.21.1`（1.20.5–1.21.5）、`legacy-1.21.6`（1.21.6–1.21.8）、`legacy-1.21.9`（1.21.9、1.21.10）、`legacy-1.21.11`（仅 AimlWidgets 与 1.21.9 不同）；每层在 `client/version` 提供 AimlGraphics/AimlScreen/GuiCompat/GuiAccess/AimlCommands/AimlWidgets/AimlSelectionList/AimlObjectSelectionList/VersionSelectionEntry/VersionObjectEntry。
  - 公共 GUI 重构：渲染统一走 `AimlGraphics`（26.x 包 `GuiGraphicsExtractor`，legacy 包 `GuiGraphics`）；滚轮统一走 `AimlScreen.onScroll`（1.20.1 3 参 / 1.20.2+ 4 参由层内 `mouseScrolled` 转发）；列表统一继承 `Aiml*SelectionList`（构造/布局更新/`replaceAll` 由层内适配）；条目继承 `Version*Entry`（1.20.1–1.21.8 层内缓存 getContentX/Y/Right，1.21.9+ 用原生）；命令字面量走 `AimlCommands`；CycleButton 走 `AimlWidgets.cycleButtonBuilder`；按钮/条目按钮改为创建时 `.bounds(0,0,56,18)`（1.20.1 无 setHeight）；`ModListEntry` 字体改 `Minecraft.getInstance().font`。
  - 主源码/测试：`AiModLocalizer` 删除未被引用的 `id(String)` 与 `Identifier` import（legacy 类名是 ResourceLocation）；`PackFormatRegistry` 补齐 1.20.1–1.21.11 与 26.1.1 条目；`PackMetadataWriter` 对 Legacy 格式 <18 只写 `pack_format`（1.20.1 不写 supported_formats）+ 新测试；`OpenAICompatibleProviderTest` 中 Java 19+ 的 `future.state()` 改为 `isCancelled()/isDone()`（release 17 可编译、语义不变）；legacy 档案排除 `DpapiBlobCipherTest`（3 条，FFM 不适用），故 legacy 241 tests（240 passed + 1 skipped DeepSeekE2ETest），modern 244 tests（243 passed + 1 skipped）。
  - 问题与解决：1.20.3 先在 legacy-1.20.2 层编译失败（已是 5 参列表构造）→ 归入 legacy-1.20.4；1.21.11 移除单参 `CycleButton.builder(Function)` → 拆出 legacy-1.21.11 仅改 AimlWidgets；`sourceSets.client.exclude` 会连版本层同名文件一起排除 → 改为 `PackFormatProvider` 分目录（modern/层 main）；26.1/26.2 重建时旧 build 目录残留旧 PackFormatProvider.class 导致 jar duplicate → `clean build` 解决（源码无问题）；1.21.6 曾一次 `ResourcePackGeneratorTest.corruptPreviousPackFileIsTreatedAsEmpty` 偶发失败，重跑通过。
- **独立评测（品鉴行）与返工**：只读审查结论 1 🔴 + 4 🟡 + 3 🔵：
  - 🔴 列表视口高度：公共界面传整屏高度给 5 参构造/`updateSizeAndPosition`，列表底边到 screenH+y，滚到底最后一行/按钮在屏幕外（26.4 基线遗留，被复制到 23 档案；1.20.1/1.20.2 的 6 参层反而正确）→ 总监拍板修复：各 5 参层（26.1–26.4 各层与 legacy-1.20.4/1.21.1/1.21.6/1.21.9/1.21.11）在 Aiml*SelectionList 构造与 `updateLayout` 内统一换算 `height - y`；1.20.4 用 `setX(0)/setY(y)/setSize(width,height-y)`；1.20.1/1.20.2 保持不动。
  - 🟡 `~26.1`/`~26.1.1` 会放行 26.1.2 → 3 个档案改为精确区间；🟡 1.20.3 层归属文档与档案不一致 → 文档统一为 `legacy-1.20.4`；🟡 README 安装步骤/FAQ 仍按 26.4 口径 → 增补按版本选 jar 对照表、明确 legacy Windows 重启需重输 Key、26.4 才 DPAPI；🟡 注释残留 → 清理 1.21.9/1.21.11 层「legacy 1.20.1 形态」javadoc、AISettingsScreen 旧「仅会话内存」类注释、profile 行尾空格/「待实现」字样。
  - 🔵 3 项：预发布版本可能落入 `<X` 区间（低风险，写入 known-issues 提示，不改依赖串）；版本号保持 1.0.0（在 README/CHANGELOG 明示本批 `-mc*` 为 Phase 7 构建产物）；README 增补「MC 版本→jar 路径」对照表（已采纳）。
- **最终验证（总监独立复核 + 程序元实测）**：
  - 24 个档案全部 `build` 成功，`build[-<profile>]/libs/` 各仅 1 个安装 jar（无 sources/dev 混入）；独立脚本解包 24 个 jar 的 `fabric.mod.json`：`minecraft` 依赖与档案预期逐一相符（legacy 与 26.1–26.1.2 为精确区间，26.2–26.4 为 `~`）、`java` 与档案一致（17/21/25）、全部 jar 含 `AimlGraphics.class`；`META-INF/LICENSE` 在包内。
  - 26.4 默认：`clean build test --offline` → tests=244, passed=243, skipped=1, failures=0, errors=0；`build/libs/` 仅 `ai-mod-localizer-1.0.0.jar`（330197 bytes）；`fabric.mod.json` version `1.0.0` / minecraft `~26.4` / java `>=25`。
  - 其余 23 档案：26.x 档案锁步重建（26.1 330135 / 26.1.1 330135 / 26.1.2 329649 / 26.2 330259 / 26.3 329775），18 个 legacy 档案均 tests=241（240 passed + 1 skipped）、jar 331.6–331.9 KB（1.20.1 331750 / 1.20.2 331772 / 1.20.3 331925 / 1.20.4 331925 / 1.20.5 331874 / 1.20.6 331870 / 1.21 331869 / 1.21.1 331873 / 1.21.2 331869 / 1.21.3 331875 / 1.21.4 331875 / 1.21.5 331875 / 1.21.6 331874 / 1.21.7 331872 / 1.21.8 331874 / 1.21.9 331652 / 1.21.10 331649 / 1.21.11 331904）。
  - 文档同步：`README.md`、`docs/version-compatibility.md`、`docs/developing.md`、`docs/known-issues.md`、`CHANGELOG.md`、`WORK_NOTES.md`；新增 `docs/version-matrix-1.20-26.4.md`、`docs/phase7-multiversion-requirements.md`。
- **待办/遗留（需甲方实测）**：legacy 18 个版本均为编译级兼容，未在真实 Java 17/21 客户端运行——需实测 1.20.1（Java 17）启动/`/aiml`/资源包启用中文/无 ModMenu 启动；1.20.4 / 1.21.1 / 1.21.11 / 26.1.1 在对应 Java 客户端 GUI 渲染、设置页滚轮、资源包发布重载；1.21.9 系现代资源包格式写法（min_format/max_format）是否被接受；旧版 Windows 真实重启需重输 Key 且 GUI 灰字提示、无明文落盘；列表视口高度修复后在 ≥8 个 Mod 的 26.4/1.20.4+/1.21.1 实例滚到底验证最后一行按钮可点（1.20.1 作对照）。远端仓库未 push（本地改动待甲方确认后提交推送）。

## 2026-12-17 - Phase 8 适配更多 Fabric Loader

- **Phase**：Phase 8（需求翻译：译言者 communication-officer；兼容调研：万鉴识 mc-dev-advisor；实现与构建验证：程序元 java-mod-engineer；编排/文档/复核：总监统乾坤；注：已向品鉴行 quality-evaluator 发出 Phase 8 快速评测请求，交付前未返回独立报告，本轮由总监独立脚本核对代替）
- **甲方需求**：在 Phase 7（MC 1.20.1–26.4 共 24 档案）基础上「适配更多 Fabric Loader」——此前所有档案 `fabricloader` 均写死 `>=0.20.1`。
- **需求翻译（译言者）**：产出 `docs/phase8-fabric-loader-requirements.md`：一句话结论、对玩家/服主影响、7 条硬约束、必须做 M1–M6 / 最好做 N1–N6 / 以后做、三种口径（A 按档案下调+兼容核对 / B 只放宽不实测 / C 指定少量），推荐 A；D1–D8 待拍板；验收清单与建议验证范围。
- **总监拍板**：口径 A；范围边界只放宽 Loader 下限与 Loader API 兼容，不扩 Fabric API 版本范围；`fabricloader` 下限取「该档案对齐 Fabric API 的 `depends.fabricloader` 传递下限」（本模组硬依赖 `fabric-api: *`，API 自身也校验 Loader）；26.4 保持 `>=0.20.1`（正式支持基线不变）；`loader_version` 开发依赖全部保持 0.20.1；版本号保持 `1.0.0`；旧 Loader 组合如实标「声明 + 静态核对级兼容（未实机验证）」；不改 Java 代码（API 层已证 0.13.0 起齐全）。
- **兼容调研（万鉴识）**：产出 `docs/fabric-loader-compat-matrix.md`：
  - 代码用到的 Loader API 下限为 **fabric-loader 0.13.0**（0.12.12 无 `ModOrigin`/`getRootPaths`/`getContainingMod`；0.13.0→0.20.1 相关签名逐版一致：`FabricLoader.getConfigDir()/getGameDir()/getAllMods()`、`ModContainer.getOrigin()/getRootPaths()/getContainingMod()`、`ModMetadata.getType()/getEnvironment()/getVersion()/getAuthors()/getLicense()/getIconPath(int)`、`ModOrigin.Kind{PATH,NESTED,UNKNOWN}` 等）；无需反射/降级代码。
  - 逐档案实查本机 24 个对齐 Fabric API 主 jar 的 `depends.fabricloader`：1.20.1=0.16.10（注意：0.92.13+1.20.1 自身要求）、1.20.2=0.14.22、1.20.3=0.14.23、1.20.4=0.15.1、1.20.5/1.20.6=0.15.6、1.21/1.21.1=0.15.11、1.21.2=0.16.7、1.21.3=0.16.8、1.21.4=0.16.9、1.21.5=0.16.10、1.21.6–1.21.8=0.16.13、1.21.9/1.21.10=0.17.0、1.21.11=0.17.3、26.1–26.2=0.18.4、26.3=0.19.3、26.4=0.20.0（正式支持仍取实测 0.20.1）。
  - Loader jar 均为 Java 8 字节码，不额外设 Java 下限（Java 下限来自 MC/Fabric API：17/21/25）。
  - 临时工程实测：`fabric-loom-remap 1.19.7 + Gradle 9.8.2 + JDK25 + MC 1.20.1 + loader 0.14.21` 编译含全部已用 Loader API 的 Probe → BUILD SUCCESSFUL；未测旧 Loader 下 runClient。
  - 建议验证：负向 1.20.1 + Loader 0.15.11（应被拒，要求 >=0.16.10）；正向代表 1.20.1+0.16.10 / 1.21.1+0.15.11 / 1.21.11+0.17.3 / 26.1.2+0.18.4 / 26.4+0.20.0 等（未实机）。
- **实现（程序元）**：修改 23 个 `gradle/mc/*.properties` 的 `loader_depends`（逐档案对照上表；26.4 保持 `>=0.20.1`；`loader_version` 全保持 0.20.1；`minecraft_depends`/`java_depends`/`fabric_api_version`/`java_release`/`version_layer` 均未动）；Java 代码零改动；`build.gradle` 的 `${fabricloader_depends}` 展开逻辑复用。重打包全部 24 档案 jar。
- **验证（程序元实测 + 总监独立复核）**：
  - 26.4 默认 `test build --offline` BUILD SUCCESSFUL；tests=244（243 passed + 1 skipped，0 failures/0 errors）；`build/libs/` 仅 `ai-mod-localizer-1.0.0.jar`（330,197 B），`fabricloader >=0.20.1`、`minecraft ~26.4`、`java >=25`。
  - 23 个非默认档案逐个 `-Pmc=<profile> build --offline` 全部 BUILD SUCCESSFUL，每个 `build-<profile>/libs/` 仅 1 个 jar：1.20.1 331753、1.20.2 331774、1.20.3 331929、1.20.4 331927、1.20.5 331875、1.20.6 331873、1.21 331871、1.21.1 331875、1.21.2 331871、1.21.3 331876、1.21.4 331876、1.21.5 331876、1.21.6 331876、1.21.7 331874、1.21.8 331876、1.21.9 331651、1.21.10 331651、1.21.11 331905、26.1 329649、26.1.1 330136、26.1.2 329649、26.2 330259、26.3 329774（bytes；legacy 241 tests=240 passed+1 skipped，modern 244 tests=243 passed+1 skipped）。
  - 总监独立脚本解包 24 个 jar：24/24 `fabricloader` 值与档案预期完全一致（BAD=0），`minecraft`/`java` 与 Phase 7 一致，`version` 全 1.0.0，每个 libs 恰 1 jar；26.4 test XML 统计 244/0/0/1。
  - 异常：1.21.8 首轮构建在 `:test` 阶段 `ResourcePackGeneratorTest.corruptPreviousPackFileIsTreatedAsEmpty` 因 Windows 临时目录改名 `AccessDeniedException` 偶发失败（环境抖动，非本次改动相关）；原命令重跑 BUILD SUCCESSFUL、241 tests 全通过。
- **文档同步**：`README.md`、`docs/version-compatibility.md`（新增 §2.1 Fabric Loader 兼容范围，§3 Loader 行更新）、`docs/developing.md`（loader_version vs loader_depends、Loader API 0.13.0 下限）、`docs/known-issues.md`（旧 Loader 仅声明+静态核对级兼容、Fabric API 传递约束）、`CHANGELOG.md`（新增 Unreleased — 适配更多 Fabric Loader）、`docs/version-matrix-1.20-26.4.md` 顶部 Phase 8 注；新增 `docs/phase8-fabric-loader-requirements.md`、`docs/fabric-loader-compat-matrix.md`。
- **待办/遗留（需甲方实测）**：旧 Loader（0.14.x–0.19.x）客户端未实机启动，仅完成 Fabric API 元数据核对 + Loader API 静态比对 + Loom 旧 loader 编译实验；建议实测负向 1.20.1+Loader 0.15.11 被拦、正向 1.20.1+0.16.10 / 1.21.1+0.15.11 / 1.21.11+0.17.3 / 26.1.2+0.18.4 启动；旧 Loader 须搭配同样支持它的 Fabric API 构建。26.4 + Loader 0.20.1 冒烟证据沿用 Phase 7。

