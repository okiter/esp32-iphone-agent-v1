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
- **2026-12-16 「小红书搜索留痕 v2」参数扩展与 UI 折叠分组升级（通过 `xhs-search-comment-v2-prototype.html` 对齐）**：
  - 新增 `ParamSpec` 分组 `group`、条件显隐 `visibleWhenKey`/`visibleWhenValue` 与 UI 样式 `uiStyle`（`chips` / `segmented`）；
  - `PresetRenderer` 兼容 `;`/`；`/换行分隔，支持隐藏条件跳过校验及结构化派生占位符生成；
  - `xhs_search_comment` 扩展笔记/账号/话题精准过滤（列表初筛+详情复核）、小红书原生 5 维搜索筛选（默认收起+实时摘要）、固定/AI 实时评论模式切换及相册第 N 张自定义表情图文合并发送；
  - `ListVisitTracker` 兼容 AI 评论提示词解析并收紧详情页防二评横坐标范围（`x <= 520`）避免误伤相册选图按钮；`PresetIntentScreen` 实现分组折叠卡片、4 列 Chip 单选与分段切换联动。
- **2026-12-16 真机筛选面板误判与重复打开修复（来自轨迹 `a200a1e2`）**：
  - 根因：小红书筛选面板底部「^ 收起」位于 `(749, 702)`，与第一行右列笔记卡片坐标重叠，导致收起面板被 `ListVisitTracker` 误当成打开卡片并锁死 `(749, 702)`；同时无状态模型在列表中忘了已完成筛选而在 `#17`、`#30` 反复重开「全部 ≡」，并在展开的筛选遮罩层下连续 19 步 `SWIPE_UP` 失效。
  - 修复：`ListVisitTracker` 新增 `Screen.FILTERING` 态及 `filtersApplied` 永久筛选完成锁（识别「全部 ≡」进入、点击「^ 收起」退出并不锁死该坐标，遮罩内禁止 `SWIPE_UP` 且自动兜底点击「^ 收起」，筛选完成后硬拦截再次点开「全部 ≡」）；强化 `PresetRegistry` 筛选单次完成指令并新增回归单测。
- **2026-12-16 相册自定义表情精确勾选指引（来自轨迹 `6178c977`）**：
  - 根因：真机 `6178c977` 已验证筛选状态机与相册文字+图片合并发送跑通，但在第 1、3 篇打开相册后偶发点中第 1 张缩略图正中央进入全屏大图预览，模型因 `BACK` 退不出而误重开小红书。
  - 修复：在 `PresetRenderer` 明确强调「必须点击第 N 张缩略图右上角空心圆圈 ○ 直接勾选（不要点图片中央），若误入预览则点右上角选择或左上角 `<`，严禁重开 App」，并更新 `PresetTest` 断言。
- **2026-12-16 搜索筛选解析兜底、严禁同篇二次 TYPE 与相册图片强绑定（来自轨迹 `af234b7d`）**：
  - 根因：(1) 多筛选提示下模型偶发返回非标准 JSON/包裹结构导致连续两次解析失败触发 `HANDBACK`；(2) `RunLoop.candidate` 未覆盖 `"type"` 且 `ListVisitTracker` 未记录二次输入守卫，导致同一输入框连续 `TYPE` 两句（`#28/#30`、`#37/#38`）；(3) 选择「自定义表情」时虽已输入文字，但未将相册选图纳入硬守卫，第 1 篇偶发直接点击纯文字「发送」。
  - 修复：(1) 加固 `LlmBrain.parseStep` 兼容多顶层 JSON、`steps`/`actions` 包裹与 4 元 `bbox` 坐标，并用精准正则 `FILTER_TASK_REGEX` 区分默认筛选与非默认筛选；`RunLoop` 在搜索刚确认且仅因无法读取/不确定触发 `HANDBACK` 时自动点击左上角「全部 ≡」`(103, 128)`（不覆盖风控/验证码交接）；(2) 新增 `DUP_TYPE_PREFIX` 与 `trackerCandidate` 在 `ListVisitTracker` + `RunLoop` 硬拦截并自动纠偏同篇二次 `TYPE`；(3) 新增 `AlbumState`（`NONE -> PICKING_IMAGE -> ATTACHED`）与 `ALBUM_REQUIRED_PREFIX` 在已开评框且未选图时强制拦截纯文字「发送」并退回相册按钮（同时放行视频右侧评论图标与相册右列圆圈、`BACK` 仅退出选图态），新增对应单元测试回归覆盖。
