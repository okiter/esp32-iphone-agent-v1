# Plan: 固定业务意图与动态参数注入体系（含「小红书搜索留痕」）

- From: android/intent/2026-12-15-fixed-parameterized-intents/intent.md, spec.md
- Status: approved
- Approved by: Randy (via interactive HTML prototype alignment)

## Files that change

- `android/intent/2026-12-15-fixed-parameterized-intents/{intent,spec,plan}.md` (new)
- `android/app/src/main/java/ai/manina/agent/preset/{PresetIntent,PresetRenderer,PresetRegistry,PresetParamStore}.kt` (new)
- `android/app/src/main/java/ai/manina/agent/run/HumanPacer.kt` (new)
- `android/app/src/main/java/ai/manina/agent/run/ListVisitTracker.kt` (new)
- `android/app/src/main/java/ai/manina/agent/run/Guards.kt` (modify)
- `android/app/src/main/java/ai/manina/agent/run/RunLoop.kt` (modify)
- `android/app/src/main/java/ai/manina/agent/service/TaskService.kt` (modify)
- `android/app/src/main/java/ai/manina/agent/App.kt` (modify)
- `android/app/src/main/java/ai/manina/agent/MainActivity.kt` (modify)
- `android/app/src/main/java/ai/manina/agent/ui/{AppViewModel,Root,HomeScreen,EntryDialogs,ReviewScreen,ReviewParts}.kt` (modify as needed)
- `android/app/src/main/java/ai/manina/agent/ui/PresetIntentScreen.kt` (new)
- `android/app/src/main/res/values/strings_presets.xml` & `values-zh/strings_presets.xml` (new)
- `android/app/src/test/java/ai/manina/agent/{PresetTest,HumanPacerTest,ListVisitTrackerTest}.kt` (new)
- `android/app/src/test/java/ai/manina/agent/GuardsTest.kt` (modify)
- `android/evals/cases/004-no-free-task-input.json` (new)

## Order of work

1. 落盘 Stage 1–3 `intent.md`、`spec.md`、`plan.md`。
2. 实现 `preset/` 纯 Kotlin 领域引擎（模型、校验渲染、注册表、参数记忆）。
3. 实现 `HumanPacer`、扩展 `RateLimit.PHRASES` 并接入 `RunLoop` / `TaskService`（保持默认参数向后兼容）。
4. 新增多语言资源与 `PresetIntentScreen`，改造 `HomeScreen` / `EntryDialogs` / `ReviewScreen` / `Root` / `MainActivity` 全局移除自由输入并实现点击启动直达运行。
5. 编写单元测试与 Eval 守护用例，运行 `android/tools/verify.sh --offline`、`test-hooks.sh`、`evals/check.sh --self-test` 与三遍自检。

## Risks & Rejected Alternatives

- **为什么 `stepsTemplate` 留空而非写死步骤列表**：小红书搜索页与笔记页存在开屏广告、直播卡片、登录弹窗等动态界面，留空可保持 `RunLoop` 的 `auto = true` 动态规划与 Replan 能力，同时以结构化固定目标模板严格约束操作行为。
- **为什么保留底层 `IntentStore` / `Entry.kt` / `RunControls.SteerRow` 类签名**：现有单元测试（`StoreTest`、`EntryTest`、`MockRunTest` 等）直接测这些纯 Kotlin 单元；从 UI 与 `MainActivity` 业务入口彻底切断自由输入即可实现全局零自由输入，同时保证 100% 向后兼容已有测试。
- **为什么去掉启动前二次参数确认弹窗**：按用户对交互原型的审阅意见，校验通过并点击启动后直接开始执行（仅保留系统规定的 MediaProjection 录屏授权），减少操作阻力。

## Proof

- `android/tools/verify.sh --offline` -> `VERIFY SUCCEEDED`
- `.claude/hooks/test-hooks.sh` -> all pass
- `android/evals/check.sh --self-test` -> all 4 cases pass

## Sync Log

