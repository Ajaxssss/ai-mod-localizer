# 已知问题与限制（1.0.0）

> 按甲方口径：能跑的真跑；跑不了的如实写「未实测」。以下是 1.0.0 已知但未在本期解决/未验证的内容。

## 1. 版本与平台
- **26.1 / 26.1.1 / 26.1.2 / 26.2 / 26.3 未实机验证**：只有「编译级兼容」（compile + 打包通过），**未在真实客户端/整合包启动运行**；界面渲染、事件、资源包重载等行为未实测。正式使用请用 26.4。
- **1.20.1–1.21.11 为新增 legacy 编译级兼容（未实机验证）**：共 18 个版本档案（1.20.1 / 1.20.2 / 1.20.3 / 1.20.4 / 1.20.5 / 1.20.6 / 1.21 / 1.21.1 / 1.21.2 / 1.21.3 / 1.21.4 / 1.21.5 / 1.21.6 / 1.21.7 / 1.21.8 / 1.21.9 / 1.21.10 / 1.21.11）均只做过 `-Pmc=<版本> build` 编译、单测与打包验证，**未在对应 Java 17/21 客户端启动实测**；其中 1.20.3 与 1.20.4 共用 `legacy-1.20.4` 层（1.20.3 实测为 5 参列表构造）。若实机出现界面/资源包异常请反馈。
- **min/max 依赖区间不拦截下一版本的 pre-release/RC**：各 legacy 档案 `fabric.mod.json` 使用精确区间（如 `>=1.20.1 <1.20.2`），正式版之间不会串版本；但 Fabric semver 下 `1.20.2-pre1/rc1` 等预发布仍会落在区间内并被放行。快照/预发布/RC 不在支持范围，请勿用于测试快照实例。
- **Fabric Loader 旧版仅声明 + 静态核对级兼容**：各档案 `fabricloader` 下限已按对齐 Fabric API 的传递要求分别放宽（0.14.22–0.20.1；26.4 保持 ≥0.20.1），依据为 Fabric API 主 jar 的 `depends.fabricloader` 与 Loader API javap 比对（本模组用到的 API 自 0.13.0 起可用）；**尚未在 0.14.x/0.15.x/0.16.x/0.17.x/0.18.x/0.19.x 的真实客户端实机启动验证**，仅 26.4 + Loader 0.20.1 有冒烟证据。旧 Loader 需搭配同样支持该 Loader 的 Fabric API 构建（整合包内 Fabric API 自身会校验 Loader 下限）；若整合包里的 Fabric API 比档案对齐版本更老，兼容组合未在本项目承诺范围内。
- **legacy 版本的 API Key 仅保存在本次运行内存**：1.20.1–1.21.11 使用 Java 17/21，无法使用 JDK 25 FFM 实现的 Windows DPAPI 持久化（编译期由降级 stub 替代），`FileCredentialStore` 自动回退为内存存储——重启游戏需重新输入 API Key（GUI 设置页会显示灰字提示）。隐私口径不变：不落明文、不进日志。仅 26.4 的 Windows DPAPI 持久化行为保持不变。
- **legacy 1.20.1 的 `pack.mcmeta` 只写 `pack_format`**：格式 15 不认识 1.20.2 才引入的 `supported_formats`，生成器已跳过该字段；1.20.2+ 仍写 `pack_format + supported_formats`。
- **macOS / Linux**：可运行，但 API Key 仅本次运行内存，重启游戏需重新输入（Windows 才走 DPAPI 持久化）；mac/Linux 未做正式验收。
- **1.20.1 之前版本不支持**：无档案/产物；快照/预发布/RC 不提供档案。
- **仅支持目标语言 `zh_cn`（简体中文）**：`zh_tw`、`ja` 等多语言未实现。
- **无 Mod Menu 的整合包启动未实机实测**：设计上 Mod Menu 为可选依赖——`AimlModMenuEntry implements ModMenuApi` 是独立类、只有 `fabric.mod.json` 的 `modmenu` entrypoint 指向它，`client` entrypoint（`AimlGuiClient`）不再 implements `ModMenuApi`，因此未安装 Mod Menu 时该类不会被加载、不会出现 `NoClassDefFoundError`；但**尚未在无 Mod Menu 的干净实例实测**。建议验证方式：临时把整合包 `mods/` 下的 `modmenu-*.jar` 移走，启动 MC 26.4 整合包，确认正常进入标题界面、无崩溃、`logs/latest.log` 无 `NoClassDefFoundError`/`ClassNotFoundException`，且 `/aiml` 仍可打开 GUI（对应验收表可选项 (0)）。
- **AUTO「自动翻译」模式实际执行态未实机实测**：三模式分流逻辑（ASK/AUTO_TRANSLATE/NOTIFY_ONLY、缺 Key/队列忙降级通知、决策去重）仅有单元测试/编排器逻辑级与开发客户端 ASK 冒烟验证；**AUTO 模式在真实游戏内、真实 API Key 下自动提交翻译队列并跑完**的实际执行态未实机实测。建议验证方式：配好有效 Key、AI 设置切到「自动翻译」并保存，准备一个待译/有更新的 Mod，重扫/重启确认无需点「开始汉化」即入队并完成（验收表第 7 条已注明含「切到自动翻译模式实际跑一次」）。

