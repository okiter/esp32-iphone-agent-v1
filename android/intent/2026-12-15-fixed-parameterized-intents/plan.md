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
- **2026-12-21 OPPO（ColorOS PAAM00 1080×2280）全链路适配、零硬编码与自学习闭环验证（轨迹 `49982117`→`2670f030`→`62d483dc`）**：
  - 根因与修复：
    - 完成态崩溃：`Recorder.close()` 关闭通道引发未捕获 `ClosedReceiveChannelException`，进程在 `onRunFinished` 前退出导致自学习不落盘 → `Record.kt` 改用 `receiveCatching` 与幂等 `close()`，`RunLoop` 对收尾步骤逐项 `runCatching` 隔离并补单测。
    - 鼠标指针模式：ColorOS 抗锯齿箭头与手形光标漏检、箭头停靠遮挡文字、红色「完成(1)」按钮亮度 ≈111 低于旧 `EDGE_DARK=115` 被误判为暗底 → `CursorFinder` 放宽阈值（175/100）、新增手形光标检测；`Pointer.kt` 增加点击后指针归位、内缩 approach waypoint、多帧 `awaitTip`、近目标隐藏兜底、方向一致性/合理性过滤与失败重试。
    - OCR 误读与兜底：ML Kit 将「搜索」读成「搜投素」等 → `Ocr.approxFind` + `TapText` 1–2 编辑距离（首尾字符锚定）+ `OcrRunner.shows` 近似匹配；`tap "X"` 未命中且模型 `WAIT` 时再问模型 TAP 坐标；筛选 chip 点击后按语义登记观测（`Shot.changed` 对选中色差不敏感）。
    - 筛选流程：`RunLoop.dynamicFilterStep` 在筛选面板展开后直接用可信坐标/OCR 推进下一项与「收起」，不再依赖模型；`ListVisitTracker.staleOcrTapReason` 拦截重复点已选项与筛选完成后回流重开「全部」。
    - 评论粘贴：ColorOS + 搜狗输入法偶发一次 `Ctrl+V` 粘贴两份（首评高发）→ 粘贴后仅统计评论输入框上方区域（`PASTE_BOX_BAND=0.62`，排除搜狗剪贴板候选条）的文本出现次数，≥2 时通过蓝牙 Backspace 精确删除多余一份；`Board`/`Phone`/`SimBoard` 新增 `backspace`/`erase`。
    - 不可展示笔记：`当前内容无法展示`/`跳转Ta的主页`/作者主页识别为不可评论 → 中止 `wait` 并让模型点左上角 `<` 跳过；`wait "说点什么"` 超时同样退出避免挂起等待人工；列表态残留的 `wait/tap "说点什么"` 被识别为过期步骤。
    - ColorOS 返回键：Esc 不映射 Android Back，且 toast/通知/实况帧变化会被误判为已离开详情 → OCR 仍见笔记详情时将 `back` 上报为“screen did NOT change”，由模型点 `<`；新增 `STILL_IN_DETAIL`/`LIST_TYPE` 守卫拦截列表态误 TYPE 与详情页误点图片全屏预览；`looksLikeNoteDetail` + `enterDetailFromTap` 弥补右列贴边卡片（x≈948）点击的详情识别，并收紧 `looksLikeNoteDetail` 标记避免列表页误判。
  - 验证：OPPO PAAM00 多轮真机运行，完成多次 `status=done`（5/5 条笔记评论）；经 3 轮成功整轮后第 4 轮加速运行 60 步 / 458 s 走完全部意图并自动 `DONE`；`learned_coords.xml` 11 个 UI 槽位达到 `trusted_runs >= 3`（`comment.album_pos_1` 曾因一次错误状态被自动降级，第 4 轮按自学习机制重新累计至 `trusted_runs=1`，该步暂由视觉模型定位，后续 2 轮成功后将自动恢复可信）；`android/tools/verify.sh --offline` 通过（270 项单测全绿）。
- **2026-12-21 红米（MIUI/HyperOS M2102J2SC 1080×2340）回归与筛选 OCR 歧义修复（轨迹 `ede497de` → `59605c8b`）**：
  - 根因：红米 ML Kit 在筛选面板把「已看过」误读为「未看过」，导致计划行 `tap "未看过"` 的 OCR 在 `(207,635)`（实际「已看过」）与 `(332,635)`（真正「未看过」）两处命中并返回 `Several`；动态筛选放弃后本地模型连续回 `WAIT`，5 次无进展触发无人值守 `handBack`（「需要你帮一下」）。另有 ML Kit 将同一控件输出为重叠双框的隐患。
  - 修复：`TapText.distinct` 合并同一控件重叠/近似重复的 OCR 框（真·重复按钮仍返回 `Several`）；`ListVisitTracker.pickFilterChipSpot` 在 OCR 同一行多处命中筛选 chip 时按该维度固定选项顺序（与 `PresetRegistry` 的 5 维 choices 一致，如搜索范围=不限/已看过/未看过/已关注）定位正确列；`RunLoop.resolveFilterChipTap` 统一供 `dynamicFilterStep`、`FILTER_CHIPS` 守卫与 `staleFilterTap` 使用；`TapText.miss` 记录多处命中的坐标便于后续诊断；新增 `mergesDuplicateOcrBoxesForOneControl`、`picksFilterChipByRowOptionOrderWhenOcrReadsNeighbourAsSameWords` 单测。
  - 说明：红米 `preset_params.xml` 回归前发现 `xhs_note_type` 被改为「不限」，已通过意图页 UI 重新选中「图文」并确认目标文本包含 5 维筛选后再启动；MIUI/HyperOS 需开启「USB调试（安全设置）」并重启一次后才允许 `adb shell input` 注入。
  - 验证：红米 M2102J2SC 真机 `59605c8b` `status=done`，59 步 / 225.8 s：搜索「北京攀岩」→ 5 维筛选（最多点赞/图文/一周内/未看过/同城）→ 收起 → 5 条笔记各发送 1 条轮换话术 + 自定义相册第 1 张图片（逐帧确认单份文本与 `完成(1)`）→ 5 次「发送」全部成功；`learned_coords.xml` 新增 5 个 `filter.chip.*` 槽位（`trusted_runs=1`），原 7 个槽位升至 `trusted_runs=2`；`android/tools/verify.sh --offline` 通过（272 项单测全绿）。
- **2026-12-22 列表柔和滑动：评论完当前屏后轻滑一屏、不再甩过多页**：
  - 根因：预置任务在列表评论完当前屏笔记后执行的 `SWIPE_UP`，绝对指针以 `GENTLE_SWIPE_STEP=220`（约 500 ms、约 2000 px/s）滑完立即 `release`；相对鼠标模式以固件默认 pace 10（8 ms/10 单位）一次移动到位后立即 `release`。抬手速度过高被列表识别为 fling，惯性一次滑过多页。
  - 修复：`HidCommands` 将 `GENTLE_SWIPE_STEP` 降为 120（约 0.9 s 慢滑），新增 `GENTLE_SWIPE_HOLD_MS=200`（到达终点后保持按住 200 ms 再 `release`，使抬手速度归零）与 `gentleMovePace(dx, dy)`（按滑动距离计算 1..40 的鼠标 pace，使相对鼠标滑动约 900 ms 完成）；`AbsPointer.swipe` 分步发送并在 `release` 前停留；`MousePointer.swipe` 在 `gentleSwipe` 下使用计算 pace 的 `move` 并在 `release` 前停留；`TaskService` 在预置任务（有 pace）时把 `gentleSwipe` 传给两种指针；`BoardTest` 更新并覆盖 `gentleMovePace`。
  - 验证：红米 M2102J2SC 真机 `b46e305b` `status=done`（59 步 / 226.9 s，5 条评论 + 5 张相册首图）：两次 `SWIPE_UP` 均 `press → abs … 120`（约 940 ms）→ 停留约 240 ms（含 BLE 往返）→ `release`，抽帧对比每次只滚动约 30–36% 屏高（一屏内），无惯性甩页；`learned_coords.xml` 原有 7 个槽位升至 `trusted_runs=3`，5 个 `filter.chip.*` 升至 2。`android/tools/verify.sh --offline` 通过（272 项单测全绿）。OPPO 鼠标模式路径已按同逻辑修改并通过单测，待 OPPO 重新连上后真机复测。
- **2026-12-22 红米加速脚本化后的计划失同步修复与完整轮验证（轨迹 `38cc4726`）**：
  - 根因：全部 UI 槽位达到可信后，脚本流可连续执行一整篇笔记（输入话术/相册图标/勾选/完成/发送/返回）而中间没有模型动作；本地模型回到列表后仍复读已完成的计划行 `输入"太实用了…"`（TYPE）或直接回 `DONE 已完成`，触发无进展交还人工；曾尝试裁剪模型可见计划行，模型按历史动作数跳行且推理耗时暴涨，已回退。
  - 修复：`RunLoop` 的列表态 TYPE 拦截路径增加：① 目标未达到时的提前 `DONE` 不结束；② 干净 history + 一行计划的“选择下一张未访问卡片”恢复询问；③ 模型仍指向已访问卡片时的确定性兜底——优先同排镜像列 `x' = 1000 - x`（XHS 搜索结果两列网格），否则取 OCR 读到的卡片标题文本位置，均经 `ListVisitTracker.guard` 校验；④ 恢复成功后将本次重试产生的临时 history 回滚到步骤前，避免污染下一步 5 行窗口；新增 `runLoopRecoversFromStaleListTypeWithMinimalPlanAfterScriptedNote`、`runLoopFallsBackToOtherColumnWhenModelKeepsPickingVisitedCard` 单测。
  - 验证：红米 M2102J2SC 真机 `38cc4726` `status=done`，59 步 / 285 s，答案「已完成 5/5 条笔记评论。」（5 条轮换话术 + 自定义相册第 1 张图，5 次「发送」）；`learned_coords.xml` 中 `filter.chip.*` 升至 `trusted_runs=4`，其余 UI 槽位为 5；`comment.send_attached` 因调试期间的失败脚本点击被自动降级为 0，本次成功轮重新累计至 1（再 2 轮成功可恢复 `>=3`）。`android/tools/verify.sh --offline` 通过（274 项单测全绿）。说明：本轮发送/返回由模型 + OCR 完成（`send_attached` 尚未恢复可信），全脚本发送路径及恢复兜底目前由单测覆盖，待 `send_attached` 恢复可信后再做一次真机观察。
