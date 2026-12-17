# Phase 8 · 适配更多 Fabric Loader —— 结构化需求文档（译言者）

> 来源：甲方新需求（2026-12-17 20:30）「适配更多 Fabric Loader」。
> 已知背景：Phase 7 已完成 Minecraft 1.20.1–26.4 共 **24 个版本档案**（18 个 legacy：1.20.1–1.21.11；6 个 modern：26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 / 26.4）；当前全部 24 个档案的 `loader_version=0.20.1`、`loader_depends=>=0.20.1`，产物内 `fabric.mod.json` 的 `"fabricloader"` 统一展开为 `>=0.20.1`。
> **本轮未向甲方直接发问**：玩家当前没有点名任何具体的 Fabric Loader 版本。本文按「给出可行选项 + 默认推荐口径」处理，第 6 节选项与第 7 节待拍板点由总监统乾坤决策（必要时转甲方确认）。
> 第 1–8 节是大白话与口径；第 9 节验收清单；第 10 节是给总监/技术团队的技术参考（甲方可跳过）。

---

## 1. 一句话结论

**在不碰坏 26.4 正式版与现有 23 个档案、不减少测试、不让 AI 翻译功能后退的前提下，把每个 Minecraft 版本档案里写死的「需要 Fabric Loader ≥0.20.1」改成「按该 MC 版本实际可用的最低 Fabric Loader 起」：让 1.20.1–1.21.x 的老整合包/服主不必为了这一个 Mod 升级 Loader 就能加载它；同时逐项核对 Mod 用到的 Loader 接口在声明的老版本上真的存在（不留「声明能装、一跑就崩」的空头支票），实机/开发客户端能跑通的老 Loader 就留证据，跑不了的如实标「未实机验证」。26.x 保持 ≥0.20.1 不变。**

## 2. 这对玩家和整合包服主意味着什么（大白话）

- **以前**：整合包/服务器锁定在旧 Fabric Loader（比如 1.20.1 的 0.14.x/0.15.x 代、1.21.x 的更早 Loader），装这个 Mod 时游戏直接报错「需要 Fabric Loader >=0.20.1」——要么放弃这个 Mod，要么把整个整合包/服务端的 Loader 升级（升级可能牵连包内其他 Mod、要重新同步客户端、弄不好坏存档或配置）。
- **之后**：用 1.20.1 的老整合包保持原来的旧 Loader 也能加载并运行这个 Mod；1.21.x 按该版本实际能用的最低 Loader 放宽；26.x 保持现状仍需 ≥0.20.1。**老整合包不用为了这一个 Mod 动 Loader。**
- **边界先说清楚，不画饼**：Loader 下限能降到多老，不是咱们单方面说了算——
  1. 那个 Loader **本身得支持你要玩的 MC 版本**（比 MC 版本还老的 Loader 根本启动不了那个游戏）；
  2. 那个 Loader 必须**已经提供本 Mod 用到的接口**（否则可能一启动/一扫描就报「找不到方法」而崩或功能失灵）；
  3. **Fabric API 仍是必需**，且要用对应 MC 版本的 Fabric API（Fabric API 版本与 MC 版本绑定；本期不扩 Fabric API 范围）。
  所以正确做法是「**每个 MC 版本各自往下探到可行下限**」，而不是「所有 24 个版本统一改成一个超老的 Loader」。
- **诚实口径不变**：「能跑的真跑；跑不了的写未实测」。旧 Loader 若能在开发/实测环境真启动，就留日志/截图；若构建工具链或环境不支持用旧 Loader 启动，只能在兼容表写「声明 ≥X；低版本 Loader 经接口核对、未实机验证」，**不写成「已实测支持」**。
- **已经好用的东西一条不变**：26.4 的界面/自动扫描/增量翻译/人工译文保护/资源包自动生成启用/忽略管理/Windows 凭据加密，以及 24 个产物的命名与目录规则，全部保持不变；改的是包内「需要哪个 Loader」的声明和必要的接口兼容。

## 3. 现状基线（改动前的事实）

