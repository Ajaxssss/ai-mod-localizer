> **历史文档（历史，Phase 0–2）**：本文记录 Phase 0–2（安装验证 / 语言扫描 / 资源包生成）的验收情况，后续阶段（Phase 3–6）的验收见 `docs/evidence/` 与 `docs/release-acceptance-1.0.0.md`。

# AI Mod Localizer · 验收报告（Phase 0 / Phase 1 / Phase 2）

- 日期：2026-12-15
- 项目根目录：`D:\WorkBuddyTemp\WorkTop\ai-mod-localizer`
- 甲方已确认：首发 Minecraft 版本 = **26.4**（正式版）
- 开发组：统乾坤（总监）、译言者（需求翻译）、万鉴识（技术调研/技术审查）、程序元（实现/构建/复验）、品鉴行（体验审查）

## 0. 总览

| 阶段 | 内容 | 状态 | 关键证据 |
|---|---|---|---|
| Phase 0 | 项目初始化（Fabric 客户端 Mod 骨架） | ✅ 已验收 | 环境报告、版本矩阵、jar、runClient、Mod 列表截图 |
| Phase 1 | Fabric Mod Scanner（识别已加载 Mod / 语言文件 / 覆盖率） | ✅ 完成（待甲方验收） | 28 个单测；runClient 扫描 55 Mod / 9 ns / 9559 键 / 6.91%；Python 独立对账一致 |
| Phase 2 | Resource Pack Generator（生成汉化资源包并自动启用） | ✅ 完成（待甲方验收） | 60 个单测（含 Phase 1）；两轮 runClient 覆盖/回退/更新/重载证据；最终 jar 90930 字节 |

- 当前产物：`build/libs/ai-mod-localizer-0.1.0.jar`，**90930 字节**，sha256 `556320944fef45dc3cd19d069501be19138c5337636aaa6d45087543e71d63c0`（`clean build` 两次一致）。
- 当前测试：`./gradlew test` → **60 tests / 0 failures / 0 errors / 0 skipped**（`docs/evidence/phase2/test-results/`、`test-counts.txt`）。
- 技术栈：MC 26.4（未混淆）+ Fabric Loader 0.20.1 + Fabric API 0.169.4+26.4 + Loom 1.19.7 + Gradle Wrapper 9.8.2 + Java 25；`environment: client`；单 Gradle 工程、`src/main` 纯 Java 内核 + `src/client` 适配层。

## 1. Phase 2 验收对照

### 1.1 实现要求

| # | 甲方要求 | 判定 | 证据 |
|---|---|---|---|
| 1 | 支持多个 Mod 和 namespace | ✅ | 生成包含 3 个 namespace（`modmenu`、`fabric-mod-protocol-api-v1`、`fabric-registry-sync-v0`）；单测覆盖多 namespace 首次发布 |
| 2 | 自动生成合法 `pack.mcmeta` | ✅ | 生成 `{"pack":{"description":"AI Mod Localizer 中文翻译资源包","min_format":[104,0],"max_format":104}}`；实机加载后 `options.txt` 的 `incompatibleResourcePacks:[]` |
| 3 | `pack_format`/`supported_formats` 按目标版本设置 | ✅（26.4 实机；旧版本表未实机抽测） | `PackFormatRegistry`（1.21.1→34 … 26.3→97.1、26.4→104.0）+ `PackMetadataWriter`：Modern 写 `min_format`/`max_format`、Legacy 写 `pack_format`+`supported_formats`；`PackFormatProvider` 在注册表未收录时按运行时 `PackFormat` 兜底 |
| 4 | 资源包优先于其他普通资源包加载 | ✅ | `file/AI_Mod_Localizer` 被放到 `options.resourcePacks` **末尾**（越靠后优先级越高），日志 `pack activate | id=file/AI_Mod_Localizer position=end`；实机 `resourcePacks:["file/AI_Mod_Localizer"]` |
| 5 | 不修改原始 Mod JAR | ✅ | 生成器只读资源；`modmenu-22.0.0-rc.1.jar` sha256 全程 `5ab6a8f37d45f804565c32890666db7e56497b6020d8644b7ae81fcf1f662b9b` 未变 |
| 6 | 保留已有人工翻译 | ✅ | 合并优先级 **新人工 > 旧包已有 > 新机器**（单测 + 第 2 轮实机：人工 `title` 更新生效、旧键 `search` 保留、`zh_cn.ai.json` 对 `title`/`search` 的覆盖尝试未生效） |
| 7 | 支持更新资源包 | ✅ | 第 2 轮新增 namespace 与键、修改人工值后重启：旧键保留、新键/新值进包（`pack publish | inputs=3 namespaces=3 keys=8 human=6 keptPrev=2`）；单测「更新保留」「幂等」 |
| 8 | 支持重新加载资源 | ✅（自动重载已实测；F3+T 热重载未取证） | 每次启动发布后 `reloadResourcePacks()`，日志 `pack reload | requested=true success=true`；提供 `ResourcePackPublisher.reloadResources()`；三轮启动均重载成功且正常退出 |
| 9 | 生成失败不得损坏之前可用的资源包 | ✅（单测） | 暂存目录在 `resourcepacks` 外、回读校验后才替换；单测：校验失败/暂存失败/「旧包已移走后换入失败」→ `success=false`、旧包逐字节恢复、无 `.aiml-staging-*`/`.aiml-backup-*` 残留、可重试成功 |
| — | 不假设所有 MC 版本同一格式、格式与版本适配独立管理 | ✅ | `PackFormatSpec`（Legacy/Modern 两族独立）+ `PackFormatRegistry`（版本→格式静态表，源码独立文件）+ 运行时 `PackFormat` 兜底 |

