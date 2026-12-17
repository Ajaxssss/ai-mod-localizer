# AI Mod Localizer · Fabric Loader 兼容范围与下限矩阵

- 调研日期：2026-12-17（Phase 8，只读调研；未改代码与其它文档）
- 调研：万鉴识（MC 开发顾问）
- 对象：24 个 MC 档案（1.20.1–26.4）当前全部 `loader_version=0.20.1`、`loader_depends=>=0.20.1`；甲方要求"适配更多 Fabric Loader"
- 取证方式（均实查）：
  1. `maven.fabricmc.net/net/fabricmc/fabric-loader` 下载 26 个 Loader jar（0.10.8、0.11.6、0.12.12、0.13.0–0.13.3、0.14.0/5/9/21/25、0.15.0/5/11、0.16.0/5/14、0.17.0/2/3、0.18.0/4/6、0.19.0/2/4、0.20.0/1），`javap -public` 逐版本核对 `FabricLoader` / `ModContainer` / `ModMetadata` / `ModOrigin` / `ModOrigin$Kind` / `Person` / `Version`；
  2. 本机 Gradle 缓存中全部 24 个 Fabric API 主 jar 的 `fabric.mod.json`（`depends.fabricloader` / `depends.java` / `depends.minecraft`）；
  3. `javap -v` 读取各 Loader jar 的 `FabricLoaderImpl` class 文件 major version；读取各 Loader jar 内 `fabric.mod.json`；
  4. GitHub API `FabricMC/fabric-loader` 全部 86 个 release 正文（筛选 Java/JDK/ASM 相关条目）；
  5. 扫描仓库 `src/main`、`src/client`、`src/versions` 的 `net.fabricmc.loader` 用法（`ModScanner.java`、`ResourcePackPublisher.java`、`AimlGuiClient.java`；确认 `src` 下只有 `fabric.mod.json`，**无 mixins json、无 access widener**）。

---

## 0. 结论速览

1. **本模组代码的 Loader API 硬下限 = `0.13.0`**：`ModContainer#getRootPaths()`（`List<Path>`）、`getOrigin()`、`getContainingMod()`（`Optional<ModContainer>`）、`ModOrigin` 类及 `ModOrigin.Kind`（`PATH/NESTED/UNKNOWN`）自 **0.13.0** 起才存在（0.12.12 无 `ModOrigin` 类、无上述方法，0.13.0/0.13.1/0.13.2/0.13.3 实测齐全）。其余用到的 API（`FabricLoader.getInstance/getGameDir/getConfigDir/getAllMods`、`ModMetadata.getId/getName/getVersion/getType/getDescription/getAuthors/getLicense/getIconPath(int)/getEnvironment`、`Person.getName`、`Version.getFriendlyString`）自 0.10.8 起签名就完全一致。**无需任何反射/兜底代码**，只要 `fabricloader` 声明 `>=0.13.0` 即可保证 `ModScanner`、`AimlGuiClient`、`ResourcePackPublisher` 不触发 `NoSuchMethodError/NoClassDefFoundError`。
2. **实际生效的下限由 Fabric API 决定，远高于 0.13.0**：Fabric API 每个主 jar 的 `fabric.mod.json` 都自报 `depends.fabricloader`（见第 3 节），本模组 `depends` 里写死 `"fabric-api": "*"`，所以玩家装任何 Fabric API 版本时都会先被 Fabric API 自己的 Loader 下限拦住。**各档案建议的 `loader_depends` = 该档案钉住的 Fabric API 版本的 `depends.fabricloader` 下限**：既不虚拟抬门槛（等于 Fabric API 的要求），也不声明一个实际跑不起来的更低值（1.20.1 的 0.92.13 要求 `>=0.16.10`，不是 0.14.21）。
3. **Java 17/21/25 不是 Loader 的门槛**：0.12.12–0.20.1 的 Loader class 文件全部是 **major 52（Java 8 字节码）**，Loader 自身不要求 Java 17/21/25；Java 下限来自 MC 版本（1.20.1–1.20.4=17、1.20.5–1.21.11=21、26.x=25）和 Fabric API 的 `depends.java`（与之一致）。26.x 档案用到的 Loader 版本下限（0.18.4 / 0.19.3 / 0.20.0）是由 26.x Fabric API 提出并在 Java 25 上发布的组合；**0.14.x/0.15.x 在 Java 25 上运行未核实**（官方 release 正文无 Java 25 说明），不要用旧 Loader 跑 26.x。
4. **建议 `loader_version`（开发依赖）仍保持 0.20.1 不变**（Loom 1.19.7 + 0.20.1 是全部 24 档案已验证组合；`loader_depends` 只是产物 `fabric.mod.json` 里的运行时声明，两者独立）。**已实测**：Loom 1.19.7（`fabric-loom-remap`）+ MC 1.20.1 + `loader_version=0.14.21` + Fabric API `0.92.13+1.20.1` 在临时目录 `compileJava` 成功（详见第 5 节，`runClient` 未测）。

