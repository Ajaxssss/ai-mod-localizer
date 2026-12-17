# AI Mod Localizer · 版本矩阵与兼容层调研（Minecraft 1.20.1 – 26.4）

> 注（Phase 8 更新）：本文中「fabricloader `>=0.20.1`」为 Phase 7 当时口径；Phase 8 已按各档案对齐 Fabric API 的传递下限放宽到 `>=0.14.22`–`>=0.20.1`（26.4 保持 `>=0.20.1`），最新 Loader 兼容范围见 [fabric-loader-compat-matrix.md](fabric-loader-compat-matrix.md) 与 [version-compatibility.md](version-compatibility.md) §2.1。

- 调研日期：2026-12-17
- 调研：万鉴识（MC 开发顾问）；对象：Fabric 客户端 Mod 兼容扩围（只读调研，未改 build.gradle / 源码）
- 取证方式（均为实查，非记忆）：
  1. `maven.fabricmc.net` 的 `fabric-api` / `fabric-loom` / `fabric-loom-remap` 的 `maven-metadata.xml`（2026-12-17 拉取）；
  2. `maven.terraformersmc.com` 逐个下载 ModMenu 7.0.1 → 22.0.0-rc.1 共 50 个 jar，读 jar 内 `fabric.mod.json` 的 `depends`；
  3. `meta.fabricmc.net/v2/versions/loader/<mc>` 逐版本查询推荐 Loader；
  4. Mojang `launchermeta` 版本清单 + 各版本 `client.txt`（official Mojang mappings，含完整方法签名）下载 13 份逐版本比对；26.x 无混淆，直接 `javap` 本机 Loom 缓存的 `minecraft-clientonly-deobf-26.x.jar` / `minecraft-common-deobf-26.x.jar`；
  5. `fabric-example-mod` 的 `1.20.1` / `1.21.1` / `1.21.11` 分支（raw.githubusercontent.com）实读 `gradle.properties`、`build.gradle`、`fabric.mod.json`、`gradle-wrapper.properties`；
  6. `docs.fabricmc.net/develop/loom/` 与 `docs.fabricmc.net/26.1.2/develop/porting/`；
  7. 资源包/数据包格式：1.20.1、1.21.1、26.1–26.4 直接读客户端缓存 jar 内 `version.json` 的 `pack_version`；其余版本取 `minecraft.wiki/w/Pack_format`；26.4 交叉核对 `minecraft.wiki/w/Java_Edition_26.4`；
  8. Fabric API 1.20.1 / 1.21.1 / 1.21.11 / 26.x 的嵌套模块 jar 用 `javap` 核对 `ClientCommandManager` / `ClientCommands` 等；
  9. 现有源码扫描（`src/client`、`src/main`、`src/versions/*`）确认哪些差异会真实命中本模组。

---

## 0. 结论速览

- **Loader 全版本统一 `0.20.1`**：`meta.fabricmc.net` 对 1.20.1–26.4 每个版本的首位推荐都是 `0.20.1 (stable)`；`fabric-example-mod` 的 1.20.1 / 1.21.1 / 1.21.11 分支也都 pin `loader_version=0.20.1`。**不存在"旧版要用旧 Loader"**。
- **Loom 可用 `1.19.7` 统一，但插件 id 必须按混淆与否二分**：
  - 1.20.1–1.21.11（仍混淆）：`net.fabricmc.fabric-loom-remap`（legacy `fabric-loom` 不推荐）；
  - 26.1–26.4（未混淆）：`net.fabricmc.fabric-loom`。
  - 两个插件 marker 在 maven 上都有 `1.19.7`；官方 example-mod 三个旧分支均 pin Loom `1.19-SNAPSHOT` + **Gradle 9.8.2**，即 Loom 1.19 线 + Gradle 9.8.2 对旧版 remap 模式是官方验证组合。
- **Java release**：1.20.1 / 1.20.2 / 1.20.4 → **17**；1.20.5–1.21.11 → **21**；26.x → **25**（Mojang 版本 JSON `javaVersion.majorVersion` 实查）。
- **资源包格式（主版本）**：1.20.1=15 → 1.20.2=18 → 1.20.4=22 → 1.20.6=32 → 1.21/1.21.1=34 → 1.21.4=46 → 1.21.5=55 → 1.21.6=63 → 1.21.8=64 → 1.21.9/10=69.0 → 1.21.11=75.0 → 26.1/26.1.2=84.0 → 26.2=88.0 → **26.3=97.1（注意不是 97）** → 26.4=104.0（26.x 为实读 `version.json`）。
- **API 代际断点（决定兼容层怎么拆）**：1.20.1 ｜ 1.20.2 ｜ 1.20.4（列表 5 参构造）｜ 1.21.6（`WorldVersion` 改名）｜ 1.21.9（输入事件对象化、Entry `renderContent` + `getContentX/Y/Right`、`PackFormat`）｜ 26.1（`GuiGraphicsExtractor`、`extractRenderState`、`ClientCommands`）｜ 26.4（渲染入口去鼠标参数）。

---

## 1. 主矩阵（16 个目标版本）

> 图例（构建列）：**remap** = `net.fabricmc.fabric-loom-remap` 1.19.7 + `mappings loom.officialMojangMappings()` + `modImplementation`/`modCompileOnly`/`modRuntimeOnly` + `remapJar`；**plain** = `net.fabricmc.fabric-loom` 1.19.7 + 无 mappings + `implementation`/`compileOnly`/`runtimeOnly` + 无 `remapJar`。Gradle 全部 9.8.2。