### 1.2 甲方测试项

| 测试项 | 判定 | 证据 |
|---|---|---|
| 游戏识别资源包 | ✅ | `run/resourcepacks/AI_Mod_Localizer/` 被游戏加载并生效（Mod 界面显示测试译文）；`incompatibleResourcePacks` 为空 |
| 资源包能够启用 | ✅ | `options.txt`：`resourcePacks:["file/AI_Mod_Localizer"]`、`lang:zh_cn`；退出后保持干净 |
| 测试 Mod 英文显示被中文覆盖 | ✅ | 第 1 轮 Mods 界面标题「模组【测试】」（覆盖 modmenu 原译文「模组」）；第 2 轮标题「模组【测试·第2轮】」、Mod 菜单描述「【AI】用于查看已安装模组列表的模组菜单。」（截图 `docs/evidence/phase2/round2-modmenu-screen-updated.png`） |
| 未翻译键正常回退 | ✅ | 生成文件只写有译文的键（未译键不写入）；重载后探针日志 `pack fallback probe | lang=zh_cn ns=fabric-mod-protocol-api-v1 key=text.fabric-mod-protocol-v1.and_x_more resolved="...and %s more..." equalsEnglish=true` |
| 资源包重载不会导致游戏崩溃 | ✅（F3+T 除外） | 每轮启动自动重载成功并正常退出（`BUILD SUCCESSFUL`、`Stopping!`）；第 1 轮外部误触发的额外重载也未崩；F3+T 合成按键未取得证据（见 §5） |

### 1.3 输入 / 输出约定

- 输入：`<gameDir>/config/ai_mod_localizer/translations/<namespace>/zh_cn.json`（人工/测试译文，最高优先）+ 可选 `zh_cn.ai.json`（机器/AI 译文，低优先）；扁平 JSON `{key: value}`。
- 输出：`<gameDir>/resourcepacks/AI_Mod_Localizer/`：`pack.mcmeta` + `assets/<namespace>/lang/zh_cn.json`。
- 自动流程：客户端启动（`CLIENT_STARTED`）→ 若 translations 有可用输入：发布/更新 → 置顶启用 → 重载 → 回退探针；无目录/无输入 → 记 `pack publish | skipped reason=...` 并 no-op（不发布不重载）。

## 2. Phase 1 验收对照

| 验收项 | 判定 | 证据 |
|---|---|---|
| 至少识别 5 个不同类型的已加载 Mod | ✅ | 实测 55 个：内置 `minecraft 26.4` / `java 25`、`fabricloader 0.20.1`、fabric-api 各模块、普通 jar `modmenu 22.0.0-rc.1`、嵌套 jar `placeholder-api 3.2.0+26.3`（NESTED，parent=modmenu）、开发目录 Mod `ai_mod_localizer 0.1.0` |
| 正确读取 en_us.json / 已有 zh_cn.json | ✅ | 9 个带语言 Mod / 9 namespace；`scan summary … enKeys=9559 translated=661 untranslated=8898 coverage=6.91% issues=0`；`modmenu` en=170/translated=148/sameAsEnglish=22 |
| 正确计算覆盖率 | ✅ | 与 Python 独立实现对账 `modmenu`、`fabric-convention-tags-v2` 逐项一致；覆盖率口径见 `WORK_NOTES.md` Phase 1 |
| 支持多个 namespace | ✅ | 真实环境 `fabric-creative-tab-api-v1` 的 namespace 为 `fabric`；单测夹具覆盖单 Mod 多 namespace |
| 单个 Mod 读取失败不会导致游戏崩溃 | ✅ | 引擎逐 Mod try/catch + 适配层保底；单测：坏 root/坏 zip/抛异常 extractor 均隔离，其余 Mod 结果完整 |
| 提供单元测试和扫描日志 | ✅ | 28 个 Phase 1 单测；`scan summary` / `scan mod`（55 行）/ `scan namespace`（9 行）/ `scan issue` 日志格式；证据 `docs/evidence/phase1-scan-*` |

## 3. Phase 0 验收对照（回顾）

