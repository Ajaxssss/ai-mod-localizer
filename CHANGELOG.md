# 更新日志（CHANGELOG）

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