| MC | Fabric API 最新（maven 实查） | ModMenu（jar 内 depends 实查） | Loader | Java | pack format 资源/数据 | 构建 |
|---|---|---|---|---|---|---|
| **1.20.1** | `0.92.13+1.20.1` | `7.2.2`（`minecraft >=1.19.4-`，7.x 末版） | 0.20.1 | 17 | 15 / 15 | remap |
| **1.20.2** | `0.91.6+1.20.2` | `8.0.1`（`>=1.20.2-`） | 0.20.1 | 17 | 18 / 18 | remap |
| **1.20.4** | `0.97.3+1.20.4` | `9.2.0`（`>=1.20.3`，9.x 末版） | 0.20.1 | 17 | 22 / 26 | remap |
| **1.20.6** | `0.100.8+1.20.6` | `10.0.0`（`>=1.20.5-`，仅此一版） | 0.20.1 | 21 | 32 / 41 | remap |
| **1.21** | `0.102.0+1.21` | `11.0.5`（`>=1.21-beta.2`） | 0.20.1 | 21 | 34 / 48 | remap |
| **1.21.1** | `0.116.19+1.21.1` | `11.0.5` | 0.20.1 | 21 | 34 / 48 | remap |
| **1.21.4** | `0.119.4+1.21.4` | `13.0.4`（`>=1.21.4-rc.3`） | 0.20.1 | 21 | 46 / 61 | remap |
| **1.21.5** | `0.128.2+1.21.5` | `14.0.2`（`>=1.21.5 <1.21.6`） | 0.20.1 | 21 | 55 / 71 | remap |
| **1.21.8** | `0.136.1+1.21.8` | `15.0.2`（`~1.21.6`，覆盖 1.21.6–1.21.8） | 0.20.1 | 21 | 64 / 81 | remap |
| **1.21.10** | `0.138.4+1.21.10` | `16.0.1`（`>=1.21.9- <1.21.11`） | 0.20.1 | 21 | 69.0 / 88.0 | remap |
| **1.21.11** | `0.141.7+1.21.11` | `17.0.1`（稳定）/ `17.1.0-beta.2`（maven latest）（`>=1.21.11 <26`） | 0.20.1 | 21 | 75.0 / 94.1 | remap |
| **26.1** | `0.145.1+26.1` | `18.0.2`（稳定）/ `18.1.0-beta.2`（最新）（`>=1.26-`） | 0.20.1 | 25 | 84.0 / 101.1 | plain |
| **26.1.2** | `0.155.5+26.1.2` | `18.1.0-beta.2`（现档案同款） | 0.20.1 | 25 | 84.0 / 101.1 | plain |
| **26.2** | `0.161.2+26.2` | `20.0.5`（`>=26.2 <26.3-alpha.3`） | 0.20.1 | 25 | 88.0 / 107.1 | plain |
| **26.3** | `0.169.4+26.3`（现档案 `0.169.0+26.3` 也可） | `21.0.3`（`>=26.3-`） | 0.20.1 | 25 | **97.1** / 121.0 | plain |
| **26.4** | `0.169.4+26.4`（现档案同款） | `22.0.0-rc.1`（`>=26.4-`，尚无正式版） | 0.20.1 | 25 | 104.0 / 129.0 | plain |

说明：
- ModMenu 18.0.2 是 26.1 线稳定版；18.1.0-beta.2 是 maven latest 且现档案在用，二选一皆可。
- 26.3 的 Fabric API 最新是 `0.169.4+26.3`（比现档案 `0.169.0+26.3` 新）；是否升级由构建实测决定，不阻塞兼容扩围。

## 2. 同系列全量补丁版本（Fabric 有记录的全部版本名）

| MC | Fabric API 最新 | ModMenu 推荐 | pack format 资源/数据 | Java |
|---|---|---|---|---|
| 1.20.1 | `0.92.13+1.20.1` | 7.2.2 | 15 / 15 | 17 |
| 1.20.2 | `0.91.6+1.20.2` | 8.0.1 | 18 / 18 | 17 |
| 1.20.3 | `0.91.1+1.20.3` | 9.2.0 | 22 / 26 | 17 |
| 1.20.4 | `0.97.3+1.20.4` | 9.2.0 | 22 / 26 | 17 |
| 1.20.5 | `0.97.8+1.20.5` | 10.0.0 | 32 / 41 | 21 |
| 1.20.6 | `0.100.8+1.20.6` | 10.0.0 | 32 / 41 | 21 |
| 1.21 | `0.102.0+1.21` | 11.0.5 | 34 / 48 | 21 |
| 1.21.1 | `0.116.19+1.21.1` | 11.0.5 | 34 / 48 | 21 |
| 1.21.2 | `0.106.1+1.21.2` | 12.0.1（`>=1.21.2-`） | 42 / 57 | 21 |
| 1.21.3 | `0.114.1+1.21.3` | 12.0.1 | 42 / 57 | 21 |
| 1.21.4 | `0.119.4+1.21.4` | 13.0.4 | 46 / 61 | 21 |
| 1.21.5 | `0.128.2+1.21.5` | 14.0.2 | 55 / 71 | 21 |
| 1.21.6 | `0.128.2+1.21.6` | 15.0.2 | 63 / 80 | 21 |
| 1.21.7 | `0.129.0+1.21.7` | 15.0.2 | 64 / 81 | 21 |
| 1.21.8 | `0.136.1+1.21.8` | 15.0.2 | 64 / 81 | 21 |
| 1.21.9 | `0.134.1+1.21.9` | 16.0.1 | 69.0 / 88.0 | 21 |
| 1.21.10 | `0.138.4+1.21.10` | 16.0.1 | 69.0 / 88.0 | 21 |
| 1.21.11 | `0.141.7+1.21.11` | 17.0.1 / 17.1.0-beta.2 | 75.0 / 94.1 | 21 |
| 26.1 | `0.145.1+26.1` | 18.0.2 | 84.0 / 101.1 | 25 |
| 26.1.1 | `0.145.4+26.1.1` | 18.0.2 / 18.1.0-beta.2 | 84.0 / 101.1 | 25 |
| 26.1.2 | `0.155.5+26.1.2` | 18.1.0-beta.2 | 84.0 / 101.1 | 25 |
| 26.2 | `0.161.2+26.2` | 20.0.5 | 88.0 / 107.1 | 25 |
| 26.3 | `0.169.4+26.3` | 21.0.3 | 97.1 / 121.0 | 25 |
| 26.4 | `0.169.4+26.4` | 22.0.0-rc.1 | 104.0 / 129.0 | 25 |
| 26.4.1 | `0.169.4+26.4.1` | 22.0.0-rc.1 | 104.0（沿用 26.4，待正式版确认） | 25 |

> 表中 1.20.3 / 1.20.5 / 1.21.2 / 1.21.3 / 1.21.6 / 1.21.7 / 1.21.9 仅做了 maven/元数据核对，未逐一下载 mappings；其 API 代际按同线相邻版本归并（见第 4 节）。1.21.6、1.21.9 已下载 mappings 实测（用于确定 `WorldVersion` / `PackFormat` 断点）。