---

## 1. 源码中的 Fabric Loader API 用法清单（全量扫描）

| 位置 | 用到的 API | 用途 |
|---|---|---|
| `src/client/.../scanner/ModScanner.java` | `FabricLoader.getInstance().getAllMods()` → `Collection<ModContainer>`；`ModContainer.getMetadata()` / `getOrigin()` / `getContainingMod()` / `getRootPaths()`；`ModOrigin.getKind()`；`ModOrigin.Kind.NESTED` / `UNKNOWN` / `.name()`；`ModMetadata.getId()/getName()/getVersion().getFriendlyString()/getType()/getDescription()/getAuthors()/getLicense()/getIconPath(128)/getEnvironment().name()`；`Person.getName()` | 枚举全部已加载 Mod → `ModInput`（`ModManagementScreen`/扫描引擎数据源） |
| `src/client/.../client/gui/AimlGuiClient.java` L165、L966 | `FabricLoader.getInstance().getConfigDir().resolve("ai_mod_localizer")` | 翻译目录 / 状态目录 |
| `src/client/.../pack/ResourcePackPublisher.java` L195–197 | `FabricLoader.getInstance().getGameDir()`、`.getConfigDir()` | 定位 `resourcepacks/` 与配置目录 |
| `src/main/.../gui/ModFilters.java` 等 | 仅字符串 `"fabricloader"`（内置 id 黑名单/受保护命名空间） | 非 API 调用 |

> 无 `FabricLoader#getModContainer`、`isModLoaded`、`getObjectShare`、`MappingResolver`、`getEntrypoints` 等其它调用；无 Mixin / AW。

## 2. 各 API 最早出现版本（javap 逐版本实测）

| API | 0.10.8 | 0.11.6 | 0.12.12 | 0.13.0 | 0.14.0 | 0.14.21 | 0.15.0 | 0.16.0 | 0.17.0 | 0.18.0 | 0.19.0 | 0.20.0 | 0.20.1 | 最早实测版本 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| `FabricLoader.getInstance()` | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | ≤0.10.8 |
| `getGameDir()` → `Path` | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | ≤0.10.8 |
| `getConfigDir()` → `Path` | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | ≤0.10.8（返回 `Path`，不是 `File`） |
| `getAllMods()` → `Collection<ModContainer>` | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | ≤0.10.8 |
| `ModContainer.getMetadata()` | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | ≤0.10.8 |
| `ModContainer.getRootPaths()` → `List<Path>` | – | – | **–** | **Y** | Y | Y | Y | Y | Y | Y | Y | Y | Y | **0.13.0** |
| `ModContainer.getOrigin()` → `ModOrigin` | – | – | **–** | **Y** | Y | Y | Y | Y | Y | Y | Y | Y | Y | **0.13.0** |
| `ModContainer.getContainingMod()` → `Optional<ModContainer>` | – | – | **–** | **Y** | Y | Y | Y | Y | Y | Y | Y | Y | Y | **0.13.0** |
| `ModOrigin` 类 / `ModOrigin.getKind()` | – | – | **–** | **Y** | Y | Y | Y | Y | Y | Y | Y | Y | Y | **0.13.0** |
| `ModOrigin.Kind.{PATH,NESTED,UNKNOWN}` | – | – | – | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | **0.13.0** |
| `ModMetadata.getType()` → `String`（不是枚举） | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | ≤0.10.8 |
| `ModMetadata.getVersion()` → `Version`、`Version.getFriendlyString()` | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | ≤0.10.8 |
| `ModMetadata.getId()/getName()/getDescription()/getAuthors()/getLicense()/getIconPath(int)/getEnvironment()` | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | ≤0.10.8 |
| `Person.getName()` | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | Y | ≤0.10.8 |

