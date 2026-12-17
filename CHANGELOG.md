# 更新日志（CHANGELOG）

## Unreleased — 适配更多 Fabric Loader

在 24 个 MC 版本档案（1.20.1–26.4）基础上，把写死的 `fabricloader >=0.20.1` 改为按档案对齐 Fabric API 的传递下限分别声明，让老整合包无需为本模组升级 Fabric Loader：

- **`fabricloader` 下限按档案放宽**（`gradle/mc/*.properties` 的 `loader_depends`，产物 `fabric.mod.json` 自动展开）：1.20.2 `>=0.14.22`、1.20.3 `>=0.14.23`、1.20.4 `>=0.15.1`、1.20.5/1.20.6 `>=0.15.6`、1.21/1.21.1 `>=0.15.11`、1.21.2 `>=0.16.7`、1.21.3 `>=0.16.8`、1.21.4 `>=0.16.9`、1.20.1/1.21.5 `>=0.16.10`、1.21.6–1.21.8 `>=0.16.13`、1.21.9/1.21.10 `>=0.17.0`、1.21.11 `>=0.17.3`、26.1–26.2 `>=0.18.4`、26.3 `>=0.19.3`；**26.4 保持 `>=0.20.1`**（正式支持基线不变）。
- **Loader API 兼容性核实**：本模组用到的 Fabric Loader API（`FabricLoader.getConfigDir()/getGameDir()/getAllMods()`、`ModContainer.getOrigin()/getRootPaths()/getContainingMod()`、`ModMetadata.getType()` 等）在 Loader 0.13.0→0.20.1 签名一致，**无需改 Java 代码/反射降级**。
- **构建依赖不变**：`loader_version` 仍统一 0.20.1（Loom 1.19.7 + Gradle 9.8.2 构建与测试基线），与产物中放宽的 `fabricloader` 声明分离。
- **文档**：更新 `README.md`、`docs/version-compatibility.md`（新增 §2.1 Fabric Loader 兼容范围）、`docs/developing.md`、`docs/known-issues.md`；新增 `docs/phase8-fabric-loader-requirements.md`（需求文档）与 `docs/fabric-loader-compat-matrix.md`（兼容矩阵调研）。
- **支持级别**：旧 Loader 范围为「声明 + 静态核对级兼容（未实机验证）」，仅 26.4 + Loader 0.20.1 有实机冒烟；版本号仍 `1.0.0`。

## Unreleased — 多版本兼容扩展（Minecraft 1.20.1 – 26.4）

在保留 26.4 既有功能与 1.0.0 正式产物不变的前提下，把可构建/可安装范围从 26.x 扩展到 Minecraft 1.20.1–26.4 的 Fabric 全系列。

### 新增 / 变更
- **版本档案**：`gradle/mc/` 新增 1.20.1 / 1.20.2 / 1.20.3 / 1.20.4 / 1.20.5 / 1.20.6 / 1.21 / 1.21.1 / 1.21.2 / 1.21.3 / 1.21.4 / 1.21.5 / 1.21.6 / 1.21.7 / 1.21.8 / 1.21.9 / 1.21.10 / 1.21.11 / 26.1.1 档案（连同原有 26.1 / 26.1.2 / 26.2 / 26.3 / 26.4 共 24 个版本）；每个档案声明对应 Fabric API、Loader、Java、ModMenu、`minecraft` 依赖精确区间、产物后缀、loom 类型与兼容层。
- **构建系统**：`build.gradle` 同时支持 `net.fabricmc.fabric-loom`（26.x 未混淆）与 `net.fabricmc.fabric-loom-remap`（1.20.1–1.21.11：官方 Mojang mappings + `modImplementation` + `remapJar`），按档案 `loom_kind` 切换；legacy 产物 `ai-mod-localizer-1.0.0-mc<版本>.jar` 输出到独立 `build-<version>/libs/`；新增 Nucleoid maven（1.20.4 ModMenu 传递依赖）。
- **跨版本兼容层**：GUI 渲染抽象为版本无关门面 `AimlGraphics`（26.x 包 `GuiGraphicsExtractor`，legacy 包 `GuiGraphics`）；新增/整理版本层 `legacy-1.20.1` / `legacy-1.20.2` / `legacy-1.20.4` / `legacy-1.21.1` / `legacy-1.21.6` / `legacy-1.21.9` / `legacy-1.21.11`，隔离 Screen/列表/Entry 渲染签名、`mouseScrolled` 参数个数、列表构造/布局更新、`CycleButton` 工厂、客户端命令构造（`ClientCommands` vs `ClientCommandManager`）、输入事件（`pressEscape` 的 `KeyEvent`）、`WorldVersion`/`PackFormat` 与资源包格式解析差异。
- **Java 17/21 运行兼容**：公共代码去除对 Java 21+ API 的依赖（测试中 `future.state()` 改为 `isCancelled()/isDone()`）；`DpapiBlobCipher`（JDK 25 FFM）移到 modern 源目录，legacy 档案使用降级 stub，`FileCredentialStore.create` 自动回退为内存凭据（不落明文、不写日志；旧版 Windows 重启需重新输入 API Key，GUI 有明确提示）。
- **资源包格式**：`PackFormatRegistry` 补齐 1.20.1–1.21.11 与 26.1.1 全部条目（15/18/22/32/34/42/46/55/63/64/69.0/75.0/84.0 等）；`PackMetadataWriter` 对 1.20.1（格式 15）只写 `pack_format`（不写 1.20.2 才引入的 `supported_formats`）。
- **修复列表视口高度**：各版本层 `AimlSelectionList`/`AimlObjectSelectionList` 将整屏高度换算为列表视口高度（`height - y`），修复「Mod 管理页/忽略名单/详情页滚到底时最后一行/最后一行按钮在屏幕外」的问题（原 26.4 基线遗留，Phase 7 一并修正并覆盖全部版本层）。
- **依赖区间精确化**：26.1 / 26.1.1 / 26.1.2 的 `minecraft` 依赖由 `~` 改为显式区间（`>=26.1 <26.1.1` / `>=26.1.1 <26.1.2` / `>=26.1.2 <26.2`），避免 26.1.x 补丁 jar 互相放行。
- **文档**：更新 `README.md`、`docs/version-compatibility.md`、`docs/developing.md`、`docs/known-issues.md`；新增 `docs/version-matrix-1.20-26.4.md`（调研矩阵）与 `docs/phase7-multiversion-requirements.md`（需求文档）。

