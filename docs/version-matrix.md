# AI Mod Localizer · 版本矩阵与 Loom 配置调研

- 调研日期：2026-12-15
- 调研人：万鉴识（MC 开发顾问）；汇总：统乾坤（总监）
- 取证来源：`meta.fabricmc.net`、`maven.fabricmc.net`、Mojang `piston-meta` 版本 JSON、GitHub `FabricMC/fabric-example-mod` 各分支、`fabricmc.net` 版本博客、`docs.fabricmc.net`（Loom / Porting to 26.1）、`docs.gradle.org` 兼容表、甲方整合包 `mods/` 只读核查

## 1. 结论速览

- **首发推荐：Minecraft 26.4**（仅推荐，未锁定，待甲方确认）。
- 推荐技术栈：Loom 插件 `net.fabricmc.fabric-loom` **1.19.7**（正式版；官方示例写 `1.19-SNAPSHOT`，当前解析为同一构建）+ Gradle Wrapper **9.8.2** + **Java 25** + Loader **0.20.1** + Fabric API **0.169.4+26.4**。
- 关键分界：**MC 26.1 起游戏不再混淆**——插件 id 改为 `net.fabricmc.fabric-loom`，没有 `mappings` 行，没有 `remapJar`，模组依赖用 `implementation` 而不是 `modImplementation`；**1.21.11 及更早仍混淆**——用 `net.fabricmc.fabric-loom-remap`、需要 `mappings`、用 `modImplementation` / `remapJar`、Java 21。

## 2. 版本矩阵

### 2.1 26.x 候选（均未混淆，Java 25）

| MC 版本（发布日，通道） | Java | Loader（meta 推荐） | Fabric API 该系列最新版 | Loom 插件 / 版本 | Gradle | mappings / remap |
|---|---|---|---|---|---|---|
| **26.4**（2026-12-08，release） | 25 | **0.20.1** | **0.169.4+26.4**（另有 `+26.4.1`） | `net.fabricmc.fabric-loom` / 发布时 1.19，现 **1.19.7** | 发布时 9.8.0，示例 wrapper **9.8.2** | 无 mappings；不 remap |
| 26.4.1-rc-2（2026-12-14，RC/快照） | 25 | 0.20.1 | 0.169.4+26.4.1 | 同上 | 同上 | 同上（不作首发） |
| **26.3**（2026-09-15，release） | 25 | **0.20.1** | **0.169.4+26.3** | 同上 / 1.19.7 | 同上 | 同上 |
| **26.2**（2026-06-16，release） | 25 | **0.20.1** | **0.161.2+26.2** | 同上 / 1.19.7 | 同上 | 同上 |
| **26.1 / 26.1.1 / 26.1.2**（2026-03-24 / 04-01 / 04-09） | 25 | **0.20.1** | **0.155.5+26.1.2** | 同上 / 1.19.7 | 同上 | 同上 |

- 以上各版本 Mojang 版本 JSON 的 `javaVersion` 均为 `{component: java-runtime-epsilon, majorVersion: 25}`。
- `fabric-example-mod` 的 `26.1`～`26.4` 分支当前均 pin `loader_version=0.20.1`、`loom_version=1.19-SNAPSHOT`、Gradle 9.8.2 wrapper，说明 Loom 1.19 线跨 26.1～26.4 通用。

### 2.2 旧版对照（混淆时代）

| MC 版本 | Java | Loader | Fabric API 最新 | Loom | Gradle | mappings / remap |
|---|---|---|---|---|---|---|
| **1.21.11**（2025-12-09，最后一个混淆正式版） | 21 | 0.20.1 | 0.141.7+1.21.11 | `net.fabricmc.fabric-loom-remap` / 1.19.7 | 示例 9.8.2 | `mappings loom.officialMojangMappings()`；`modImplementation`；`remapJar` |
| **1.21.1**（2024-08-08） | 21 | 0.20.1 | 0.116.19+1.21.1 | `net.fabricmc.fabric-loom-remap` 或 legacy `fabric-loom` | 本机旧缓存为 8.10.2 | 同上 |

