# Phase 2 证据索引（Resource Pack Generator）

> 归档自 `D:/WorkBuddyTemp/_aiml_logs/phase2/`、`phase2d/`、`phase2e/`；均为 dev 环境 `run/` 的实测产物（未触碰 `D:\MC` 甲方整合包）。

## 测试与构建（最终状态）

- `test-results/`：JUnit XML（7 个套件：pack 5+6+12+9=32，scanner 12+7+9=28）→ 合计 **60 tests / 0 failures / 0 errors / 0 skipped**（见 `test-counts.txt`）。
- `test.log`、`build.log`：`./gradlew test` / `./gradlew clean build` 输出（`BUILD SUCCESSFUL`）。
- `ai-mod-localizer-0.1.0-final.jar`：最终产物副本（90930 字节，sha256 `556320944fef45dc3cd19d069501be19138c5337636aaa6d45087543e71d63c0`）。

## 两轮 UI 实测（返工前构建，内容层面与最终一致）

- `round1-runclient.log` / `round2-runclient.log`：第 1 轮（modmenu 测试输入 → 标题「模组【测试】」）、第 2 轮（新增 `zh_cn.ai.json` 与新 namespace → 标题「模组【测试·第2轮】」、描述「【AI】…」）。
- `round1-modmenu-screen.png`、`round2-modmenu-screen-updated.png`、`round1-title-zh.png`、`round2-title-zh.png`：游戏内截图。
- `round2-pack/`：第 2 轮生成的 `AI_Mod_Localizer/` 完整拷贝（`pack.mcmeta` + 3 个 namespace 的 `zh_cn.json`）。
- `round2-options.txt`：退出后的 `options.txt`（`resourcePacks:["file/AI_Mod_Localizer"]`、`incompatibleResourcePacks:[]`、`lang:zh_cn`）。

## Phase 2d 返工后复验（看门狗/single-flight/回滚测试/probe lang）

- `phase2d-runclient.log`、`phase2d-key-lines.txt`：`pack fallback probe | lang=zh_cn … equalsEnglish=true`；重载成功 87 秒后无 timeout 行。

## 最终构建复验（Phase 2e：skipped 日志 + 看门狗竞态 + README）

- `final-normal-runclient.log`、`final-normal-key-lines.txt`：正常流程（translations 存在）→ `pack format | version=26.4 spec=Modern(min=[104,0], max=104)`、`pack publish | inputs=3 namespaces=3 success=true keys=8 human=6 generated=0 keptPrev=2 issues=0`、`pack activate | position=end selected=[file/AI_Mod_Localizer]`、`pack reload success=true`、`pack fallback probe | lang=zh_cn … equalsEnglish=true`。
- `final-nodir-runclient.log`、`final-nodir-key-lines.txt`：无 translations 流程 → `pack publish | skipped reason=translations-dir-missing note=existing-pack-remains-enabled`，无 publish/reload 行，游戏正常进标题界面并退出（`Sound engine started`、`Stopping!`）。
- 截图说明：`round1/round2` 截图为返工前构建所摄；返工后重新生成的包与 `round2-pack/` 逐文件一致（`diff -r` 无差异），最终轮以日志复验。