### 支持级别（如实标注）
- **正式支持（实机冒烟）**：Minecraft 26.4（`ai-mod-localizer-1.0.0.jar` 不变）。
- **编译级兼容（未实机验证，非正式支持）**：1.20.1–1.21.11、26.1–26.3 各档案（构建/测试通过，未在真实客户端启动）。

## 1.0.0 — 2026-12-16

首个公开发布版本（MIT 许可，正式支持 **Minecraft 26.4** / **Fabric Loader ≥ 0.20.1** / **Java ≥ 25**，客户端 Mod）。

### 新增 / 完成的核心能力
- **Mod 语言文件扫描（Phase 1）**：只读扫描已加载 Mod 的 `assets/<namespace>/lang/en_us.json` 与 `zh_cn.json`，按命名空间统计覆盖率与键级状态。
- **资源包自动生成与启用（Phase 2）**：读取 `config/ai_mod_localizer/translations/<ns>/zh_cn.json`（人工，最高优先）与 `zh_cn.ai.json`（机译），原子生成 `resourcepacks/AI_Mod_Localizer`，自动置顶启用并重载；坏输入保护旧包。
- **AI 翻译引擎（Phase 3）**：OpenAI 兼容接口（DeepSeek 实测），占位符/格式码/换行校验、限流、超时、重试、缓存、`zh_cn.ai.json` 合并写盘。
- **游戏内 GUI（Phase 4）**：`/aiml` 与 Mod Menu 配置屏入口；Mod 管理 / 翻译任务 / AI 设置（可滚动）/ 详情 / 新 Mod 询问屏；忽略管理与忽略名单页。
- **自动化与增量翻译（Phase 5）**：
  - 后台线程扫描（不卡启动）+ 状态档案 `mod_state.json` + 四类更新结论（新 Mod / 有更新 +a ~m -r / 仅版本更新不重译 / 无更新）；
  - 增量规划只翻「未译 ∪ 英文变更」键，人工 `zh_cn.json` 与 jar 自带译文永不自动覆盖；
  - 删除的英文键自动清理失效机译（`zh_cn.ai.json` 仅保留交集），人工译文失效只提示不删；
  - 每批落盘 + 中断续译；429/超时/校验失败只影响当批并重试，已完成不丢；
  - 自动化三模式（每次询问默认 / 自动翻译 / 仅通知），同时作用于新 Mod 与内容变化的旧 Mod；
  - 首启挂起询问补弹（进入标题界面自动弹）、内置 Mod（minecraft/java/fabricloader）排除、共享 namespace 全局清理、机译元数据 sidecar 防重复请求、渲染线程零哈希/零读盘；
  - Windows DPAPI 加密持久化 API Key（`credentials.dat`，同用户重启自动读回；其他系统仅内存）。
- **多版本构建档案（Phase 6b）**：`gradle/mc/<profile>.properties`，默认 26.4；提供 `26.3` / `26.2` / `26.1.2` / `26.1` 编译级兼容档案与跨版本兼容层（`src/versions/<profile>/java`）。

### 已知限制
- 26.1–26.3 仅编译级验证（未实机运行），见 `docs/version-compatibility.md`。
- macOS/Linux 凭据仅本次运行内存，重启需重新输入 API Key。
- 目前仅支持中文（`zh_cn`）目标语言；Provider 仅「OpenAI 兼容」。详见 `docs/known-issues.md`。

### 发布产物
- `ai-mod-localizer-1.0.0.jar`（MC 26.4，正式支持）。
- 可选编译级档案产物：`ai-mod-localizer-1.0.0-mc26.3.jar`、`-mc26.2.jar`、`-mc26.1.2.jar`、`-mc26.1.jar`（非正式支持，未实机验证）。