补充：
- 0.13.x 同时保留已弃用的 `ModContainer.getRootPath()`；0.14–0.20 仍保留（本模组未用）。
- 未出现任何返回类型/泛型变化：`List<Path> getRootPaths()`、`Optional<ModContainer> getContainingMod()`、`Path getConfigDir()` 从 0.13.0 到 0.20.1 签名逐版一致（0.13.0/0.13.1/0.13.2/0.13.3/0.14.0/0.14.5/0.14.9/0.14.21/0.14.25/0.15.0/0.15.5/0.15.11/0.16.0/0.16.5/0.16.14/0.17.0/0.17.2/0.17.3/0.18.0/0.18.4/0.18.6/0.19.0/0.19.2/0.19.4/0.20.0/0.20.1 全部核对）。
- 0.16.x 起 `ModContainer` 新增 `getContainedMods()/findPath()/getRoot()` 默认方法，旧方法无删除；0.18+ 未改动本模组用到的任何方法。
- **0.10.8/0.11.6 的 `ModContainer` 只有 `getMetadata()` 与 `getRootPath()`**：若降到 0.12.x 及以下，`ModScanner.toInput` 在 `container.getOrigin()` 处会抛 `NoSuchMethodError`（被 try/catch 捕获后整批容器可能全部降级成 issue），`ModOrigin` 引用还会在类加载/首次解析时抛 `NoClassDefFoundError`。

### 2.1 若硬要兼容 ≤0.12.x（不推荐，仅备选方案）

- 不建议：0.12.x 发布于 2021–2022 年，不支持 1.20+ 的现代打包，且 Fabric API 所有候选版本都要求 ≥0.14.22，实际不可能同时满足。
- 如未来确有需求，可不动公共语义地做三处隔离：`getConfigDir()` 用 `getGameDir().resolve("config")` 兜底；`getRootPaths()` 用 `getRootPath()` 单元素列表兜底；`getOrigin()/getContainingMod()/ModOrigin.Kind` 用反射或 `originKind="unknown"` 兜底（`ModInput.originKind/containingModId` 允许 null/占位）。但引入这些只会增加维护成本，**结论是直接声明 `fabricloader >=0.13.0` 作为代码下限**。

---

## 3. 各 MC 档案的 Fabric API 传递下限与建议 `loader_depends`

`fabric_api_version` 取自 `gradle/mc/<profile>.properties`；`Fabric API 要求 loader` / `java` 取自本机 Gradle 缓存中对应 Fabric API 主 jar 的 `fabric.mod.json`（逐字实读）；"代码下限" 恒为 0.13.0。

