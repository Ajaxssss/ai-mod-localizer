# AI Mod Localizer

用 AI 把 Minecraft 模组（Mod）里的英文文本翻译成中文，并在游戏内自动生成、启用翻译资源包——**不用再等汉化组，也不用自己翻 json**。

- 当前版本：**1.0.0**（MIT 许可证，作者：AI Mod Localizer Team）
- 支持范围：**Minecraft 1.20.1 – 26.4**（Fabric 客户端 Mod，Fabric Loader 按 MC 版本要求 ≥0.14.22 – ≥0.20.1）
  - ✅ **正式支持并实机验证**：Minecraft **26.4**（Java ≥ 25）
  - ⚠️ **编译级兼容（未实机验证，非正式支持）**：1.20.1 – 1.21.11、26.1 – 26.3（按 MC 版本输出对应 Java 17/21/25 字节码，详见 [版本兼容列表](docs/version-compatibility.md)）
- 当前正式产物：`ai-mod-localizer-1.0.0.jar`（MC 26.4）；其余版本按档案构建为 `ai-mod-localizer-1.0.0-mc<版本>.jar`

---

## 1. 这是什么？能做什么

装上一个新整合包后，大量模组的物品、界面、提示还是英文。本模组会：

1. **自动发现**你装了哪些 Mod，统计有多少英文没翻（不联网）；
2. 只把**英文原文**发给你自己配置的 AI 服务商（OpenAI 兼容接口，如 DeepSeek）翻译；
3. 翻译结果按「命名空间」写入 `config/ai_mod_localizer/translations/<namespace>/zh_cn.ai.json`；
4. 自动生成资源包 `AI_Mod_Localizer` 并启用、重载——**进游戏就是中文**；
5. **更新只翻变化的部分**：没变的条目保留、不重复花钱；你手写的人工译文 `zh_cn.json` 永远最高优先、不会被 AI 覆盖或删除；
6. 每条译文逐批落盘，**翻到一半退出/断网/报错**下次只补没翻完的。

> 只支持翻译成简体中文（`zh_cn`），只改翻译资源，**绝不修改任何原始 Mod 文件**。

## 2. 安装

| 依赖 | 要求 |
|---|---|
| Minecraft | **1.20.1 – 26.4**（**26.4 正式支持**；1.20.1–1.21.11 与 26.1–26.3 为编译级兼容，见兼容表）；选择与你的 MC 版本对应的 `ai-mod-localizer-1.0.0-mc<版本>.jar` |
| Fabric Loader | 按 MC 版本分别要求 **≥0.14.22 – ≥0.20.1**（与各档案对齐的 Fabric API 下限一致；26.4 为 ≥0.20.1；详见 [版本兼容列表](docs/version-compatibility.md) §2.1） |
| Fabric API | 必需（`fabric.mod.json` 声明 `fabric-api: *`）；各 MC 版本编译对齐版本见 [版本兼容列表](docs/version-compatibility.md) |
| Java | 运行游戏：26.x → ≥ 25；1.20.5–1.21.11 → ≥ 21；1.20.1–1.20.4 → ≥ 17 |
| Mod Menu（可选） | 装了之后可从标题界面「Mods」进入本模组配置屏；不装不影响 `/aiml` 使用（旧版请装与 MC 对应版本的 Mod Menu） |

步骤：
1. **按你的 Minecraft 版本选对 jar**（默认构建产物只有 26.4；其他版本需按档案构建，或从各自的 `build-<版本>/libs/` 取）：

   | Minecraft 版本 | 使用哪个 jar | 所在路径 |
   |---|---|---|
   | **26.4**（正式支持） | `ai-mod-localizer-1.0.0.jar` | `build/libs/` |
   | 26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 | `ai-mod-localizer-1.0.0-mc<版本>.jar` | `build-<版本>/libs/` |
   | 1.20.1 – 1.21.11 各版本 | `ai-mod-localizer-1.0.0-mc<版本>.jar`（如 `-mc1.20.1.jar`） | `build-<版本>/libs/` |

   生成命令示例：`./gradlew -Pmc=1.20.1 build`（其余版本把 `1.20.1` 换成目标版本；完整清单见 [版本兼容列表](docs/version-compatibility.md)）。**不要**把 26.4 的 `build/libs/ai-mod-localizer-1.0.0.jar` 放进旧版本 `mods/`（Loader 会按 `minecraft: ~26.4` 拒绝加载）。