- `gradle/mc/*.properties` 共 **24 个档案**，每个都写 `loader_version=0.20.1` 与 `loader_depends=>=0.20.1`；`build.gradle` 把 `loader_depends` 作为 `fabricloader_depends` 占位符在 `fabric.mod.json` 中展开（`fabric.mod.json` 第 26 行 `"fabricloader": "${fabricloader_depends}"`）。
- 支持级别：**26.4 唯一正式支持（实机冒烟）**；其余 23 个为编译级兼容（未实机验证）。legacy 18 个为 Java 17（1.20.1–1.20.4）/ Java 21（1.20.5–1.21.11），26.x 6 个为 Java 25。
- Mod 直接使用的 Fabric Loader 接口（已核对源码）：
  - `FabricLoader.getInstance().getAllMods()`、`getConfigDir()`；
  - `ModContainer.getMetadata()`、`getOrigin()`、`getContainingMod()`、`getRootPaths()`；
  - `ModMetadata`：`getId()`、`getName()`、`getVersion()`、`getType()`、`getEnvironment()`、`getDescription()`、`getAuthors()`、`getLicense()`、`getIconPath(int)`；
  - `ModOrigin.getKind()` 与 `ModOrigin.Kind`（`NESTED`/`UNKNOWN` 等）、`Person.getName()`；
  - Loader 入口点机制（`main` / `client` / 可选 `modmenu` 入口由 Mod Menu 调用）。
  - 另用到的 `ClientCommandRegistrationCallback`、`ClientLifecycleEvents`、`ClientTickEvents` 来自 **Fabric API**（不是 Loader），其可用性随 MC/Fabric API 版本，已被 Phase 7 对齐。
- 测试基线：默认 26.4 档案 **244 项**（243 passed + 1 skipped=无真实 Key 的 DeepSeek E2E）；legacy 档案 **241 项**（240 passed + 1 skipped）。
- 产物：默认 `build/libs/ai-mod-localizer-1.0.0.jar`；其他档案 `build-<profile>/libs/ai-mod-localizer-1.0.0-mc<版本>.jar`，每档案仅一个安装 jar。
- 文档现状：`docs/version-compatibility.md:54` 写「Fabric Loader ≥ 0.20.1（所有档案一致）」；README 依赖表同样写 ≥ 0.20.1。本期如改动声明，这两处必须同步改写。
- **注意**：`fabricloader` 依赖写在每个 jar 的 `fabric.mod.json` 里，只要声明变化，**24 个 jar 都需要重新打包，字节数与 SHA-256 都会变**（版本号是否递增见 D6）。

## 4. 硬约束（红线，不可接受的事）

1. **不破坏 26.4 与现有 23 个档案**：24 个档案仍可构建；默认 26.4 `clean build test` 全绿，测试数不少于 244（243 passed + 1 skipped，0 failed）；legacy 档案测试数不少于 241；26.4 仍为唯一实机验证的正式支持版本；产物仍在 `build[-<profile>]/libs/` 规则路径、每档案仍只有一个安装 jar（无 sources/dev 包、无凭据/测试类混入）。
2. **不谎报未验证的 Loader 范围**：只有经过接口核对（及可执行的实机/冒烟验证）的下限才可对外声明；未实机启动过的旧 Loader 范围必须显式标注「未实机验证」。**不允许只改声明、不做核对就对外说「支持」**（见第 6 节选项 B）。
3. **AI 翻译功能零回归**：扫描与覆盖率口径、询问/自动/仅通知三模式、增量翻译、每批落盘、中断续译、人工译文 `zh_cn.json` 最高优先且永不改删、资源包生成/置顶启用/重载、忽略管理、`/aiml` 与 Mod Menu 入口、Windows DPAPI 凭据——在 26.4 及已通过验证的档案上行为与改动前完全一致。为兼容旧 Loader 做的反射/降级/回退值不得改变既有功能语义（如内置 Mod 识别、内置 Mod 排除规则、状态判定等）。
4. **不落明文 Key**：不得因 Loader 兼容改变凭据存储策略；API Key 不进日志、不进明文配置、不进产物与仓库；legacy 仍为内存凭据（界面提示），26.4 仍为 Windows DPAPI。
5. **范围边界**：不降低 26.x 的 Loader 下限（保持 ≥0.20.1），除非甲方/总监另行拍板；不把「更多 Fabric Loader」扩大解释为放宽 Fabric API 版本范围；不承诺低于 MC 本体可用范围的 Loader 组合。
6. **不越权、不改无关内容**：不改用户游戏目录/原始 Mod；不擅自 `git push`、开远端分支或打 tag（需授权）；只改版本档案、必要的 Loader 兼容逻辑、测试与相关文档；不重写无关功能。
7. **产物互不污染、可复现**：24 个档案仍按文档命令（`./gradlew [-Pmc=<版本>] build`）各自构建到各自目录，互不覆盖；产物声明、文档兼容表、SHA-256 清单三者一致。