- **2026-12-16 固定顺序宏流与 MIUI 输入法「单字 >」焦点穿透（来自轨迹 `79658803`）**：
  - 根因：(1) 红米 MIUI 搜狗输入法在 `TYPE` 或相册返回后弹出左缘「单字 >」焦点浮层，第 1 次点击外部按钮仅消除焦点、`Shot.changed`（约 `0.1%` 灰阶差 `>40`）却误判为真实页面跳转，导致确认搜索后误点联想词、第 1 次点「全部 ≡」与「相册图标」/「发送」丢步；(2) 由大模型逐次决策筛选与评论流水线，受 `historyText` 5 步窗口截断与中途 `replan` 影响导致筛选仅点第 1 项即收起、评论中途点回「说点什么…」或带表情面板发送。
  - 修复：(1) `Shot.majorChange`（非状态栏区域灰阶差 `>40` 占比 `>= 2%`）精准区分焦点收起（`~0.1%`）与真实界面跳转（`5.7%–83%`）；(2) `ListVisitTracker.takeScripted()` + `RunLoop` 对「确认搜索/打开筛选双点消焦点 → 5 维筛选项按固定坐标顺序点选与收起 → 打开评论框后（固定话术直接输入 / AI 模式等待输入）→ 点相册图标 → 勾选第 N 张 → 点完成 → 点红色发送 → 点左上角 `<` 返回列表 → 达标自动 `DONE`」全段执行确定性宏脚本（含连续 3 次未推进状态自动熔断交回模型，且在筛选完成前硬拦截跳过筛选或翻页、`FILTER_OPEN_PREFIX`/`NEED_TYPE_PREFIX` 守卫）。
- **2026-12-16 全面移除硬编码坐标并接入任务级本机坐标自学习引擎**：
  - 根因：跨机型/不同分辨率/不同输入法高度下，`ListVisitTracker` 与 `RunLoop` 内的固定红米坐标（筛选面板、相册、完成、发送、返回 `<`）会导致点击偏移。
  - 修复：(1) 新增 `LearnedCoordStore`（按 `deviceKey + width x height + intentKey + slot` 隔离持久化）；仅在连续累计 **3 次整轮任务成功（`status == "done"`）** 且观测坐标聚类误差 `<= 4%`（`±40‰`）后才启用确定性脚本快车道；(2) 移除 `ListVisitTracker`、`RunLoop` 与所有 prompt/guard/insist 文案中的硬编码设备坐标，冷启动全流程（筛选 + 评论 + 相册 + 发送 + `<` 返回）由视觉模型根据截图动态定位，兜底分支通过 `OcrRunner` 实时找字或等待重截并在连续两次无解时交还人工；(3) 一旦已学成脚本坐标连续失效 2 次（MIUI 输入法首击消焦点除外），立即自动降级并持久化，退回视觉模型动态定位重新学习。
- **2026-12-16 蓝牙键盘紧凑评论区识别、温柔滑距校准与防切 Tab/碎片 Replan（来自轨迹 `e540345a`）**：
  - 根因：(1) 蓝牙键盘/无软键盘场景下评论浮层相册图标（`y≈389`）与发送按钮（`y≈319`）超出 `ALBUM_ICON_MIN_Y = 420` / `SEND_BTN_MIN_Y = 400` 边界；(2) `GENTLE_SWIPE_STEP` 实际滑移约 `260‰`，原 `SWIPE_SHIFT_Y = 420` 过早解锁顶边残卡（「成都探馆」重复评论）；(3) 筛选收起后误点顶栏「问点点」(`876, 120`) 触发 `OPEN 小红书` 冲掉筛选；(4) 中途 `replan` 把主计划覆盖为 `1. tap 完成(1)...`。
  - 修复：(1) 评论流下 `ALBUM_ICON_MIN_Y = 320`、`SEND_BTN_MIN_Y = 250`；(2) 参数化 `swipeShiftY` 并在预设模式使用 `GENTLE_SWIPE_SHIFT_Y = 260`；(3) 拦截顶栏分类 Tab (`LIST_TOP_TAB_PREFIX`) 及流内重开 (`NO_REOPEN_PREFIX`)；(4) 预设流禁用碎片化中途 `replan`。
- **2026-12-16 初始态解锁、短语防误拦截、静默重截防误接管与相册单图完成闭环（来自轨迹 `7a0cf1dd`）**：
  - 根因：(1) 未从空白搜索框启动（如留在详情页点 `<` 回结果页）时状态死锁在 `SEARCHING`；(2) 模型复述含「发送」「收起」的多步长计划误触发 `isBlockedTapInAlbumPicker` 把第 1 张图勾选拦成 `wait`，连等 2 次后触发 `handBack` 切回 Manina；(3) 无过滤任务下进入正常详情页未评即点 `<` 逃跑；(4) 相册勾选 1 张后缺多选拦截与红色「完成(1)」强制引导。
  - 修复：(1) `onSearching` 支持 `<` 退回/点 `全部 ≡`/`SWIPE_UP`/评论话术 `TYPE` 自动解锁；(2) 新增 `shortStepHint` 清洗长计划句，`isBlockedTapInAlbumPicker` 不再误杀缩略图区；(3) `RunLoop` 对非风控的偶发 `unsure`/解析失败静默等 1 帧重试（阈值 `consecutiveUnsureRetries < 2`），放宽 `unresolvedBlockWaits >= 3`，消除运行中误弹接管；(4) 严格只支持选择 1 张图片，已选 1 张后 `guard()` 用 `ALBUM_DONE_REQUIRED_PREFIX` 拦阻多选并结合 OCR 实时定位右下角红色「完成(1)」（未生效自动回退重选）；(5) 新增 `hasContentFilter` 检测并在无过滤时纠正未评直接退出；(6) 更新 [PresetRenderer.kt] 明确单图选择指令并补充回归单测。