2. 把对应 jar 放进整合包的 `mods/` 文件夹（同一整合包只放一个版本的 jar）；
2. 启动游戏（首次启动即可，无需先配置）；
3. 游戏内输入 `/aiml` 打开 **AI Mod Localizer** 界面（或通过 Mod Menu 的配置按钮进入）。

## 3. 首次使用 5 步

1. **启动自动扫描**：游戏启动后后台线程扫描已加载 Mod 的语言文件（不卡启动）。默认自动化模式为「每次询问」——发现未汉化或内容更新的 Mod 时，进入标题界面会自动弹出询问屏（列出「新 Mod」或有更新的 Mod 及 `+新增 ~修改 -删除` 摘要）。
2. **选择处理方式**：在询问屏点「开始汉化」；或点「暂不处理」（仅本次运行跳过，下次启动再问）；「永久忽略」则写入忽略名单不再询问。也可以随时在 Mod 管理页对单个 Mod 点「开始汉化 / 重新翻译 / 忽略(取消忽略) / 详情」。
3. **填写 AI 设置**：打开 **AI 设置**，填写：
   - **Base URL**（OpenAI 兼容端点，如 `https://api.deepseek.com`）；
   - **Model ID**（如 `deepseek-chat`）；
   - **API Key**（点「测试连接」可先验证；再点「保存设置」）；
   - 其余 Batch Size / Timeout / Retry / Temperature / 并发请求数 可保持默认，页面支持滚轮滚动。
   - **大 batch 慢模型提示**：Batch Size 是「一次请求发给模型的条目数」（默认 50）。模型较慢（如 `qwen3.8-flash` 等推理/长输出模型）时，一次塞 50 条容易单次超时；建议把 **Batch Size 调小到 10~20**，或把 **Timeout(s) 加大**（如 120~180），并保持 并发请求数 默认 3（1~8；越小越不容易触发服务商限流）。超时后插件会自动把该批**对半拆小重试**，不会把同一份大 batch 原样反复重发。
4. **开始翻译**：点「开始汉化」后进入 **翻译任务** 页，可查看当前 Mod、模型、批次、完成/失败计数与错误明细，支持暂停/继续/取消。取消或失败不会丢已成功写出的译文。
5. **自动生效**：每个 Mod 翻译完成后自动写入 `zh_cn.ai.json` → 重新生成资源包 → 自动启用并重载资源列表，无需手动搬运文件。

## 4. 自动化三模式 + 增量 + 忽略

**自动化模式**（AI 设置页选择并保存，落盘 `ai_config.json`，重启仍生效）同时作用于**新 Mod**与**有内容变化的旧 Mod**：

| 模式 | 行为 |
|---|---|
| **每次询问**（默认，最保守） | 发现待处理 Mod 时弹询问屏（仅标题界面/空屏/在 Mod 管理页时自动弹；其他界面只显示顶部通知，不抢屏）；不点不花钱 |
| **自动翻译** | 有 API Key 且没有任务在跑时直接开始增量翻译；没配 Key 或队列忙则降级为通知 |
| **仅通知** | 不弹窗、不自动翻译，只在 Mod 管理页顶部横幅 + 日志提示，输入 `/aiml` 自行处理 |

**增量翻译**：只翻「英文键 − 有效已译」以及英文原文被改动过的键；仅版本号变化、英文没变 → 显示「仅版本更新（语言无变化）」，轻提示不重译。列表「更新」列显示真实结论：新 Mod / 有更新 `+a ~m -r` / 无更新 / 已忽略 / 本次跳过 / 内置 Mod（不参与）。

