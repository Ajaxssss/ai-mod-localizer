# AI Mod Localizer

面向 Minecraft 的 **AI 模组本地化工具**（Fabric 客户端 Mod）。目标是让模组内的文本（物品、界面、提示等）能够借助 AI 完成本地化。当前 `0.1.0` 已实现：**Phase 1** 只读扫描已加载 Mod 的语言文件并统计翻译覆盖率；**Phase 2** 按 `config/ai_mod_localizer/translations` 中的翻译输入生成外部资源包 `resourcepacks/AI_Mod_Localizer`，并在客户端启动时自动置顶启用 + 重载，从而在游戏内覆盖各 Mod 的 `zh_cn` 文本。尚未接入 AI 调用，也没有交互式 GUI（翻译输入需按下方约定手工或由外部工具提供）。

## 安装到整合包

- **只需拷贝一个文件：`build/libs/ai-mod-localizer-0.1.0.jar`。**
  - ⚠️ **不要**拷贝 `build/libs/` 里的任何其他 jar、源码包（`-sources.jar`）或 `build/` 下的其他文件；`build/libs/` 现在也只产出这一个可安装的 jar。
- 目标路径：`D:\MC\.minecraft\versions\Fabulously Optimized\mods\`。
  - 该实例由 PCL 做了版本隔离，放到 `.minecraft\mods\` 不会生效，必须放进上面对应的版本 `mods\` 目录。
- 前置模组：
  - **Fabric API**：必需；整合包已自带 `fabric-api-0.169.3-26.4.1.jar`。
  - **Mod Menu**：可选；想在游戏里看到 Mod 列表界面才需要，整合包已自带 `modmenu-22.0.0-rc.1.jar`。
- 装完启动游戏 → 标题界面点击 **Mods** 按钮 → 在列表中查找 **AI Mod Localizer**。
- 卸载：删除 `mods\ai-mod-localizer-0.1.0.jar` 即可。
- 整合包更新后，请确认该 jar 仍在 `mods\` 目录中（整合包更新可能重置或覆盖 `mods\`）。
- 当前 `0.1.0` 是内部安装验证版，暂不对外分发；许可证由项目所有者决定。

## 当前状态

- Mod ID：`ai_mod_localizer`，版本 `0.1.0`，环境：`client`（纯客户端 Mod）
- 目标平台：Minecraft **26.4**（正式版）、Fabric Loader `0.20.1`、Fabric API `0.169.4+26.4`
- 构建工具：Gradle Wrapper `9.8.2` + Fabric Loom `1.19.7`（插件 id `net.fabricmc.fabric-loom`）
- 已包含：`main` / `client` 两个入口；**Phase 1** 语言文件扫描与覆盖率统计（`scanner`）；**Phase 2** 翻译输入加载、资源包生成/原子发布/置顶启用/重载、重载超时看门狗与回退探针（`pack`）
- 尚未包含：AI 调用、自动翻译、交互式 GUI、任何 Mixin（当前可覆盖游戏内译文的前提是用户按下方约定提供翻译输入文件）

> 26.1 起 Minecraft 不再混淆，因此本项目**没有** `mappings` 配置，也**没有** `modImplementation` / `remapJar`；依赖直接使用 `implementation`。

## 已实现：Mod 语言文件扫描（Phase 1）

客户端初始化时会只读扫描 Fabric Loader 已加载的全部 Mod（含内置、fabricloader、fabric-api 模块、普通 jar、嵌套 jar 子 Mod 与开发目录 Mod），结果打印到 `run/logs/latest.log` 并保存在 `AiModLocalizerClient.getLastScanResult()` 供后续界面/资源包使用。不联网、不接 AI、不修改任何 jar。

- 逻辑分层：纯 Java 内核 `src/main/java/com/aimodlocalizer/scanner/`（`LanguageExtractor` / `TranslationCoverage` / `ScanEngine` + `model/` 数据模型，可单测）；Fabric 适配层 `src/client/java/com/aimodlocalizer/scanner/`（`ModScanner` / `ScanLogger`）
- 扫描范围：每个资源根下的 `assets/<namespace>/lang/en_us.json` 与 `zh_cn.json`（namespace 取自实际目录名，不写死 modid）；嵌套 JSON 递归扁平化为 `a.b.c`；单个 Mod/文件读取失败只记录 issue，不影响其余 Mod
- **覆盖率口径**：分母 = `en_us.json` 扁平化后的键数；「已翻译」= `zh_cn.json` 有该键、值非空白且与英文不同；未翻译细分为缺键 / 空白值 / 与英文相同；`zh_cn` 多余键只计入 `extraChinese`，不进分母；`coverage = 已翻译 / 分母`（分母为 0 时显示 `N/A`，不凭 `zh_cn.json` 是否存在判定）
- 日志关键字：`scan summary |`、`scan mod |`、`scan namespace |`、`scan issue |`（WARN）
- 单元测试：`./gradlew test`（JUnit Jupiter 6.1.3，JUnit Platform；测试源码位于 `src/test/java/com/aimodlocalizer/scanner/`）

## 已实现：资源包生成与自动启用（Phase 2）

把翻译输入生成为一个**外部目录型资源包**放到游戏 `resourcepacks/` 下，并在客户端启动时自动置顶启用 + 重载，从而覆盖各 Mod（含嵌套 jar）的 `assets/<namespace>/lang/zh_cn.json`。不接 AI、不修改任何原始 Mod JAR。

### 输入约定

```
<gameDir>/config/ai_mod_localizer/translations/
├─ <namespace>/zh_cn.json      # 人工译文（手工编写/确认，最高优先）
└─ <namespace>/zh_cn.ai.json   # 机器/AI 译文（可选，最低优先）
```

- `<namespace>` 是 `assets/<namespace>/lang/` 下的命名空间目录名，需匹配 `[a-z0-9_.-]+` 且不含 `..`
- 文件内容为**扁平 JSON 对象** `{"translation.key": "译文"}`，值必须是字符串；非法 JSON、非对象、非字符串值会记 issue 并跳过，不影响其它文件/条目
- 当前 0.1.0 不内置任何翻译或 AI 调用，输入文件需用户/后续版本自行提供

### 输出与合并规则

```
<gameDir>/resourcepacks/AI_Mod_Localizer/
├─ pack.mcmeta                       # 26.4：min_format/max_format（Modern 104.0）；旧版本：pack_format + supported_formats
└─ assets/<namespace>/lang/zh_cn.json  # 仅含实际有译文的键（按键字典序、UTF-8 无 BOM）；未译键不写入 → 游戏自动回退 en_us
```

- 合并优先级（每个 namespace 独立）：**本次 human > 旧包已有条目 > 本次 generated**；旧包里有而本次输入未提到的键（及旧包中未提及的 namespace）**保留**、不自动删除
- 发布采用「暂存目录（`<gameDir>/.aiml-staging-*`，位于 `resourcepacks` 之外）→ 回读校验 → 原子替换（旧包先移至 `.aiml-backup-*`、失败回滚）」；任何失败（非法请求、IO、校验失败）都返回失败结果且不损坏旧包

### 自动流程（客户端启动）

1. 客户端启动就绪（`ClientLifecycleEvents.CLIENT_STARTED`）时，若 `config/ai_mod_localizer/translations` 不存在 → 完全 no-op
2. 读取输入 → 发布/更新 `resourcepacks/AI_Mod_Localizer` → 把 `file/AI_Mod_Localizer` 放到 `options.resourcePacks` **末尾**（越靠后优先级越高）并保存
3. 渲染线程调用重载资源包，完成/失败都记日志；完成后执行回退探针（取一个「有 en_us 但 zh_cn 缺失」且本次未发布的键，用语言 API 验证其解析值等于英文）
4. 关键日志：`pack format | ...`、`pack publish | ...`、`pack activate | ...`、`pack reload | ...`、`pack fallback probe | ...`、`pack issue | ...`

### 异常兜底、并发保护与版本说明

- **重载失败的兜底**：请求重载后启用约 **30 秒**的超时看门狗：若重载 future 30s 内仍未完成（例如游戏在资源包重载失败时自身执行回滚、原 future 永不完成），会记录 `pack reload | timeout after 30s (future not completed; the game may have rolled back resource packs)` 并释放并发锁。注意：若生成的资源包内容异常导致重载失败，游戏自身可能清空 `options.resourcePacks` 中的资源包选择；生成器在替换正式包之前会**回读校验** `pack.mcmeta` 与每个 `zh_cn.json`，尽量降低这种概率。
- **single-flight（并发保护）**：同一时间只允许一次发布/重载流程（含等待重载完成期间）；期间再次触发会被直接跳过并记录 `pack publish | skipped: another publish/reload is in progress`，不会并发替换目录，也不会复用尚未完成的 pending reload。
- **回退探针**：只从普通 Mod（排除 `metadataType=builtin` 的 `minecraft` / `java` 等内置 Mod）里挑「有 en_us、zh_cn 缺失」且**本次发布未包含**的键，查询当前语言下的解析值并打印：`pack fallback probe | lang=<当前语言> ns=<ns> key=<key> resolved="..." equalsEnglish=true|false`（期望 `lang=zh_cn` 且 `equalsEnglish=true`）；找不到合适候选时打印 `pack fallback probe | skipped reason=<原因> lang=<当前语言>`，不静默。
- **资源包格式版本注册表**：`PackFormatRegistry` 中 **26.4 → Modern 104.0** 已在本机 26.4 实机与字节码层面核实；其余版本（1.21.1 ~ 26.3）的格式号来自社区 Wiki / 版本资料，尚未逐版实机抽测——发布多版本前需逐版实机抽测确认。
- **已确认的日常行为（避免误解）**：
  - 只要 `config/ai_mod_localizer/translations` 有可用输入，**每次客户端启动**都会把 `file/AI_Mod_Localizer` 重新追加到 `options.resourcePacks` 末尾并启用（越靠后优先级越高）；玩家在游戏「资源包」界面手动取消勾选后，下次启动会被重新启用；本包也会覆盖其它资源包里的同名键。
  - 重建资源包时只保留旧包里的 `pack.mcmeta` 与 `assets/<namespace>/lang/zh_cn.json`；手工放进 `resourcepacks/AI_Mod_Localizer/` 的其它文件（如 `pack.png`）会在下次启动时被丢弃。
  - 删除或清空 `config/ai_mod_localizer/translations` 后，本模组不再生成/启用资源包：目录不存在时记录 INFO `pack publish | skipped reason=translations-dir-missing`（若旧包仍在 `resourcepacks/` 下，行尾带 `note=existing-pack-remains-enabled`）；目录存在但没有可用输入（空目录 / 只有空文件 `{}` / 根下散落文件无合法 namespace 目录）时记录 `pack publish | skipped reason=no-usable-inputs`。此时**上一次生成的 `resourcepacks/AI_Mod_Localizer` 仍留在磁盘并保持启用**；要彻底停用/清理，请在游戏「资源包」界面取消勾选它，或退出游戏后删除 `resourcepacks/AI_Mod_Localizer` 目录并去掉 `options.txt` 中 `resourcePacks` 列表里的 `file/AI_Mod_Localizer` 项。
  - 有可用翻译输入时，客户端启动完成后会出现一次约数秒（实测约 4 秒）的资源重载（期间可能短暂显示加载界面），属正常现象；若该重载超过 30 秒仍未完成，看门狗会记录 error 日志（见上）。

> 单元测试：`./gradlew test`（JUnit Jupiter 6.1.3）：`src/test/java/com/aimodlocalizer/pack/`（格式注册表、pack.mcmeta、输入读取、生成器合并/保留/原子替换回滚/故障注入/幂等）与 `src/test/java/com/aimodlocalizer/scanner/`（Phase 1 扫描与覆盖率）。

## 已实现：游戏内 AI 翻译 GUI（Phase 4）

- 入口：客户端命令 `/aiml` 或 Mod Menu 配置屏（Mod Menu 为纯可选开发依赖；未安装时 `modmenu` entrypoint 独立类不会被加载，不影响启动）。
- 页面：**Mod 管理**（列表含名称/ID/版本/覆盖率/状态/未译数/「更新：未知」占位，行内开始汉化/重新翻译/忽略/详情）；**翻译任务**（当前 Mod、模型、批次、完成/失败计数、进度条、错误明细、暂停/继续/取消）；**AI 设置**（表单可滚轮滚动）；**Mod 详情**；**新增未汉化 Mod 询问屏**（重新扫描仅对新增未汉化 Mod 弹出，单次最多 5 个）。
- 翻译落盘：按 `mod.namespaces()` 的**实际 namespace** 逐个请求，完成后把译文合并写入 `config/ai_mod_localizer/translations/<namespace>/zh_cn.ai.json`（扁平 JSON、UTF-8；已有旧键保留、同键覆盖；损坏旧文件先备份为 `.corrupt.bak`；绝不改人工 `zh_cn.json`），随后调用资源包发布/启用/重载。
- 多 Mod 顺序队列：`翻译任务` 页聚合展示当前 Mod 总条目（= 各 namespace 之和）；取消会中止在途请求并停止后续 namespace/Mod，已成功写出的部分保留；暂停在当前批次结束后生效。
- 设置校验：Batch Size 1~1000、Timeout 1~3600s、Retry 0~20、Temperature 0~2、Base URL 需 http(s)；非法输入红字提示且不落盘、不联网；旧坏配置文件加载时自动夹紧兜底。
- Provider 仅「OpenAI 兼容」一项可选（其余未实现，不列出）。
- **API Key 只保存在本次游戏运行的会话内存中，不落盘**；重启游戏后需重新在「AI 设置」中输入（UI 底栏有常驻提示）。

## 已实现：自动化与增量翻译（Phase 5）

- **启动自动扫描（后台线程）**：客户端初始化后在 `aiml-scan-worker` 后台线程扫描 Mod 语言文件，不阻塞启动；手动「重新扫描」走同一后台入口与同一自动化编排器。
- **状态档案（M2）**：`config/ai_mod_localizer/mod_state.json` 记录已处理 Mod 的版本与各命名空间英文内容指纹（逐键 `sourceHash` + 内容哈希）；坏文件/坏条目容错（`.corrupt.bak` / 跳过条目）。
- **更新检测（M3）**：四类结论 新 Mod / 有更新（`+a 新增 ~m 修改 -r 删除` 及 namespace 增删）/ 仅版本更新（语言无变化，轻提示不重译）/ 无更新；列表「更新」列展示真实结论。
- **增量翻译与中断恢复（M4/M8）**：只翻「英文键 − 有效已译」与英文原文改动过的键；`TranslationCoordinator` 每批成功即合并写入 `zh_cn.ai.json`，取消/崩溃/断网后重启只补剩余；API 失败只影响当批且保留已有译文。
- **人工译文保护与删键清理（P3/P5）**：`zh_cn.json` 永远最高优先、任何流程不改不删；删掉的英文键会把 `zh_cn.ai.json` 中失效机译清掉（只保留当前英文键交集），人工 `zh_cn.json` 失效键只提示；英文更新而人工译文保留时提示「可能已过时」。资源包以本次输入为权威：声明的 namespace 按 `generated ∪ human` 输出（空则清掉该 ns），未声明的 namespace 保留旧包；坏输入涉及的 namespace 保留旧包防清空。
- **忽略管理（M6）**：行内「忽略」→ 暂时跳过（仅本次运行内存，下次启动再问）/ 永久忽略（落盘）/ 取消；已忽略行按钮变为「取消忽略」；顶部「忽略名单」页分两段展示并支持取消忽略与「重新检查」（不解除忽略）。
- **自动化三模式（P6/M7）**：AI 设置页「自动化模式」= 每次询问（默认）/ 自动翻译（需已配置 API Key，否则降级仅通知）/ 仅通知；同时作用于新 Mod 与有内容变化的旧 Mod；仅在标题/空屏/Mod 管理页自动弹询问，否则顶部通知横幅；同一决策不重复提示。
- **本机持久化凭据（P7）**：Windows 上 API Key 经 DPAPI（`crypt32.dll`，仅当前 Windows 用户可解密）加密写入 `config/ai_mod_localizer/credentials.dat`（绝不落明文；文件损坏/换用户无法解密时自动隔离为 `.corrupt.bak` 并提示重新输入）；非 Windows 环境降级为会话内存。

## 环境要求

- **JDK 25**（Minecraft 26.4 与 Loom 1.19 的硬性要求；Java 21 无法构建）。执行 Gradle 前需让 `JAVA_HOME` 指向 JDK 25：
  - Git Bash：
    ```bash
    export JAVA_HOME="<jdk25路径>"
    export PATH="$JAVA_HOME/bin:$PATH"
    ```
  - PowerShell：
    ```powershell
    $env:JAVA_HOME="<jdk25路径>"; $env:Path="$env:JAVA_HOME\bin;$env:Path"
    ```
  - CMD：
    ```bat
    set JAVA_HOME=<jdk25路径>
    set Path=%JAVA_HOME%\bin;%Path%
    ```
- 本机可直接使用游戏自带的运行时 `C:\Users\Alfh\AppData\Roaming\.minecraft\runtime\java-runtime-epsilon`，它就是 JDK 25（详见 `docs/environment-report.md` §2）。
  - 注意：本机 PATH 上默认的 `java` 是 Java 21，直接用它构建会失败，必须显式指向 JDK 25。
- 如需一次性配置（不用每次设环境变量），可在用户级 `~/.gradle/gradle.properties` 中写入 `org.gradle.java.home=<jdk25路径>`；这是本机配置，**不要提交进本仓库**。
- 首次构建需要联网下载 Gradle 发行包、Minecraft 26.4、Fabric Loader / Loom / Fabric API 等依赖。

## 构建

```bash
./gradlew build          # Windows CMD/PowerShell 可用 gradlew.bat build
```

产物位于 `build/libs/`，**只有一个**可安装 jar：

- `ai-mod-localizer-0.1.0.jar`：可安装到整合包 `mods/` 目录的 Mod 本体（`fabric.mod.json` 中的版本号已展开为 `0.1.0`）

## 启动开发客户端

```bash
./gradlew runClient
```

- 首次启动会先出现一次 Narrator / Accessibility 欢迎页，点击 **Continue** 即进入标题界面；该页面仅首次出现，不会修改系统设置
- 首次运行会下载 Minecraft 26.4 客户端资源与原生库，耗时较长
- 开发运行目录为 `run/`，日志位于 `run/logs/latest.log`
- 日志中可以看到 Fabric Loader 的模组列表包含 `ai_mod_localizer 0.1.0`，以及两条入口点日志：
  - `[AI Mod Localizer] main entrypoint initialized (mod id: ai_mod_localizer)`
  - `[AI Mod Localizer] client entrypoint initialized (environment: CLIENT)`

### 开发期 Mod 列表界面（Mod Menu）

原版游戏（仅 Fabric Loader + Fabric API）标题界面**没有** Mod 列表按钮。为方便在开发客户端里直观确认本模组已加载，`build.gradle` 额外声明了一个**仅开发运行期**依赖：

```groovy
runtimeOnly "com.terraformersmc:modmenu:22.0.0-rc.1"
```

- 它不会进入编译类路径、**不会打进 `build/libs/` 产物 jar**，也没有写进 `fabric.mod.json` 的 `depends`；只影响 `runClient` 运行期
- 启动开发客户端后，标题界面会出现 Mod 列表图标按钮，点开即可看到 `AI Mod Localizer v0.1.0`（Client）
- 如果不需要该界面，删除 `build.gradle` 中对应的 `runtimeOnly` 行与 TerraformersMC 仓库即可，不影响构建与产物

## 目录结构

```
ai-mod-localizer/
├─ build.gradle / settings.gradle / gradle.properties
├─ gradlew / gradlew.bat / gradle/wrapper/   # wrapper 9.8.2（腾讯镜像 + 官方 SHA-256 校验）
├─ docs/                                     # 环境报告与版本矩阵（调研产物，勿改）
├─ src/main/java/com/aimodlocalizer/         # 入口 + scanner/（Phase 1 内核）+ pack/（Phase 2 内核）
├─ src/client/java/com/aimodlocalizer/       # 客户端入口 + scanner/、pack/ 的 Fabric/客户端适配层
├─ src/test/java/com/aimodlocalizer/         # JUnit Jupiter 单元测试（scanner + pack）
├─ src/client/resources/.gitkeep             # 空占位：保证客户端资源目录存在（不打包进 jar）
├─ src/main/resources/fabric.mod.json        # Mod 元数据（version 由 Gradle 展开）
└─ src/main/resources/assets/ai_mod_localizer/icon.png
```

## 说明

- **Fabric API 口径**：构建依赖为 `0.169.4+26.4`，`fabric.mod.json` 中声明 `"fabric-api": "*"`，因此整合包自带的 `fabric-api-0.169.3-26.4.1.jar` 可正常加载。v0.1.0 对 Fabric API 的依赖仅 Phase 2 使用的 `ClientLifecycleEvents.CLIENT_STARTED`（该模块在整合包自带版本中已存在），未使用 `0.169.4` 才新增的 API；下阶段若要用到 `0.169.4` 才新增的 API，需先把开发构建使用的 Fabric API 对齐整合包版本，或要求用户升级 Fabric API。
- **纯客户端 Mod**：单人、联机都只需要客户端安装，服务器无需安装；若被放入专用服务端，Fabric Loader 会因 `environment: client` 静默跳过，不会导致崩溃。
- **Gradle Wrapper**：`gradle/wrapper/gradle-wrapper.properties` 中的 `distributionUrl` 指向腾讯云 Gradle 镜像（官方 `services.gradle.org` 在部分网络环境下会重定向到 GitHub Releases 导致下载超时），并通过 `distributionSha256Sum` 固定了官方 `gradle-9.8.2-bin.zip` 的 SHA-256，Wrapper 下载后会自动校验发行包完整性。如你的网络访问官方地址正常，可自行改回官方地址（该校验值对官方包同样有效）。
- `src/client/resources/.gitkeep` 为空占位文件：`splitEnvironmentSourceSets()` 下客户端资源目录需存在，避免开发运行日志出现 `Class path entries reference missing files: .../build/resources/client` 的良性警告；打包时已通过 `jar { exclude '.gitkeep' }` 将其排除，不会进入产物。
- 多版本策略与版本调研见 `docs/version-matrix.md`。
