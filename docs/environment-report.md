# AI Mod Localizer · 环境检测报告

> 说明：本文件是 Phase 1a 的环境检测快照（2026-12-15 18:55 时点）。首发版本已由甲方确认为 Minecraft 26.4，Phase 2 已完成项目搭建、Gradle 构建与开发客户端验证（见 `WORK_NOTES.md`）；下文末尾「环境就绪清单」中未勾选的两项为快照时点的状态，现已处理。

- 检测日期：2026-12-15（GMT+8）
- 检测人：统乾坤（总监）实测；万鉴识（技术顾问）复核
- 检测方式：只读命令与只读文件检查；未修改系统配置、未改动游戏目录

## 1. 结论

| 项               | 结果                                                                                                                                                        | 判定                      |
| --------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------- | ----------------------- |
| 操作系统            | Windows x86_64，Git Bash（MINGW64_NT-10.0-26300）                                                                                                            | ✅ 可用                    |
| 默认 Java（PATH）   | Zulu OpenJDK **21.0.9**（`D:\APP\Java`），`JAVA_HOME` 未设置                                                                                                    | ⚠️ 低于 MC 26.x 要求        |
| Java 25（JDK）    | 游戏运行时 `java-runtime-epsilon`：Microsoft OpenJDK **25.0.5.1**，`bin/javac.exe` 存在（完整 JDK）                                                                    | ✅ 可用（见风险）               |
| Gradle          | PATH 无 gradle；`~/.gradle` 仅有旧缓存（8.10.2 / fabric-loom 1.21.1），无 wrapper dists                                                                              | ⚠️ 需通过 Wrapper 获取 9.8.2 |
| Gradle 9.8.2 预验 | 已下载到 `D:\WorkBuddyTemp\_gradle_dist\gradle-9.8.2-bin.zip`，用 Java 25 运行 `gradle --version` 成功                                                              | ✅ 可用                    |
| Git             | 2.55.0.windows.3                                                                                                                                          | ✅ 可用                    |
| 网络              | Fabric Meta / Maven、Maven Central、raw.githubusercontent.com 可达；services.gradle.org 会 302 到 GitHub Releases（本机直连超时），`mirrors.cloud.tencent.com/gradle/` 可用 | ✅ 需走镜像或预置缓存             |
| 游戏版本目录          | `D:\MC\.minecraft\versions\Fabulously Optimized`，实测为 **Minecraft 26.4 + Fabric Loader 0.20.1**                                                            | ✅ 与甲方描述一致               |

## 2. 本机 Java 明细

| 位置                                                                      | 版本                                                                     | 说明                                                                                              |
| ----------------------------------------------------------------------- | ---------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------- |
| `D:\APP\Java`（PATH 上的 java/javac）                                       | Zulu 21.0.9 LTS                                                        | 只能编 Java 21，**不能**编译 MC 26.x（`options.release = 25`）                                            |
| `D:\MC\java21`                                                          | OpenJDK 21.0.5                                                         | 同上                                                                                              |
| `C:\Users\Alfh\AppData\Roaming\.minecraft\runtime\java-runtime-epsilon` | Microsoft OpenJDK 25.0.5.1 LTS（`release` 文件 `JAVA_VERSION="25.0.5.1"`） | 完整 JDK：`bin/java.exe`、`bin/javac.exe`、`jar.exe`、`javadoc.exe` 均在；`JAVA_VERSION_DATE=2026-11-17` |
| `JAVA_HOME`                                                             | 未设置                                                                    | —                                                                                               |

**风险（⚠️ 坑位）**：

1. Gradle 默认取 PATH 上的 Java 21 启动；MC 26.4 的 Loom 要求 Gradle 运行在 Java 25 上，直接用 `./gradlew` 会失败。必须显式指定 JDK 25（`org.gradle.java.home` 或 `JAVA_HOME`）。
2. `java-runtime-epsilon` 位于 PCL 启动器管理的目录，游戏更新/重装时可能被替换。建议先复用它跑通构建；如需长期稳定，可另下载独立 JDK 25（Microsoft OpenJDK 25 的下载源实测可达）放到项目外固定目录。
3. 不把本机路径（含用户名）写进仓库文件，只写进用户级 `~/.gradle/gradle.properties` 或命令行环境变量。