**忽略管理**：单行「忽略」→ 暂时跳过（仅本次运行）/ 永久忽略（落盘）/ 取消；已忽略行按钮变为「取消忽略」；顶部「忽略名单」页分「本次跳过」与「永久忽略」两段，可取消忽略或「重新检查」（重新检查不会解除忽略状态）。

**人工译文保护**：自己维护的 `config/ai_mod_localizer/translations/<namespace>/zh_cn.json` 永远最高优先，任何流程都不会改/删它；英文更新后人工译文仍保留，并在详情页提示「可能已过时」。英文键被删除时，AI 只清理 `zh_cn.ai.json` 中的失效机译，人工译文失效只提示。

## 5. API Key 与隐私

- **API Key 存在哪？**
  - **Windows（26.4 正式支持）**：用系统 DPAPI（`crypt32.dll`，仅当前 Windows 用户可解密）加密保存到 `config/ai_mod_localizer/credentials.dat`，**不落明文、不进日志**；重启游戏自动读回，无需重输（实机重启读回见验收表第 2 条）。文件损坏/换 Windows 用户无法解密时自动隔离为 `.corrupt.bak` 并提示重新输入。**仅 26.4 生效**——legacy 版本（1.20.1–1.21.11，Java 17/21）见下条。
  - **macOS / Linux（可用，但非正式支持）**：可用，但 API Key **仅保存在本次运行内存**，每次重启游戏都需重新输入。
  - **legacy 版本的 Windows（1.20.1–1.21.11，Java 17/21）**：这些版本无法使用 Java 25 的 FFM DPAPI 路径，同样**仅保存在本次运行内存**，重启游戏需重新输入（设置页会显示对应灰字提示；不落明文、不进日志）；26.4 的 Windows 持久化行为不变。
- **会发送什么？** 翻译时只把你配置的 AI 服务商所需的**英文原文/待译条目**发送到**你自己填写的 Base URL**；不会上传 Mod 文件、不会上传你的中文译文。
- **遥测/统计？** 无。本模组不包含任何遥测、统计、广告或第三方上报；唯一的外发请求就是你配置的 AI 翻译接口（以及你在设置页主动点击的「测试连接」）。
- 其他数据都在本机 `config/ai_mod_localizer/`（设置、忽略名单、状态档案、翻译文件、资源包），均为纯本地文件。

## 6. 支持版本

- **正式支持**：**Minecraft 26.4**（唯一实机冒烟并发布的正式版本，产物 `ai-mod-localizer-1.0.0.jar`）。
- **编译级兼容（未实机验证，非正式支持）**：1.20.1 / 1.20.2 / 1.20.3 / 1.20.4 / 1.20.5 / 1.20.6 / 1.21 / 1.21.1 / 1.21.2 / 1.21.3 / 1.21.4 / 1.21.5 / 1.21.6 / 1.21.7 / 1.21.8 / 1.21.9 / 1.21.10 / 1.21.11 / 26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3。构建时使用 `-Pmc=<版本>` 生成带 `-mc<版本>` 后缀的档案包到 `build-<版本>/libs/`（仓库不提交构建产物，需自行构建；`.gitignore` 已忽略 `build-*/`）。
- **Fabric Loader 范围**：每个档案的 `fabricloader` 下限已按对齐 Fabric API 的传递要求分别放宽（0.14.22 – 0.20.1，26.4 保持 ≥0.20.1）；本模组代码使用的 Loader API 自 0.13.0 起全部可用，旧 Loader 组合为声明/静态核对级兼容，未实机启动验证。
- **不支持**：1.20.1 之前、快照/预发布/RC。
- 完整矩阵、各版本 Fabric API/ModMenu 对齐版本、Java/资源包格式与兼容层说明见 **[docs/version-compatibility.md](docs/version-compatibility.md)**。

## 7. 已知问题

见 **[docs/known-issues.md](docs/known-issues.md)**。常见要点：
- 首启自动播种（已全译 Mod 直接记完成）后，当次列表已同步显示「无更新」；
- 「重新检查」复用全量后台重扫 + 评估；
- 26.1–26.3 与 1.20.1–1.21.11 各档案包只经过编译/打包验证，未经实机运行；其中 legacy（Java 17/21）版本 API Key 仅内存保存；
- 有些功能（如占位 Provider 类、更早 MC 版本支持）明确未实现。