- **2026-12-22 未开评论框的误 TYPE 防护与商品推广笔记跳过（轨迹 `7404c94f`、`bb747f0f`；修复后验证 `bc19944d`、`1a791eef`、`7474d005`、`09db9f71`）**：
  - 根因 1：脚本流完成一篇笔记返回列表后，本地模型复读计划 `TYPE`，恢复逻辑选中新卡片并打开详情页；此时评论输入框尚未打开，模型再次复读 `TYPE`，旧逻辑无条件 `recordCommentText` 将状态标记为「已输入/评论框已开」，脚本随后在错误页面盲点相册/完成/发送（实际点到大图与评论图标），连续点击禁用的发送按钮无变化后进入交还等待；调试期间停止还曾把 `comment.send_attached` 降级到 `trusted_runs=0`。
  - 根因 2：部分商品推广笔记详情页底部为「购买同款」商品条而非「说点什么…」评论框，OCR 找不到评论框、模型复读 `TYPE` 时无法推进。
  - 修复：`ListVisitTracker.guard` 在详情页 `TYPE` 且 `!openedCommentSheet && !commentedInCurrentDetail` 时返回 `NEED_OPEN_COMMENT_PREFIX` 拦截（并经 `insist` 再次强调先点底部评论框）；`RunLoop` 新增 `resolveCommentBarTap`，模型被拒仍坚持 `TYPE` 时用 OCR `TapText.find("说点什么"/"留下你的想法")` 定位并点开评论框；`RunLoop.promoNoteBar` 在底部 `y >= 0.75h` 读到「购买同款/进店逛逛/立即购买/去购买/同款/商品」时判定为商品推广笔记，调用 `noteDetailBackGuardTriggered()` 并用可信/OCR `<` 返回列表跳过（卡片保持已访问锁定）；新增 `blocksTypeOnNoteDetailUntilCommentSheetIsOpen`、`runLoopOpensCommentBarViaOcrWhenModelEchoesTypeOnFreshDetail`、`runLoopSkipsProductPromotionNoteWhoseDetailPageHasNoCommentBar` 单测。
  - 验证：红米 M2102J2SC 真机 `bc19944d`、`1a791eef`、`7474d005` 连续 3 轮 `status=done`（60–61 步 / 290–292 s，5/5 条笔记评论），`comment.send_attached` 由 0 恢复至 `trusted_runs=3`；`09db9f71` 第 4 轮 `status=done`（54 步 / 219.8 s）：5 次 `TAP 红色发送按钮` 与 5 次 `TAP 左上角 < 返回列表` 全部由脚本执行（`llm_ms=0`），期间 4 次因模型在列表/详情页复读 `TYPE` 触发「恢复点卡片 → guard 拦截 → OCR 点底部评论框 `(194,948)`」兜底成功；`learned_coords.xml` 全部槽位可信（`comment.send_attached` `trusted_runs=4`，其他槽位 10–11，`consecutive_fails=0`）。`android/tools/verify.sh --offline` 通过（277 项单测全绿）。商品推广笔记跳过路径当前由单测覆盖（第 4 轮未遇到该类笔记）。
- **2026-12-22 OPPO（ColorOS PAAM00）复测：列表/详情页失同步恢复、AI 总结卡片过滤与相册守卫加固**：
  - 根因与修复：
    - 列表态计划复读：脚本流完成笔记返回列表后，模型有时把计划复读为评论流程 `tap`（如 `tap "发送"` + 编造坐标，OPPO 上落到顶部 AI 总结卡片）或低置信度等待（`未在当前屏幕找到目标…（op_prob=0.47 < 0.75）`，单次推理 13–77 s）。`ListVisitTracker` 新增 `LIST_STALE_COMMENT_PREFIX` 拦截列表态评论流程 tap；`RunLoop` 抽出 `recoverListChoice` 供 `blockedListType` 与 stale tap 共用（干净 history + 单行计划选下一张未访问卡片，镜像列/OCR 兜底）；非风控/登录的 `handback` 在列表且已有完成评论时走同一恢复；详情页则用 OCR 点底部「说点什么」。
    - 详情页未开评论框时模型复读旧步骤：`guard` 在 `!openedCommentSheet && !commentedInCurrentDetail` 时同时拦截 `TYPE` 与评论流程 `tap`（发送/相册/缩略图/完成(1)/评论框/评论输入，保留底部评论栏与视频右侧评论图标），复用 OCR 定位底部评论框自动打开。
    - AI 总结页/卡片误判：搜索结果列表顶部同样有「问一问」标签与内联「ai总结…真实经验生成」卡片。`looksLikeAiSummaryPage` 增加列表特征（「全部」+「搜索/用户/商品/图片」）排除，只对真正「问一问」页返回；`aiSummaryCardLine`/`aiSummaryCardBottom` 用 OCR 行计算内联 AI 卡片下沿，过滤 `cardFromOcr`、`recoverListChoice` 候选与镜像坐标，避免再点进 AI 卡片。
    - 相册选图页：未勾选图片时点「完成(1)」无效但原逻辑未拦截，模型反复空点 → `isBlockedTapInAlbumPicker` 将未选图时的「完成(1)」判为拦截并提示先点第 1 张缩略图右上角圆圈。
  - 单测：新增列表 stale 评论 tap、列表 stale 评论 tap 恢复、低置信度列表/新详情页恢复、详情页未开框评论 tap 拦截、AI 总结页判定（列表页不误判）、AI 卡片候选过滤与相册完成前置拦截等用例；`android/tools/verify.sh --offline` 通过（286 项单测全绿）。
  - 真机状态：OPPO 复测多次进入流程，已验证「恢复选卡 → OCR 点评论框 → 脚本输入/相册/发送/返回」及详情页低置信度恢复，最远完成 2 条笔记评论；期间本地模型服务（`192.168.31.26:8000`）曾掉线（`offline (0 network)`，用户重启后恢复），随后推理耗时升至 13–77 s/次且多次给出异常坐标/低置信度结果，最终在相册页进入无效点击循环，尚未跑通整轮 `status=done`，OPPO `learned_coords.xml` 保持 `comment.album_pos_1 trusted_runs=1`、其余槽位 4（未完成轮不落盘）；待本地模型服务稳定后继续复测与恢复 trust。红米结果不受影响（全部槽位可信，`send_attached=4`）。
- **2026-12-23 OPPO 复测收尾：选卡 OCR 页面装饰过滤、无效点击锁定与整轮 `done` 验证（轨迹 `ca7ba3a1`、`b439c88c`、`80951cd8`、`be3cabeb`、`cca1ebde`）**：
  - 补充修复：
    - 列表选卡误命中页面装饰：ML Kit 把排序/筛选 chip 合并成一行（「综合 最新 二手闲置 穷人版 一整套」）以及列表滚动后出现的「大家都在搜」搜索建议块，被 OCR 兜底当作笔记标题，点中后无变化或误入 DETAIL。新增 `isListChipRow`、`listChromeOf`（AI 总结卡片下沿 + chip 行 + `大家都在搜/猜你想搜` 顶部）与 `inListChrome`（左列建议块由「大家都在搜」向下 0.36 屏高）；`cardFromOcr`、`recoverListChoice` 的模型候选与镜像候选统一过滤页面装饰，并排除跨两列的宽文本行（宽度 > 60% 屏幕）；OCR 标题落在 `CARD_MAX_Y` 下方（≤980‰）时把点击点同列上移到 890‰ 落在卡片图片内。
    - 无效兜底点击不锁定：`cardFromOcr` 选中页面装饰后重复点同一坐标（`changed=false`）导致死循环；新增 `ListVisitTracker.noteUnresponsiveSpot(x, y)`，`RunLoop` 在「TAP 下一张未访问笔记卡片」后屏幕无变化时把该坐标锁入 visited，下次恢复换一个候选。
    - 返回列表后卡片刷新重排：新卡片与已访问坐标重叠导致恢复候选全被 visited 拒绝；`recoverListChoice` 末尾在 `guard` 允许时回退为 `SWIPE_UP 轻滑列表加载下方未评论笔记`（已兼顾筛选未完成时 guard 会拒绝）。
  - 验证（OPPO PAAM00，ColorOS 1080×2280，鼠标指针模式）：
    - `be3cabeb` `status=done`，56 步 / 799.2 s，答案「已完成 5/5 条笔记评论。」；5 次 `TAP 红色发送按钮` 全部脚本执行（`llm_ms=0`）；2 次 `SWIPE_UP` 走鼠标柔和滑动（board 日志 `press → move 0 -394 4`（约 0.9 s）→ 停留约 270 ms → `release`，首滑未变次滑生效）；`learned_coords.xml` 升至 `comment.album_pos_1 trusted_runs=2`、`filter.chip.笔记类型.图文=4`、其余槽位 5。
    - `cca1ebde` `status=done`，57 步 / 925.5 s，答案「已完成 5/5 条笔记评论。」；5 次脚本发送；4 次 `SWIPE_UP`（第 4 次生效，均为 `press → move 0 -394 4 → release`）；`learned_coords.xml` 全部 12 个槽位达标可信：`comment.album_pos_1 trusted_runs=3`、`filter.chip.笔记类型.图文=5`、其余槽位 6，`consecutive_fails=0`。
    - 说明：本地模型部分步骤耗时约 60 s/次并返回低置信度 `op_prob=0.47`，由恢复逻辑接管后完成整轮；修复前多轮仅完成 1–4 条未 `done`。
  - 单测：新增 `detectsMergedFilterChipRowAsListChrome`、`runLoopSkipsAiSummaryCardCandidatesWhenRecoveringListChoice`、`runLoopSkipsSearchSuggestionBlockWhenRecoveringListChoice`、`locksUnresponsiveListSpotAsVisited`、`runLoopSwipesGentlyWhenRecoveryCandidatesAreAllVisited` 等；`android/tools/verify.sh --offline` 通过（290 项单测全绿，0 failures/errors/skipped）。