## 3. 本机 Gradle 明细

- `which gradle`：无。
- `C:\Users\Alfh\.gradle` 下有 `caches/8.10.2`、`caches/fabric-loom/1.21.1`、`modules-2` 等旧缓存；没有 `wrapper/dists`、没有 `jdks`。说明本机以前跑过 1.21.1 的 Fabric Loom 工程（Gradle 8.10.2）。
- 已实测 Gradle 9.8.2 发行包（151,620,138 字节）可在 JDK 25 下启动：`Gradle 9.8.2`，Build time 2026-10-19，Kotlin 2.4.10。

## 4. 游戏版本目录检测（只读）

路径：`D:\MC\.minecraft\versions\Fabulously Optimized\`

| 字段            | 实测值                                                                                                                                                                                                              |
| ------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 版本 JSON `id`  | `Fabulously Optimized`                                                                                                                                                                                           |
| `type`        | `release`                                                                                                                                                                                                        |
| `releaseTime` | `2026-12-08T17:55:40+08:00`（与 Fabric 博客 26.4 发布日期一致）                                                                                                                                                             |
| `mainClass`   | `net.fabricmc.loader.impl.launch.knot.KnotClient`                                                                                                                                                                |
| `javaVersion` | `component = java-runtime-epsilon`, `majorVersion = 25`                                                                                                                                                          |
| Loader 库      | `net.fabricmc:fabric-loader:0.20.1`                                                                                                                                                                              |
| Mixin / ASM   | `net.fabricmc:sponge-mixin:0.17.5+mixin.0.8.7`、`org.ow2.asm:asm:9.10.1`                                                                                                                                          |
| `mods/` 样本    | `fabric-api-0.169.3-26.4.1.jar`、`sodium-fabric-0.9.4-mc26.4.jar`、`iris-fabric-1.12.4-mc26.4.jar`、`lithium-fabric-0.27.0-mc26.4.jar`、`modmenu-22.0.0-rc.1.jar`、`cloth-config-fabric-26.4.162.jar` 等，文件名普遍带 `26.4` |

**判定**：甲方消息里“正式版26.4”= Minecraft **26.4 正式版**，“Fabric 0.20.1”= Fabric Loader **0.20.1**，两者与目录实测完全一致，不存在歧义。

## 5. 网络可达性实测（2026-12-15）

| 目标                                                        | 结果                                     |
| --------------------------------------------------------- | -------------------------------------- |
| `meta.fabricmc.net/v2/versions/loader/26.4`               | ✅ 返回 0.20.1 (stable)                   |
| `maven.fabricmc.net`（fabric-loom 插件、fabric-api metadata）  | ✅ 可达                                   |
| `raw.githubusercontent.com`（fabric-example-mod 各分支）       | ✅ 可达（偶发超时，需重试）                         |
| `repo1.maven.org`                                         | ✅ 200                                  |
| `services.gradle.org/distributions/gradle-9.8.2-bin.zip`  | ⚠️ 307 跳转到 GitHub Releases，本机直连 20s 超时 |
| `mirrors.cloud.tencent.com/gradle/gradle-9.8.2-bin.zip`   | ✅ 206，13.5s 下完 151MB                   |
| `downloads.gradle.org/distributions/gradle-9.8.2-bin.zip` | ✅ 206                                  |
| `aka.ms/download-jdk/microsoft-jdk-25-windows-x64.zip`    | ✅ 206                                  |
| Adoptium API（跳 GitHub Releases）                           | ⚠️ 超时                                  |

## 6. 环境就绪清单

- [x] Git Bash / Windows x86_64
- [x] JDK 25（复用游戏自带 `java-runtime-epsilon`，需显式指定）
- [x] Gradle 9.8.2 发行包已预下载并验证可运行
- [x] Fabric Meta / Maven 可达；Gradle 发行包改走国内镜像
- [x] 已核对游戏目录实际版本：Minecraft 26.4 + Fabric Loader 0.20.1
- [ ] 独立 JDK 25（可选，非阻塞；如需要放在项目外）
- [ ] 项目脚手架与构建（等待甲方确认首发版本后进行）