## 5. 功能清单

### 5.1 必须做（本期验收范围）

| 编号 | 功能 | 甲方预期的效果 |
|---|---|---|
| M1 | **按档案的 Loader 下限调研清单**：对 24 个 MC 档案逐一核实「该 MC 版本在 Fabric Meta 上实际可用的最早稳定 Loader」与「本 Mod 用到的 Loader 接口的最早可用版本」，取两者中较高者作为该档案下限；产出可查的《Loader 兼容表》（含每个下限的依据版本号），更新 `docs/version-compatibility.md` | 你打开表就知道每个 MC 版本「装多老的 Fabric Loader 能加载这个 Mod」，以及这个数是怎么来的，不再一刀切 0.20.1。 |
| M2 | **逐档案更新 Loader 声明并重打包**：按 M1 结论修改各档案的 `loader_depends`（26.x 保持 `>=0.20.1`），重新构建 24 个产物；产物内 `fabric.mod.json` 的 `fabricloader` 值为更新后的下限、无占位符残留 | 老整合包保持旧 Loader 也能加载，不再被 `>=0.20.1` 一条挡住；装到低于下限或 MC 不匹配的实例时仍被游戏明确拦下并提示原因。 |
| M3 | **Loader API 兼容核对与必要适配**：逐项核对 Mod 调用的 Loader 接口/入口点/元数据方法在最低声明 Loader 上是否存在、行为是否一致；缺失或不同的做兼容处理（可选调用/反射/安全回退/或将该档案下限提高到满足 API 的版本），并保证方法缺失时不崩游戏、不出现整库扫描被中断 | 旧 Loader 上不会一启动或一扫描就因「找不到方法」崩溃/汉化扫描直接空结果；能装就能把 AI 翻译核心流程跑起来。 |
| M4 | **测试与零回归**：26.4 默认 `clean build test` 全绿（测试数不降）、开发客户端冒烟无回归；其余 23 个档案构建通过、各档案测试数不低于基线（legacy 241 / modern 244）；为新增兼容逻辑补单元测试（如有） | 放宽 Loader 没有把 26.4 和现有 23 个版本弄坏；原有功能不掉链子。 |
| M5 | **验证与如实标注**：环境允许时用旧 Loader 实际启动代表版本做冒烟并留证据；不能实机启动的范围，以接口静态核对记录为据，并在兼容表/已知问题里明确写「未实机验证」及适用 Loader 区间 | 你能分清哪些 Loader 区间是实跑过的、哪些是核对过但未实机；预期不落空、不被忽悠。 |
| M6 | **文档同步与交付清单**：更新 README（依赖表/FAQ：各 MC 版本 Loader 下限、老整合包如何不升级 Loader 使用、未实测提示）、`docs/version-compatibility.md`、`docs/developing.md`（`loader_depends` 字段与构建说明）、`docs/known-issues.md`、`CHANGELOG.md`；交付「主要修改内容 + 建议验证范围 + 24 个新产物 SHA-256」清单 | 文档、兼容表和实际 jar 三方对得上；你能照表选环境、复现构建并核对文件完整性。 |

### 5.2 最好做（有余力就做，不卡本期验收）