## 3. 26.1+ 与更早版本的 Loom 配置差异

| 项目 | 26.1+（以 26.4 为例） | ≤1.21.11（以 1.21.11 为例） |
|---|---|---|
| Loom 插件 id | `net.fabricmc.fabric-loom` | `net.fabricmc.fabric-loom-remap`（`fabric-loom` 仅 legacy） |
| `mappings` 行 | **没有** | `mappings loom.officialMojangMappings()`（或 Yarn，已停更） |
| 模组依赖配置名 | `implementation` / `compileOnly` / `api` | `modImplementation` / `modCompileOnly` / `modApi` |
| 产物任务 | `jar`（无 remapJar） | Loom 自动配置 `remapJar` / `remapSourcesJar` |
| Java | `options.release = 25`；`JavaVersion.VERSION_25`；Gradle 运行在 Java 25 | `options.release = 21`；`JavaVersion.VERSION_21` |
| `fabric.mod.json` depends | `fabricloader >=0.20.1`、`minecraft ~26.4`、`java >=25`、`fabric-api *` | `fabricloader >=0.20.1`、`minecraft ~1.21.11`、`java >=21`、`fabric-api *` |
| split sources | `splitEnvironmentSourceSets()` + `mods { "ai_mod_localizer" { sourceSet sourceSets.main; sourceSet sourceSets.client } }` | 相同 |
| 旧模组兼容 | 1.21.11 及更早的模组即使 compileOnly 也不能用 | — |

### 26.4 最小示例（首发用）

`gradle.properties`
```properties
org.gradle.jvmargs=-Xmx2G
org.gradle.parallel=true
org.gradle.configuration-cache=true
# JDK 25 的路径不要提交进仓库；写到用户级 ~/.gradle/gradle.properties 或命令行环境变量
minecraft_version=26.4
loader_version=0.20.1
loom_version=1.19.7
fabric_api_version=0.169.4+26.4
version=0.1.0
```

`build.gradle`（结构取自官方示例 26.4 分支）
```groovy
plugins {
    id 'net.fabricmc.fabric-loom' version "${loom_version}"
}
loom {
    splitEnvironmentSourceSets()
    mods {
        "ai_mod_localizer" {
            sourceSet sourceSets.main
            sourceSet sourceSets.client
        }
    }
}
dependencies {
    minecraft "com.mojang:minecraft:${project.minecraft_version}"
    implementation "net.fabricmc:fabric-loader:${project.loader_version}"
    implementation "net.fabricmc.fabric-api:fabric-api:${project.fabric_api_version}"
}
processResources {
    inputs.property "version", project.version
    filesMatching("fabric.mod.json") { expand "version": project.version }
}
tasks.withType(JavaCompile).configureEach { it.options.release = 25 }
java {
    withSourcesJar()
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}
```

## 4. 首发版本推荐（推荐，不锁定）

1. **首选 26.4**：与甲方本机整合包完全一致（版本 JSON `releaseTime=2026-12-08`、Loader 0.20.1、`mods/` 中 Fabric API `0.169.3+26.4.1`、Sodium/Iris/Lithium 均为 `26.4` 构建），装进现有实例即可直接验证；Fabric API 已有正式版 `0.169.4+26.4`；Loom 1.19.7 为正式版；Gradle 9.8.2 是官方示例版本。
2. **备选 26.3**：已发布 3 个月，构建栈与 26.4 同构，但和本机现有整合包版本不一致，验证需另装实例。
3. **再备选 26.1.2**：同为未混淆/Java 25，但 Fabric API 停在 `0.155.5+26.1.2`，API 缺 26.2～26.4 的增量。
4. **不作首发**：`26.4.1-rc-2`（RC 快照）、`1.21.11` / `1.21.1`（旧 remap 体系 + Java 21）。