- **2026-12-15 UI/入口微调**：`EntryDialogs.kt` 复用 `Alert` 的单按钮形式；`ReviewParts.kt` 将 `StepCardActions.rerun` 改为可空以隐藏单步自由重跑。
- **2026-12-15 真机修复（MIUI 后台启动限制 + 中途停止丢失步骤）**：
  - 根因：红米 MIUI 默认关闭「后台弹出界面」（`MIUIOP(10021): ignore`），导致 `BoardPhone.open()` 在后台静默返回 `false` 并回桌面死循环；且 `run.json` 仅在开始/结束写入导致中途停止丢失步骤。
  - 修复：新增 `PresetIntent.targetPackage`（小红书设为 `com.xingin.xhs`），在 `MainActivity` 录屏授权返回后仍处于前台时直接拉起目标应用并传 `startHome = false` 跳过开局回桌面；`PresetIntentScreen` 新增 MIUI 权限关闭提醒；`RunLoop` 在 `OPEN` 被拦截时记录明确引导提示；`TaskService` 在每新增步骤时同步持久化 `run.json`。
- **2026-12-15 真机评论循环与退出修复（来自轨迹 `e0ca60f4`）**：
  - 根因：小红书发送评论后停在正文顶部不自动滚到评论区，导致模型误判未发出并重复评论 3 次；笔记详情页外部 `BACK` 退出失败。
  - 修复：升级 `xhsSearchComment` 模板（弹窗收起即视为发完 1 条、优先点击左上角 `<` 返回、增加视频笔记先播放几秒再暂停后评论、逐篇去重与话术轮换），并为拟人模式增加轻缓滑动步长 `HidCommands.GENTLE_SWIPE_STEP = 220`。
- **2026-12-15 真机跨笔记失忆复点与停止记录修复（来自轨迹 `a85b0052`）**：
  - 根因：`Act.historyText` 仅保留最近 5 步且 `LlmBrain` 无状态丢弃 `think`，单篇笔记评论+返回耗时 6–8 步后卡片点击记录滑出 5 步窗口，导致回到列表后反复重开当前屏最后一条笔记 `(743, 698)`；同时 `TaskService` 停止时 `takeIf { status == "running" }` 产生 0 步空记录。
  - 修复：新增 `ListVisitTracker` 运行时进度记忆账本与防重开硬拦截守卫（动态向 `goalText()` 注入已完成评论计数、下一条轮换话术及当前屏已访问卡片坐标；列表态重复点击已访问卡片时直接拦截，连续 3 次重复自动降级为 `SWIPE_UP` 轻滑翻页，达标后自动转为 `DONE`；列表 `SWIPE_UP` 翻页后自动解锁新屏坐标）；微调 `PresetRegistry` 蓝牙发送判据；修复 `TaskService` 停止状态持久化；新增 `ListVisitTrackerTest` 回归测试。
- **2026-12-15 真机翻页残留旧卡与同篇防二评打磨（来自轨迹 `a88f383e`）**：
  - 根因：单次轻滑 `SWIPE_UP` 上移约 42% 屏高（`Δy = -420`），旧卡片仍残留半截尾巴在屏幕顶部 `y ≈ 192`，直接清空坐标锁导致被复点；蓝牙粘贴后第 1 次点发送仅消光标，浮层未收起时提前点 `<` + 点右侧悬浮红包叉号 `(937, 726)` 被误判为新卡片，导致同篇二评。
  - 修复：`ListVisitTracker` 在 `SWIPE_UP`/`SWIPE_DOWN` 时按 `±420` 平移已访卡片坐标（保留屏幕内残留旧卡锁，放行中下部新卡）；限定卡片横坐标 `x in 35..900` 排除右侧悬浮挂件叉号；支持单次点发送后重开底部评论框自愈回滚草稿，并在详情页已点发送后硬拦截再次点击底部评论框（连续重撞自动点 `<` 返回列表）；加固 `PresetRegistry` 红色「发送」按钮消失判据。