---

## 3. 构建体系结论

| 项目 | 1.20.1 – 1.21.11（混淆） | 26.1 – 26.4（未混淆） |
|---|---|---|
| 插件 id | `net.fabricmc.fabric-loom-remap`（legacy `fabric-loom` 已不推荐） | `net.fabricmc.fabric-loom` |
| 版本 | `1.19.7`（marker 存在；官方 example 写 `1.19-SNAPSHOT`） | `1.19.7`（现用） |
| Gradle | **9.8.2**（official example 1.20.1/1.21.1/1.21.11 分支 wrapper 均为 9.8.2） | 9.8.2（现用） |
| `mappings` | **必须**：`mappings loom.officialMojangMappings()` | 无此行 |
| `minecraft` 依赖 | `minecraft "com.mojang:minecraft:<mc>"`（Loom 自动注入仓库） | 同左 |
| loader / fabric-api | `modImplementation` | `implementation` |
| ModMenu | `modCompileOnly` + `modRuntimeOnly`（**不能**沿用 `compileOnly`/`runtimeOnly`，否则不 remap，其内部仍为 intermediary `class_437`，编译即失败） | `compileOnly` + `runtimeOnly`（现用） |
| 产物任务 | Loom 自动配 `remapJar`/`remapSourcesJar`，`jar` 被加 `-dev` 分类器；`build` 依赖 `remapJar` | `jar`（现用） |
| Java | `options.release = 17/21`；`sourceCompatibility/targetCompatibility` 同值 | `options.release = 25` |
| `fabric.mod.json` | 同现结构，仅 depends 值按版本（见 4.10） | 同现结构 |

⚠️ 坑位（构建）：
1. **插件 id 不能写死**：旧版档案必须走 `fabric-loom-remap`，26.x 仍用 `fabric-loom`。`plugins {}` 里 `version "${loom_version}"` 本项目已验证可用，id 用属性插值（如 `id "${loom_plugin_id}"`）在 Groovy DSL 通常可行但需实测；若受 Gradle 约束，退路是旧版档案改用独立脚本/独立 `apply plugin`（同一工程同时 apply 两个 Loom 插件不安全）。建议在 `gradle/mc/<profile>.properties` 增加 `loom_plugin_id`、`compat_layer`。
2. **`jar { archiveFileName = ... }` 在 remap 模式失效风险**：remap 模式下最终产物由 `remapJar` 生成（`jar` 退为 `-dev`）。自定义文件名（`-mc1.20.1` 后缀等）应改用 `base { archivesName = ... }` 或在 `remapJar` 上设置，并在 `build-<profile>/libs` 实测产物名唯一、无 `-dev` 杂包。
3. **`runClient` 的 JVM**：Gradle 当前跑在 JDK 25；1.20.1–1.20.4 游戏要求 Java 17、1.20.5–1.21.11 要求 Java 21。编译只要 `options.release` 即可（javac 25 支持 `--release 17/21`），但实机验证旧版必须切运行时（`org.gradle.java.home` 或工具链），否则属于"未验证"。
4. **依赖配置名按档案切换**：`modImplementation/modCompileOnly/modRuntimeOnly` ↔ `implementation/compileOnly/runtimeOnly`，可用变量配置名 + `add(cfg, ...)` 统一处理；不要在一个档案里混用两套。

---

## 4. 关键 API 差异风险点（给 java-mod-engineer 实现兼容层）

### 4.0 五代 API 总表（已按 mappings/javap 实测）

| 代际 | 覆盖 MC | Screen 渲染入口 | AbstractWidget | List Entry 抽象渲染方法 | Entry `getContentX/Y/Right` | 列表构造器 | 输入事件 | `keyPressed` |
|---|---|---|---|---|---|---|---|---|
| G0 | 1.20.1 | `render(GuiGraphics,int,int,float)` | `renderWidget(GuiGraphics,int,int,float)` | `render(GuiGraphics,int index,int top,int left,int width,int height,int mouseX,int mouseY,boolean hovered,float partialTick)` | 无 | 仅 6 参 | int 型 | `(int,int,int)` |
| G1 | 1.20.2–1.21.8 | 同上（1.21.6 起底层渲染管线换 `Matrix3x2fStack`，但下列签名不变） | 同上 | 同上（1.20.2–1.21.8 完全一致） | 无 | 1.20.2 仅 6 参；1.20.4–1.21.1 仅 5 参；1.21.4–1.21.8 5/6 参并存 | int 型 | `(int,int,int)` |
| G2 | 1.21.9–1.21.11 | 同上 | 同上 | `renderContent(GuiGraphics,int,int,boolean,float)`（参数语义同 26.3 的 mouseX,mouseY,hovered,partialTick） | **有**（1.21.9 起） | 仅 5 参 | `MouseButtonEvent`/`KeyEvent(int,int,int)` | `keyPressed(KeyEvent)` |
| G3 | 26.1–26.3 | `extractRenderState(GuiGraphicsExtractor,int,int,float)` | `extractRenderState(GuiGraphicsExtractor,int,int,float)` | `extractContent(GuiGraphicsExtractor,int,int,boolean,float)` | 有 | 5 参 | 事件对象 | `keyPressed(KeyEvent)`（3 参构造） |
| G4 | 26.4 | `extractRenderState(GuiGraphicsExtractor)` | `extractRenderState(GuiGraphicsExtractor)` | `extractContent(GuiGraphicsExtractor,boolean)` | 有 | 5 参 | 事件对象 | `keyPressed(KeyEvent(int,int,int,boolean))` |

说明：`Screen` 本身从不声明 `renderWidget`/`extractRenderState` 之外的同名方法；`AbstractWidget.render(GuiGraphics,int,int,float)` 在 1.20.1–1.21.11 一直存在（`renderWidget` 的旧公开壳），1.21.11 的 `renderScrollingString(...)` 被 `renderScrollingStringOverContents(ActiveTextCollector,Component,int)` 取代（本模组未用）。

### 4.1 Screen 生命周期与滚动

