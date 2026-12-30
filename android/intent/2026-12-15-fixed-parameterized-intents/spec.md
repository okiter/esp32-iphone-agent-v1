# Spec: 固定业务意图与动态参数注入体系（含「小红书搜索留痕」）

- Intent: android/intent/2026-12-15-fixed-parameterized-intents/intent.md
- Skills applied: android-design-spec, android-oss-standards, android-privacy-security
- Status: approved
- Reviewed by: Randy

## Requirements

1. **全局移除自由任务输入**：
   - 首页移除 `TaskSection`（自由输入框 + 示例下拉 + 存为意图）、`RecordButton` / `RecordSheet`、旧版自由 `IntentSection`、`SaveIntentDialog`、`SteerRow`、`ContinueRow` 及空闲态自由启动按钮，替换为固定业务意图列表 `PresetIntentSection`。
   - 外部快捷弹窗 `QuickAskDialog` 移除文本输入框，改为纯固定业务意图选择器；`MainActivity` 外部入口（`EntryRequest.Run` / `Continue` / `Retry`）不再直接执行任意自由 `goal` 文本（保留 `BuildConfig.DEBUG` 的 `harnessGoal` 供本地 CLI harness 调试）。
   - 回放页 `ReviewScreen` 移除 `ContinueLine`、`Optimize`、`Save as Intent` 与步骤卡片自由重跑 `rerun`，提供跳回对应业务意图参数页重新配置运行的入口。
2. **数据驱动固定业务意图引擎（`ai.manina.agent.preset`）**：
   - 支持 `TEXT`、`INT`（含 `min..max`）、`MULTILINE_LIST`、`CHOICE` 四种参数类型，支持分组（`group`）、条件显隐与条件必填（`visibleWhenKey` / `visibleWhenValue`）及多种交互样式（`uiStyle`: `chips` / `segmented`），支持 `JSONObject` 序列化/反序列化以扩展内置或 JSON/远程配置模板。
   - 参数校验与渲染：`PresetRenderer` 对当前可见参数执行校验（跳过隐藏项），`validLines` 同时兼容分号 `;` / `；` 与换行符分隔；替换 `{{key}}` 及派生变量，首行输出清晰业务摘要，按数量参数动态计算 `maxSteps = maxOf(maxStepsBase, 25 + count * maxStepsPerUnit)`。
   - 参数持久化：`PresetParamStore` 基于 `KeyValues` 按 `preset.id` 记忆上次参数，支持一键重置默认。
3. **「小红书搜索留痕」（`xhs_search_comment`）v2 扩展规格**：
   - **基础参数**：`keyword`（搜索关键字，必填）、`comment_count`（1–50，必填，默认 5）。
   - **笔记与账号精准过滤（可选，分号 `;` / `；` 或换行分隔，UI 可折叠）**：`title_include`、`title_exclude`、`account_include`、`account_exclude`、`topic_include`；采用「列表初筛 + 详情页复核完整标题/账号/`#话题`」策略，不符则不评论并立即点击 `<` 返回列表跳过（不计入完成条数）。
   - **小红书原生 5 维搜索筛选（可选，UI 默认收起并在收起态显示已选摘要）**：`xhs_sort`（综合/最新/最多点赞/最多评论/最多收藏）、`xhs_note_type`（不限/视频/图文/直播）、`xhs_publish_time`（不限/一天内/一周内/半年内）、`xhs_scope`（不限/已看过/未看过/已关注）、`xhs_distance`（不限/同城/附近）；存在非默认条件时，搜索后展开小红书顶部「全部 ≡」依次点选。
   - **评论内容生成方式**：`comment_mode`（`fixed` 多条固定评论随机/轮换 vs `ai` AI 根据提示结合单篇笔记画面与正文实时生成）、`comments`、`ai_prompt`。
   - **附加互动（无商品项，仅表情）**：`emoji_mode`（`none` 不添加 / `custom_album` 自定义表情）、`emoji_pos`（`1..50`，默认 `1`，表示从手机相册选择第 N 张图片；评论时先输入文字，再点评论框图片图标勾选相册第 N 张图，合并点击红色「发送」）。
   - **拟人速度档位**：`pace`（`human_slow` 慢速拟人 / `standard` 标准拟人）。
   - 执行逻辑：`stepsTemplate` 留空以保留 `RunLoop` 动态 Replan 能力；指令显式包含开屏广告关闭、搜索关键字、筛选条件应用、列表与详情过滤跳过、已评笔记去重、拟人阅读停留、固定轮换或 AI 实时评论、相册图文合并发送、自动 `SWIPE_UP` 翻页、达标 `DONE`、遇登录/验证码/频控立即 `HANDBACK`。