## 5. 多版本支持策略（不拆多模块）

- 26.1～26.4 共用同一套构建模型，差异只在版本号与少量 API；用 **Git 分支 / 标签按 MC 版本**（`main` = 26.4 首发，后续从 tag 切 `mc/26.3`、`mc/26.1.2`），版本号与差异只改 `gradle.properties`、`fabric.mod.json`、极少量适配类。
- 26.1+ 内部可以用 `-Pminecraft_version=…` 做参数化验证；**不与 1.21.11（remap 体系）放进同一份 build.gradle**，旧版要单独分支。
- 面向 AI Mod Localizer 的设计约束：纯逻辑（文本采集、AI 请求/解析、缓存、配置模型）不依赖 MC 类型，版本无关；与 MC 耦合的薄层（client entrypoint、Screen/GUI、按键、命令、Mixin）单独封装，换版本只改这一层。
- 26.x 已知变化（后续开发注意）：26.2 实体类型常量移到 `EntityTypes`，GUI 移到 `Gui` / `Hud`；26.3 输入从 GLFW 换 SDL；26.4 引入 `GuiGraphicsExtractor`、客户端注册表 `BuiltInClientRegistries`、`StringArgument`；Fabric API 在 26.4 移除了 `PoiHelper`、`BlockEntityRendererRegistry`、`EntityRendererRegistry`、`ArgumentTypeRegistry` 等。

## 6. 未核实项 / 风险

| 事项 | 说明 | 处理 |
|---|---|---|
| Fabric API 选 `0.169.4+26.4` 还是 `0.169.4+26.4.1` | `+26.4.1` 的 metadata 的 latest 指向它，但 fabricmc.net/develop 给 26.4 的推荐是 `0.169.4+26.4`；`+26.4.1` 是否引用了 26.4.1 才有的符号未核实 | 先用 `0.169.4+26.4`，构建实测验证 |
| Loom 用 `1.19-SNAPSHOT` 还是 `1.19.7` | 官方示例写 SNAPSHOT；`1.19-SNAPSHOT` 当前解析为 `1.19-20261201.160004-7`，与 1.19.7 同一构建 | 项目里固定 `1.19.7`，避免快照漂移 |
| Loom 1.20.2 | maven 的 `<release>` 已是 1.20.2，但官方 26.4 博客/示例仍写 1.19，兼容性未核实 | 首发不用，列为观察项 |
| 26.4.1 正式版 | 目前最新是 `26.4.1-rc-2` | 等正式版出来再升级 API 版本 |
| 1.21.11 示例分支的 wrapper 版本 | 取证时 raw 超时未拿到 | 不影响首发方案 |

## 7. 主要来源

- https://meta.fabricmc.net/v2/versions/game ；/v2/versions/loader ；/v2/versions/loader/26.4 （及 26.3 / 26.2 / 26.1.2 / 1.21.11 / 1.21.1）
- https://maven.fabricmc.net/net/fabricmc/fabric-loom/maven-metadata.xml ；https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/maven-metadata.xml
- https://launchermeta.mojang.com/mc/game/version_manifest_v2.json 及各版本 piston-meta JSON
- https://raw.githubusercontent.com/FabricMC/fabric-example-mod/26.4/… （gradle.properties、build.gradle、settings.gradle、gradle-wrapper.properties、fabric.mod.json）
- https://fabricmc.net/2026/12/08/264.html ；https://fabricmc.net/2026/09/15/263.html
- https://docs.fabricmc.net/develop/loom/ ；https://docs.fabricmc.net/26.1.2/develop/porting/
- https://docs.gradle.org/current/userguide/compatibility.html
- 本机只读核查：`C:\Users\Alfh\AppData\Roaming\.minecraft\runtime\java-runtime-epsilon\release`、`D:\MC\.minecraft\versions\Fabulously Optimized\mods\`