| 项 | 1.20.1 | 1.20.2–1.21.10 | 1.21.11 | 26.1–26.3 | 26.4 |
|---|---|---|---|---|---|
| `init()`（无参，可覆写） | 有 | 有 | 有 | 有 | 有 |
| `init(Minecraft,int,int)` | 有 | 有 | 变为 `init(int,int)` | `init(int,int)`（final） | `init(int,int)`（final） |
| `repositionElements()` | **有**（1.20.1 即存在，不是 1.20.2 引入） | 有 | 有 | 有 | 有 |
| `resize(Minecraft,int,int)` | 有 | 有 | 变为 `resize(int,int)` | `resize(int,int)` | `resize(int,int)` |
| `rebuildWidgets()` / `clearWidgets()` / `addRenderableWidget` / `removeWidget` | 有 | 有 | 有 | 有 | 有 |
| `renderBackground` | `(GuiGraphics)` | `(GuiGraphics,int,int,float)`；1.20.6 起加 `renderMenuBackground*` | 同左 | 改为 `extractBackground(GuiGraphicsExtractor,...)` | `extractBackground(GuiGraphicsExtractor)` |
| `mouseScrolled` | **3 参** `(double,double,double)` | **4 参** `(double,double,double,double)`（scrollX,scrollY） | 4 参 | 4 参 | 4 参 |
| `renderables` 字段 | 有 | 有 | 有 | 无 | 无 |

- 结论：`AimlScreen` 的 `init()`、`repositionElements()`、`render`/`extractRenderState`、`mouseScrolled` 覆盖点在 **1.20.2–26.4 的 4 参形态**可以完全同源；**只有 1.20.1 需要单独的 `AimlScreen`（3 参 `mouseScrolled`）**。1.20.1 的 `renderBackground(GuiGraphics)` 单参差异只在调用 `super.render(...)` 时由 MC 内部发生，层内无需直接调用时可忽略。

### 4.2 AbstractWidget

- `renderWidget(GuiGraphics,int,int,float)`：1.20.1–1.21.11 全部存在且签名一致 → 旧版共享一份 `GuiCompat` 即可（`widget.renderWidget(g.raw(), mouseX, mouseY, partialTick)`）。
- 1.20.1 缺少 `setHeight(int)`（1.20.2 起才有）、`setSize(int,int)` / `setRectangle(int,int,int,int)`（1.20.4 起才有）；`setX/setY/setWidth/getX/getY/getWidth/getHeight` 1.20.1 即有。现有源码只用了 `setWidth`、`active`、`setX` 等，**不命中**；若后续用 `setHeight/setSize` 需走兼容层。
- `setTooltipDelay(int)` → `setTooltipDelay(Duration)` 断点在 1.20.6（本模组未用）。

### 4.3 ContainerObjectSelectionList / ObjectSelectionList / Entry

- 类名与包名全程不变：`net.minecraft.client.gui.components.{,ContainerObject,Object}SelectionList` 在 1.20.1–26.4 都存在。
- **构造器**（实测，已是本模组直接命中的坑）：
  - 1.20.1、1.20.2：只有 6 参 `(Minecraft,int width,int height,int y0,int y1,int itemHeight)`；
  - 1.20.4–1.21.1：只有 5 参 `(Minecraft,int,int,int,int)`；1.21.4–1.21.8 5 参和 6 参并存；1.21.9+ 只有 5 参；26.x 5 参。
  - 共享代码现在写的是 5 参 `super(minecraft,width,height,y,itemHeight)` → **1.20.1 / 1.20.2 编译不过**，且 `updateSize(int,int,int,int)`（1.20.1/1.20.2）在 1.20.4 起改为 `updateSizeAndPosition(int,int,int)`（负责人已实测确认）。
- **Entry 抽象方法**：1.20.1–1.21.8 都是 10 参 `render(GuiGraphics,int index,int top,int left,int width,int height,int mouseX,int mouseY,boolean hovered,float partialTick)`；`renderBack(...)` 同参（1.20.1–1.21.8 有，1.21.9 起消失）；1.21.9–1.21.11 为 `renderContent(GuiGraphics,int,int,boolean,float)`；26.1–26.3 为 `extractContent(GuiGraphicsExtractor,int,int,boolean,float)`；26.4 为 `extractContent(GuiGraphicsExtractor,boolean)`。
- **`getContentX()/getContentY()/getContentRight()`**（以及 `getContentXMiddle/YMiddle/Bottom/Width/Height`）：**1.21.9 起**才由 `AbstractSelectionList.Entry` 提供（1.21.9/1.21.10/1.21.11 均有，26.x 也有）；**1.20.1–1.21.8 的 Entry 只有 `list` 字段、`render/renderBack/isMouseOver/setFocused/isFocused`（ContainerObject.Entry 另有 `narratables()`、`setFocused(GuiEventListener)` 等）**。共享代码 `ModListEntry`、`IgnoredModsScreen`、`ModDetailScreen`、`ModManagementScreen` 直接调 `getContentX()/getContentY()/getContentRight()` → 旧版兼容层必须在 `VersionSelectionEntry`/`VersionObjectEntry` 里自己用 `render(...)` 的 `left/top/width` 提供同名的 `getContentX()/getContentY()/getContentRight()`（以及若共享代码用到的其他 `getContent*`），并在 `render` 时记录/转发坐标。
- 其它辅助方法：`getRowWidth()` 在列表类上 1.20.1–26.4 都有（本模组子类覆写，安全）；`children()` 由 `ContainerEventHandler` 提供，全版本都有；`getFirstEntryY()`、`clearEntriesExcept`、`scrollToEntry`、`setSelectedIndex(int)` 都是 1.21.9/1.21.4 之后才出现，勿在旧层依赖。
- `AbstractSelectionList.mouseScrolled`：1.20.1 为 3 参、1.20.2–1.21.1 为 4 参、1.21.4 起列表自身不再声明（继承自容器事件处理器）；共享代码不覆写列表滚动，走 `AimlScreen.mouseScrolled`，不受影响。

### 4.4 EditBox