| 编号 | 功能 | 甲方预期的效果 |
|---|---|---|
| N1 | **旧 Loader 实机/开发客户端冒烟**：若工具链支持，对 1.20.1 的低候选 Loader（如 0.14.x 代）与一个 1.21.x 候选下限实际启动到标题界面/打开 `/aiml` 并留日志或截图 | 「支持老 Loader」不止于纸面核对，至少有一两个组合是亲眼见过能启动、能开界面的。 |
| N2 | **编译期/测试期防回退**：尽量以各档案最低声明的 Loader 作为编译对齐（或以检查脚本/测试对照旧 Loader jar 的 API 清单），并在构建/测试里拦住「直接使用高于声明下限的新 Loader 方法」 | 以后升级功能不会悄悄把老 Loader 兼容性弄坏。 |
| N3 | **Loader API 使用清单文档化**：给技术团队/维护者一份「每个 Loader 接口调用的最早可用版本 + 兼容处理方式」表 | 排障和后续加版本时不用重新摸索。 |
| N4 | **兼容降级路径单测**：模拟旧 Loader 缺少某方法（如 `getType()`/`getContainingMod()`）时的回退行为，有测试保证不崩、结果合理 | 降级逻辑是真被测过的，不是写着好看。 |
| N5 | **声明一致性自检**：脚本/测试校验 26.x 档案保持 `>=0.20.1`、各档案下限不低于调研结论、产物内 `fabricloader` 与档案一致 | 改档案时不会手滑写错版本号。 |
| N6 | **FAQ 与排障指引**：README/已知问题补「Loader 低于声明时会看到什么提示」「老整合包升级/不升级 Loader 的说明」 | 玩家遇到加载报错能自己判断是 Loader 太低还是装错版本。 |

### 5.3 以后做（本期明确不做）

| 编号 | 功能 | 说明 |
|---|---|---|
| L1 | Fabric API 版本范围放宽/多版本对齐 | 本期只做 Loader；Fabric API 仍要求对应 MC 版本，`fabric-api: *` 声明不变。 |
| L2 | 1.20.1 之前 MC 版本的 Loader 组合 | 不在本期 MC 范围（1.20.1–26.4）。 |
| L3 | 对极老 Loader（如 0.13.x 及更早、或需要大量反射/降级才能跑通的版本）的支持 | 若调研显示代价过大或与 MC 本身不匹配，不纳入，留待以后评估。 |
| L4 | 自动化「MC × Loader」多版本启动矩阵/CI | 本期手动构建 + 可执行的冒烟 + 文档。 |
| L5 | 其他加载器（NeoForge / Forge） | 不在本期。 |
| L6 | 运行时更友好的低 Loader 诊断（自定义提示界面等） | Fabric 本身会拦截并报依赖不满足；本期不重复造。 |
| L7 | 非 Windows 平台的凭据持久化、旧版 GUI 体验打磨等 | 与本期无关，不并入。 |

## 6. 「适配更多 Fabric Loader」的可行口径与推荐

> 玩家没有点名具体 Loader 版本，所以这里给三种口径、代价与推荐，默认按推荐口径推进；若总监/甲方另有指定，再按指定收窄或调整。

### 选项 A（推荐）：按 MC 代际分别下调 `fabricloader` 声明下限 + Loader API 兼容验证

- **做法**：每个档案独立评估并写下限——1.20.1 可下探到 0.14.x/0.15.x 代（如该 MC 首发期的稳定 Loader），1.21.x 按该 MC 实际最早可用 Loader，26.x 保持 `>=0.20.1`；同时逐项核对/适配 Mod 用到的 Loader API（必要时编译对齐老 Loader、或对缺失方法用可选调用/反射降级）；能实机跑的旧 Loader 做冒烟并如实标注未实测部分（候选值见第 8 节，最终以调研为准）。
- **对甲方**：老整合包/服主确实不用为了这个 Mod 升级 Loader；每个 MC 版本拿到的是有依据、验证过的可行下限；26.4 与现有功能零回归。
- **代价**：工作量中等——24 个档案调研定值 + 接口核对（可能新增少量兼容封装代码 + 单测）+ 24 个产物重打包与回归；**若 Loom 1.19.7/Gradle 9.8.2 不支持用旧 Loader 启动开发客户端**，旧 Loader 实机证据会受限，需接受「API 静态核对 + 兼容表标注未实机」的标注方式（见 D3）。

### 选项 B：只放宽声明、不核对、不实测、不改代码（不推荐）

- **做法**：把各档案 `loader_depends` 直接改小（如统一 `>=0.14.0`），代码不动、不核对旧 Loader API。
- **对甲方**：表面看支持了老 Loader，实际风险很高——旧 Loader 若缺少 `ModMetadata.getType()` 等较新接口，可能一启动/一扫描就报 `NoSuchMethodError`，甚至出现「能加载但汉化扫描直接失败」；且违反硬约束 2（不谎报）。**不建议采用。**
- **代价**：表面最低，但返工/翻车风险最高，且不能作为交付口径。

### 选项 C：只支持少量指定 Loader