| MC 档案 | Fabric API（档案钉住版本） | Fabric API 自报 `depends.fabricloader` | Fabric API `depends.java` | 本模组代码下限 | **建议 `loader_depends`** | 说明 |
|---|---|---|---|---|---|---|
| 1.20.1 | `0.92.13+1.20.1` | **`>=0.16.10`** | `>=17` | `>=0.13.0` | **`>=0.16.10`** | 注意不是 0.14.21：0.92.13 的 1.20.1 末版自身要求 0.16.10；0.14.21/0.15.x 想跑 1.20.1 只能配更旧的 Fabric API（且本模组未验证） |
| 1.20.2 | `0.91.6+1.20.2` | `>=0.14.22` | `>=17` | `>=0.13.0` | **`>=0.14.22`** | 与 Fabric API 一致 |
| 1.20.3 | `0.91.1+1.20.3` | `>=0.14.23` | `>=17` | `>=0.13.0` | **`>=0.14.23`** | |
| 1.20.4 | `0.97.3+1.20.4` | `>=0.15.1` | `>=17` | `>=0.13.0` | **`>=0.15.1`** | |
| 1.20.5 | `0.97.8+1.20.5` | `>=0.15.6` | `>=21` | `>=0.13.0` | **`>=0.15.6`** | Java 21 起 |
| 1.20.6 | `0.100.8+1.20.6` | `>=0.15.6` | `>=21` | `>=0.13.0` | **`>=0.15.6`** | |
| 1.21 | `0.102.0+1.21` | `>=0.15.11` | `>=21` | `>=0.13.0` | **`>=0.15.11`** | |
| 1.21.1 | `0.116.19+1.21.1` | `>=0.15.11` | `>=21` | `>=0.13.0` | **`>=0.15.11`** | |
| 1.21.2 | `0.106.1+1.21.2` | `>=0.16.7` | `>=21` | `>=0.13.0` | **`>=0.16.7`** | |
| 1.21.3 | `0.114.1+1.21.3` | `>=0.16.8` | `>=21` | `>=0.13.0` | **`>=0.16.8`** | |
| 1.21.4 | `0.119.4+1.21.4` | `>=0.16.9` | `>=21` | `>=0.13.0` | **`>=0.16.9`** | |
| 1.21.5 | `0.128.2+1.21.5` | `>=0.16.10` | `>=21` | `>=0.13.0` | **`>=0.16.10`** | |
| 1.21.6 | `0.128.2+1.21.6` | `>=0.16.13` | `>=21` | `>=0.13.0` | **`>=0.16.13`** | |
| 1.21.7 | `0.129.0+1.21.7` | `>=0.16.13` | `>=21` | `>=0.13.0` | **`>=0.16.13`** | |
| 1.21.8 | `0.136.1+1.21.8` | `>=0.16.13` | `>=21` | `>=0.13.0` | **`>=0.16.13`** | |
| 1.21.9 | `0.134.1+1.21.9` | `>=0.17.0` | `>=21` | `>=0.13.0` | **`>=0.17.0`** | |
| 1.21.10 | `0.138.4+1.21.10` | `>=0.17.0` | `>=21` | `>=0.13.0` | **`>=0.17.0`** | |
| 1.21.11 | `0.141.7+1.21.11` | `>=0.17.3` | `>=21` | `>=0.13.0` | **`>=0.17.3`** | |
| 26.1 | `0.145.1+26.1` | `>=0.18.4` | `>=25` | `>=0.13.0` | **`>=0.18.4`** | Java 25 起 |
| 26.1.1 | `0.145.4+26.1.1` | `>=0.18.4` | `>=25` | `>=0.13.0` | **`>=0.18.4`** | |
| 26.1.2 | `0.155.5+26.1.2` | `>=0.18.4` | `>=25` | `>=0.13.0` | **`>=0.18.4`** | |
| 26.2 | `0.161.2+26.2` | `>=0.18.4` | `>=25` | `>=0.13.0` | **`>=0.18.4`** | |
| 26.3 | `0.169.0+26.3` | `>=0.19.3` | `>=25` | `>=0.13.0` | **`>=0.19.3`** | 若升到 `0.169.4+26.3` 仍为 `>=0.19.3`（同线） |
| 26.4 | `0.169.4+26.4` | `>=0.20.0` | `>=25` | `>=0.13.0` | **`>=0.20.0`** | 26.4 不能配 <0.20.0 的 Loader（Fabric API 自身即拒绝） |