- 构造器 `(Font,int,int,int,int,Component)`：1.20.1–26.4 **全部存在**（现有 `new EditBox(font,0,0,w,h,Component.literal(...))` 零改动）。`(Font,int,int,Component)` 为 1.20.2 新增；`(Font,Component)` 为 26.4 新增。
- `setHint(Component)`：**1.20.1 起即有**（全版本存在）；`setBordered/setValue/getValue/setMaxLength/setResponder/setCanLoseFocus/setTextColor/setFocused/moveCursor(int,boolean)` 全版本存在（1.20.1 的 `moveCursor(int)` 为单参，1.20.2 起为双参——本模组未用）。
- `keyPressed`：1.20.1–1.21.8 为 `keyPressed(int,int,int)`；1.21.9 起为 `keyPressed(KeyEvent)`。本模组不覆写 EditBox 键盘处理，不命中。

### 4.5 Button / CycleButton / AbstractSliderButton

- `Button.builder(Component, Button.OnPress).bounds(x,y,w,h).build()`：生成器与 `bounds/pos/size/width/tooltip/createNarration/build` 在 1.20.1–26.4 全部存在（26.4 返回值泛型 `Button$Builder`，源码兼容）。区别只在 `Button.OnPress` 回调参数：1.20.1–1.21.8 `onPress()` 无参；1.21.9+ `onPress(InputWithModifiers)`——lambda `b -> ...` 不受影响，若显式覆写 `onPress()` 则需分代。
- `CycleButton.builder(...)` 全版本存在；差异：1.20.6 起新增 `create(Component, OnValueChange)`；1.21.8 起 `displayOnlyValue(boolean)`；1.21.11 起 `withInitialValue` 移除、`builder` 重载变化、`OnValueChange` 改继承 `AbstractCycleButton`。**本模组未使用 CycleButton**，仅列作参考。
- `AbstractSliderButton`：构造器 `(int,int,int,int,Component,double)`、`updateMessage()`、`applyValue()`、`setValue(double)`、`getValue()` 全版本一致。现有 `TemperatureSlider` 只覆写 `updateMessage/applyValue` → 无需改动。⚠️ 但 1.21.9 起 `onClick/onDrag/onRelease/keyPressed` 全部改为事件对象参数（`MouseButtonEvent`/`KeyEvent`），任何**覆写这些方法**的自定义滑块必须分代。

### 4.6 Minecraft 入口、Screenshot

| 项 | 1.20.1–1.21.11 | 26.1–26.1.2 | 26.2–26.4 |
|---|---|---|---|
| 当前屏 | 字段 `mc.screen`；`mc.getOverlay()`；`mc.setScreen(Screen)`、`mc.setOverlay(Overlay)` | **有 `mc.screen` 字段**；`mc.setScreen`；`mc.getOverlay()`；无 `mc.gui.screen()`；`mc.overlay` 非 public，用 `getOverlay()` | `mc.gui.screen()` / `mc.gui.setScreen()` / `mc.gui.overlay()` / `mc.gui.setOverlay()`；无 `mc.screen` 字段 |
| `mc.gui` 字段 | 存在，但 `Gui` 无 `screen()/setScreen()/overlay()` | 存在，`Gui` 无上述方法 | 存在且 `Gui` 提供上述方法 |
| `Screenshot.grab` | 1.20.1–1.21.4：`grab(File,RenderTarget,Consumer)`、`grab(File,String,RenderTarget,Consumer)`；1.21.5：另有 `grab(File,String,RenderTarget,Consumer)`（同名 4 参）；1.21.8–1.21.11：`grab(File,String,RenderTarget,int,Consumer)`（5 参）；**全程无 `grab(Minecraft,boolean)`** | 只有上述静态重载，**无 `grab(Minecraft,boolean)`**（现 26.1 层返回 false 跳过截图，正确） | 22.x 之前：26.2 起新增 `grab(Minecraft,boolean)`；`Screenshot.grab(mc,false)` 可用 |

- 旧版 `GuiAccess.grabScreenshot` 建议同样返回 `false`（冒烟跳过截图），不要为截图写 4/5 参分支；若要真截图需按 1.20.1–1.21.4 / 1.21.8–1.21.11 两套。
- `GuiAccess.pressEscape`：1.20.1–1.21.8 用 `screen.keyPressed(41,41,0)`；1.21.9–26.3 用 `screen.keyPressed(new KeyEvent(41,41,0))`（1.21.10/11 已实测 3 参构造；26.1/26.2/26.3 3 参）；26.4 用 `new KeyEvent(41,41,0,false)`（现用）。
- 输入事件对象化断点：**1.21.9**（1.21.8 仍是 `mouseClicked(double,double,int)`/`keyPressed(int,int,int)`/`charTyped(char,int)`；1.21.9 起 `mouseClicked(MouseButtonEvent,boolean)`/`keyPressed(KeyEvent)`/`charTyped(CharacterEvent)`）。`mouseScrolled(double,double,double,double)` 在 1.21.9+ **仍是 4 个 double**，未对象化。

### 4.7 SharedConstants / WorldVersion / packVersion

| 版本段 | 版本名取值 | 资源包格式取值 | `PackFormat` 类 |
|---|---|---|---|
| 1.20.1–1.21.5 | `SharedConstants.getCurrentVersion().getName()`（`WorldVersion.getName()`） | `getPackVersion(PackType.CLIENT_RESOURCES)` 返回 **`int`**（另有常量 `SharedConstants.RESOURCE_PACK_FORMAT` int） | 不存在 |
| 1.21.6–1.21.8 | 改为 record 风格 **`name()`**（`getName()` 已没；`id()/dataVersion()/protocolVersion()/buildTime()/stable()` 同步改名） | **`packVersion(PackType)` 仍返回 `int`** | 不存在 |
| 1.21.9–1.21.11 | `name()` | `packVersion(PackType)` 返回 **`PackFormat`**（`major()/minor()`）；`SharedConstants` 改为 `RESOURCE_PACK_FORMAT_MAJOR/MINOR` | 存在（`net.minecraft.server.packs.metadata.pack.PackFormat`） |
| 26.1–26.4 | `name()`（`SharedConstants.getCurrentVersion()` 仍在 common） | 返回 `PackFormat`；`SharedConstants.RESOURCE_PACK_FORMAT_MAJOR/MINOR` | 存在（在 common jar，位于 `net.minecraft.server.packs.metadata.pack`） |