- **做法**：只对甲方/总监点名的 Loader 版本（例如只保证 0.15.x 与 0.16.x 等）做声明与验证，其余 Loader 不支持。
- **对甲方**：范围明确、验证集中、成本可控；但玩家目前没点名任何 Loader，按此做会漏掉最常见的 1.20.1 老包（0.14.x 代）等；覆盖面窄，且本质上可视为选项 A 的子集（A 的框架下可随时收窄到指定版本）。
- **代价**：低到中，取决于点名数量；需要甲方先给清单，否则无从下手。

**推荐**：**选 A**。默认推荐口径：
1. 玩家未指定具体 Loader → 按 A 执行，每个档案下限 =「该 MC 在 Fabric Meta 上实际可用的最早稳定 Loader」与「Mod 用到的 Loader API 最早可用版本」两者取较高者；
2. 26.1–26.4 保持 `>=0.20.1`（不降，已验收基线）；
3. 能实机/开发客户端跑旧 Loader 的组合优先跑并留证据，跑不了的如实标「未实机验证」；
4. 若甲方后续点名具体 Loader（例如「就要 0.15.2 能跑」），在 A 的框架内收窄/补测即可，不动 26.4 基线。

## 7. 待甲方 / 总监确认点（每点附推荐口径）

**D1 · 采用哪种口径？**
- A（推荐）按 MC 代际分别下调声明下限 + Loader API 兼容验证；B 只改声明不核对（不推荐）；C 只支持少量指定 Loader（需甲方先给清单）。
- 请拍板：A / B / C？（若选 C 请附具体 Loader 版本清单）

**D2 · 范围边界：只做 Loader，不做 Fabric API 版本放宽？26.x 不降？**
- 推荐口径：本期只放宽 `fabricloader` 声明下限与 Loader API 兼容；Fabric API 仍按各 MC 版本对齐（`fabric-api: *` 不变）；26.1–26.4 保持 `>=0.20.1` 不尝试下探。
- 请确认：同意该边界吗？（若甲方希望同时覆盖更老 Fabric API，需要另立范围与调研）

**D3 · 旧 Loader 的验证级别：若环境无法用旧 Loader 启动客户端，能否以「接口静态核对 + 构建通过」为依据并标注「未实机」？**
- 选项：**A（推荐）**——能实跑就至少对 1.20.1 与一个 1.21.x 代表组合做冒烟；跑不了的旧 Loader 范围以「旧 Loader jar 接口核对记录 + 原档案测试/构建通过」为据，兼容表明确写「未实机验证」；**B**——要求每个对外声明的旧 Loader 下限必须有真实旧 Loader 启动证据，否则不声明（周期更长，且可能受 Loom/环境限制无法完成，导致只能维持 ≥0.20.1）。
- 请拍板：A / B？（推荐 A）

**D4 · 下限取值与「极老 Loader」的代价边界**
- 推荐口径：逐档案按「MC 可用最早稳定 Loader ∩ Loader API 最早可用版本」定值，不设全版本统一数；若某档案要支持到某老 Loader 需追加较多反射/降级代码或与该 MC 本身不匹配，则该档案下限取「能干净支持的最近版本」并在兼容表写明原因。
- 请确认：同意「不做不切实际的跨代统一超老下限」吗？是否允许为极老 Loader 增写兼容代码（成本换覆盖）？

**D5 · 构建/编译对齐的 Loader 版本（技术实现选择，请总监定）**
- 说明：目前所有档案 `loader_version=0.20.1`（构建/开发对齐），`loader_depends` 是运行时门槛。为防「代码用了只有 0.20.1 才有的 Loader 方法却声明支持 0.14.x」，可把各档案编译对齐到最低声明版本，或以静态 API 核对 + 防回退测试替代；但 Loom 1.19.7 能否用旧 Loader 跑开发运行时未核实。
- 推荐：由万鉴识先验证 Loom 可行性，能降则降（编译对齐最低声明 Loader），不能降则「保留 0.20.1 编译 + 旧 Loader API 静态核对 + 防回退检查」；两种都要在文档写明依据。