## 2. 功能行为相关（Phase 5 遗留，已修复一部分）
- **大 batch + 慢模型容易超时（已加固，仍建议调小 Batch Size）**：请求超时原本只覆盖到「收到响应头」，若服务端先回 200 头但响应体（模型生成内容）很慢，会一直等下去并表现为任务「卡住」。1.0.0 修复后：①整体超时覆盖到响应体读取完成（到点返回超时并中止底层连接）；②超时的多条目批次会**对半拆小重试**（不会把同一份大 batch 原样重发、不重复计费）；③任务页显示「正在等待模型响应：已等待 Ns（单次超时 Xs）」，日志输出每次请求的 `translate request/done/timeout/split` 行。仍建议：慢模型 / 大 Mod 把 **Batch Size 调到 10~20** 或 **加大 Timeout(s)**，并可把并发请求数保持在 1~3。
- ~~首启播种后当次列表仍显示「新 Mod」~~：**1.0.0 已修**（`ScanAnalysis.withModsDone` 刷新缓存 diff，当次即显示「无更新」）。
- **「重新检查」复用全量后台重扫 + 自动化评估**：不是只重扫该 Mod 的局部扫描；被忽略 Mod 仍被编排器跳过（P4 不解除忽略），「重新检查」只刷新数据，若要恢复处理需点「取消忽略」。
- **`zh_cn.ai.meta.json` sidecar 退化**：该文件记录「每键机译对应的英文 sourceHash」，用于不重复请求已成功对应当前英文的 modified 键。若被手工删除或损坏，只会保守对 modified 键重译一次（不会丢译文/不改人工译文）；Phase 2 加载器不读取它。
- **首启播种/静默清理后的缓存范围**：仅当次运行内的 UI 缓存刷新；若外部直接改 `mod_state.json` 需重扫/重启才感知。
- **`/aiml` 进世界后的真实聊天执行未自动冒烟**：自动化测试环境停留在标题界面，客户端命令在进入世界建立命令树后才由 Fabric 回调注册；标题界面通过同一 `registerCommands` 逻辑验证了命令注册/执行（`/aiml` 在游戏内正立可用，但无自动进存档冒烟用例）。
- **自动翻译 / 队列并发取舍**：翻译队列运行中到达的扫描结果延后到队列结束后的 tick 再评估；暂停只在当前批次结束后生效；翻译期间改 AI 设置只对下一轮任务生效（在途任务继续用旧 manager）。
- **占位 Provider 类**：`ai/OpenAIProvider`、`AnthropicProvider`、`GeminiProvider` 为早期占位（未实现/未接线）；GUI 只提供「OpenAI 兼容」一个可选项，不会调用它们。
- **`ResourcePackPublisher` 重载看门狗超时分支**：资源重载 30s 未完成会记 error 并释放锁（真实游戏通常不会触发），该超时分支仅有代码路径，无真实环境复现用例。
- **未做单 Mod 局部扫描优化 / 后台定期巡检**：只在启动扫描与手动「重新扫描」时检查 Mod 文件变化（L5 明确不做）。
- **未实现「联网查询 Mod 新版本（Modrinth/CurseForge）」**：列表「更新」指语言内容/版本相对本机状态档案的变化，不是上游新版本提示。
- **游戏内编辑单条译文/自动识别手改 `zh_cn.ai.json`**：未实现（L1/L2 明确不做）；请把人工译文写在 `zh_cn.json`。

## 3. 1.0.0 验收待甲方实测项
- 甲方真实整合包 8 条实测清单尚未全部执行：见 [release-acceptance-1.0.0.md](release-acceptance-1.0.0.md)。自动验证已覆盖单元/集成（243 测试）与开发客户端冒烟（26.4），但真实整合包内的中文显示效果、真实 API Key 花费与不同整合包 Fabric API 版本兼容仍需实测确认。
- 真实 DeepSeek 端到端测试（`DeepSeekE2ETest`）默认无 key 跳过；需要设置环境变量 `AIML_DEEPSEEK_API_KEY` 才会运行（不在仓库/日志中保存 key）。