| 验收项 | 判定 |
|---|---|
| 项目可 build / 产出可安装 JAR / MC 启动 / Mod 列表可见 / 环境与结构文档 | ✅（见 `docs/environment-report.md`、`docs/version-matrix.md`、`README.md`、`docs/evidence/modmenu-list-ai-mod-localizer.png`） |

## 4. 使用方法

**装进整合包（玩家）**：只拷 `build/libs/ai-mod-localizer-0.1.0.jar` 到 `D:\MC\.minecraft\versions\Fabulously Optimized\mods\`（PCL 版本隔离）；整合包已自带 Fabric API 与 Mod Menu。

**资源包功能（Phase 2）**：在 `<gameDir>/config/ai_mod_localizer/translations/<namespace>/zh_cn.json` 放入扁平 JSON 译文 → 启动游戏即自动生成/更新 `resourcepacks/AI_Mod_Localizer/`、置顶启用并重载。停用/清理与其它日常行为见 `README.md`。

**本地构建 / 运行（开发者）**：
```bash
export JAVA_HOME="C:/Users/Alfh/AppData/Roaming/.minecraft/runtime/java-runtime-epsilon"  # JDK 25
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew test       # 60 tests
./gradlew build      # 产物：build/libs/ai-mod-localizer-0.1.0.jar
./gradlew runClient  # 日志：run/logs/latest.log；首次会弹一次 Narrator 欢迎页，点 Continue
```

## 5. 审查结论与已处理项

- 技术审查（万鉴识，Phase 2d）：**通过，无阻断**。已处理：重载 30s 超时 watchdog + single-flight；生成器回滚路径补 `PackFileOps` seam 单测；`FallbackProbe` 排除 builtin、带 `lang=`、无候选打 INFO；`Modern.maxMinor` 与 writer 一致；README 纠正过时表述。
- 体验审查（品鉴行，Phase 2d）：**0 阻断 / 4 🟡 / 8 🔵**。已处理：发布侧 no-op 不再静默（`skipped reason=translations-dir-missing|no-usable-inputs`）；看门狗与完成回调用 `compareAndSet` 抢占竞态；`reloadResources()` javadoc 标注不参与 single-flight；README 补 4 条日常行为（每次启动重新置顶启用、重建只保留 `pack.mcmeta` 与 `zh_cn.json`、删除 translations 后旧包仍启用及清理方法、启动后约 4 秒额外重载）。
- 未处理（登记为已知边界 / 所有者决定）：
  - 许可证（当前 `All-Rights-Reserved`、无 `LICENSE` 文件）与 `contact`（homepage/sources）——属项目所有者决定。
  - `PackFormatRegistry` 中仅 26.4 经本机字节码 + 实机核实；其余版本数值来自 Wiki，发布多版本前需逐版实机抽测。
  - `FallbackProbe` 只从「有 en_us、无 zh_cn」的普通 Mod 命名空间取样，部分翻译的 namespace 不参与。
  - 全局扫描覆盖率 6.91% 含内置 `minecraft`（8805 个 en 键、dev 环境无 zh_cn），按「全部已加载 Mod」口径汇总；如需「仅模组」口径可后续单列。
  - 多 root 同名语言文件 first-wins（边缘情况）。

## 6. 需甲方实测 / 已知边界

- 把最终 jar 拷入甲方真实整合包（`D:\MC\.minecraft\versions\Fabulously Optimized\mods\`）后的启动、Mod 列表可见性、资源包自动生成与显示——团队按约束未改甲方游戏目录。
- F3+T 运行中热重载未取证（合成按键 GLFW 无响应）；以三轮启动各自动重载一次成功 + 第 1 轮外部误触发的额外重载未崩作为重载证据。
- single-flight 跳过分支、30s 超时分支、`pack issue |` 失败分支未在真实运行中自然触发（由代码路径审查与 60 个单测覆盖）；`skipped reason=no-usable-inputs` 未实机触发（`translations-dir-missing` 已实机验证）。
- 第 1/2 轮 UI 截图摄于返工前构建（`round1/round2`）；返工后重新生成的包与 `round2-pack` 逐文件一致（`diff -r` 无差异），返工后以日志复验（`docs/evidence/phase2/final-*`）。
- 仅验证到标题界面 / Mod 界面，未进入世界；未测专用服务端（纯客户端 Mod）。
- 当前不含 AI 调用、自动翻译与交互式 GUI（后续阶段）。

## 7. 证据索引

- Phase 1：`docs/evidence/phase1-scan-evidence-lines.txt`、`phase1-scan-runclient.log`、`phase1-test.log`
- Phase 2：`docs/evidence/phase2/`（`README.md` 为索引；含 `pack.mcmeta`、3 个 ns 的 `zh_cn.json`、`round2-options.txt`、`round1/round2-*.png`、`final-normal-runclient.log`、`final-nodir-runclient.log`、`test-results/`、`test-counts.txt`、`ai-mod-localizer-0.1.0-final.jar`）
- 环境与版本：`docs/environment-report.md`、`docs/version-matrix.md`
- 开发记录：`WORK_NOTES.md`