**D6 · 版本号与产物：24 个 jar 都会变，怎么发？**
- 说明：`fabricloader` 声明一变，24 个 jar 的字节与 SHA-256 必然变化。如果继续叫 `1.0.0`，会出现「同名同版本号但内容和 SHA-256 不同」，容易与 Phase 7 的验收证据/已分发文件混淆。
- 选项：**A（推荐）**——升一次版本号（如 1.0.1 或 1.1.0，具体由总监定），产物命名/目录规则不变，更新全部 SHA-256 与 CHANGELOG；**B**——保持 1.0.0，在 CHANGELOG/WORK_NOTES 注明本批为 Loader 兼容重建并记录新 SHA-256（不推荐，易混淆）。
- 请拍板：A / B；若 A，版本号取多少？

**D7 · 允许的改动范围**
- 推荐口径：允许为旧 Loader 兼容改动公共 scanner 等非版本层代码（例如把「较新 Loader 才有的元数据方法」改为可选调用/反射回退），前提是 26.4 行为与全部测试零回归；也允许新增测试与小型检查脚本。具体实现方式交总监/技术团队。
- 请确认：允许该改动范围吗？是否需要把「旧 Loader 缺方法时的回退结果」写进已知问题/文档？

**D8 · 远端仓库与推送**
- 同 Phase 7 口径：默认只在本地提交改动、等总监复核；`git push`/开分支/tag 需甲方或总监明确授权后执行（远端 `https://github.com/Ajaxssss/ai-mod-localizer`）。

## 8. 建议验证的 Fabric Loader 版本范围（草案，待万鉴识核实）

> 原则：向上兼容靠 `>=` 自然延续（未来更新的 Loader 不必逐一验证，但不设人为上限，除非发现已知破坏）；本期真要「往下探」的是每个档案的最小声明版本。下表候选值仅按 MC 发布年代估算，**最终版本号以 Fabric Meta / 旧 Loader jar 实测核实为准**。

| MC 代际 | 档案 | 候选 Loader 下限（待核实） | 说明 |
|---|---|---|---|
| 1.20.1 | `1.20.1` | 0.14.x 代（该 MC 首发期稳定 Loader） | Java 17；下界锚点，老整合包最常见 |
| 1.20.2–1.20.4 | `1.20.2` / `1.20.3` / `1.20.4` | 0.14.x 尾 – 0.15.x 初（按各 MC 实际最早） | 逐档案按 Fabric Meta 可用列表 |
| 1.20.5–1.20.6 | `1.20.5` / `1.20.6` | 0.15.x 代 | Java 21 起点 |
| 1.21–1.21.5 | `1.21` / `1.21.1` / `1.21.2` / `1.21.3` / `1.21.4` / `1.21.5` | 0.15.x / 0.16.x 代（按各 MC 实际最早） | 不早于该 MC 实际可用范围 |
| 1.21.6–1.21.11 | `1.21.6`–`1.21.11` | 按各 MC 实际最早稳定 Loader（晚于 1.21 早期代，具体待核实） | 6a 调研逐版确认 |
| 26.1–26.4 | `26.1` / `26.1.1` / `26.1.2` / `26.2` / `26.3` / `26.4` | **保持 `>=0.20.1`** | 已验收基线，不降 |

**验证优先级**
1. **必验基线**：Loader 0.20.1 × 全部 24 档案（现状；改动后 26.4 必须 `clean build test` 全绿 + 冒烟回归，其余 23 档案构建 + 测试不回退）。
2. **新增必核**：每个档案的「新声明下限」Loader——逐项 Loader API 核对（能用旧 Loader 实跑则冒烟；不能则记录静态核对结果并标注）。
3. **优先实机/冒烟代表组合**（环境允许时）：`1.20.1 + 最低候选（0.14.x）`、`1.20.1 + 0.15.x`、`1.20.4 或 1.20.6 + 候选下限`、`1.21.1 + 候选下限`、`1.21.11 + 候选下限`、`1.20.1 + 0.20.1`（确认新声明在最新 Loader 上照样能用）。
4. **不承诺**：早于各 MC 可用范围的 Loader、快照/预发布 Loader、更老 Fabric API 组合、26.x 的老 Loader（保持 ≥0.20.1）。

## 9. 验收清单（可勾选）