- **2026-12-23 红米回归：动态筛选 chip 行被误当作笔记卡片，选卡恢复偏离（轨迹 `37ab5155`）**：
  - 轨迹：新品牌构建在红米 M2102J2SC 上 1–28 步完成 5 维筛选与 2 篇笔记评论；第 29 步返回列表后列表 TYPE 拦截进入 `recoverListChoice`，本地模型返回 `(354,175)‰`（像素约 `(382,410)`）落在「搭子组队」筛选 chip 而非笔记卡片。
  - 根因：`isListChipRow` 只匹配固定 `LIST_CHIP_LABELS`（综合/最新/可购买…），对红米 ML Kit 合并行「综合 最新 搭子组队 体验课 公开课 人少」判为 false；`listChromeOf` 只统计 AI 总结/固定 chip 行，导致 `headerBottom` 为空、`inListChrome` 未拦截；而 chip 行 y≈175‰ 正好落在 `CARD_MIN_Y..CARD_MAX_Y`（175–905）内，`ListVisitTracker.guard` 放行。误点后列表切到「搭子组队」标签，后续模型连续低置信度等待（每次 LLM 约 60 s）；08:22:10 系统日志显示 `GestureStubHome` 手动滑出最近任务回桌面（此后到 08:22:26 无板子命令），33–35 截图均为桌面；08:25:48 设备收到外部 `adb install`（`AdbInstallActivity` / `installPackageLI`）强制结束进程，运行终止。
  - 修复：`RunLoop.isListChipRow` 允许合并 chip 行含 ≥2 个已知标签且所有 token 均为 ≤4 字短标签（覆盖「搭子组队/体验课/公开课/人少」等按关键词动态生成的 chip）；`listChromeOf(lines, height)` 额外把顶部 30% 屏高内由 ≥3 条短标签（`norm` 长度 1..6）构成的行计入 `headerBottom`（兼容 ML Kit 逐个输出 chip 行），并以 OCR 行 `bottom` 作为下沿；`cardFromOcr` / `listOcrChrome` 传入 `s.height`。
  - 单测：扩展 `detectsMergedFilterChipRowAsListChrome`（动态合并 chip 行正例与标题反例）、把 `runLoopSkipsAiSummaryCardCandidatesWhenRecoveringListChoice` 的合并 chip 行改为动态标签、新增 `runLoopRejectsTapOnIndividualDynamicChipRowWhenRecoveringListChoice`（逐个 chip 行时拒绝模型点击并回退到 OCR 卡片标题）；`android/tools/verify.sh --offline` 通过（295 项单测全绿，0 failures/errors/skipped）。
  - 复测（红米 M2102J2SC，修复提交 `447767b`，轨迹 `c56e33c8`）：新品牌构建 `status=done`，53 步 / 201 秒，答案「已完成 5/5 条笔记评论。」；4 次回到列表后的恢复选卡（第 21、29、37、45 步）分别点击 `(250,356)`、`(242,526)`、`(209,850)`、`(735,526)`，全部落在笔记卡片、未再命中筛选 chip 行；5 篇评论的输入话术/相册图标/勾选第 1 张/完成(1)/红色发送/返回列表全部脚本执行（`llm_ms=0`）；`learned_coords.xml` 12 个槽位全部可信，`trusted_runs` 11–12（`comment.send_attached=5`），`consecutive_fails=0`。
- **2026-12-23 红米第三轮：列表 TYPE 重试直接返回 chip 坐标，绕过选卡恢复（轨迹 `178aa65b`）**：
  - 轨迹：前 27 步正常完成 2 篇笔记评论（全部脚本发送）；第 28 步回到列表后模型复读计划 `TYPE`，`blockedListType` 重试第一次直接返回 `TAP (352,175)‰`（像素约 `(190,205)`，落在「搭子组队」chip），该路径不经过 `recoverListChoice` 的 chrome 过滤而被直接执行，列表切到「搭子组队」标签；随后模型两次 WAIT 无变化，运行以 `status=needs`（30 步，`NEED_OPEN_COMMENT_PREFIX` 提示先打开评论框）结束。
  - 修复：`RunLoop.act` 在 `blockedListType` 处理后、执行任何列表态 `tap` 前统一用 `listOcrChrome(s)` + `inListChrome` 校验；命中页面装饰（搜索栏/标签行/筛选 chip/AI 总结卡片/搜索建议块）时追加拒绝提示并调用 `recoverListChoice`（安全卡片/镜像列/OCR 兜底），无安全选择时等待新帧而不是点击 chrome。新增 `runLoopRejectsTapOnDynamicChipRowFromListTypeRetry` 单测复现「TYPE 重试第一次即返回 chip 坐标」路径。
  - 验证：`android/tools/verify.sh --offline` 通过（296 项单测全绿，0 failures/errors/skipped）。
  - 复测（红米 M2102J2SC，修复提交 `915149a`，轨迹 `f5c9306d`）：`status=done`，56 步 / 234 秒，答案「已完成 5/5 条笔记评论。」；4 次列表恢复选卡（第 24、32、40、48 步）坐标 `(750,742)`、`(251,304)`、`(244,526)`、`(92,677)` 全部落在笔记卡片，未再命中「搭子组队」chip；5 次红色发送与 5 次返回列表全部脚本执行（`llm_ms=0`）；`learned_coords.xml` 12 个槽位全部可信（`trusted_runs` 6–13，`comment.send_attached=6`），`consecutive_fails=0`。
- **2026-12-24 官方视觉模型通道放行（提交 `900dfad`）**：
  - 根因：`blocker()` 以 `!ownModelReady(vm)` 拦停运行，而 `ownModelReady` 定义为 `provider != Provider.Manina && ...`；若配置为官方通道（`Provider.Manina` + `hsk_` key/登录）会被拦回设置页。
  - 修复：`HomeScreen.maninaReady(vm)`（`provider == Provider.Manina && vm.credentials != null`）与 `ownModelReady` 并列，`blocker()` 放行；`MainActivity` 无板引导启动的放行条件同样接受 `maninaReady`。
  - 说明：红米真机上官方 API 配在「自定义接口」槽位（`https://llm.manina.ai/v1`、`manina-act-1`），`provider=others` 的 `ownModelReady` 本来就为 true；以下各轮均为官方视觉模型结果。
- **2026-12-24 列表轻滑翻页、历史词条误判筛选与「全部≡」装饰校验修复（提交 `633fdc3`、`232666b`；轨迹 `2a39df63` → `ad7be0c6` → `9d7f5a99` → `d4e65f71`）**：
  - 根因 1（翻页过快）：预设模式列表滑动沿用 0.72→0.30 屏高行程与固件 step 120，一次 `SWIPE_UP` 滚动约 2 屏，且常连滑两次。
  - 根因 2（历史词条误点被判为筛选开关）：全新搜索页点历史词条「北京攀岩」`(148,172)` 落入 `isFilterToggle` 的 `ALL_TAB` 矩形兜底区（x 15..260、y 75..200）→ 误判为已打开筛选面板 → 脚本在结果页乱点（点进群聊页）；该轮 `done` 后还把 `(148,172)` 提交为 `list.filter_toggle`（`trusted_runs=1`）、`filter.collapse=(98,124)`，可信坐标被污染 → 之后轮次 `takeScripted` 拿不到可信的 `filter_toggle`，模型低置信度进入 WAIT 循环。
  - 根因 3（全部≡ 被列表装饰校验误拦）：历史词条确认搜索后 tracker 进入 `LIST`，随后脚本 `TAP 全部 ≡ 展开筛选面板`（可信坐标 `(95,124)`，位于 tabs 行 OCR 装饰区）被 12-23 的 `inListChrome` 校验拒绝 → 转 `recoverListChoice` 无结果 → wait。
  - 修复：
    - `Coords.swipePath(direction, gentle)` 新增轻滑行程（上/下 0.62→0.36，约 26% 屏高，与 `GENTLE_SWIPE_SHIFT_Y=260` 对齐）；`HidCommands.GENTLE_SWIPE_STEP` 120 → 64（固件 `AbsMouse.MIN_STEP` 下限，滑 0.26 屏约 1.06 s）；`BoardPhone` 增加 `gentleSwipe` 标记（`TaskService.boardPhone` 在预设有 pace 时传入），`Phone.swipe` 用轻滑路径。
    - `ListVisitTracker.onSearching` 的 tap 处理：`isFilterToggle` 仅在已输入搜索词（`typedSearch`）或步骤文字含「全部/筛选/filter」时才算打开筛选面板；否则视为搜索历史/联想词确认搜索 → `screen = LIST`（`visitedSpots.clear()`）。
    - 新增 `ListVisitTracker.wantsFilterToggle(a, stepText)`（`screen==LIST && hasFilterTask && !filtersApplied && isFilterToggle(...)`），`RunLoop` 的 `inListChrome` 校验对筛选未完成时的「全部≡」点击豁免，chips/卡片照旧拒绝。
    - 单测：`gentleSwipePathIsShorter`、`tapOnSearchHistoryChipConfirmsSearchInsteadOfOpeningFilterPanel`、`wantsFilterToggleIsTrueOnlyForPendingFilterToggleTapsOnTheList`；`BoardTest` 更新 `GENTLE_SWIPE_STEP` 断言。
  - 验证：`android/tools/verify.sh --offline` 通过（299 项单测全绿）。
  - 真机（红米 M2102J2SC，官方视觉模型 `https://llm.manina.ai/v1` / `manina-act-1`）：
    - `2a39df63`（旧滑动参数）`status=done`，54 步 / 262.5 s，5/5；抽帧估算一次 `SWIPE_UP` 滚动约 2 屏。
    - `ad7be0c6`（轻滑 v1）`status=done`，50 步 / 233.9 s，5/5；仍连滑两次。
    - `9d7f5a99`（轻滑 v1、全新起点）`status=done`，67 步 / 357.3 s，5/5：暴露历史词条误判（模型 `OPEN 小红书` 重来后跑通），并把 `list.filter_toggle=(148,172) runs=1`、`filter.collapse=(98,124) runs=1` 写入 `learned_coords.xml`（已在设备上手工恢复为 `95,124` / `762,703` `runs=14`）。
    - `d4e65f71`（含两修复、全新起点）`status=done`，53 步 / 258.9 s，5/5：搜索图标 → 历史词条 → 脚本 `TAP 全部≡`（`llm_ms=0`）→ 5 筛选项 + 收齐全脚本 → 4 篇笔记脚本评论 → 第 42 步单次轻滑（`hid_ms≈2.47 s`）翻到下一屏 → 第 43 步模型点「搜索」重搜一次 → 第 5 篇评论完成；15 次模型调用共 57.7 s（最长 7.7 s）；`learned_coords.xml` 12 槽全部可信（`filter_toggle` runs=15、`collapse` runs=15、`send_attached=10`，`fails=0`）。
    - 说明：`8d5eeca3`/`60fa8d7f` 因坐标污染/装饰校验拦截进入低置信度 WAIT 循环（已终止）；`ab68364d` 因官方 key 余额不足（HTTP 402 `key_balance`）按约定直接停止，充值后重跑 `d4e65f71`。
- **2026-12-24 官方模型三连复测：筛选提示词收紧（提交 `19a0b7b`；轨迹 `fced80c1`、`c55c4d7c`、`e72dc44f`、`3c36e2d4`）**：
  - 轨迹：`fced80c1` 完成（53 步 / 251.5 s，5/5）；随后 `c55c4d7c` 在第 2 步点历史词条「北京攀岩」`(150,170)` 后进入群聊页——该步模型返回的计划标题「1. 搜索准备与筛选」含「筛选」，让 `633fdc3` 的 `filterHint` 误把历史词条点击当成打开筛选面板（FILTERING），脚本随后的筛选项/收起在群页反复乱点（`TAP ^ 收起 筛选面板` 循环 20+ 步，并把 `filter.collapse` 降级为 `runs=0 fails=2`，已手工恢复为 `762,703 runs=15`）。
  - 修复：`ListVisitTracker.onSearching` 的 `filterHint` 收紧为步骤文字必须含「全部」（不再因「筛选/filter」泛词触发）；新增单测 `sectionHeadingMentioningFilterDoesNotTurnHistoryChipTapIntoFilterPanel`；`android/tools/verify.sh --offline` 通过。
  - 复测：`e72dc44f` done（51 步 / 235.0 s，13 次模型调用 39.6 s），`3c36e2d4` done（51 步 / 239.3 s，13 次调用 41.7 s）；连同 `fced80c1` 三连 3/3 均 `status=done`、5/5；每轮各 1 次轻滑（`hid_ms≈1.65 s`；`fced80c1` 第一次轻滑未动、第二次生效）；`learned_coords.xml` 12 槽全部可信（`filter_toggle` 18、`collapse` 17、`send_attached` 13，`fails=0`）。