4. **拟人化节拍与风控扩展**：
   - `HumanPacer` 在步间产生 `[minSettleMs, maxSettleMs]` 随机等待，在 `open` 与 `type` 后叠加额外停顿，并在 `TaskService` 中对拟人模式自动关闭高速抢跑 `lookAhead`。
   - `RateLimit.PHRASES` 补充中文社媒验证码与评论受限词（`验证码`、`安全验证`、`滑块验证`、`拼图验证`、`请完成验证`、`评论失败`、`评论受限`、`已被限制`、`禁言`）。
5. **回复一级评论（关键字匹配，可选，默认关闭）**：
   - 参数仅保留：`reply_customers`（BOOL inline switch，默认 `false`）、`reply_keyword_map`（关键字匹配回复，开关开启时必填；每行 `关键字｜回复内容1，回复内容2`，支持全角 `｜`/半角 `|`，多条回复用中英文逗号分隔，格式错误报 `INVALID_FORMAT`）、`reply_max_per_note`（每篇最多回复条数 0–50，默认 1，0=不限）、`reply_max_screens`（最多浏览评论屏数 0–50，默认 3，0=不限）。不再提供目标客户包含/排除词、回复方式选择、固定回复话术池或 AI 回复提示词。
   - 触发时机：仅当某篇笔记主评论发送成功且回复阶段尚未完成时进入回复子流程；进入评论区后只处理一级评论，不处理楼中楼二级回复；主评论发送失败或被跳过的笔记不执行。
   - 关键字匹配：一级评论正文命中 `reply_keyword_map` 中某行关键字时，从该行对应的多条回复内容中随机挑选一条回复；未命中任何映射关键字的评论跳过不回复；多个关键字同时命中时取最长关键字，等长取配置顺序靠前的规则。自动排除带「作者」标识的评论、按左缩进识别为楼中楼的二级回复、纯表情/@ 无实质文字的评论、自己刚发布的主评论（按归一化文本/近似匹配比对）以及本轮已回复过的评论（按归一化文本去重）。
   - 执行逻辑：在评论区向上轻滑逐屏浏览（初始评论区计第 1 屏）；当前屏命中映射关键字的一级评论时由 OCR 定位其「回复」入口（支持 ML Kit 合并的元信息行如「刚刚 四川 回复」「3天前 澳大利亚 回复」，按「回复」子串在行宽中的比例定位点击点，跳过「展开 N 条回复」；找不到则交给视觉模型），打开回复输入框后随机选用该关键字对应的一条回复内容自动输入并发送；发送后继续浏览当前屏或下一屏，达到每篇回复上限/浏览屏数上限/评论区底部/无可回复内容即结束。回复条数单独统计，**不计入** `comment_count` 目标评论条数。
   - 评论区识别：除「条评论 / 全部评论 / 按热度」等标题标记外，多条以「回复」结尾的评论元信息行也视为已进入评论区（避免 OCR 误读「共 N 条评论」标题时停留等待）；打开评论区的语义兜底不再因长指令含「发送」而失效。
   - 结束衔接：回复阶段结束后即时提示模型收起评论区回到笔记详情，再点击左上角 `<` 返回列表继续原有流程；若主评论数已达标，仍须先完成本篇回复阶段再返回列表 DONE。回复输入框/评论区未结束时禁止离开笔记、禁止再次打开底部主评论输入框、禁止重复 TYPE。
   - 风控边界：遇验证码、频控、评论失败提示立即停止交还人工；连续 3 次点击发送仍未生效也停止并交还人工；所有坐标来自 OCR 定位或既有 `LearnedCoordStore` 可信槽位，不新增硬编码坐标。
   - UI 布局：折叠区块「回复一级评论（关键字匹配）」位于「表情」下方、「操作速度档位」上方；收起态显示「当前：未开启（点击展开可设置）」或「已开启 · 关键字：…」；展开后显示开关、关键字匹配回复文本框及每篇回复条数/浏览屏数。
   - 模板渲染：`PresetRenderer` 输出 `reply_customer_header`、`reply_after_send_instruction`、`reply_step5_condition`、`reply_flow_instructions`；开启回复时按上限增加 `maxSteps` 预算；`ListVisitTracker.forPresetGoal` 解析上述回复参数。