⚠️ 直接命中：`src/client/.../pack/PackFormatProvider.java` 现在硬 import `PackFormat` 并调 `version.name()` / `version.packVersion(...)` → **1.20.1–1.21.8 全部编译失败**。必须把它移进版本层（或拆出 `PackFormatCompat` 由版本层实现，返回 `(versionName, major, minor, formatSource)`），并给 `PackFormatRegistry` 补 `1.20.1=15, 1.20.2=18, 1.20.3/1.20.4=22, 1.20.5/1.20.6=32, 1.21=34`（现缺）。

### 4.8 Fabric API 回调与命令 API

| API | 1.20.1 | 1.21.1 / 1.21.11 | 26.1–26.4 |
|---|---|---|---|
| `ClientCommandRegistrationCallback.EVENT`（`net.fabricmc.fabric.api.client.command.v2`） | 有；`register(CommandDispatcher<FabricClientCommandSource>, CommandBuildContext)` | 同左 | 同左（第二参同名 `CommandBuildContext`） |
| 命令字面量工具类 | **`ClientCommandManager`**（`literal/argument/getActiveDispatcher`） | 仍 `ClientCommandManager`（0.116.19、0.141.7 实查） | **`ClientCommands`**（command-api-v2 3.0.0 起改名；26.1 起 Fabric API 均带 `ClientCommands`，无 `ClientCommandManager`） |
| `ClientLifecycleEvents.CLIENT_STARTED/CLIENT_STOPPING`（`...client.event.lifecycle.v1`） | 有，`onClientStarted(Minecraft)` | 有 | 有，签名一致 |
| `ClientTickEvents.END_CLIENT_TICK/START_CLIENT_TICK`（同包） | 有，`onEndTick(Minecraft)` | 有 | 有 |
| `KeyBindingHelper`（`fabric-key-binding-api-v1`） | 有 | 有 | 有 |

- 结论：旧版兼容层只需把 `ClientCommands.literal/argument` 换成 `ClientCommandManager.literal/argument`（静态方法签名逐字相同），回调本身全版本同源。建议在版本层放 `CommandCompat.literal(...)`，共享代码改调它（或把 `AimlGuiClient` 里这两行命令注册挪进版本层）。

### 4.9 ModMenu API

- `com.terraformersmc.modmenu.api.ModMenuApi` 与 `ConfigScreenFactory<S extends Screen>`（函数式接口 `S create(S parent)`）在 **7.2.2 → 22.0.0-rc.1 全部版本签名一致**（javap 7.2.2/9.2.0/11.0.5/13.0.4/15.0.2/18.1.0-beta.2/22.0.0-rc.1 实测；旧版 jar 里是 remap 后的 intermediary `class_437`，开发时经 `modCompileOnly` 由 Loom 重映射回 `Screen`）。
- `AimlModMenuEntry` 零改动可跨全部 ModMenu 版本。
- 各版 ModMenu 对 loader 的最低要求：7.x `>=0.12.13`、9.x/10.0 `>=0.12.23`、11.x `>=0.15.10`、13.x `>=0.16.9`、14.x/15.x `>=0.16.10`、16.x/17.x/18.x `>=0.17.2`、20.x/21.x/22.x `>=0.19.2` —— 统一用 Loader 0.20.1 全部满足。

### 4.10 `fabric.mod.json` 的 depends 写法

| 版本段 | `fabricloader` | `minecraft` | `java` | `fabric-api` |
|---|---|---|---|---|
| 1.20.1–1.20.4 | `>=0.20.1` | `~1.20.1` / `~1.20.2` / `~1.20.4` | `>=17` | `*` |
| 1.20.6–1.21.11 | `>=0.20.1` | `~<对应版本>`（如 `~1.21.1`、`~1.21.11`） | `>=21` | `*` |
| 26.1–26.4 | `>=0.20.1` | `~26.1` / `~26.1.2` / `~26.2` / `~26.3` / `~26.4` | `>=25` | `*` |

- 这是 official example-mod 1.20.1 / 1.21.1 / 1.21.11 分支的现行写法（`fabricloader >=0.20.1` 在旧版同样成立，因为 Loader 0.20.1 被 meta 推荐给这些版本）。
- ⚠️ `~` 是 npm 语义（`~1.20.4` = `>=1.20.4 <1.21.0`，会放行 1.20.5/1.20.6）。若不想让 1.20.2 构建被 1.20.4 实例加载（或反之），改精确区间：`">=1.20.2- <1.20.3-"`、`">=1.20.4- <1.20.5-"`、`">=1.20.6- <1.21-"`、`">=1.21- <1.21.2-"`、`">=1.21.5- <1.21.6-"`、`">=1.21.9- <1.21.11-"` 等（与 modmenu 自己的写法一致）。`java` 的 `>=17/>=21/>=25` 是运行时 JVM 下限，与 `options.release` 无冲突。
- 旧版 `fabric.mod.json` 仍可保留 `modmenu` entrypoint（未装 ModMenu 时 Loader 不会加载该类）。

### 4.11 其它扫描到的版本敏感点（非 GUI，但会编译/运行期命中）

| 位置 | 用到的 API | 结论 |
|---|---|---|
| `pack/ResourcePackPublisher` | `mc.options.resourcePacks`（`List<String>`）、`mc.getResourcePackRepository()`、`PackRepository.reload/isAvailable/removePack/addPack/getPack`、`Pack.isRequired()` | 1.20.1 / 1.21.1 / 1.21.11 mappings 核对：全部存在且签名一致；`getResourcePackRepository()` / `options.resourcePacks` 26.x 现编译通过 → 预计可跨全部版本，仍需编译级验证 |
| `pack/FallbackProbe` | `mc.getLanguageManager().getSelected()`、`Language.getInstance().getOrDefault(String)` | `LanguageManager.getSelected()` 1.20.1 起即有；`Language.getOrDefault` 低版本存在（列为编译级待验项即可） |
| `pack/PackMetadataWriter` / `PackFormatSpec` | `pack.mcmeta` | 1.20.2 才支持 `supported_formats`；1.20.1 建议只写 `pack_format`（或实测确认多余字段被忽略）；1.21.9+ 才认 `min_format/max_format`。26.3 = 97.1 已正确写入注册表 |
| `client/gui/*` `getContentX/Y/Right` | Entry 辅助方法 | 1.20.1–1.21.8 缺失（见 4.3） |
| `AimlModMenuEntry` | `ModMenuApi` | 全版本一致（见 4.9） |