**基线与零回归**
- [ ] 默认 26.4 档案 `./gradlew clean build test` 全绿：测试总数 ≥ 244（≥243 passed + 1 skipped，0 failed/0 errors）
- [ ] 26.4 产物仍为 `build/libs/ai-mod-localizer-1.0.0.jar`（或 D6 拍板的新版本号同名规则），jar 内 `fabric.mod.json` 的 `minecraft ~26.4`、`java >=25`、**`fabricloader >=0.20.1`**、`fabric-api *` 正确，含 `META-INF/LICENSE`，无测试类/凭据
- [ ] 26.4 开发客户端冒烟无回归（GUI/自动化/资源包流程）
- [ ] 其余 23 个档案全部构建通过，产物各在 `build-<profile>/libs/` 且每档案仅一个安装 jar，命名规则不变；legacy 档案测试 ≥ 241（≥240 passed + 1 skipped，0 failed）

**Loader 下限与兼容**
- [ ] 24 个档案的 `loader_depends` 均按 M1 结论更新（26.x 保持 `>=0.20.1`），每个下限值有可查依据（Fabric Meta 记录 / 旧 Loader jar 接口核对）
- [ ] 24 个产物内 `fabric.mod.json` 的 `fabricloader` 值与对应档案一致、无 `${...}` 占位符残留，逐档案核对通过
- [ ] Mod 用到的每个 `net.fabricmc.loader.*` 接口都有「最早可用 Loader 版本」记录，且该版本不高于对应档案声明下限；不满足的已做兼容处理或已提高该档案下限
- [ ] 兼容处理（可选调用/反射/回退）有单测或可复现的静态证据；旧 Loader 缺方法时不会让游戏崩溃、不会让扫描整库失败返回空结果
- [ ] 至少一个有代表的旧 Loader 组合做了实际启动冒烟（若环境/工具链允许）；不能实跑的旧 Loader 范围在兼容表/已知问题中明确标注「未实机验证」
- [ ] 文档兼容表的支持级别口径与实际证据一致（不出现「未验证却写已支持/已实测」）

**文档、安全与交付**
- [ ] `docs/version-compatibility.md` 更新：按 MC 代际列出 Fabric Loader 下限、依据、是否实机验证；删除「所有档案统一 ≥0.20.1」旧表述
- [ ] README 更新：依赖表、各 MC 版本 Loader 下限、老整合包使用说明、未实测提示、构建命令
- [ ] `docs/developing.md`（`loader_depends`/`loader_version` 说明）、`docs/known-issues.md`、`CHANGELOG.md` 同步更新
- [ ] 交付清单：主要修改内容 + 建议验证范围 + 24 个新产物 SHA-256；仓库/产物/文档无 API Key；无新增遥测/外传；未改用户游戏目录/原始 Mod；未擅自 push
- [ ] 待拍板点 D1–D8 已提交总监并取得结论（或按默认推荐口径执行并记录）

## 10. 技术参考（给总监统乾坤与技术团队；甲方可跳过）

**已核对的事实**
- 24 个档案（`gradle/mc/*.properties`）全部 `loader_version=0.20.1`、`loader_depends=>=0.20.1`；`build.gradle:26-34` 读取档案字段，`build.gradle:93-98` 将 `loader_depends` 注册为 `fabricloader_depends` 并展开进 `fabric.mod.json`。只改声明是数据驱动、无需改构建逻辑；但每个 jar 需重打包，SHA-256/证据需刷新。
- Loader API 调用点（`grep net.fabricmc.loader`）：
  - `src/client/java/com/aimodlocalizer/scanner/ModScanner.java`：`FabricLoader.getInstance().getAllMods()`（L42）；`ModContainer.getMetadata()`/`getContainingMod()`/`getOrigin()`/`getRootPaths()`（L97-112）；`ModMetadata.getAuthors()/getLicense()/getIconPath(128)/getId()/getName()/getVersion()/getType()/getEnvironment()/getDescription()`（L119-153）；`ModOrigin.getKind()`、`Kind.NESTED/UNKNOWN`（L99-105）；`Person.getName()`（L123）。
  - `src/client/java/com/aimodlocalizer/client/gui/AimlGuiClient.java`：`FabricLoader.getInstance().getConfigDir()`（配置目录/翻译目录）。
  - 入口点由 Loader 调用（`main`/`client`/`modmenu`）；`modmenu` 入口属 Mod Menu API，非 Loader。
  - Fabric API 事件（`ClientCommandRegistrationCallback`、`ClientLifecycleEvents.CLIENT_STARTED`、`ClientTickEvents.END_CLIENT_TICK`）属 Fabric API，不随 Loader 版本走，按 MC 的 Fabric API 已对齐。