- **2026-12-24 冷启动复测与未达标提前 DONE 防护（提交 `e482289`；轨迹 `0aefaeed`、`fe086488`、`29b57e2d`、`114eb7b1`、`22bd93d5`）**：
  - 冷启动清空：备份设备 `shared_prefs/learned_coords.xml` 到 `/tmp/learned_coords.backup.xml` 后 force-stop app 并删除该文件；从零跑 3 轮均 `status=done`、5/5：`0aefaeed`（51 步 / 315.3 s，40 次模型调用 118.9 s）、`fe086488`（55 步 / 349.6 s，44 次调用 130.4 s）、`29b57e2d`（50 步 / 302.9 s，39 次调用 116.4 s）；12 个槽位全部由官方模型重新学出，3 轮后 11 槽 `trusted_runs=3`，仅 `comment.album_pos_1` 为 2（`fe086488` 第 49 步模型点了另一张缩略图圆圈 `(953,161)`，未计入原槽位）。
  - 问题：第 4 轮 `114eb7b1` 首帧停在小红书「发现」页，官方模型直接返回 `DONE`（0/5 评论），`RunLoop.finishDone` 未校验评论目标条数，1 步 / 6.6 s 即误报 `status=done`「已成功…达成目标」。
  - 修复：`ListVisitTracker.guardDone()`（`targetCount>0` 且 `!isTargetReached` 时返回 `EARLY_DONE_PREFIX` 提示，`insist()` 同前缀追加再强调）；`RunLoop.guard` 对 `d.kind=="done"` 走该守卫并重问模型（最多两次）；`finishDone` 兜底拒绝未达标 `DONE`（记录 `wait` 并累计 `prematureDoneWaits`，重置于任何非 wait 动作，连续 2 次则 `handBack(PREMATURE_DONE_HELP)` 暂停交还人工），避免误报成功；新增单测 `runLoopRejectsPrematureDoneOnFirstFrameAndContinues`、`runLoopPausesInsteadOfFalseDoneWhenModelKeepsAnsweringDoneBeforeTarget`；3 个原靠提前 DONE 收尾的合成测试（`ListVisitTrackerTest` Case 1、`OcrTest.runLoopSkipsUnavailableNoteAndReturnsToList`、`OcrTest.runLoopRetriesTransientOffscreenReplyInPresetFlow`）改为无评论目标场景（`目标评论条数：0` / `targetCount=0`）；`android/tools/verify.sh --offline` 通过（302 项单测全绿）。
  - 部署后第 5 轮 `22bd93d5`：前 3 篇正常（新学坐标接管脚本流），第 4 篇时 `comment.album_pos_1` 尚未可信，模型选到第 3 列视频缩略图圆圈 `(944,162)` → 「完成(1)」进入视频裁剪页，脚本的发送/返回打在裁剪页上导致流程跑偏，已 force-stop 终止（未学习坐标）；`album_pos_1` 待补至可信，相册选到视频缩略图的防护待处理。
- **2026-12-24 相册选图防护：只选相册第一张图片、拒绝视频缩略图（提交 `5a8d894`；轨迹 `ce37960b`）**：
  - 问题：冷启动期间 `comment.album_pos_1` 尚未可信时由官方模型点击缩略图圆圈；`22bd93d5` 第 32 步模型点中第 3 列的视频缩略图 `(944,162)`，选到视频后「完成(1)」进入视频裁剪页，脚本化发送/返回落在裁剪页导致流程跑偏（要求是从相册选择第 1 张图片，选到视频不正确）。
  - 修复：
    - 进相册选图页后由循环先用 OCR 点击顶部「照片」标签一次（`RunLoop.albumPhotoTabStep`，`ListVisitTracker.ALBUM_PHOTO_TAB_HINT`，`AlbumState.PICKING_IMAGE && !albumChecked && !photoTabTapped` 触发，仅顶部 20% 屏高内命中），只显示图片缩略图，从源头避免选到视频；`ListVisitTracker.onDetail` 对照片标签/撤销点击不记作勾选。
    - 模型在选图页点击九宫格时若不在第一张缩略图格子（同位/同行左侧列顶行，0..1000 坐标 x 120..480、y 125..300）则被 `ALBUM_FIRST_IMAGE_PREFIX` 拒绝并重问模型（仅 `albumEmojiPos == 1`）；`insist()` 同前缀再强调；相册页选图提示词补充「第 1 张（网格左上角第一张，必须是图片而不是视频）」。
    - 选中后用当前帧 OCR 校验底部提示：出现「视频」类文案（「最多只能选择1个视频」对应「最多支持9张图片」）时 `albumPickCheckStep` 调 `rejectAlbumPick()` 清除勾选并丢弃该 `album_pos_1` 观测，按同一坐标再点一次取消选择并注入历史提示（`ALBUM_UNDO_PICK_HINT`），下一步重新点「照片」标签后由模型重选第一张。
    - 单测：`blocksAlbumPickOutsideFirstThumbnailAndRejectsVideoPick`、`runLoopTapsPhotosTabBeforeAlbumPickAndKeepsFirstImage`、`runLoopUndoesAlbumVideoPickAndPicksFirstImageAgain`；`android/tools/verify.sh --offline` 通过（305 项单测全绿）。
  - 复测（红米 M2102J2SC，官方视觉模型，冷启动状态续跑：`album_pos_1=2`、其余 11 槽 `trusted=3`）：`ce37960b` `status=done`，56 步 / 274.7 s，答案「已完成 5/5 条笔记评论。」；5 次选图均为「相册图标 → 脚本 `TAP 相册「照片」标签（只选图片）` `(623,112)`（`llm_ms=0`）→ 模型点第 1 张圆圈 `(284,162)` → 脚本完成/发送/返回」，19 次模型调用共 67.6 s（最长 5.5 s），1 次轻滑；`learned_coords.xml` 12 槽全部可信（`comment.album_pos_1` `trusted=3`，其余 3–4，`fails=0`），冷启动自学闭环完成。
- **2026-12-24 全可信常规轮次验证（轨迹 `151fe806`）**：
  - `status=done`，56 步 / 264.5 s，答案「已完成 5/5 条笔记评论。」；14 次模型调用共 51.3 s（最长 7.8 s）。
  - 脚本化路径：5 次 `TAP 相册图标`、5 次 `TAP 相册「照片」标签（只选图片）`、5 次 `TAP 勾选相册第 1 张` `(284,161)`、5 次完成/发送/返回全部 `llm_ms=0`；5 次 `TYPE` 脚本执行；第 45、46 步各 1 次轻滑（均 `chg=True`，`hid≈1.79 s / 1.76 s`，模型发起）。`learned_coords.xml` 12 槽全部可信（`album_pos_1` 4、多数 5、`图文` 3，`fails=0`）。