## UX & Technical Design

- 界面风格严格沿用 `Theme.kt` 与 `Kit.kt`（`Section`、`ListRow`、`TitleBar`、`BigButton`、`TintedButton`、`BottomBar`），兼容浅色/深色主题与 `minSdk 23`。
- 「回复一级评论（关键字匹配）」整块采用与「小红书搜索筛选」一致的折叠布局（标题栏 + 展开/收起，收起态显示「当前：未开启（点击展开可设置）」或「已开启 · 关键字：…」摘要），展开后才显示开关、关键字匹配回复文本框及上限字段；整块位于「表情」下方、「操作速度档位」上方。
- `PresetIntentScreen` 不提供任何修改 `promptTemplate` 的入口，仅展示只读模板说明、动态参数表单、该意图最近运行记录以及底部直达启动按钮（校验通过后立即保存参数并触发录屏授权启动）。

## Security, Privacy & Compliance

- 无任何新增 Android 权限（`AndroidManifest.xml` 保持零改动）。
- `SecureStore`、`MediaProjection` 每次任务授权、黑屏立即停止（不绕过 `FLAG_SECURE`）、`PayGuard`（支付/删除/不可逆确认）、`Redactor` 日志脱敏及 `AGENTS.md` MIT 归属要求全部保持不变。
- `ReviewScreen` 仍保留 AI 输出举报、trace 导出与模糊截屏开关。

## Flagged Concerns & Policy Conflicts

1. **自动评论与 `prompts/android/app-rules.md` 第 6 条协调**：原规则对公开发帖/评论要求先 `HANDBACK` 确认。`xhs_search_comment` 模板显式声明用户已通过选择该固定业务意图并点击启动完成本次评论授权，因此运行中按目标条数自动发布；同时 `PayGuard` 对付款、删除、账号/密码修改等操作保持绝对拦截。
2. **平台反爬/频控边界**：批量评论可能触发平台滑块验证或操作频繁提示。策略为**绝不尝试绕过验证码**，而是通过默认慢速拟人节奏 + 话术轮换降低机械特征，并由 `RateLimit` 检测风控词立即暂停交还人工。

## Open Questions Carried Forward

- 无（已通过交互原型确认）。

## Acceptance Criteria

- Android 首页、快捷弹窗、运行中及回放页无任何自由任务文本输入框。
- `xhs_search_comment` 参数校验、模板渲染、`maxSteps` 计算、`PresetParamStore` 持久化与 `HumanPacer` 延迟逻辑均有单元测试覆盖。
- 回复一级评论（关键字匹配）的开关显隐校验、关键字格式校验（`INVALID_FORMAT`）、一级评论匹配（映射关键字命中、最长关键字优先、未命中映射跳过、作者标识/楼中楼缩进/纯表情@/自己主评论/已回复去重）、每篇回复上限与浏览屏数上限（含 0=不限）、多条回复随机挑选、发送、评论元信息行识别评论区、回复不计入目标条数、结束后关闭评论区并返回列表均有单元测试覆盖。
- `RateLimit` 新增验证码/禁言拦截词有单元测试覆盖。
- `android/tools/verify.sh --offline` 构建 `assembleOssDebug` 成功且全部单元测试通过。