结论/决策建议：
- **取 Fabric API 下限作为 `loader_depends`**（表中"建议"列），而不是统一 0.14.21、也不是我们的 0.13.0 代码下限。理由：(a) Fabric API 是本模组硬依赖，低版本 Loader 会先被 Fabric API 拦下，我们写更低值只会得到"本模组通过、Fabric API 报错"的割裂提示；(b) 每个档案只实测/发布对应 Fabric API 版本；(c) 写 Fabric API 的精确下限不会额外收窄玩家群体（他们本来就至少要装满足 Fabric API 的 Loader）。
- 玩家场景：只升 Fabric Loader 不升 Fabric API —— 满足该档案的 `>=X` 即可，例如 1.21.1 玩家用 Loader 0.15.11 + Fabric API 0.116.19 可运行本模组，不必被现档案的 `>=0.20.1` 挡在门外；1.20.1 玩家最低要 Loader 0.16.10（因 Fabric API 0.92.13 要求）。这正是本次"适配更多 Fabric Loader"的收益：1.20.2–1.21.11 各档案从 `>=0.20.1` 降到 `>=0.14.22`–`>=0.17.3`。
- `loader_version`（开发依赖）建议继续 0.20.1（全部 24 档案现成验证）；`loader_depends` 只在各自 `materials/properties` 里改，`fabric.mod.json` 现用 `${fabricloader_depends}` 占位符展开，无需动模板。
- 想验证"旧 Loader 真能跑"时，可临时 `-Ploader_version=<x>`（若 build.gradle 支持覆盖）或改临时档案副本；不要改默认 26.4 档案。

---

## 4. Java 17 / 21 / 25 与 Loader 的关系

| 事实 | 证据 |
|---|---|
| Loader 自身字节码目标 = Java 8，从 0.12.12 到 0.20.1 的 `FabricLoaderImpl` 均为 `major version: 52` | `javap -v` 实测（0.10.8/0.11.6 的 impl 类名不同未取到，未核实；不影响结论） |
| Loader jar 内 `fabric.mod.json` 无 `depends.java`（0.14.21/0.15.11/0.16.10/0.17.3/0.18.4/0.19.3/0.20.1 实读），仅有 `jars: META-INF/jars/mixinextras-fabric-*.jar` | 0.15.11 起内置 MixinExtras 0.3.5；0.16.10=0.4.1；0.17.3/0.18.4=0.5.0；0.19.3=0.5.4；0.20.1=0.5.5。本模组无 Mixin，不依赖 MixinExtras |
| Java 17/21/25 下限由 **MC 版本 + Fabric API** 决定：1.20.x Fabric API 要求 `java >=17`（1.20.5 起 `>=21`）；26.x Fabric API 要求 `>=25` | 24 个 Fabric API jar 的 `depends.java` 实读（第 3 节表） |
| Loader release 正文（86 个）只有 ASM/Mixin 版本更新提及，**未出现"Java 25 支持"明文**：0.16.14 "Update ASM and Mixin"；0.17.3 "Update to ASM 9.9"；0.19.3 "Update ASM and Tiny Remapper"；0.20.0 "ASM 9.11"；0.20.1 "Revert ASM 9.11 update" | GitHub API releases 全量检索 |
| 26.x（Java 25）被 Fabric API 官方支持的 Loader 组合：26.1–26.2 → `>=0.18.4`；26.3 → `>=0.19.3`；26.4 → `>=0.20.0` | 第 3 节 |
| 0.14.x / 0.15.x 能否在 Java 21/25 上运行：**未核实**（无官方声明；0.14.21 发布于 Java 17 时代、0.15.11 发布于 Java 21 初期）。可确定的是它们即使能跑在 Java 25，也过不了 26.x Fabric API 的 `fabricloader` 下限 | — |

实践建议：
- 按 MC 档案选择 Java（与现有 `java_release` 一致）：1.20.1–1.20.4 → 17；1.20.5–1.21.11 → 21；26.x → 25。Loader 下限跟随上表，**不需要**为 Java 17/21/25 单独设 Loader 下限。
- 若玩家报告"1.20.1 用 Java 17 + Loader 0.16.10 正常、Java 21 + Loader 0.16.10 未验证"，按正常处理：1.20.1 官方 Java 版本就是 17。

---

## 5. Loom 1.19.7 以旧 `loader_version` 作 `modImplementation` 能否编译/运行