- **2026-12-25 OPPO（ColorOS 10 PAAM00，鼠标指针模式）官方模型首轮验证与输入路径修复（提交 `223aaa2`；轨迹 `7ea0d955`、`1d445098`、`d76ae0cb`、`37f3e6d3`）**：
  - 设备经局域网 `192.168.31.30:5555` 连接（Android 10 旧式 tcpip），已配官方接口（`aiConsentHost=llm.manina.ai`、`llm_base_url=https://llm.manina.ai/v1`、`model=manina-act-1`）；`learned_coords` 12 槽原本全部可信。首次 `7ea0d955` 遇小红书登录墙（「登录后解锁精彩内容」）按约定 handBack 暂停后停止；登录后继续。
  - 根因 1：OPPO 端小红书搜索页会带上次搜索词（「体育运动」）打开，`Board.type` 的非 ASCII 剪贴板粘贴（`key ctrl+v`）落在光标后变成追加 →「体育运动露营装备推荐」。修复：`HidCommands.SELECT_ALL = key("ctrl+a")`，`BleBoard.type()` 粘贴前先发 `Ctrl+A` 全选再 `Ctrl+V` 替换（`BoardTest` 断言）。
  - 根因 2：软键盘（ColorOS 搜狗）可见时，模型计划行 `tap "搜索"` 走 `TapText` OCR，顶部搜索栏的「搜索」被并入输入框行（非精确匹配），右下角绿色键盘键「搜索」（y≈955‰）精确命中后被 `TapText.spot` 的底部 tab 上移逻辑上移 1.5 行高 → 落到上方 ⌫ 退格键，每次点击删一个字（`d76ae0cb` 步骤 7–9 连续 3 次 `TAP 确认搜索` 把「露营装备推荐」删成「露营装备」）。修复：`TapText.looksLikeKeyboard(lines, h)`（下半屏拉丁按键行/`qwert`/`asdf`/`zxcv` 识别软键盘）时跳过底部 tab 上移；单测 `keepsSoftKeyboardSearchKeyTapAtKeyCenter`；`android/tools/verify.sh --offline` 通过（306 项单测全绿）。
  - 复测（OPPO PAAM00，官方视觉模型）：`37f3e6d3` `status=done`，61 步 / 543.4 s，答案「已完成 5/5 条笔记评论。」；19 次模型调用共 65.6 s（最长 13.2 s）；流程为「打开小红书 → 搜索图标 → TYPE（`Ctrl+A` 替换已生效）→ OCR「搜索」`(867,75)` → OCR「全部」`(119,138)` → 脚本 5 筛选项 + 收起（`llm=0`）→ 5 篇笔记全部脚本化：`说点什么 → TYPE 话术 → 相册图标 → TAP 相册「照片」标签（只选图片）`(831,125)` → TAP 勾选相册第 1 张`(287,173)` → 完成/发送/返回（全部 `llm_ms=0`）」，2 次轻滑；`learned_coords.xml` 10 槽可信 6–7，`filter.collapse`/`list.filter_toggle` 因之前失败轮的脚本点击落空被降级后本轮重新学回 `trusted=1`（再 2 轮成功可恢复可信，期间 OCR/模型兜底正常）。
- **2026-12-25 同步上游 `upstream/main` 到 `dev`（合并提交；冲突以本地代码为准）**：
  - 合并上游 `upstream/main`（88 个提交，Android 0.2.38 等；iOS 172 文件、cli、prompts、docs、workflows、hardware 等非冲突更新已并入）。
  - 冲突或语义不兼容的 Android 文件一律保留本地版本：`MainActivity`、`Board`、`CursorFinder`、`HidCommands`、`Pointer`、`LlmBrain`、`Phone`、`RunLoop`、`TaskService`、`AppViewModel`、`HomeBanners`、`HomeScreen`、`ReviewScreen`、`values/values-zh strings`、`BoardTest`；`App`、`Trial`、`ScriptRun`、`TrialWire`、`Jev`、`LlmClient`、`ApiClient`、`SettingsScreen`、`RunLoopTest`、`TrialTest`、`CursorFinderTest`、`Miui.kt`、`AndroidManifest`、`androidTest` 亦恢复为本地兼容版本。
  - 上游新增、与本 fork 核心或约束冲突的子系统整体移除（含测试）：Manina 键盘（`keyboard/*`、`SettingsKeyboard`、`strings_keyboard*`、`xml/method` 及 Manifest IME 服务）、无障碍 ScreenCheck（`probe/ScreenProbe`、`ScreenCheckService`、`ui/ScreenCheck`、debug 探针与 oss Manifest）、输入安全/投递子系统（`Delivery`、`BackToModel`、`FieldCheck`、`ModelCalls`、`Safety`、`Reopen`、`Recovery`、`PlanInput`、`BackgroundStart`、`ForegroundApp`）、应用更新（`update/AppUpdates`、`StoreUpdates`、`Browser`）及其测试；上游更新提示文案中的「Manina AI」改为「新媒体获客助手」。
  - 验证：`android/tools/verify.sh --offline` 通过（329 项单测全绿；版本号随上游到 0.2.38/vc45）。
- **2026-12-25 合并后新构建 OPPO 回归轮（轨迹 `8c8cd78e`）**：
  - 部署：`android/tools/deploy.sh --offline -s 192.168.31.30:5555` 安装合并后构建 0.2.38/vc45（保留应用数据，官方接口配置与 `learned_coords.xml` 均在）。
  - `status=done`，61 步 / 539.1 s，答案「已完成 5/5 条笔记评论。」；19 次模型调用共 58.7 s；无 handBack、无重试。
  - 全脚本化路径：5 次 `TYPE 固定评论话术`（含 `Ctrl+A` 替换）、5 次相册选图（照片标签 → 勾选第 1 张 → 完成 → 发送 → 返回，均 `llm_ms=0`，无视频误选）、筛选面板 5 筛选项 + 收起、2 次轻滑翻页。
  - `learned_coords.xml` 13 槽 `fails=0`：`list.filter_toggle`、`filter.collapse` 由 1→2（再 1 轮成功可回到 `trusted>=3`），其余 10 槽升至 7–8。
- **2026-12-25 合并后新构建红米回归轮（轨迹 `a49c48c4`）**：
  - 部署：`android/tools/deploy.sh --offline -s adb-2a62e63b-t0w3zW._adb-tls-connect._tcp` 安装合并后构建 0.2.38/vc45（红米原为 0.2.9/vc13，保留应用数据）。
  - `status=done`，55 步 / 254.9 s，答案「已完成 5/5 条笔记评论。」；13 次模型调用共 40.1 s（最长 4.4 s）；无 handBack、无重试。
  - 全脚本化路径：关键词「北京攀岩」（模型点历史词条 `(150,170)` 确认搜索）→ 按红米预设脚本点选「最多点赞 / 一周内 / 未看过 / 同城」+ 收起 → 5 次 `TYPE 固定评论话术`、5 次相册选图（照片标签 → 勾选第 1 张 → 完成 → 发送 → 返回，均 `llm_ms=0`）→ 1 次轻滑翻页。
  - `learned_coords.xml` 12 槽 `fails=0`，多数升至 6（`album_pos_1` 5、本轮未用到的 `图文` 保持 3），无降级。
- **2026-12-25 合并回归修复：恢复 oss 明文 HTTP 配置（本地模型连接）**：
  - 现象：红米切回本地模型 `http://192.168.31.26:8000/v1`（`manina-hd-local`）后提示 `Cleartext http traffic to 192.168.31.26 not permitted`。
  - 根因：合并 `upstream/main` 时删除了仅 `oss` flavor 生效的 `android/app/src/oss/res/xml/network_security_config.xml`（`cleartextTrafficPermitted="true"`），回落到 `main` 的 `false` 配置。
  - 修复：从 `e25c505` 恢复该文件；应用层 `LlmClient.isCleartextAllowed` 仍只放行 localhost / `.local` / RFC1918 / CGNAT 的 `http://`，公网必须 https；`play` flavor 不变。
  - 验证：`android/tools/verify.sh --offline` 通过；aapt2 确认 APK 中 `cleartextTrafficPermitted=true`；部署到红米（0.2.38/vc45，保留数据）后设置页「测试连接」成功（请求 0.03 s / 服务端 0.03 s），无 cleartext 报错。
- **2026-12-29 小红书搜索留痕：关键字话题搜索开关与多关键字随机挑选**：
  - 需求：搜索关键字输入框后新增「话题搜索」开关；开启时按话题形式搜索（关键字前加 `#`）；关键字支持中文/英文逗号分隔多个，每次启动意图随机挑选一个。
  - 实现：`PresetIntent.kt` 新增 `ParamType.BOOL`；`PresetRegistry.kt` 为 `xhs_search_comment` 增加 `topic_search`（默认 `false`，`uiStyle=inline_switch`）并更新关键字提示；`PresetRenderer.kt` 新增 `keywordOptions` 按 `[,，]` 拆分去空，`validate` 校验纯逗号关键字与 BOOL 取值，`render` 支持 `keywordPicker`（默认 `it.random()`）每次渲染随机选一个关键字，`topic_search=true` 时在所选关键字前补 `#`（已带 `#` 不重复添加）并写入 `normalizedParams`/模板 token（`{{keyword}}` 标题、目标与搜索指令全部生效）；`PresetIntentScreen.kt` 将 `topic_search` 渲染为关键字输入框同一行的开关（`Switch`），并支持通用 BOOL 参数渲染。
  - 单测：`PresetTest.kt` 新增/扩展关键字逗号拆分与校验、每次启动随机选词、话题 `#` 前缀（含已带 `#` 去重、关闭不加 `#`）、`ListVisitTracker` 解析话题关键字、`topic_search` 持久化与重置以及 BOOL 参数 JSON 往返；`android/tools/verify.sh --offline` 通过（319 项单测全绿，0 failures/errors/skipped）。
- **2026-12-29 红米两轮话题搜索复测与问题记录（轨迹 `ac150e46`、`e485107e`）**：
  - 测试配置：关键字 `上海爬山,北京攀岩，露营装备推荐`、`topic_search=true`；两轮均 `status=done`、5/5 条笔记评论：`ac150e46` 30 步 / 346 s，`e485107e` 28 步 / 348 s；两轮均随机选中 `露营装备推荐` 并按 `#露营装备推荐` 搜索/执行。
  - 问题记录（按要求只记录、不修改代码）：
    1. 随机选词连续重复：加上前一轮 `b7aa1d6f`，连续 3 次启动均选中最后一个候选 `露营装备推荐`（均匀随机理论概率约 1/27）；单测随机分布正常，标记为待观察项。
    2. 云端模型响应耗时偏长且波动大：第 1 轮多步 23–38 s（最高约 37.7 s），第 2 轮第 17 步单次 LLM 达 60.2 s，另有多次 25–30 s，总耗时约 346–348 s。
    3. 第 2 轮未重新执行搜索：第 1 轮结束后小红书仍停留在 `#露营装备推荐` 话题结果页，第 2 轮直接选卡评论；本次因关键词相同未出错，若随机到不同关键词存在沿用旧话题列表的风险，待观察。
    4. 第 1 轮搜索通过点击搜索历史 chip `#露营装备推荐` 进入话题页而非重新输入（功能结果正确，属于模型加速路径）。
    5. 第 1 轮截图搜索历史中存在 `##露营装备推荐` 异常条目；本次两轮未复现、来源未确认，仅记录。
    6. 其余流程未发现异常：两轮 5 次发送/返回均正常，无 `changed=false` 卡顿步骤。
  - 清理：红米意图参数已恢复原配置（关键字 `露营装备推荐`、`topic_search=false`），测试运行记录保留在应用历史中；工作区未改代码。
- **2026-12-29 修复旧话题页/旧列表沿用风险并真机验证（轨迹 `2cc7e960`）**：
  - 根因：流程初始 `ListVisitTracker` 处于 `SEARCHING` 时未校验当前屏幕是否为目标关键字的结果页；`onSearching` 只要坐标落在卡片区就会直接进入笔记，且运行间不清理小红书页面。第 2 轮 `e485107e` 因此直接沿用上一轮 `#露营装备推荐` 页面跳过搜索；若随机关键词与旧页面不同，存在打开/评论旧关键词笔记的风险。
  - 修复：`ListVisitTracker` 新增 `observeScreenTexts`，用紧凑行规范化 + `approxFind`（排除长标题误匹配）并叠加搜索页 chrome（含「搜索」及「全部/用户/商品/问点点」）判断当前屏是否已展示目标关键字；`guard` 在 `SEARCHING && !typedSearch && !keywordSeenOnScreen` 时拦截卡片/评论栏点击并返回 `SEARCH_TARGET_PREFIX`，要求先清空重搜目标关键字；`insist` 增加该前缀强化提示；`RunLoop.step` 每步传入 OCR 文本并将该前缀加入二次强调列表。新增单测 `blocksOpeningNotesFromPreviousKeywordTopicPageUntilTargetKeywordIsShown`。
  - 验证：`android/tools/verify.sh --offline` 通过（320 项单测全绿，0 failures/errors/skipped）；红米 M2102J2SC 实机场景（小红书停在旧 `#露营装备推荐` 话题页，参数 `上海爬山,北京攀岩` + 话题开关开启）轨迹 `2cc7e960` 随机选中 `#上海爬山`：前 4 步依次为点搜索入口 → 点搜索框 → 输入 `#上海爬山` → 确认搜索，第 5 步才打开新结果卡片，未沿用旧话题列表，风险修复验证通过。
  - 本轮结果（新问题只记录不改代码）：`status=needs`，22 步 / 424 s，`message=what Manina wants to tap isn't on the screen`；前 3 篇评论成功（第 7–19 步）；第 4 篇笔记（上海爬山｜4.8km爬到4800）作者设置了「仅作者关注的人可评论」、底部显示「暂不支持发评」，第 21 步等待（LLM 29.7 s）后第 22 步交还人工（LLM 41.7 s）。记录：当前未识别/自动跳过「仅作者关注的人可评论 / 暂不支持发评」类不可评论笔记，导致 `needs`；顺带观察到云端模型单步耗时最高约 41.7 s。
  - 清理：红米意图参数已恢复原配置（关键字 `露营装备推荐`、`topic_search=false`），测试运行记录保留。
- **2026-12-29 修复「暂不支持发评」/仅关注可评论笔记无法自动跳过**：
  - 根因：`DEAD_NOTE_MARKERS` 未包含「暂不支持发评」「仅作者关注的人可评论」，且自动跳过只在 OCR `wait "说点什么"` 超时路径触发；模型在受限笔记详情页直接低置信度等待并交还人工（轨迹 `2cc7e960` 第 4 篇）。
  - 修复：`ListVisitTracker.DEAD_NOTE_MARKERS` 增加「暂不支持发评」「暂不支持评论」「仅作者关注的人可评论」「仅关注的人可评论」「仅允许关注的人可评论/评论」「仅作者关注可评论」；新增 `hasCommentPrompt`。`RunLoop` 新增 `unavailableNoteStep`：在全新笔记详情页（未开评论框、未评论）且 OCR 命中不可评论标记（或作者主页且无正常评论框提示）时，自动用可信/OCR `<` 返回列表并标记 `SKIP_NOTE_HINT`，不输入/发送任何评论，笔记位置保持已访问锁定；通用作者主页标记需无正常评论框提示才跳过，避免正文误判。
  - 单测：扩展 `detectsUnavailableNoteAndLeavesItOnSkipBackHint` 断言受限标记；新增 `OcrTest.runLoopAutoSkipsNoteRestrictedToFollowedUsersWithoutCommenting` 验证自动点 `<` 返回列表、无 `type` 操作、评论数为 0；`android/tools/verify.sh --offline` 通过（321 项单测全绿，0 failures/errors/skipped）。真机待复测。
- **2026-12-29 小红书搜索留痕：新增「回复目标客户评论」可选功能**：
  - 需求确认：开关默认关闭；开启后主评论发送成功时在评论区自动轻滑浏览顶层评论，命中目标客户包含词且未命中排除词的评论自动回复；自动排除带「作者」标识、纯表情/@ 无实质文字、本轮已回复过的评论；回复方式支持固定话术随机/轮换或 AI 根据评论+提示词生成；每篇最多回复条数与最多浏览评论屏数均支持 0=不限（默认 1 条 / 3 屏）；回复不计入 `comment_count`；结束后收起评论区返回笔记详情，再走原有返回列表/达标结束流程；遇验证码、频控或评论失败停止交还人工。
  - 实现：
    - 参数与模板：`PresetIntent.kt` 的 `ParamSpec` 增加第二个 AND 可见条件（`visibleWhenKey2`/`visibleWhenValue2`）并纳入 JSON 往返；`PresetRegistry.kt` 新增 `reply_customers`（BOOL inline switch，默认 false）及 `reply_include`、`reply_exclude`、`reply_mode`、`reply_comments`、`reply_ai_prompt`、`reply_max_per_note`、`reply_max_screens` 参数；模板新增 `{{reply_customer_header}}`、`{{reply_after_send_instruction}}`、`{{reply_step5_condition}}`、`{{reply_flow_instructions}}`；`PresetRenderer.kt` 增加 `replyKeywords`（中英文逗号/分号拆分）、`reply_include` 纯分隔符校验、回复 header/步骤渲染与开启回复时的 `maxSteps` 额外预算。
    - 运行时状态机（`ListVisitTracker.kt`）：新增 `ReplyStage`（NONE/OPEN_COMMENTS/BROWSING/COMPOSING/FINISHING）及回复进度/上限/去重状态。主评论发送成功（`majorChange`）后进入回复阶段；`observeScreenLines` 结合 OCR 几何识别评论区与回复输入框（含 `回复 @` 占位符或「发送」+「回复」工具栏兜底），按包含/排除词、作者徽标邻近关系、纯表情/@ 和已回复归一化文本筛选目标评论；`promptSection` 按阶段输出账本指令；`guard/guardDone/insist` 在回复未完成时拦截离开笔记、二次 TYPE、未输入先发送、跳过阶段 DONE，并豁免浏览评论区时的原「STILL_IN_DETAIL」与相册图标误判；回复发送成功累计独立计数（不改变主评论计数），达每篇上限/屏数上限/底部或无可回复内容后进入 FINISHING，允许收起评论区并返回列表；连续 3 次发送未生效标记失败交还人工。
    - 循环驱动（`RunLoop.kt`）：`step` 改为保留 OCR `TextLine` 几何传入 `observeScreenLines`；新增 `replyCustomerStep`：浏览阶段无目标时自动 `SWIPE_UP` 轻滑评论区、有目标时用 OCR 定位目标评论附近「回复」入口点击（找不到则退回视觉模型），并调用 `finishReplyBrowsing` 结束阶段；`takeScripted` 在固定模式回复输入框打开时自动 `Scripted.Type(reply=true)` 并优先复用可信 `SEND_TEXT` 槽；新增回复失败 handback、DONE 被回复阶段拒绝时的等待/兜底提示。
    - 单测：`PresetTest.kt` 增加回复参数条件显隐/校验/固定与 AI 渲染解析、`maxSteps` 预算及持久化断言；`ListVisitTrackerTest.kt` 新增目标匹配与排除/去重、0=不限与每篇/屏数限制、AI 模式仅在回复输入框内允许输入等测试；`OcrTest.kt` 新增 `runLoopRepliesToTargetCustomerCommentAfterMainCommentAndContinues` 覆盖主评论后打开评论区→OCR 点回复入口→固定话术输入→发送→关闭评论区→返回列表→DONE 全流程，并验证回复不增加主评论计数。
  - 验证：`android/tools/verify.sh --offline` 通过（`VERIFY SUCCEEDED: tasks=assembleOssDebug testOssDebugUnitTest`，326 项单测全绿，0 failures/errors/skipped）。真机复测待进行（将与此前受限笔记自动跳过改动一起验证）。
- **2026-12-29 真机复测「回复目标客户评论」+ 受限笔记跳过（红米 M2102J2SC，应用 `ai.manina.agent.debug`）**：
  - UI 验证：部署新构建后打开小红书预设页，确认「回复目标客户评论」开关默认关闭、开启后按条件显示目标客户包含词/排除词/回复方式（固定话术 vs AI）/回复话术或 AI 提示词/每篇最多回复条数（0=不限）/最多浏览评论屏数（0=不限）；注入测试参数重启后 UI 正确回显并成功启动。
  - 第 1 轮真机（轨迹 `7951c9ca`，关键词 `露营装备推荐`、目标 2 条、回复开启）：第 1 篇主评论发送成功后打开评论区→自动上滑→模型点回复入口→固定回复话术 `看到你的评论啦，有需要可以私信我详细聊聊～` 发送成功（评论区 `共 10 条评论` → 发送后 `共 11 条评论` 且回复挂在目标评论下）；第 2 篇失败 `status=needs`（442 s，`回复目标客户评论发送失败（连续点击发送未生效）`）。排查截图发现三个真实问题：
    1. 自己的主评论（`请问这套装备链接能分享一下吗？`）命中包含词 `链接/请问` 被当成目标客户，模型点击评论正文弹出 XHS 操作菜单（分享到微信/复制链接/回复/收藏）；原 `handleReplyTap` 的「点击后乐观进入 COMPOSING」兜底导致把回复话术输入到菜单空白页并连续点发送失败。修复：`refreshReplyCandidates` 按归一化文本/近似匹配排除 `comments` 中已发布的主评论；删除 BROWSING 的乐观 COMPOSING 兜底，仅由 OCR 识别真实回复输入框（`回复 @` 或 `发送`+`回复`）。
    2. 首次回复命中了楼中楼二级回复 `请问哪一款更好`（楼中楼内容列左缩进明显大于顶层评论）。修复：`observeScreenLines(lines, width, height)` 记录屏幕宽度，候选评论按左坐标 `> width * 0.21` 判定为楼中楼缩进并跳过，仅顶层评论可成为目标。新增单测 `replyFlowSkipsOwnMainCommentAndNestedIndentedReplies`。
    3. XHS 评论元信息行被 ML Kit 合并为 `刚刚 四川 回复` / `3天前 澳大利亚 回复`，原回复入口只认整行 `回复` 导致自动定位失败落回模型。修复：`RunLoop.replyEntryPoint` 识别以 `回复` 结尾的元信息行（跳过 `展开 N 条回复`/`条回复`），按 `回复` 子串在行宽中的比例计算点击点；`OcrTest` 集成用例同步使用合并元信息行并验证点击落在 `回复` 子串位置。
  - 修复后验证：`android/tools/verify.sh --offline` 通过（`VERIFY SUCCEEDED: tasks=assembleOssDebug testOssDebugUnitTest`，327 项单测全绿，0 failures/errors/skipped）；重新部署到红米后第 2 轮真机（轨迹 `012cd42c`，测试包含词追加 `吗,帐篷` 以命中真实顶层评论）：`status=done`，21 步 / 218 s，2/2 主评论完成 + 2 条目标评论回复（第 1 篇目标 `整个公园最好看的帐篷`，回复话术1；第 2 篇目标 `为什么你的帐篷不皱`，回复话术2；截图确认评论区 `共 10 条 → 11 条`、`共 56 条 → 57 条`，回复挂载在目标顶层评论下；自己的主评论「请问这套装备链接能分享一下吗？」与作者/楼中楼均未回复；回复未计入目标评论条数）。
  - 受限笔记真机复测（轨迹 `4949ae57`，关键词 `上海爬山` 话题搜索开、目标 4 条、回复关闭）：第 14 步打开受限笔记「余山｜遇一场山间云雾…」（底部「暂不支持发评」），第 15 步自动 `TAP 跳过不可展示笔记` 点击左上角 `<` 返回列表（`changed=true`），随后继续打开下一篇并完成第 4 条评论；`status=done`，29 步 / 348 s，`answer=已完成 4/4 条笔记评论。`；截图确认受限提示页与自动返回箭头点击。
  - 清理：红米意图参数已恢复原备份（关键字 `露营装备推荐`、目标 5 条、回复开关关闭），推送的临时参数文件已从设备 `/data/local/tmp` 删除；本轮真机运行记录保留在应用历史中；代码未提交。
- **2026-12-29 调整「回复目标客户评论」区块布局（折叠样式与位置）**：
  - 需求：将「回复目标客户评论」整块改为类似「小红书搜索筛选」的折叠布局，展开后才显示回复表单；整块放在「表情」下方、「操作速度档位」上方。
  - 实现：`PresetRegistry.kt` 将 `reply` 分组参数移到 `emoji` 分组之后、`pace` 之前；`PresetIntentScreen.kt` 新增 `replyExpanded` 状态与 `CollapsibleReplySection`（`Section` 标题「回复目标客户评论（可选）」+ `ExpandToggleChip` 展开/收起；收起态显示「当前：未开启（点击展开可设置）」或「已开启 · 目标客户包含词：…」摘要；展开态先显示开关行，再按 `isVisible` 渲染回复字段并展示校验错误）；`strings_presets.xml` 中英文新增 `preset_group_reply`、`preset_reply_off`、`preset_reply_on_summary`。
  - 验证：`PresetTest` 增加参数分组顺序断言（emoji < reply < pace）；`android/tools/verify.sh --offline` 通过（`VERIFY SUCCEEDED: tasks=assembleOssDebug testOssDebugUnitTest`，327 项单测全绿）；部署到红米后 UI 实测顺序为「表情」→「回复目标客户评论（可选）」折叠行 →「操作速度档位」，展开后显示开关与回复表单，开启开关后字段出现、收起摘要显示「已开启 · 目标客户包含词：…」。测试未修改意图已保存参数。
- **2026-12-29 回复方式「AI根据评论生成」替换为「关键字匹配」**：
  - 需求：回复方式改为 `fixed`（多条固定回复随机/轮换）与 `keyword`（关键字匹配）；选择关键字匹配时显示多行文本框，每行格式 `关键字｜回复内容1，回复内容2`（一行代表一个关键字对应多条回复内容），评论命中关键字时从对应多条回复内容中随机挑选一条。
  - 实现：
    - `PresetRegistry.kt`：`reply_mode` 选项 `ai` 替换为 `keyword`「关键字匹配」；移除 `reply_ai_prompt`，新增 `reply_keyword_map`（TEXT 多行，`keyword` 模式可见且必填；支持全角 `｜`/半角 `|`，多条回复用中英文逗号分隔，单条回复内避免逗号；提供 3 行默认示例）。
    - `PresetRenderer.kt`：新增 `ValidationError.INVALID_FORMAT`、`parseReplyKeywordLine`/`replyKeywordMap`/`replyKeywordMapValid`；`reply_keyword_map` 非空但存在非法行时报 `INVALID_FORMAT`；关键字模式 header 渲染「回复内容生成模式：关键字匹配」及编号映射行；回复流程说明同步改为关键字匹配随机选用；修复默认回复内容含中文逗号会被拆分的隐患。
    - `ListVisitTracker.kt`：新增 `ReplyMapping` 数据类与 `replyMappings`/`replyPicker` 构造参数；`forPresetGoal` 解析模式与映射行；关键字模式下候选评论还必须命中至少一个映射关键字（未命中映射关键字的评论跳过）；多条关键字命中时取最长关键字（等长取配置顺序靠前）；`nextReplyForComment`/`replyTextForTarget` 用注入的 `replyPicker`（默认 `it.random()`）从对应回复列表随机挑选一条；固定模式保持话术池轮换。
    - `PresetIntentScreen.kt`：`reply_keyword_map` 以多行输入框渲染并显示 `INVALID_FORMAT` 文案；新增中英文资源 `preset_err_invalid_format`。
  - 单测：`PresetTest` 更新关键字匹配校验（空值 REQUIRED、无分隔符/缺关键字/缺回复内容 INVALID_FORMAT）、渲染与解析断言、默认映射持久化；`ListVisitTrackerTest` 替换原 AI 模式用例为 `replyKeywordModePicksRandomMappingReplyAndSkipsUnmappedComments`，验证最长关键字匹配、随机挑选器收到候选列表、未命中映射评论跳过、脚本化输入与发送计数。
  - 验证：`android/tools/verify.sh --offline` 通过（`VERIFY SUCCEEDED: tasks=assembleOssDebug testOssDebugUnitTest`，327 项单测全绿，0 failures/errors/skipped）。部署红米后 UI 实测：回复方式显示「多条固定回复随机/轮换 / 关键字匹配」，选择「关键字匹配」后显示映射文本框（默认 3 行示例），不再显示「回复话术」；真机运行 `e496b29e`（关键词 `露营装备推荐`、目标 1 条、包含词 `帐篷`、映射 `帐篷｜这个问题可以私信帮你解答哦～，这款帐篷确实不错可以私信了解～`）：`status=done`，16 步 / 109.6 s，第 9 步打开评论区，第 10–11 步自动上滑，第 12 步自动点击目标评论「…公园帐篷」回复入口，第 13 步输入映射中的回复「这个问题可以私信帮你解答哦～」，第 14 步发送成功并返回列表完成（1/1）。红米意图参数已恢复原备份（1045 字节，未开启回复）。
- **2026-12-30 简化「回复一级评论（关键字匹配）」为纯关键字匹配，并完成三轮真机测试**：
  - 需求确认：去掉目标客户包含/排除词、回复方式选择、固定话术池与 AI 提示词；只保留开关、「关键字匹配回复」多行映射（每行 `关键字｜回复内容1，回复内容2`，命中关键字随机选一条回复）以及每篇回复条数/浏览屏数上限（0=不限）；只处理一级评论；保留作者标识/楼中楼/纯表情@/自己主评论/已回复排除；多关键字命中取最长关键字（等长取配置靠前）；功能名称改为「回复一级评论（关键字匹配）」。
  - 实现：
    - `PresetRegistry.kt`：删除 `reply_include`、`reply_exclude`、`reply_mode`、`reply_comments`；`reply_customers` 改为「自动回复一级评论」；`reply_keyword_map` 直接在开关开启时可见必填；保留 `reply_max_per_note`/`reply_max_screens`（0–50）。
    - `PresetRenderer.kt`：移除回复包含/排除词/回复模式/固定话术池渲染与校验；`reply_customer_header`、`reply_flow_instructions` 等改为「回复一级评论（关键字匹配）」描述；保留 `INVALID_FORMAT` 映射格式校验。
    - `ListVisitTracker.kt`：移除 `replyInclude`/`replyExclude`/`replyMode`/`replyPool`/`nextReply()`；候选一级评论只按 `replyMappings` 关键字匹配（最长优先、随机选取、未命中跳过）；提示账本、TAP/TYPE 步骤标签与失败文案统一为一级评论/关键字匹配回复；评论区识别新增「多条元信息行以『回复』结尾」判定，解决 OCR 误读「共 N 条评论」导致停留在打开评论区阶段的问题；放松打开评论区语义兜底避免长计划文本含「发送」被误排除。
    - `PresetIntentScreen.kt` / `strings_presets.xml`：折叠区标题改为「回复一级评论（关键字匹配）」，收起摘要显示「已开启 · 关键字：…」（从映射解析关键字），展开只显示开关、映射文本框及上限字段；`reply_keyword_map` 按多行输入框渲染。
    - `RunLoop.kt`：回复 TAP 提示改为「TAP 回复一级评论…」，脚本输入标签改为「TYPE 关键字匹配回复」。
  - 单测：更新 `PresetTest`（仅保留参数校验/映射格式/渲染解析/顺序/持久化）、`ListVisitTrackerTest`（关键字匹配、最长优先、随机挑选、未命中映射跳过、作者/楼中楼/自己主评论/纯表情去重、`replyDetectsCommentSectionFromReplyMetaRowsWhenHeaderIsMisread`）、`OcrTest` 全流程用例；`android/tools/verify.sh --offline` 通过（`VERIFY SUCCEEDED: tasks=assembleOssDebug testOssDebugUnitTest`，328 项单测全绿，0 failures/errors/skipped）。
  - 真机 UI 验证（红米 M2102J2SC）：折叠区位于「表情」下方、「操作速度档位」上方，标题「回复一级评论（关键字匹配）」；展开仅显示开关、关键字匹配回复文本框（默认 3 行）、每篇最多回复条数、最多浏览评论屏数；开关关闭显示未开启摘要。
  - 真机测试过程与结果（测试参数：关键词 `露营装备推荐`、目标 1 条主评论、回复开启、映射 `帐篷｜这个问题可以私信帮你解答哦～，这款帐篷确实不错可以私信了解～` 等三行、每篇最多 1 条 / 最多 3 屏）：
    1. 简化后首轮 `ef42004d`：`done`，16 步 / 97.1 s；一级评论「帐篷啥面料」命中「帐篷」，回复「这个问题可以私信帮你解答哦～」。
    2. 第 2 次尝试 `36dca326`：`needs`（14 步 / 362.3 s，`first-level comment reply pending`）。排查截图为该笔记评论区 OCR 未识别「共 95 条评论」标题，且打开评论区长计划文本含「发送」导致语义兜底未触发；修复评论区识别（元信息行「… 回复」计数）与兜底条件后 `verify.sh` 通过并重新部署。
    3. 修复后最终构建三轮均 `done`（成功返回列表 1/1）：
       - `517f0539`：14 步 / 99.7 s；一级评论「…你买的帐篷是哪款」命中「帐篷」，随机选用「这款帐篷确实不错可以私信了解～」；Step12 返回键未改变屏幕后 Step13 自动点 `<` 返回列表。
       - `6ff88054`：14 步 / 95.5 s；自动上滑后一级评论「帐篷啥面料」命中「帐篷」，随机选用「这个问题可以私信帮你解答哦～」。
       - `62325d6c`：15 步 / 107.4 s；一级评论「这个帐篷有沒有链接」命中「帐篷」，随机选用「这款帐篷确实不错可以私信了解～」。
       - 期间一次 `04a7332a` 因小红书冷启动弹出「免流量升级」更新框导致搜索关键字校验拦截而提前 `needs`（3 步，非本次功能问题），手动点「稍后再说」后重跑 `62325d6c` 通过。
  - 清理：红米意图参数已恢复原备份（1045 字节，未开启回复），推送的临时参数文件已删除；工作区改动未提交（累积布局/关键字匹配/简化三部分）。
- **2026-12-30 演唱会门票场景三轮真机测试与 OCR 评论去重修复（红米 M2102J2SC）**：
  - 测试配置（按用户确认的推荐方案，且每篇最多回复条数、最多浏览评论屏数均改为 0=不限）：关键字 `薛之谦昆明演唱会`、话题搜索开（`#薛之谦昆明演唱会`）、目标 1 条；主评论 `薛之谦昆明演唱会期待住了！`（含「唱」用于验证自身主评论排除）；13 行关键字映射（二开/三开/代抢/代拍/票务/拉/蹲/求/能带/老师/推荐/嘉宾/唱，每行 2 条随机回复）；回复开启。
  - 首轮真机 `0847defc`：`done`，21 步 / 130.6 s；评论区命中一级评论「老师你几排呀这个」，但 OCR 首帧读作「老师你几排吁这个」，回复后已回复去重按归一化精确匹配失败，滑动后同一评论再次被识别并回复第二次（评论数 10→12），暴露 OCR 变体导致重复回复问题。
  - 修复：`ListVisitTracker` 新增 `isSimilarCommentText`（归一化后较短长度 ≥8 允许 2 次编辑、≥4 允许 1 次编辑，且长度差不超过容忍度）与 `isSameCommentText`（已回复评论近似判定，两者映射到不同关键字时不视为同一评论，避免把「二开」与「三开」等不同关键字评论误合并）；`refreshReplyCandidates` 已回复判断改为 `isSameCommentText`；`isOwnPostedComment` 改用同一近似比较以容忍自己主评论 OCR 多字误读。新增单测 `replySkipsSameTargetWhenOcrMisreadsOneCharacterAfterReply` 与 `replySkipsOwnCommentAndRepliedTargetAcrossOcrVariants`。
  - 中间复现 `56264e8d`（首版单编辑近似仍不足）：主评论后滑动，旧主评论被 OCR 读为「薛之谦嫌昆明濱唱会期待住了!」（距原文 2 次编辑），且已回复目标被读为「老师你几持排呀这个」（累计第二个 OCR 变体，距存储值 2 次编辑）；两者未被排除，`replyCustomerStep` 反复点击目标并弹出/关闭 XHS 操作面板（23 步后强制停止）。据此将容忍度调整为 2 次编辑并覆盖自身评论近似排除。另一次 `8ccf73e9` 因小红书仍停在旧话题结果页、模型在搜索栏来回点击而手动中止并返回首页重开（测试环境状态，非功能问题）。
  - 验证：`android/tools/verify.sh --offline` 通过（`VERIFY SUCCEEDED: tasks=assembleOssDebug testOssDebugUnitTest`，330 项单测全绿，0 failures/errors/skipped）；重新部署红米。
  - 修复后三轮真机（0/0 不限上限）：
    1. `7ddf81c9`：`done`，19 步 / 122.2 s；同一篇笔记一级评论命中「老师」，随机回复「有需要可以私信老师～」；回复后 OCR 变体未再被当作新目标，轻滑 4 次到评论区底部结束，无重复回复。
    2. `0eb150d0`（`title_exclude=看台48` 跳过首篇笔记，避免连续三轮重复回复同一评论）：`done`，11 步 / 89.9 s；另一篇笔记评论区仅 1 条自己主评论「薛之谦昆明演唱会期待住了！」（含关键词「唱」），正确排除未回复，到达底部后返回列表。
    3. `efe2a7fe`（`title_exclude=看台48;原图直出` 跳过前两篇）：`done`，14 步 / 115.7 s；第三篇笔记评论区 8 条评论（含作者回复/楼中楼/未命中关键字评论及自身主评论）均被正确跳过，轻滑 2 次到「- 到底了 -」后返回列表，无回复。
  - 清理：红米意图参数已恢复原备份（1045 字节，关键字 `露营装备推荐`、目标 5 条、回复关闭），临时参数文件已从设备删除，应用回到首页；本轮改动（`ListVisitTracker.kt` 与 `ListVisitTrackerTest.kt`）与此前未提交改动一起留在工作区。
- **2026-12-30 修复 10 条目标演唱会测试中同一级评论重复回复**：
  - 复现：10 条目标真机测试 `0fd70730`（`done`，125 步 / 1208.5 秒，`未看过` 筛选生效，10/10）中，一级评论「充电宝如果不是3c的能带吗?」被连续回复两次（步骤 111–112、113–115），评论数 27→29；其余回复未发现重复。
  - 根因：抓取回复输入框/模型自行点击回复入口时，`currentTargetComment` 在候选刷新中短暂变空；模型 TYPE 进入回复框时未关联目标评论，发送后 `completeReplySent` 因 `target == null` 未记录 `repliedComments`，下一帧同一评论再次命中并被脚本回复。
  - 修复：`ListVisitTracker` 新增 `pendingReplyTarget`：候选刷新命中时暂存最近目标；回复输入框出现并进入 `COMPOSING` 时若当前目标为空则从暂存恢复；`completeReplySent` 记录已回复评论使用 `currentTargetComment ?: pendingReplyTarget`；`guard` 在回复输入框打开但无任何匹配目标时拦截 TYPE，提示关闭回复框并点击命中一级评论的回复入口；`startReplyFlowIfEnabled`/`resetReplyState` 清理暂存目标。
  - 单测：新增 `replyRestoresMatchedTargetWhenOcrBrieflyMissesReplySheet` 与 `replyBlocksModelTypingIntoReplySheetWithNoMatchedTarget`；`android/tools/verify.sh --offline` 通过（`VERIFY SUCCEEDED: tasks=assembleOssDebug testOssDebugUnitTest`，332 项单测全绿，0 failures/errors/skipped）。
  - 状态：已重新部署红米；按用户要求先暂停后续真机重跑，等待确认后再继续 10 条目标测试。
- **2026-12-30 继续 10 条目标演唱会测试：多类重复回复与回复阶段异常修复，最终被小红书账号风控阻断**：
  - 重跑 `8d75233e`：一级评论「这个荧光棒能带吗…」为两行折行评论，两行都含关键字「能带」，首行回复后第二行被当成新评论再次回复（步骤 30–35）。修复：`ListVisitTracker` 新增 `commentBlockLines` 将相邻同列、同字号、小间距的折行 OCR 行合并为逻辑评论块；候选与已回复去重同时记录逻辑块全文（blockKey）和每条视觉行；修复 `isCommentMetaLine` 检查当前行避免把元信息行并入块；单测 `replySkipsAllWrappedLinesOfSameCommentAfterReplying`。
  - 重跑 `7fc5128b`：OCR 读到评论配图中的标题「…巡回演唱会」作为目标，但附近无「回复」入口（目标行到元信息行超过范围），回退视觉模型后模型点开「寂寞的撒旦」图片评论回复框并出现输入不生效，最终 `needs`（`回复一级评论发送失败（连续点击发送未生效）`）。修复：`RunLoop.replyCustomerStep` 目标无回复入口时调用 `ListVisitTracker.discardCurrentTarget()` 记录该 OCR 文本已处理并继续脚本轻滑，不再交给模型；单测 `discardCurrentTargetMarksOcrLineHandledWithoutCountingReply`；并新增 `replyBlocksModelTypingIntoReplySheetWithNoMatchedTarget` 系列保护。
  - 环境尝试 `74655249`：小红书停在个人搜索页导致筛选坐标无效循环，强制停止后重置到首页重开（非代码问题）。
  - 重跑 `db1d9a5e`：长评论「有设有27号d区26a下和26b下的呀,求求求…」跨帧 OCR 变体编辑距离 3–4，超出固定 2 编辑容忍度再次重复回复（步骤 16–22）。修复：`isSimilarCommentText` 容忍度改为随长度缩放（长度 ≥8 取 `max(2, len/4)`，≥4 取 1）；单测 `replySkipsLongCommentAcrossMultipleOcrMisreads`。
  - 重跑 `b2bf0222`：一级评论回复完成后评论区滚到底，但列表中出现「元信息行以回复结尾 + 下一条评论以 @ 开头」，`looksLikeReplyInput` 用整屏拼接文本匹配 `回复\s*@` 误判为回复输入框打开（进入 COMPOSING），随后模型按返回关闭评论区并回到笔记详情，tracker 仍处 BROWSING 并对详情页无限脚本轻滑（步骤 42–99）；手动停止。修复：`looksLikeReplyInput` 只在单行内匹配并改为行首锚定 `^\s*回复\s*@`；单测 `replyDoesNotTreatMetaRowAndNextAtMentionCommentAsReplyInput`。
  - 重跑 `655f631b`：OCR 变体「老师内眼这么近吗k区第一排好爽」→「老师肉眼这么近吗 配第一排好爽」（距离 3）及「好帅呵薛老师…」→「9好帅啊薛老师…」（距离 4）再次重复回复。修复：容忍度进一步调整为长度 ≥8 取 `max(2, len/4)`（约 25% 相似容错）；单测 `replySkipsLongCommentWhenOcrMisreadsDifferentCharactersOnNextFrame`。
  - 重跑 `9ebc157b`（最终构建，337 项单测全绿）：仅发送 1 条主评论后小红书弹出「社区评论互动功能限制中——账号存在安全风险」，第 11 步 `status=needs`（222.5 秒，`what Manina wants to tap isn't on the screen`）；截图显示账号审核详情：小红书号 6189200571 / 昵称重置为小红书6B34B29E，处置结果包含「账号注销后重新注册功能已被限制」「禁止发布评论、私信互动…」等，原因含「存在通过非平台工具引导他人交易…」，需人工处理账号安全/申诉。本轮 10 条目标测试因账号风控无法继续。
  - 验证：每次修复均运行 `android/tools/verify.sh --offline` 通过；最终 `VERIFY SUCCEEDED: tasks=assembleOssDebug testOssDebugUnitTest`（337 项单测全绿，0 failures/errors/skipped），最新 APK 已部署红米。
  - 清理：红米意图参数已恢复原备份（1045 字节），临时参数文件已删除，`ai.manina.agent.debug` 已停止；工作区改动（含本轮 `ListVisitTracker.kt`、`RunLoop.kt`、`ListVisitTrackerTest.kt` 与 `plan.md`）未提交。
- **2027-01-02 使用「非常好」回复数据在红米复测（账号再次被限制，未完成 10 条）**：
  - 测试数据：关键词 `薛之谦昆明演唱会` 话题搜索开、目标 10 条、搜索范围 `未看过`；主评论仍为 10 条轮换话术；13 个关键字映射全部回复 `非常好`；每篇最多回复条数、最多浏览屏数均为 0。
  - 环境排查：红米蓝牙小板初次连接失败（`蓝牙连不上板子`），打开 App「开发板」面板确认已连接后恢复；XHS 新账号首次展示「筛选/排序功能在这里」引导气泡，第一次点击 `全部≡` 仅关闭气泡导致筛选未生效并引发状态错乱，手动打开一次筛选面板关闭后重跑正常。
  - 修复 1：评论区吸顶的「大家都在搜：薛之谦演唱会…」推荐行含关键字「唱」，在滚到底部时被当成一级评论并回复。`COMMENT_UI_MARKERS` 增加 `大家都在搜`、`猜你想搜`、`相关搜索`、`搜索发现` 过滤。
  - 修复 2：评论区到底时 XHS 反复上滑产生回弹，每帧像素变化导致 `replyBottomReached` 被 `changed=true` 重置，脚本在底部无限轻滑。修复：上滑后若当前屏幕仍含「到底了」等底部标记则保持 `replyBottomReached=true`。单测 `replyIgnoresSuggestionHeaderAndKeepsBottomReachedAfterBounceSwipe`。
  - 验证：`android/tools/verify.sh --offline` 通过（`VERIFY SUCCEEDED: tasks=assembleOssDebug testOssDebugUnitTest`，338 项单测全绿，0 failures/errors/skipped）；部署红米。
  - 测试结果：轨迹 `2347ea1b` 正确完成筛选（未看过）与前 4 篇主评论（`薛之谦昆明演唱会期待住了！`、`昆明场冲呀！`、`老薛昆明见！`、`昆明场一定要顺利！`），第 1 篇命中一级评论「像是某个唱歌比賽的评委」并回复 `非常好`；第 4 篇后小红书再次弹出「社区评论互动功能限制中——账号存在安全风险」（步骤 37–38，`status=needs`，517.9 秒，已完成 4/10），无法继续剩余 6 篇。另一次 `f40bb632` 曾完成更多「非常好」回复但在评论区底部触发吸顶推荐行误判与无限轻滑，已停止并纳入上述修复。
  - 清理：红米意图参数已恢复原备份（1045 字节），临时文件已删除，应用已停止；本次新增修复未提交，工作区修改 `ListVisitTracker.kt`、`ListVisitTrackerTest.kt` 与 `plan.md`。