---

## 5. 推荐分层策略

原则：**共享代码零版本分支**；差异全部收敛到 `src/versions/<layer>/java` 的 6 个类 + 少量新增版本门面（`PackFormatCompat`、`CommandCompat`、列表基类）。**不按 MC 小版本建 16 份完全重复的层，按 API 代际合并**。

| 层 | 覆盖 MC | 可否共享一份 | 层内关键差异 / 必做事项 |
|---|---|---|---|
| **L1** | 1.20.1 | 独占 | `mouseScrolled(double,double,double)` 3 参；`AimlScreen` 需 `render(GuiGraphics,int,int,float)`；列表构造 6 参 + `updateSize(int,int,int,int)`；Entry `render` 10 参 + 层内 `getContentX/Y/Right`；`WorldVersion.getName()/getPackVersion()->int`；`Screen.renderBackground(GuiGraphics)` 单参；`AbstractWidget` 无 `setHeight/setSize`；`editBox` 同；`ClientCommandManager` |
| **L2** | 1.20.2 | 独占 | 同 L1 的 6 参列表构造与 Entry `render`，但 `mouseScrolled` 已为 4 参、`renderBackground` 已为 4 参。可与 L1 共用同一套"旧 Entry/GuiAccess/AimlGraphics"模板，仅 `AimlScreen` 与列表构造不同 |
| **L3** | 1.20.4、1.20.6、1.21、1.21.1、1.21.4、1.21.5（含 1.20.5/1.21.2/1.21.3 若扩） | **可共享 1 份** | 列表 5 参构造 + `updateSizeAndPosition(int,int,int)`；Entry `render` 10 参 + 层内 `getContentX/Y/Right`；`WorldVersion.getName()/getPackVersion()->int`；`keyPressed(int,int,int)`；`Screenshot` 旧静态重载（建议直接返回 false）；`ClientCommandManager`。1.20.4→1.21.5 间本层用到的 API 签名实测完全一致（`setTooltipDelay`、`renderBlurredBackground`、`renderMenuBackground` 这些差异本模组均未用） |
| **L4** | 1.21.6、1.21.7、1.21.8 | **可共享 1 份**（与 L3 仅 `PackFormatCompat` 不同） | `WorldVersion.name()/id()/packVersion()->int`（`getName/getPackVersion` 已移除）；Entry 仍为 `render` 10 参；列表 5 参；`keyPressed(int,int,int)`；`ClientCommandManager`；`GuiGraphics` 1.21.6 起换 `Matrix3x2fStack`/新 blit，但 `AimlGraphics` 只用 `drawString/drawCenteredString/fill/enableScissor/disableScissor`，签名不变 |
| **L5** | 1.21.9、1.21.10、1.21.11 | **可共享 1 份** | Entry 改 `renderContent(GuiGraphics,int,int,boolean,float)`，**原生带 `getContentX/Y/Right`**（层内 Entry 不再自己算）；输入事件对象化：`keyPressed(KeyEvent(41,41,0))`；`AbstractSliderButton`/`Button.OnPress` 事件化（仅覆写者受影响）；`PackFormat` 出现、`packVersion()->PackFormat`；列表 5 参；`ClientCommandManager` |
| **L6** | 26.1、26.1.1、26.1.2 | 现有 `26.1`/`26.1.2` 两份**可合并为 1 份** | `extractRenderState(GuiGraphicsExtractor,int,int,float)`；Entry `extractContent(g,mouseX,mouseY,hovered,partialTick)`；`mc.screen` 字段 + `mc.getOverlay()/setScreen()`（无 `mc.gui.screen()`）；`Screenshot.grab(Minecraft,boolean)` 不存在；`ClientCommands`；`KeyEvent(int,int,int)` |
| **L7** | 26.2、26.3 | 现有 `26.2`/`26.3` 两份**可合并为 1 份** | 同 L6 渲染/Entry 签名；改用 `mc.gui.screen()/setScreen()/overlay()`；`Screenshot.grab(mc,false)` 可用；`ClientCommands`；`KeyEvent(int,int,int)`（26.4 才 4 参） |
| **L8** | 26.4 | 独占（默认档案） | `extractRenderState(GuiGraphicsExtractor)` 单参；`extractContent(GuiGraphicsExtractor,boolean)`；`AbstractWidget.extractWidgets` 单参；`KeyEvent(int,int,int,boolean)`；`ClientCommands` |

落地建议：
1. 在 `gradle/mc/<profile>.properties` 增加 `loom_plugin_id`（remap/plain）、`compat_layer`（默认=档案名，合并后 L3/L4/L5/L6/L7 指向共享目录）、`mappings_mode`、`dep_config`（`modImplementation`/`implementation`）；`build.gradle` 用 `src/versions/${compatLayer}/java` 挂源集；旧档案追加 `mappings loom.officialMojangMappings()`、依赖用 `modImplementation`、ModMenu 用 `modCompileOnly`+`modRuntimeOnly`。
2. 新增版本层小门面（各层各一份，共享代码只调门面）：`PackFormatCompat`（返回版本名 + 资源包主/次版本号；L1–L3 用 `getName/getPackVersion(int)`，L4 用 `name/packVersion(int)`，L5+ 用 `name/packVersion→PackFormat`）；`CommandCompat.literal/argument`（L1–L5 `ClientCommandManager`，L6+ `ClientCommands`）。
3. `getContentX/Y/Right` 与列表 5 参构造：两条路——(a) 把共享的 `ModListEntry`、`IgnoredModsScreen.RowEntry`、`ModDetailScreen.DetailEntry`、`ModManagementScreen.ModSelectionList` 等改为继承版本层的 `AimlSelectionEntry/AimlObjectEntry/AimlSelectionList` 基类，旧层基类负责 6 参/5 参构造转发与 `getContentX/Y/Right` 计算；(b) 若不想动共享类签名，则 L1、L2 各自独立一份层文件并在层内覆写。推荐 (a)，改动集中在 4 个类、共享层零分支。
4. 先做编译级：L1（1.20.1）、L2（1.20.2）、L3（1.20.4 / 1.20.6 / 1.21 / 1.21.1 / 1.21.4 / 1.21.5）、L4（1.21.6 / 1.21.8）、L5（1.21.10 / 1.21.11）各挑 1 个代表档案 `-Pmc=… build`；通过后再补 L6/L7 合并与实机 `runClient`（用对应 Java 17/21）。