- **结论（分析）**：可以。依据：(a) `fabric-loader` 的 maven 产物是普通 mod jar（自带 `fabric.mod.json`），0.13.0–0.20.1 的公共 API 包名/签名与本模组用法一致（第 2 节），源码对 0.13.0+ 均可编译；(b) Loom 文档明确 "Loom supports all versions of Minecraft" 且 remap 插件对 1.20.1–1.21.11 通用；Loom 1.19.7 不使用 Loader 的新 API 生成 dev 启动。风险点：Loom 自身 `fabric-loader` 依赖仅用于 dev launch classpath，若所选 Loader 与所选 MC/Java 不匹配（例如 1.20.1 配 Loader 0.13.0 的 dev 环境），问题会出现在 `runClient` 启动而非 `compileJava`。
- **实测已通过（2026-12-17，临时目录 `%TEMP%\aiml-loomtest`，未触碰仓库）**：`net.fabricmc.fabric-loom-remap` **1.19.7** + Gradle 9.8.2 + JDK 25（Gradle 运行 JVM）+ `minecraft 1.20.1` + `mappings loom.officialMojangMappings()` + `modImplementation "net.fabricmc:fabric-loader:0.14.21"` + `modImplementation "net.fabricmc.fabric-api:fabric-api:0.92.13+1.20.1"` + `options.release = 17`，测试源文件 `t.Probe` 一次性调用本模组用到的全部 Loader API（`getInstance/getGameDir/getConfigDir/getAllMods/getMetadata/getOrigin/getKind/Kind.NESTED/Kind.UNKNOWN/getContainingMod/getRootPaths/getAuthors/getLicense/getIconPath(128)/getType/getEnvironment/getVersion().getFriendlyString()/getName()/getDescription()/getId()`），执行 `gradlew -p <tmp> compileJava` → **BUILD SUCCESSFUL**（2m26s，`Fabric Loom: 1.19.7`）。即 **Loom 1.19.7 可以用旧 `loader_version`（0.14.21）作 `modImplementation` 完成编译**，且 `loader_version=0.14.21` 与 `fabric-api 0.92.13+1.20.1` 在编译期无冲突。
- **未实测部分**：`runClient`（旧 Loader 0.14.21 dev 启动 1.20.1）未跑；1.20.1 配 0.14.21 在**生产**环境会被 Fabric API 0.92.13 的 `fabricloader >=0.16.10` 依赖检查拒绝（与编译无关）。1.21.x/26.x 的旧 Loader 组合未做 Loom 实验（按同一机制推断可行）。**runClient 项标注"未核实"**。
- 为什么不必为兼容扩围改 `loader_version=0.20.1`：开发依赖版本不影响产物可运行的 Loader 下限（本模组字节码只引用 0.13.0 起就存在的 Loader API，`Probe` 已用 0.14.21 编译验证）；`fabric.mod.json` 的 `fabricloader` 才决定运行时门槛。若想进一步验证，建议在临时档案用旧 Loader 跑 `runClient` 冒烟（见第 6 节）。

---

## 6. 验证建议

| 级别 | 组合 | 目的 |
|---|---|---|
| 必须（负向，成本低） | 1.20.1 + Loader `0.15.11`（低于 `>=0.16.10`） | 确认 Fabric API/本模组依赖检查给出清晰"需要 fabricloader >=0.16.10"报错，不崩溃 |
| 必须（正向代表） | 1.20.1 + Loader `0.16.10`；1.21.1 + Loader `0.15.11`；1.21.11 + Loader `0.17.3`；26.1.2 + Loader `0.18.4`；26.4 + Loader `0.20.0` | 覆盖 Java 17 / 21 / 25 与表中全部下限代际（每档各 1 次 `runClient` 冒烟：打开 Mod 管理页 + 触发一次扫描，确认 `ModScanner`、`getConfigDir`、`ResourcePackPublisher` 正常） |
| 抽样（正向） | 1.20.2 + `0.14.22`、1.20.4 + `0.15.1`、1.21.4 + `0.16.9`、1.21.8 + `0.16.13`、1.21.10 + `0.17.0`、26.3 + `0.19.3` | 覆盖其余下限；若时间有限可只做编译级 + 依赖检查 |
| 仅声明兼容（不做实机） | 其余档案按其 Fabric API 下限声明；`0.13.0`–`0.14.21` 之间的 Loader 只作为"代码 API 足够"的理论范围，不写入任何档案的 `loader_depends`（因为对应 Fabric API 不接受） | 控制验证成本 |
| 建议的 Loom 实验 | 临时目录：Loom `1.19.7`（`net.fabricmc.fabric-loom-remap`）+ MC 1.20.1 + `loader_version=0.14.21` + `fabric-api 0.92.13+1.20.1` + `Probe.java` 调全部已用 API，`compileJava` | 回答"Loom 1.19.7 能否以旧 loader 作 modImplementation 编译" |