## 8. 卸载 / 排障

- **卸载**：删除 `mods/ai-mod-localizer-*.jar`；可选删除 `config/ai_mod_localizer/`（设置/凭据/翻译/状态）与 `resourcepacks/AI_Mod_Localizer/`；若资源包还在启用列表里可在游戏「资源包」页关闭。原始 Mod 从未被修改，删除本模组即恢复原样。
- **日志关键字**（`logs/latest.log`）：`[AI Mod Localizer]`、`pack publish |`（发布/跳过原因）、`pack reload |`（重载结果/超时）、`automation |`（自动检测与新 Mod 通知）、`scan analysis |`、`[smoke]`（仅开发冒烟）。
- **常见问题**：
  - 界面里没有中文？确认 `resourcepacks/AI_Mod_Localizer` 已启用并置顶，或点「重新扫描」/重启；看日志 `pack publish | skipped reason=...`。
  - 设置保存失败/红字？检查 Batch Size 1~1000、Timeout 1~3600、Retry 0~20、Base URL 以 `http(s)://` 开头；非法输入不会落盘也不联网。
  - 测试连接失败？检查 Base URL / 模型名 / API Key 是否有效（可在设置页「测试连接」直接看错误）。
  - 重启后要重输 Key？**非 Windows 系统**属预期行为（仅内存）；**legacy 版本（1.20.1–1.21.11）在 Windows 上同样属预期行为**（这些版本走 Java 17/21，无 DPAPI 持久化，仅本次运行内存）；仅 **26.4 的 Windows** 会自动读回已保存 Key，若 26.4 提示凭据文件无法读取，请重新输入（详见第 5 节）。

## 9. 源码构建

环境：**JDK 25**（Loom 1.19 + MC 26.x 要求）、Git、联网下载依赖。

```bash
export JAVA_HOME="<你的 JDK 25 路径>"        # Windows Git Bash 示例
./gradlew clean build test                   # 默认 26.4 档案：编译 + 单测 + 产物 build/libs/ai-mod-localizer-1.0.0.jar
./gradlew test                               # 仅单元测试
AIML_GUI_SMOKE=1 ./gradlew runClient         # 开发客户端 + GUI 冒烟（仅开发期，正常游玩不触发）
./gradlew mcProfile                          # 查看当前版本档案
./gradlew -Pmc=26.3 build                    # 26.3 档案（产物在 build-26.3/libs/，不覆盖 26.4 产物）
./gradlew -Pmc=1.20.1 build                  # 1.20.1 legacy 档案（fabric-loom-remap，产物在 build-1.20.1/libs/）
./gradlew -Pmc=1.21.11 build                 # 1.21.11 legacy 档案（产物在 build-1.21.11/libs/）
```

更多（版本档案、模块职责、发布流程、测试）见 **[docs/developing.md](docs/developing.md)**；版本兼容调研存档见 [docs/version-compatibility-research.md](docs/version-compatibility-research.md)。

## 10. 许可

本项目以 **MIT License** 发布，Copyright (c) 2026 AI Mod Localizer Team。全文见 [LICENSE](LICENSE)。

---

## 附：目录结构

```
ai-mod-localizer/
├─ gradle/mc/                     # MC 版本配置档案（26.4 默认；1.20.1–26.4 共 24 个版本）
├─ src/main/java/...              # 主源集：翻译引擎(ai)、状态/编排(gui)、资源包生成(pack)、扫描(scanner)
├─ src/client/java/...            # 客户端：GUI 屏幕、/aiml 入口、资源包发布、扫描接线
├─ src/versions/<profile>/java/   # 跨版本兼容层（AimlScreen / GuiCompat / GuiAccess / Entry 基类）
├─ src/test/java/...              # JUnit 5 单元/集成测试（纯 Java）
├─ docs/                          # 版本兼容、已知问题、开发文档、验收与证据(evidence/)
└─ build.gradle / gradle.properties
```