- **具体兼容风险点（需万鉴识用旧 Loader jar 逐项 `javap`/对照核实）**：
  1. `ModMetadata.getType()`（`ModScanner.java:151`）与 `ModContainer.getContainingMod()`（L106）属于较新 Loader 才提供的接口的可能性较大（例如 0.14.x 代可能没有 `getType()`；`getContainingMod()` 返回 `Optional<ModContainer>`）。若旧 Loader 缺方法，调用处抛 `NoSuchMethodError`。
  2. `ModScanner.toInput()` 中 `getType()` 等直接调用未包 try/catch；`scan()` 的 per-container catch 是 `catch (Exception e)`（L50），**不捕获 `NoSuchMethodError` 这类 `Error`**；异常会落到外层 `catch (Throwable t)`（L61），导致整次扫描提前返回 empty + `adapterIssues`「枚举已加载 Mod 失败」——即选项 B（只改声明）在旧 Loader 上可能出现「能进游戏但汉化列表全空」的静默失败。若走 A，建议对较新接口做可选调用/反射，并补「方法缺失」单测。
  3. `ModMetadata.getEnvironment()` / `getIconPath(int)` / `getAuthors()` / `getLicense()` 等也需核对最早版本；注意 `getIconPath(128)` 的取图标行为在旧 Loader 上可能只是返回空 Optional，属可接受降级，但需确认不抛错。
  4. `metadataType` 回退值影响 `ModFilters` 对内置 Mod（`builtin`）的识别：旧 Loader 若拿不到 type，内置 Mod（minecraft/java/fabricloader）的排除逻辑要检查是否仍生效（当前 `ModFilters` 同时按受保护 namespace/id 排除，需复核回退后不误把 builtin 当新 Mod）。
- **工具链约束**：全部档案当前用 Loom 1.19.7 + Gradle 9.8.2 + JDK 25 运行 Gradle（`gradle.properties:11,19`）。在 profile 中把 `loader_version` 降到 0.14.x/0.15.x 很可能不被 Loom 1.19.7 接受（dev runtime 需要较新 Loader）；因此「用旧 Loader 启动 dev client 实测」可能不可行，替代方案：① 单独下载旧 Loader jar 做 API 静态核对（javap/类存在性/方法签名对照）；② 用旧 Loader 手工搭启动环境（成本高、非必须）→ 需 8a 先验证可行性并回填 D3/D5。
- **SemVer 谓词语义**：`>=X.Y.Z` 向上开放，天然允许 0.20.1 及未来更新 Loader；本期只调下限，不设上限（除非发现某 Loader 明确破坏兼容）。Fabric 的自定义版本谓词支持 `>=`、`<`、`~`、`=` 等，档案已按 `>=` 使用。
- **依赖联动**：`loader_depends` 的下限不能低于「该 MC 版本在 Fabric Meta 可用」与「所用 Loader API 最早版本」两者；Fabric API 仍 `*`，各档案 Fabric API 对齐版本不变。
- **测试现状**：默认 26.4 档案 244 项（243 passed + 1 skipped），legacy 档案 241 项（240 passed + 1 skipped）——来源 `WORK_NOTES.md` Phase 7 汇总；回归验收以此为准。
- **文档待改位置**：`docs/version-compatibility.md:54`「Fabric Loader ≥ 0.20.1（所有档案一致）」及 `§1/§2` 总览表、`README.md` 依赖表与 §6 支持版本、`docs/developing.md` 构建/档案字段说明、`docs/known-issues.md`、`CHANGELOG.md`。

**建议阶段切分（供总监参考）**
① 8a 调研：万鉴识核实 Fabric Meta 各 MC 可用 Loader 列表、旧 Loader jar 的 API 清单对照、Loom 1.19.7 对旧 `loader_version` 的可行性 → 回填 D3/D4/D5 与第 8 节候选值 → ② 8b 总监/甲方拍板 D1–D7 → ③ 8c 实现：24 档案 `loader_depends` 更新 + Loader API 兼容封装/降级 + 防回退测试 + 文档 → ④ 8d 验证：26.4 全量构建/测试/冒烟 + 23 档案构建/测试 + 代表旧 Loader 冒烟（若可行）→ ⑤ 8e 重打包 24 产物 + SHA-256 清单 + 文档/交付清单 → ⑥ 8f 独立审查 + 总监复核 → 本地提交待授权推送。