---

## 7. 未核实项

| 项 | 状态 | 影响 |
|---|---|---|
| Loom 1.19.7（`fabric-loom-remap`）+ `loader_version=0.14.21` + MC 1.20.1 + Fabric API `0.92.13+1.20.1` 临时目录 `compileJava` | **已实测通过**（BUILD SUCCESSFUL，2m26s；`Probe.java` 覆盖全部已用 Loader API） | 结论：旧 loader_version 可作 `modImplementation` 开发依赖 |
| 同上组合的 `runClient`（旧 Loader dev 启动） | 未核实 | 仅影响"用旧 Loader 开发调试"体验；不影响产物声明与 `loader_version` 保持 0.20.1 的方案 |
| 1.21.x / 26.x 档案的 Loom + 旧 loader_version 组合 | 未逐一实测（按同一机制推断可行） | 同样不影响声明方案 |
| Loader 0.10.8 / 0.11.6 的 `FabricLoaderImpl` class major version | 未核实（类名不同）；0.12.12–0.20.1 已实测为 52 | 不影响结论 |
| 0.14.x / 0.15.x 在 Java 21/25 上运行 | 未核实（无官方声明） | 不推荐也不需要在任何档案使用 |
| 旧 Loader（<0.20.1）下 `ModScanner` 的 `getContainingMod()` 在 NESTED 容器的实际行为、`getRootPaths()` 对 Fabric API 嵌套模块的返回 | 未实机核对；API 存在且 jared 模块在旧 Loader 同样以 NESTED 容器加载（逻辑推断） | 建议在代表档案冒烟时顺带核对扫描到的 Fabric API 子模块 originKind/containingModId |
| 把 `loader_depends` 改为低于 `0.20.1` 后，旧 Loader 上 Fabric API 内部行为差异（如 0.14.x 对 26.x 不存在，0.15.x 对 1.20.x） | 未逐一实机 | 用第 6 节代表组合覆盖 |
| `gradle/mc` 中有些 Fabric API 版本可能后续升级（如 26.3 → 0.169.4+26.3） | 升级后需重读该 jar 的 `depends.fabricloader`（同线预期不变） | 低 |

---

## 8. 主要来源

- `https://maven.fabricmc.net/net/fabricmc/fabric-loader/maven-metadata.xml` 及 `net/fabricmc/fabric-loader/<v>/fabric-loader-<v>.jar`（26 个版本，javap 核对）
- `https://api.github.com/repos/FabricMC/fabric-loader/releases`（86 个 release，发布时间与正文）
- 本机 `~/.gradle/caches/modules-2/files-2.1/net.fabricmc.fabric-api/fabric-api/*/*.jar` 内 `fabric.mod.json`（24 个档案对应版本，实读 `depends.fabricloader` / `depends.java` / `depends.minecraft`）
- 仓库 `src/main`、`src/client`、`src/versions`（Fabric Loader API 用法全量 grep）与 `gradle/mc/*.properties`（24 档案当前 `loader_version` / `loader_depends` / `fabric_api_version`）
- `docs.fabricmc.net/develop/loom/`（Loom 版本无关性说明）