---

## 6. 风险清单

| # | 风险 | 命中版本 | 说明 / 缓解 |
|---|---|---|---|
| R1 | `PackFormatProvider` 硬依赖 `PackFormat` 类与 `WorldVersion.name()/packVersion()` | 1.20.1–1.21.8 编译失败 | 移入版本层门面 `PackFormatCompat`；`PackFormatRegistry` 补 1.20.1–1.21 条目 |
| R2 | Entry `getContentX/Y/Right` 不存在 | 1.20.1–1.21.8 | 层内 Entry 基类用 `render(...)` 的 left/top/width 自算并提供同名方法（26.x 与 1.21.9+ 原生有，勿重复覆写以免冲突） |
| R3 | 列表 5 参构造 / `updateSizeAndPosition` 不存在 | 1.20.1、1.20.2（6 参 + `updateSize(int,int,int,int)`） | 层内列表基类转发；`y1` 取 `height`（`y0=y`）需实机/源码确认取值语义 |
| R4 | `mouseScrolled` 3 参 vs 4 参 | 1.20.1 | 1.20.1 独立 `AimlScreen` |
| R5 | 输入事件对象化（`KeyEvent`/`MouseButtonEvent`/`CharacterEvent`、`AbstractSliderButton`/`Button.OnPress`、`EditBox.keyPressed`） | 1.21.9+ | 本模组仅 `pressEscape` 与（未覆写的）滑块受影响；层内按 3 参/4 参 KeyEvent 分代 |
| R6 | `WorldVersion` 改名 + `packVersion` 返回类型两次变化 | 1.21.6 / 1.21.9 | 与 R1 一并由 `PackFormatCompat` 隔离 |
| R7 | ModMenu 仍用 `compileOnly/runtimeOnly` | 任何 remap 档案 | 必须 `modCompileOnly/modRuntimeOnly`，否则 intermediary 类名对不上 |
| R8 | `jar.archiveFileName` 在 remap 模式下不是最终产物名 | 所有 remap 档案 | 用 `base.archivesName` 或 `remapJar` 配置，核对 `build-<profile>/libs` 仅 1 个非 `-dev` 产物 |
| R9 | `pack.mcmeta` 的 `supported_formats` | 1.20.1 | 1.20.2 才引入；1.20.1 建议只写 `pack_format`（或实测确认被忽略） |
| R10 | 26.3 资源包格式为 `97.1` 而非 `97` | 26.3 | 注册表已按 97.1 写入；26.4 为 `104.0`（数据包 129.0） |
| R11 | 旧版 `runClient` 需要 Java 17/21，而 Gradle 现跑 JDK 25 | 1.20.1–1.21.11 | 编译级用 `options.release` 即可；实机验证需切 JVM/工具链，否则只能标"编译级已验证" |
| R12 | 1.20.1 `AbstractWidget` 缺 `setHeight/setSize/setRectangle` | 1.20.1 | 当前源码只用 `setWidth`，不命中；新代码避免依赖 |
| R13 | `plugins{}` 动态插件 id 需实测 | remap 档案 | 先试 `id "${loom_plugin_id}"`；失败则旧版档案走独立构建脚本/`apply plugin` |
| R14 | 1.21.6 `GuiGraphics` 渲染管线重构（`Matrix3x2fStack`、`blit`/`fillGradient` 签名变） | 1.21.6–1.21.8 | `AimlGraphics` 只封装 `drawString/drawCenteredString/fill/enableScissor/disableScissor`（实测 1.21.8 仍在），若未来加 `blit/fillGradient` 必须分代 |
| R15 | 1.21.2/1.21.3/1.21.7/1.20.3/1.20.5/1.21.9 未逐一下载 mappings、26.4.1 未发布正式元数据 | 补丁版本 | 按同线归并；若作为正式发布档案，需各自至少做一次 `-Pmc=… build` |

---

## 7. 主要来源

- Fabric maven：`https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/maven-metadata.xml`、`.../fabric-loom/maven-metadata.xml`、`.../fabric-loom-remap/net.fabricmc.fabric-loom-remap.gradle.plugin/maven-metadata.xml`、`.../fabric-loom/net.fabricmc.fabric-loom.gradle.plugin/maven-metadata.xml`
- Fabric meta：`https://meta.fabricmc.net/v2/versions/loader/<mc>`（1.20.1–26.4 全部）
- ModMenu：`https://maven.terraformersmc.com/releases/com/terraformersmc/modmenu/`（7.0.1–22.0.0-rc.1 jar 内 `fabric.mod.json`）
- Mojang 版本清单与官方 mappings：`https://launchermeta.mojang.com/mc/game/version_manifest_v2.json` 及各版本 `client.txt`（1.20.1/1.20.2/1.20.4/1.20.6/1.21/1.21.1/1.21.4/1.21.5/1.21.6/1.21.8/1.21.9/1.21.10/1.21.11）
- 本机 Loom 缓存：`~/.gradle/caches/fabric-loom/{1.20.1,1.21.1,26.1,26.1.2,26.2,26.3,26.4}/minecraft-client.jar`（`version.json` 的 `pack_version`）、`~/.gradle/caches/fabric-loom/minecraftMaven/net/minecraft/minecraft-clientonly-deobf/26.x/`、`minecraft-common-deobf/26.x/`
- Fabric 官方示例：`https://raw.githubusercontent.com/FabricMC/fabric-example-mod/{1.20.1,1.21.1,1.21.11}/{gradle.properties,build.gradle,gradle/wrapper/gradle-wrapper.properties,src/main/resources/fabric.mod.json}`
- Fabric 文档：`https://docs.fabricmc.net/develop/loom/`、`https://docs.fabricmc.net/26.1.2/develop/porting/`
- 资源包格式：`https://minecraft.wiki/w/Pack_format`、`https://minecraft.wiki/w/Java_Edition_26.4`（并与上条客户端 jar `version.json` 交叉核对）
- 现有项目源码：`build.gradle`、`gradle.properties`、`gradle/mc/*.properties`、`src/client/java/**`、`src/versions/*/java/**`、`docs/version-matrix.md`、`docs/version-compatibility*.md`
