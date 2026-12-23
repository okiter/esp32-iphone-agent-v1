# Spec: 界面品牌替换为「新媒体获客助手」（白标，保留 MIT 署名）

- Intent: [intent.md](./intent.md)
- Skills applied: android-design-spec, android-oss-standards, android-privacy-security
- Status: approved
- Reviewed by: randy

## Requirements

### 功能需求（对应 `intent.md`）

**FR-1 统一品牌文案**
- `app_name` 与 `agent_name` 均改为「新媒体获客助手」，英文资源（`values/`）与中文资源（`values-zh/`）都使用该中文名。
- 启动器显示名、窗口/页面标题、欢迎语（如 “Hi, I'm 新媒体获客助手” / “你好，我是新媒体获客助手”）、通知、提示、按钮、错误提示、状态说明、免责声明等所有用户可见文案统一改为新品牌。
- 英文句子允许为语法通顺做最小调整（如把 `Manina` 替换为 `新媒体获客助手` 后微调冠词/所有格），中文句子保持自然通顺。
- 清理 `android/app/src/main/res/values*/strings*.xml` 中所有字符串**值**里的 `Manina`、`Manina AI`、`manina.ai`、`manina`；包括当前可能不可达的 free / account / key / `sd_*` 等文案：改写为通用或新品牌表述，或删除不再引用的字符串资源。
- 保留 `credit` 原文（`Based on ESP32 iPhone Agent by Henry Yuan (MIT).` / `基于 Henry Yuan 的 ESP32 iPhone Agent（MIT）。`）与 `s_ack_app` 原文（`Copyright (c) 2026 Henry Yuan`），二者本身不含 Manina 字样。

**FR-2 免责/隐私相关文案改写**
- 把提及 `Manina's AI service (Holomix, Inc.)`、`Manina AI Free`、`Manina board`、`manina.ai`、`隐私政策` 的说明改写为“新媒体获客助手 + 你在设置中配置的 AI 模型服务商”，与实际数据流向一致，不声称数据不会发送给第三方模型服务商，也不引用已移除的 manina.ai 隐私政策。
- 需要改写的关键字符串（中英文同步）：`disclosure_intro`、`disclosure_2`、`disclosure_3`、`task_consent`、`task_consent_guide`、`s_disclaimer_text`、`s_about_footer`、`s_your_data_footer`、`s_never_list`、`s_device_id*`、`opt_no_model`、`jev_footer`、`err_input`、`err_content`、`err_unavailable`、`err_signin`、`need_sign_in`、`free_*`（改为品牌无关的“免费模型服务”表述）、以及同主题的其余含 Manina 文案（`goal_hint`、`status_secure*`、`miui_popups_off`、`pointer_abs`、`no_board_hint`、`health_saver`、`help_app_limit`、`confirm_money`、`confirm_irreversible`、`why_*`、`ri_not_intent_file`、`entry_stop`、`notif_*`、`s_language_footer*` 等）。举报相关字符串随 FR-8 整体删除。

**FR-3 隐藏 manina.ai 账号/密钥/免费模型服务入口**
- 首次引导（`SetupScreen.kt`）：移除 `Account` 页面，引导流程只保留 Welcome → Board 两步；Welcome 页移除隐私政策链接；Board 页移除“了解板子”（`Links.HARDWARE`）链接；`SetupPage.Account` 不再可达。
- 首页拦截（`ui/HomeScreen.kt` 的 `blocker()`）：品牌版以 `ModelSettings.ownModelReady` 作为模型就绪条件，忽略 `credentials` / `freeEnrolled`；未配置自有模型时显示 `blocker_model`（“选择模型 / Choose a model”）并跳转 `Route.Settings(SettingsPage.Model)`。模型状态 chip 未就绪/点击均进入 `Settings › Model`。
- 所有任务启动路径（首页、`IntentScreen`、`MainActivity.askToStart`）在未配置自有模型时都被拦截；`askToStart` 中“无小板 + 有 credentials 可绕过 blocker”的条件改为要求 `ownModelReady`（且仍保留已同意披露与 `!needsAiConsent` 条件）。
- 设置页（`ui/SettingsScreen.kt`）：移除 `AccountRows`（Account / Sign in / Paste key / Sign out 行）与 `sign_out` 行；`Model` 行在存储的 `provider == Provider.Manina` 时副标题显示 `s_not_set_up`（“未设置 / Not set up”），不再显示 `Manina AI Free`。
- 设置 › 模型（`ui/SettingsModel.kt` / `ui/ModelLists.kt`）：
  - `ProviderListScreen` 不再显示 `Provider.Manina` 行；保留所有自有服务商（OpenAI、Gemini、Qwen、DeepSeek、OpenRouter、OpenRouter free、Imported 工具等）与 `Provider.Others` 自定义端点。
  - 存储的 provider 仍为 `Provider.Manina`（全新安装默认或旧数据）时：Provider 行显示中性文案“未选择 / Not selected”，下方 section footer 提示“请在下方选择模型服务商并填写 API 密钥后开始使用”；不显示账号行、`m_manina_*` 说明、Test/Advanced；点击 Provider 行打开不含 Manina 的服务商列表，选择任一自有服务商后恢复现有配置界面。
  - `providerName(Provider.Manina)` 返回中性文案，UI 任何位置不得出现 `Provider.Manina.title`（“Manina AI Free”）。
  - 不改 `ModelSettings` 默认值、存储键、`Provider` 枚举、`LlmBrain` 选路逻辑；这些属于非目标的后端/数据逻辑。
- 外部入口与弹窗（`MainActivity.kt`、`ui/Dialogs.kt`、`ui/EntryDialogs.kt`）：移除 `KeyDialog`、`KeyOfferDialog`、`keyEntry`/`offeredKey` 状态及 `signIn`/`pasteKey`/`email` 等 UI action；`manina://key` 的 `EntryRequest.Key` 在 `entry()` 中忽略（不弹窗、不保存 key）；`Entry.from` 解析保持原样以保证 `EntryTest` 与深链解析逻辑不回归；`AndroidManifest.xml` 中的 `manina://` scheme 不动（非界面，属非目标残留）。
- 免费线路 UI 状态：`freeEnrolled`、`free_*` 提示、试用水印、`m_free_enrolled` 等不再出现在任何界面；`AppViewModel.freeText` 保留用于编译/错误映射，但文案改为品牌无关。
- 旧数据兼容：升级安装若已存储 `Provider.Manina`/credentials/freeEnrolled，界面按“未配置自有模型”处理并阻止任务启动，直到用户重新选择自有服务商；不主动删除旧凭据（数据清理不在本次范围）。

**FR-4 清理上游社区与服务链接**
- 「关于」页（`ui/SettingsAbout.kt`）：移除 Community 区块（“在 GitHub 上查看源码”、作者 X / `@iamhenryyuan`）、官网（`manina.ai/?from=app`）、硬件购买入口、隐私政策链接、“报告问题”（上游 GitHub issue）与“联系客服”；删除 `bugReport()`、`AUTHOR`、`WEBSITE`、`emailSupport`。保留致谢（Acknowledgements）、免责声明（Disclaimer）、日志（Logs）入口。
- 隐私页（`PrivacyScreen`）：移除隐私政策链接、删除账号（`Links.DELETE_ACCOUNT`）链接、试用设备 ID 区块及其 footer；保留 AI 服务同意/撤回、Jev 同意/撤回、数据保留说明（改写后）、保留运行数据与导出。
- 工具页（`ui/SettingsTools.kt`）：移除“如何制作工具”（指向 `manina.ai/.../docs/tools`）链接，保留工具导入/导出与开关。
- 文件 › 日志（`ui/FilesScreen.kt`）：移除“把日志发给客服”（`Links.SUPPORT_EMAIL`）区块；保留本地日志浏览与既有导出入口。
- 意图导出（`ui/IntentFiles.kt`）：移除“发送给开发者”（`SendIntentContent`，收件人 `intents@manina.ai`）入口；保留 `.intent` 文件分享；`SendIntent.kt` 及 `sd_*` 字符串若不再被引用可删除，或改写为无品牌残留（所有字符串值必须通过 FR-1 的清理检查）。
- 首页更新横幅（`ui/HomeBanners.kt`）：`oss`（非 `play`）构建在 `needsNewerApp` 时不得再打开上游 GitHub releases（`Links.PROJECT/releases`）；改为不可点击的提示横幅（无 Update 动作）或隐藏该横幅；`fw_banner_outdated` 跳转 `Settings › Board` 保持。

**FR-5 图标、logo 与助手头像替换**
- 统一占位品牌素材：**纯色底 `#B8660A`（沿用当前主题强调色）+ 白色“新”字**；尺寸允许时可用“新媒体”字样。风格简洁，后续可整包替换正式素材。
- 替换范围：
  - 启动器图标：`res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png`、`res/mipmap-anydpi-v26/ic_launcher.xml`、`res/drawable/ic_launcher_inset.xml`、`res/drawable-nodpi/ic_launcher_full.png`；
  - 应用内 logo：`res/drawable-nodpi/logo.png`（关于页使用同名资源，不改布局）；
  - 助手头像/表情：`ui/AgentFace.kt` 保留 `AgentFace(mood, modifier, animated)` API 与按 mood 的轻微动效（hop / shake / 呼吸），改为绘制/显示品牌占位图形（圆角方形纯色块 + 白色“新”或“新媒体”字样），不再绘制上游小板角色（黑色圆角板、眼睛、USB-C 口）；
  - 标签页/快捷设置图标：`res/drawable/ic_agent_glyph.xml` 改为单色品牌占位 glyph；
  - 通知小图标：`res/drawable/ic_notification.xml` 当前的 “M” 字形必须替换为白色单色品牌占位 glyph（如“新”字或简化品牌标记）。
- `minSdk 23` 兼容：API 26+ 使用 adaptive icon（背景 `@color/brand_placeholder`，前景为新占位 glyph）；API 23–25 使用各密度 PNG `ic_launcher.png`。不依赖新版 `adaptive-icon` 在低版本生效，不引入新库。
- 新图标/logo 不得复用上游受版权保护的图形素材。

**FR-6 保留法律署名**
- 设置页底部 `version · Android ... \n credit` 保留 `credit` 原文。
- 「关于 › 致谢」第一条项目名由 `Manina AI` 改为 `ESP32 iPhone Agent`，许可证保持 `MIT`，说明保持 `s_ack_app` 原文（含 `Copyright (c) 2026 Henry Yuan`）；其他第三方致谢条目保持不变。
- 仓库根 `LICENSE`、`NOTICE`、`README*.md` 不改动；提交前仍运行 `scripts/check-public.sh`。

**FR-7 可见日志与导出文件清理**
- `Settings › About › Logs` 直接展示本进程 logcat 行；当前 Android `Log` tag 使用 `"Manina"`，需统一替换为新的中性/品牌 tag（建议 ASCII `"NewMediaAgent"`，或统一常量），覆盖 `ui/AppViewModel.kt`、`board/Pointer.kt`、`board/BoardLink.kt`、`board/FirmwareUpdater.kt`、`service/TaskService.kt`、`service/AfterRun.kt`、`service/RecordService.kt`、`service/ShareService.kt`、`service/RemoteLog.kt`、`record/DemoRecorder.kt`、`trial/Trial.kt`、`model/Tools.kt`、`model/Deciders.kt`、`model/AppGuides.kt`、`net/ExtraRoots.kt` 等使用 `"Manina"` 作为 Log tag 的位置；仅改常量字符串，不改日志内容与脱敏逻辑（`DebugLog.redact` 行为与 `SettingsTest` 保持通过）。
- `service/DebugLog.kt` 导出的 zip 文件名由 `manina-logs.zip` 改为 `newmedia-logs.zip`（或 `logs.zip`），分享面板不再显示 Manina 字样。

**FR-8 移除应用内 AI 输出举报功能（owner 批准的隐私安全策略例外）**
- 移除运行/步骤/计划/回放中的全部 `Report` 入口与实现：`ui/HomeScreen.kt` 的 `HomeActions.report`、`RunOptions` 的 `report` 菜单项与 `ReportTarget` 参数；`ui/ReviewScreen.kt` / `ui/ReviewParts.kt` 的举报图标/菜单/回调；`ui/Dialogs.kt` 的 `PlanDialog(onReport=…)`、`ReportTarget`、`ReportDialog`、`ReportSentDialog`；`ui/Root.kt` 的 `RootActions.report`。
- `MainActivity.kt`：移除 `reporting`/`sentId`/`report()`/`shotFor()`（若无其他引用）、`emailReport`、`emailSupport`、`email`、`deviceLine`（若无其他引用）、`Report`/`ReportDialog`/`ReportSentDialog`/`ReportTarget` 相关 import 与 Compose 渲染；`RootActions`/`HomeActions` 构造同步去除 `report`。
- `ui/AppViewModel.kt`：移除 `sendReport`、`sentId` 与 `ai.manina.agent.api.Report` import；`api/ApiClient.kt` 移除 `report()`；删除 `api/Report.kt`（如无其他引用）；删除 `api/Report.kt` 的 `emailBody` 等实现。
- 删除相关字符串：`report`、`report_*`、`report_subject`、`report_thanks`、`report_id`；`s_report_bug`/`s_bug_footer` 随关于页一起移除；若 `demo_off_here` 仅用于举报则一并删除。
- 该改动与 `android-privacy-security` 第 5 条“保留应用内 AI 输出举报”冲突，已由 owner 于 2026-12-22 明确批准移除整个举报功能（见 Flagged Concerns #3）；共享 `main` 下 `play` flavor 也同步移除举报入口（见 Flagged Concerns #4）。

**FR-9 Prompt 自身 App 名称同步（owner 批准的最小例外）**
- 仅修改 `prompts/android/app-rules.md` 第 1 行的自身 App 名称：将 `Manina AI` 改为 `新媒体获客助手`（两处：`Never interact with the 新媒体获客助手 app (this agent itself)` 与 `If the screen shows 新媒体获客助手, use HOME.`），使模型能识别并避开改名后的自身界面。
- 不改该 prompt 其他规则，不改其他 `prompts/android/*.md`，不直接编辑 `android/app/build/generated/promptAssets/`（由 Gradle `copyPrompts` 生成）。

### 非功能需求
- 目标 `oss` flavor：`minSdk 23`、`targetSdk 36`；不破坏 `play` flavor 编译。
- 遵循现有 Compose Material 3 / `ui/` 组件模式（`Section`、`ListRow`、`SubPage`、`Alert` 等），不新增第三方依赖。
- 不新增或修改任何 Android 权限；不改变 `MediaProjection` 每次任务授权、黑屏停机、`PayGuard`、`SecureStore`、`Redactor`、AI consent 逻辑。
- 离线/无网络行为不变；模型配置、测试连接、错误提示行为不变。
- 不修改固件、iOS、后端接口、默认 API 地址、包名 `ai.manina.agent`；`prompts/android/` 仅按 FR-9 修改 `app-rules.md` 第 1 行。

## UX & Technical Design

### 1. 首次引导与首页拦截流程

**首次引导（`SetupScreen`）**
- 页面序列：`Welcome`（披露与同意）→ `Board`（配对小板，可选 demo）；删除 `Account` 页面与分页圆点中的对应项（仅 2 页）。
- Welcome 页：新品牌头像 + `welcome_title`（“Hi, I'm 新媒体获客助手” / “你好，我是新媒体获客助手”）+ `welcome_msg`（保持原意，可按新品牌微调）；披露列表按 FR-2 更新；删除底部隐私政策可点击文本。
- Board 页：删除“了解板子”可点击文本（`get_board` / `Links.HARDWARE`），保留“没有小板？试用演示”`demo_try` 入口；配对、权限、校准跳转逻辑不变。

**首页（`HomeScreen`）**
- `blocker(vm)` 判定顺序（`demo` 时始终无拦截）：
  1. `!disclosureAccepted` → `blocker_disclosure` → 打开 Setup Welcome；
  2. `!ownModelReady` → `blocker_model` → 打开 `Route.Settings(SettingsPage.Model)`；
  3. `needsAiConsent(vm)` → `blocker_ai_consent` → 打开 `Settings › Model`；
  4. `boardAddress == null` → `blocker_board` → Setup Board；
  5. `needsCalibration` → `blocker_calibrate` → 校准页。
- `ownModelReady` 取 `ModelSettings.of(app.store).ownModelReady`（即 `provider != Provider.Manina && isConfigured && model`）。不再引用 `credentials != null`、`freeEnrolled`、`BuildConfig.ACCOUNTS` 分支。
- 模型状态 chip（`chip_model`）：就绪判定 = `ownModelReady && !needsAiConsent(vm)`；未就绪或点击都打开 `Settings › Model`；不再跳转 `Setup(Account)`。
- Hero 问候语条件 `greet_no_board` 由 `vm.credentials != null` 改为 `ownModelReady`（无小板且模型已配置时显示）。
- `MainActivity.askToStart` 的 blocker 例外条件仅允许 `noBoard && boardAddress == null && ownModelReady && disclosureAccepted && !needsAiConsent(vm)`，避免旧 credentials 绕过模型配置。

**错误/空状态**
- 未配置模型时：首页底部显示 `blocker_model` 警告行；点按或点模型 chip 进入模型设置。
- 模型页处于 `Provider.Manina`（未选择）时：Provider 行可点；下方 footer 提示选择服务商；不显示 Test/Advanced/密钥字段；无加载状态（不请求 `GET /models`）。
- 选择自有服务商后沿用现有加载/错误/空状态（`modelsError`、`EmptyState`、`m_none_loaded` 等）不变。

### 2. 设置 › 模型（`SettingsModel.kt` / `ModelLists.kt`）

- 新增字符串：
  - `m_provider_unset`：`Not selected` / `未选择`
  - `m_provider_unset_hint`：`Choose a model provider below and enter its API key to start.` / `请在下方选择模型服务商并填写 API 密钥后开始使用。`
- `ProviderListScreen`：删除 `if (!configuredOnly) Section { ProviderRow(Provider.Manina, ...) }` 区块；其余分类（推荐/更多/自定义端点）与空态逻辑不变。
- `ModelSettingsScreen`：
  - Provider 行显示 `providerName(prov)`；`providerName` 对 `Provider.Manina` 返回 `m_provider_unset`（其他不变）。
  - `when (prov)` 的 `Provider.Manina` 分支只渲染一个中性提示 footer（`m_provider_unset_hint`），不渲染 Account 行/`m_manina_footer*`；不显示 `m_manina_subtitle`。
  - `view.own`（`provider != Provider.Manina`）逻辑保持不变；自有服务商配置、Test Connection、Advanced、Tools、AIConsent 均不变。
  - 当 `prov != Provider.Manina` 且尚未配置时，保持现有字段/错误展示。
- `SettingsScreen` Model 行副标题：`provider == Provider.Manina` 显示 `s_not_set_up`；否则保持 `m.model().ifEmpty { m.provider.title }`。
- 不改 `ModelSettings.provider` 默认值、`Provider.of(null)` 回退值、存储键和 `LlmBrain` 分支；不得调用 manina.ai 的模型/账号接口（UI 不再提供入口）。

### 3. 设置页、关于页、隐私页、工具/文件/导出/横幅

| 位置 | 移除 | 保留 / 调整 |
| --- | --- | --- |
| 设置首页 `SettingsScreen` | `AccountRows`（Account / Sign in / Use a Manina key / Sign out）、`sign_out` 行 | 语言、Model、Board、Calibration、Runs 开关、Diagnostics、Developer、重新安装引导、Privacy、About、底部 `version + credit` |
| 关于 `SettingsAbout.kt` | Community 区块（GitHub、作者 X）、Website、About the board、Privacy policy、Report a bug（GitHub issue）、Contact support；`AUTHOR`/`WEBSITE`/`bugReport()` | 顶部 logo + `app_name` + version + firmware；Ack、Disclaimer；Logs；updated `s_about_footer` |
| 致谢 `AcknowledgementsScreen` | 条目名 `Manina AI` | 条目名 `ESP32 iPhone Agent`，许可证 `MIT`，说明 `s_ack_app` 原文；其他第三方条目不变 |
| 隐私 `PrivacyScreen` | Privacy policy 链接、Delete account 链接、trial Device ID 区块及 footer | AI 服务允许/撤回（`s_ai_footer`）、Jev 同意/撤回、Your data（改写后 footer/`s_never_list`）、Keep run data + 导出 |
| 工具 `SettingsTools.kt` | “How to Make a Tool” 外部链接（manina.ai docs） | Tools 列表、导入/导出、密钥对话框 |
| 文件 › 日志 `FilesScreen.kt` | `LogsSendSection`（发给 `Links.SUPPORT_EMAIL`）、`files_logs_footer` 中的收件人地址 | 文件浏览/搜索/新建/导入/导出；`About › Logs` 的本地导出与日志内容 |
| 意图导出 `IntentFiles.kt` / `SendIntent.kt` | “Send to Developer” 单意图邮件入口及其 `sd_*` 文案（如无引用则删代码/字符串） | `.intent` 文件分享、步骤/截图选项 |
| 首页更新横幅 `HomeBanners.kt` | 非 `play` 构建指向 `${Links.PROJECT}/releases` 的 Update 跳转 | 固件过期横幅（跳 Settings›Board）；`needsNewerApp` 在非 play 改为不可点击提示或隐藏 |
| 启动引导 / 设置动作 | `SetupActions.signIn`/`pasteKey`/`openUrl` 中不再需要的入口；`SettingsActions.signIn`/`pasteKey`/`email`；`MainActivity` 的 `keyEntry`/`offeredKey`/`emailSupport` | `openUrl` 仍供自有服务商 key 链接、Jev/TypeSafe 等使用 |

### 4. 设置页动作与导航签名调整

- `SetupActions` 精简为 `findBoard`、`pairedBoards`、`pick`（若 Welcome/Board 不再使用 `openUrl` 则移除）；同步 `MainActivity` 构造。
- `SettingsActions` 移除 `signIn`、`pasteKey`、`email`；保留 `openUrl`、`language`、`notifications`、`findBoard`、`withBluetooth`、`shareScreen`；同步 `MainActivity` 构造与所有调用处。
- `MainActivity.entry()`：`EntryRequest.Key` 分支不再写 `offeredKey`、不保存 key、不弹窗（可静默返回 `home()`）；删除 `KeyDialog`/`KeyOfferDialog` 的 Compose 渲染与 `keyEntry`/`offeredKey` 状态；`Entry.from`/`EntryTest` 的 `manina://key` 解析测试保持通过（仅 UI 不响应）。
- 举报移除（FR-8）：删除 `MainActivity` 的 `reporting`/`sentId`/`report()`/`shotFor()`/`emailReport`/`emailSupport`/`email`/`deviceLine`（确认无其他引用后）及对应 import；`HomeActions`/`RootActions` 不再有 `report`；`ReviewScreen`/`ReviewParts`/`PlanDialog`/`Dialogs.kt`/`AppViewModel`/`ApiClient` 的举报代码与调用一并移除；`api/Report.kt` 删除。
- `AppViewModel`：保留 `signIn`/`saveKey`/`signOut`/`credentials`/`freeEnrolled` 等非 UI 逻辑以防破坏编译与其他 flavor，但界面不再引用；`AppViewModel.signIn` 中 debug 日志 tag 同步改新 tag（FR-7）。`acceptDisclosure` 仍调用 `app.trial.ensure()`（`oss` 的 `Attestors.create` 返回 `null`，`Trial.available=false`，不会联网；不改该逻辑）。
- Prompt：按 FR-9 仅更新 `prompts/android/app-rules.md` 第 1 行。

### 5. 文案替换规则与建议文案

**规则**
- 机械替换：`Manina AI` / `Manina` / `manina.ai` 在用户可见句中替换为「新媒体获客助手」并做最小语法调整；英文文件中避免出现不通顺的所有格/主谓不一致。
- 涉及模型/服务商/隐私/免责的句子按 FR-2 改为“你在设置中配置的 AI 模型服务商”，不保留 `Holomix, Inc.` 或 manina.ai 服务描述。
- 所有 `strings*.xml` 字符串值中不得含 `Manina` / `manina.ai`（大小写不敏感）；XML 注释同步清理。
- 移除 UI 后不再引用的字符串可删除；仍被代码引用的字符串（如 `free_*` 被 `AppViewModel.freeText` 引用、`blocker_model`、`s_not_set_up` 等）必须保留并改写为合规文案。

**建议文案（Stage 3 可直接采用；owner/法务可在审阅时调整）**

| Key | 中文 (`values-zh`) | 英文 (`values`) |
| --- | --- | --- |
| `app_name` / `agent_name` | 新媒体获客助手 | 新媒体获客助手 |
| `welcome_title` | 你好，我是新媒体获客助手 | Hi, I'm 新媒体获客助手 |
| `tagline` | 告诉新媒体获客助手要做什么，一块小板子替你在这台手机上点按和打字。 | Tell 新媒体获客助手 what to do. A small board taps and types on this phone for you. |
| `disclosure_intro` | 运行任务时，新媒体获客助手会： | When you run a task, 新媒体获客助手: |
| `disclosure_2` | 把这些截图和你的任务发送到你在设置中配置的 AI 模型服务商来决定每一步。截图可能包含消息、姓名、账号信息或屏幕上的任何内容；这些数据的保存时长与删除方式以该服务商的隐私政策为准； | sends those screenshots and your task to the AI model provider you configured in Settings to decide each step. Screenshots can show messages, names, account details or anything else on your screen. How that provider stores or deletes them is governed by its privacy policy; |
| `disclosure_3` | 通过你的小板执行每一步，像蓝牙鼠标和键盘一样（没有小板时，只展示每一步由你来做）。 | performs each step through your board, like a Bluetooth mouse and keyboard (or, without a board, shows each step for you to do). |
| `task_consent` | 任务运行期间，你共享画面的截图会发送到你在设置中配置的 AI 模型服务商，你的小板也会点按和输入。Android 接下来会让你选择要共享的画面。 | Screenshots of what you share will be sent to the AI model provider you configured while the task runs, and your board will tap and type. Android will ask you to choose what to share next. |
| `task_consent_guide` | 任务运行期间，你共享画面的截图会发送到你在设置中配置的 AI 模型服务商；你点击每一步即可。Android 接下来会让你选择要共享的画面。 | Screenshots of what you share will be sent to the AI model provider you configured while the task runs. 新媒体获客助手 only shows the steps; you tap them. Android will ask you to choose what to share next. |
| `s_disclaimer_text` | 新媒体获客助手是实验性软件，会自行操作这台手机。它可能点错、发送消息、更改设置、购买东西或删除数据。运行时请看着它，发现不对就停止。你的屏幕截图会发送到你在设置中配置的 AI 模型服务商。使用风险由你自行承担；作者不对任何损失或损害负责。 | 新媒体获客助手 is experimental software that controls this phone on its own. It can tap the wrong thing, send messages, change settings, buy things or delete data. Watch it while it runs and stop it if anything looks wrong. Screenshots of your screen are sent to the AI model provider you configured in Settings. You use it at your own risk; the authors accept no liability for any loss or damage. |
| `s_about_footer` | 除了任务运行时发给你在设置中配置的 AI 模型服务商的请求，没有数据离开这台手机。 | No data leaves this phone except the requests to the AI model provider you configure in Settings while a task runs. |
| `s_your_data_footer` | 这台手机上的运行历史永远不会上传。任务运行时发送的内容只会发给你允许的 AI 服务（以及开启时的 Jev）；导出的内容均已脱敏：去掉密钥和 IP、隐藏输入文字、截图顶部涂黑。 | The run history on this phone is never uploaded. What a run sends while it works goes only to the AI service you allow (and to Jev, when it is on). An export is redacted: secrets and IP addresses removed, typed text hidden, the top of every screenshot blacked out. |
| `s_never_list` | API 密钥、Base URL、通讯录、位置 | API keys, base URL, contacts, location |
| `opt_no_model` | 使用 AI 优化需要你自己的通用模型：请在 设置 › 模型 中添加自己的服务商。 | Optimize with AI needs your own general model. Add a provider in Settings › Model. |
| `jev_footer` | 步骤会直接用你的密钥从这台手机发到 TypeSafe；本 App 不会收到这些步骤。密钥只保存在这台手机上，并已加密。 | Steps go straight from this phone to TypeSafe on your key; this app does not receive them. The key stays on this phone, encrypted. |
| `err_input` | 模型服务商拒绝了这次请求。请检查 设置 › 模型 中的配置后重试。 | The model provider refused the request. Check Settings › Model and try again. |
| `err_content` | 模型服务商的内容过滤拒绝了这次请求。请更换任务内容，或这一步自己操作。 | The model provider's content filter refused this request. Change the task, or do this part yourself. |
| `err_unavailable` | 模型服务暂时不可用（%1$s）。请稍等几分钟再试。 | The model service is unavailable right now (%1$s). Try again in a few minutes. |
| `need_sign_in` | 请先在 设置 › 模型 中配置模型服务商。 | Set up a model provider in Settings › Model first. |
| `err_signin` | 模型服务验证失败。请在 设置 › 模型 中检查 API 密钥，然后重试。 | The model service sign-in failed. Check your API key in Settings › Model, then try again. |
| `s_acknowledgements` 首条 | `ESP32 iPhone Agent` / `MIT` / `s_ack_app` | 同左 |
| `credit` | 原文：基于 Henry Yuan 的 ESP32 iPhone Agent（MIT）。 | 原文：Based on ESP32 iPhone Agent by Henry Yuan (MIT). |

- `free_*` 文案统一去掉品牌名与“登录 manina.ai”引导，改为“免费模型服务当前不可用，请选择你自己的模型服务商”这类中性表述；`m_manina_subtitle`/`m_manina_footer*`、`entry_key_*`、`account_msg`、`key_*`、`sign_in`、`paste_key`、`using_key` 等随 UI 移除而删除或改写。
- 举报相关文案（`report`、`report_*`、`report_subject`、`report_thanks`、`report_id`）随 FR-8 删除；错误文案不再引导用户“点 报告”。
- `strings_intents.xml` 的 `sd_promise` / `sd_body` 等：若保留 `SendIntent.kt` 则改写为新品牌；若移除该页则连同字符串删除，确保值中无 `Manina`/`manina.ai`。
- 英文语法允许最小调整；上面英文表格中的品牌名按用户要求保持中文「新媒体获客助手」。

### 6. 图标与占位素材实现

- 新增 `res/values/colors_brand.xml`（或并入现有 color 资源）：
  - `<color name="brand_placeholder">#B8660A</color>`（浅色主题 accent；如需深色可扩展，但启动器固定该色）。
- 启动器：
  - `res/mipmap-anydpi-v26/ic_launcher.xml`：`<background android:drawable="@color/brand_placeholder"/>`；`<foreground android:drawable="@drawable/ic_brand_mark"/>`（新占位 glyph，白色“新”字或简化标记，带安全区内边距）；删除/替换旧 `ic_launcher_inset`/`ic_launcher_full.png` 引用。
  - API 23–25：重新生成 `mipmap-mdpi/hdpi/xhdpi/xxhdpi/xxxhdpi/ic_launcher.png`：纯色 `#B8660A` 方形 + 白色“新”字（居中，足够对比度）；建议使用一次性脚本生成后提交静态 PNG，不在构建期引入新依赖。
- `res/drawable-nodpi/logo.png`：替换为同款占位品牌图（例如 192×192 圆角方形 + 白字）；`SettingsAbout` 继续用 `R.drawable.logo`。
- `ui/AgentFace.kt`：保留 `Mood` 枚举与 `AgentFace(mood, modifier, animated)` 签名；内部改为纯色圆角方形 + 白色“新”（或“新媒体”）文字（可用 Compose `Box` + `Text` 或 Canvas 绘制），保留 `Mood.Acting/Success` hop、`Mood.Failure` shake、`Mood.Sleeping` 等状态的最低限度动效；删除上游板子外形/眼睛/USB-C 绘制代码。
- `res/drawable/ic_agent_glyph.xml`：更新为单色占位品牌 glyph（25×25 viewport，可被 TabBar `Icon` tint 着色）；不再绘制上游角色。
- `res/drawable/ic_notification.xml`：更新为白色单色（`#FFFFFFFF`）占位品牌 glyph，去掉“M”笔画；用于通知与 Quick Settings tile，确保小图标为透明底白色图形。

### 7. 代码触点汇总

- 资源：`android/app/src/main/res/values/strings.xml`、`strings_ui.xml`、`strings_intents.xml`、`strings_presets.xml`、`strings_review.xml`、`strings_demo.xml` 及 `values-zh/` 对应文件；`res/values/themes.xml` 的主题名 `Theme.Manina` 为内部标识不改（非用户可见）。
- 图标/颜色：见第 6 节资源路径。
- Kotlin UI：`ui/SetupScreen.kt`、`ui/HomeScreen.kt`、`ui/SettingsScreen.kt`、`ui/SettingsModel.kt`、`ui/ModelLists.kt`、`ui/SettingsAbout.kt`、`ui/SettingsTools.kt`、`ui/FilesScreen.kt`、`ui/IntentFiles.kt`、`ui/SendIntent.kt`、`ui/HomeBanners.kt`、`ui/AgentFace.kt`、`ui/Dialogs.kt`、`ui/EntryDialogs.kt`、`ui/AppViewModel.kt`（仅 UI 条件/字符串映射）、`MainActivity.kt`（actions/深链/UI 状态/日志 tag）。
- 日志 tag 常量：FR-7 列出的服务/模型/板子文件（仅改 tag 字符串，不改行为）。
- 不改：`AndroidManifest.xml`、`api/Env.kt`（`Links` 常量保留）、`api/Auth.kt`、`trial/Trial.kt` 逻辑、`model/Providers.kt` 枚举与默认值、`model/LlmBrain.kt`、除 `prompts/android/app-rules.md` 第 1 行外的 `prompts/android/*`、`LICENSE`/`NOTICE`/`README*`、`android/app/build.gradle.kts`。

### 8. 测试计划

- 新增 `android/app/src/test/java/ai/manina/agent/BrandStringsTest.kt`（纯 JVM）：
  - 扫描 `src/main/res/values*/strings*.xml` 的所有 `<string ...>` 值（忽略 XML 注释），断言不区分大小写不含 `manina`；
  - 断言中英文资源中 `app_name` 与 `agent_name` 均为 `新媒体获客助手`；
  - 断言 `credit` 含 `ESP32 iPhone Agent`、`Henry Yuan`、`MIT`，`s_ack_app` 含 `Copyright (c) 2026 Henry Yuan`。
  - 测试定位文件时以模块目录为基准（Gradle 单测工作目录为 `android/app`；找不到资源目录时测试显式失败）。
- 现有单测保持通过，尤其 `EntryTest`（`manina://` 解析保留）、`SettingsTest`（`DebugLog.redact` 行为不带品牌逻辑）。
- 手工/模拟器走查（Stage 4）：
  - 全新安装：启动器名与图标为新品牌；引导仅 Welcome→Board；无隐私政策/了解板子链接；首页出现“选择模型”拦截 → 模型页无 Manina 服务商，可选 OpenAI/Gemini/自定义端点并完成配置、Test Connection、同意页；配置后可进入运行流程。
  - 旧数据（预先写入 `llm_provider=manina` + 旧 credentials）：首页仍显示“选择模型”，不能绕过启动任务；在模型页 Provider 显示“未选择”，选择自有服务商后恢复可用。
  - 设置/关于/隐私/工具/文件/意图导出页：无 Manina/manina.ai 文案、无上游链接、无死按钮；关于页保留 `credit`、致谢首条 `ESP32 iPhone Agent · MIT · Copyright (c) 2026 Henry Yuan`、Disclaimer、Logs；`About › Logs` 行与导出 zip 名无 Manina。
  - 图标检查：启动器、关于 logo、首页/引导头像、Tab glyph、通知小图标均无上游角色/“M”标志。
  - 运行中/步骤/计划/回放中不再有 `Report` 图标、菜单项或 `ReportDialog`；无举报邮件/接口调用。
  - `prompts/android/app-rules.md` 第 1 行自身 App 名称为「新媒体获客助手」，其余 prompt 文件无改动。
- `android/tools/verify.sh --offline` 通过（`assembleOssDebug` + `testOssDebugUnitTest` + `scripts/check-public.sh`）；另行执行 `./gradlew assemblePlayDebug`（或 `:app:compilePlayDebugKotlin`）确认 `play` 编译通过。

## Security, Privacy & Compliance

- **权限**：不新增/修改任何权限；`AndroidManifest.xml` 保持零改动（`manina://` intent-filter 也不改），禁止 `AccessibilityService`、`QUERY_ALL_PACKAGES`、`SYSTEM_ALERT_WINDOW`、`REQUEST_INSTALL_PACKAGES` 等。
- **凭据与敏感数据**：自有模型 API Key 仍只通过 `api/SecureStore.kt`（Android Keystore）保存；移除 Manina 登录/密钥 UI 不触及 `SecureStore`、`Redactor`、`DebugLog.redact`、`AIConsent` 逻辑；不记录密钥/令牌/PII；日志 tag 改名不改变日志内容与脱敏规则。
- **屏幕捕获与受保护内容**：`MediaProjection` 仍仅在每次任务用户同意后由 `TaskService` 前台服务运行；黑屏/受保护页面立即停机逻辑完全不变（`capture/`、`run/` 未改）。
- **不可逆/支付动作**：`act/PayGuard.kt`、确认拦截与用户暂停/停止/接管控制保留不变；不改运行控制逻辑。应用内 AI 输出举报按 owner 批准（2026-12-22）整体移除，属对 `android-privacy-security` 第 5 条的显式例外（见 Flagged Concerns #3）。
- **错误显式呈现**：保留 `AppViewModel.describe` / `freeText` 的错误映射与错误提示，不新增静默重试或循环重试；改写后的错误文案仍明确说明原因与下一步（检查 API Key、更换任务内容、稍后重试等）。
- **隐私文案准确性**：`disclosure_*`、`task_consent*`、`s_disclaimer_text`、`s_about_footer` 等不再声称使用 Manina/Holomix 服务或将截图交给“我们”，而是如实说明发送给用户在设置中配置的 AI 模型服务商；具体逐字文案需 owner/法务审阅（Flagged #6）。`s_your_data_footer` 删除 “Manina AI Free keeps its own record” 说明，避免与实际不符。
- **MIT 归属与公开仓库**：保留 `Copyright (c) 2026 Henry Yuan`、`LICENSE`、`NOTICE`、`README*`；界面保留 `credit` 与致谢页版权声明；不使用 `git add -A`，不提交密钥/keystore/store-only 文件；提交/推送前 `scripts/check-public.sh`。对外演示/视频/帖子仍应按 `AGENTS.md` 注明 `Based on ESP32 iPhone Agent by Henry Yuan`。

## Flagged Concerns & Policy Conflicts

1. **MIT 归属 vs 隐藏出处（已在 intent 确认边界）**：按要求保留 `credit` 与致谢页 `Copyright (c) 2026 Henry Yuan`，因此界面仍显示的 `ESP32 iPhone Agent by Henry Yuan (MIT)` 会让用户识别上游开源项目；这是 MIT 许可证与 `AGENTS.md` 的硬性要求，不可删除。本次只做界面品牌替换，不承诺“完全无法得知出处”。
2. **Prompt 自识别规则与新品牌不一致（已解决）**：`prompts/android/app-rules.md` 第 1 行原写 “Never interact with the Manina AI app (this agent itself) ... If the screen shows Manina AI, use HOME.”。界面改名后模型可能无法识别自己的新界面而误操作自身 App。owner 于 2026-12-22 批准最小例外：仅将该行自身 App 名称同步改为「新媒体获客助手」（FR-9），其他 prompt 内容不变。
3. **应用内 AI 输出举报 vs 移除客服/上游服务（owner 已决定移除整个举报功能，策略例外）**：`android-privacy-security` 第 5 条要求保留应用内 AI 输出举报；但举报后端 `app.api.report` 指向 manina.ai 的 `/api/reports`，失败兜底邮件地址 `Links.SUPPORT_EMAIL = support@manina.ai` 会暴露上游地址。owner 于 2026-12-22 明确选择“移除整个举报功能”（FR-8），接受该策略例外。**风险**：Play AI-generated content policy 若要求应用内举报，共享 `main` 改动会让 `play` 也失去举报入口；发布 `play` 前需重新评估或恢复/另设举报渠道。
4. **共享 `main` 源集影响 `play` flavor（owner 已接受）**：owner 于 2026-12-22 接受界面/资源改动在 `android/app/src/main/` 共享源集实施；`play` 会一并获得新品牌界面、隐藏 Manina AI Free/账号入口并移除举报入口（`play` 仍可配置自有模型，且必须编译通过）。如后续要求 `play` 保持原界面/Manina AI Free/举报功能，需改为 `oss` flavor 资源覆盖 + flavor 专用开关或另行恢复。
5. **非界面残留标识与旧数据（本次非目标）**：以下不会在本次改动中移除：包名/applicationId `ai.manina.agent`、`manina://` scheme 与内部包路径、`Provider.Manina` 枚举/默认值（`Provider.of(null)`）及未改动的 `Auth`/`ApiClient`/`Env`/`Links` 常量、`LlmClient` 的 `User-Agent: manina-android/…` 与 OpenRouter `HTTP-Referer`/`X-Title`、`RunShare.ROOT = "Manina-runs"` 导出 zip 内根目录、剪贴板 label `"Manina"`（`board/Board.kt`、`service/TaskService.kt`）、`Theme.Manina` 资源名、`prompts/android/` 中除 FR-9 外的其他内容、iOS/固件。旧安装已存于 `SecureStore` 的 Manina 账号/密钥与 `Provider.Manina` 不会被主动删除（UI 仅阻止继续使用）；如需彻底清除需另开 intent。
6. **免责声明/隐私文案法务审阅（owner 已接受建议文案）**：owner 于 2026-12-22 确认采用第 5 节建议文案（通用服务商表述，移除 Manina/Holomix/manina.ai）；实现时逐字采用表格文案，后续如需法务调整可随时修改字符串资源。
7. **`play` 后台试用路径**：`AppViewModel.acceptDisclosure()` 仍调用 `app.trial.ensure()`；`oss` 的 `Attestors.create` 返回 `null`，`Trial.available = false`，`ensure()` 直接返回 `Unsupported`，不会联网；`play` 仍可能有试用注册行为（属既有逻辑，本次不改）。

## Open Questions Carried Forward

**已在设计阶段确定**
- 品牌名与助手名：统一为「新媒体获客助手」，中英文界面均使用该中文名；英文句子允许最小语法调整。
- 关于/隐私/客服/上游 GitHub/官网/硬件/隐私政策/报告 bug/工具文档/日志邮件/意图分享邮件/非 play 更新链接：全部从界面移除，不编造替代地址。
- 免责声明/同意文案：改为“你在设置中配置的 AI 模型服务商”的通用表述（建议文案见第 5 节）。
- 致谢页第一条：项目名改为 `ESP32 iPhone Agent`，保留 MIT 与 `Copyright (c) 2026 Henry Yuan`。
- 占位图标风格：纯色底 `#B8660A` + 白色“新”字（或“新媒体”字样），API 23 兼容 PNG + API 26 自适应图标。
- 可见日志：Android Log tag `"Manina"` 改为中性 tag，导出文件名 `manina-logs.zip` 改名。

**owner 已确认（2026-12-22）**
- Flagged #2：允许最小例外，`prompts/android/app-rules.md` 第 1 行自身 App 名称同步改为「新媒体获客助手」。
- Flagged #3：移除整个应用内 AI 输出举报功能（Report 菜单/弹窗/后端提交/邮件兜底及相关文案），记为 `android-privacy-security` 第 5 条的 owner 批准例外。
- Flagged #4：接受 `main` 共享改动同时影响 `play` flavor 界面（保证编译通过）。
- Flagged #6：采用第 5 节建议的免责/隐私/同意文案。

**剩余待确认**
- 无（Stage 3 如遇逐字文案或实现细节差异，按变更同步到本 spec）。

## Acceptance Criteria

1. **构建与测试**：
   - `android/tools/verify.sh --offline` 输出 `VERIFY SUCCEEDED: ...`（`assembleOssDebug` + `testOssDebugUnitTest` 全绿 + `scripts/check-public.sh` 通过）；
   - `./gradlew :app:assemblePlayDebug`（或等价编译任务）成功，`play` flavor 编译不破坏。
2. **资源审计（`BrandStringsTest` 自动化）**：
   - 所有 `android/app/src/main/res/values*/strings*.xml` 中 `<string>` 值不区分大小写均不含 `manina`；XML 注释也不同步残留；
   - 中英文 `app_name`、`agent_name` 均为 `新媒体获客助手`；
   - `credit` 与 `s_ack_app` 原文保留，`LICENSE`、`NOTICE`、`README*.md` 无 diff。
3. **界面走查**：
   - 启动器显示「新媒体获客助手」，图标为纯色底+“新”占位图；应用内 logo、`AgentFace` 头像、Tab glyph、通知小图标均无上游角色/“M”标志。
   - 首次引导仅 Welcome→Board 两步，无 Account 页、无隐私政策/了解板子链接；欢迎语与新品牌一致。
   - 全新安装（或 `llm_provider=manina` 旧数据）首页底部显示 `blocker_model`，点按/模型 chip 打开 `Settings › Model`；服务商列表无 `Manina AI Free`；选择自有服务商并配置 key/base URL/model/同意后可正常通过 blocker 并启动任务。
   - 设置页无 Account/Sign in/Paste key/Sign out 项；Model 行未配置时显示“未设置/Not set up”；关于页仅保留致谢/免责声明/日志等，无 GitHub/作者 X/官网/硬件/隐私政策/报告 bug/联系客服入口；隐私页无隐私政策、删除账号、设备 ID 区块；工具页无 manina.ai 文档链接；文件›日志无发给 support@manina.ai 的入口；意图导出无发邮件给开发者入口；非 play 更新横幅不跳转上游 GitHub。
   - 关于 › 致谢第一条显示 `ESP32 iPhone Agent · MIT · Copyright (c) 2026 Henry Yuan.`；设置页底部 `credit` 保留；Disclaimer/同意文案为“已配置的 AI 模型服务商”表述且不含 Manina/Holomix/manina.ai。
   - `Settings › About › Logs` 显示行与 `Export all logs` 产生的文件名不含 `Manina`/`manina`；现有 `SettingsTest` 脱敏断言通过。
   - 运行/步骤/计划/回放中不再有 `Report` 图标、菜单项、`ReportDialog`/`ReportSentDialog`；无举报提交和邮件兜底代码；`api/Report.kt` 已删除或无引用；错误文案不再引导“点 报告”。
   - `prompts/android/app-rules.md` 第 1 行自身 App 名称为「新媒体获客助手」，其他 prompt 文件无改动。
   - Android 返回键/导航无死路：移除页面后不再能从任何按钮/深链进入 Account、Key 对话框或 Manina 链接页（`manina://key` 静默忽略，解析单测仍通过）。
4. **静态与合规检查**：
   - `AndroidManifest.xml`、`LICENSE`、`NOTICE`、`README*.md` 无改动；除 `prompts/android/app-rules.md` 第 1 行外 `prompts/android/*` 无改动；无新增权限/依赖/密钥文件。
   - UI 代码与 `MainActivity` 不再引用 `Links.PROJECT` / `Links.PRIVACY` / `Links.HARDWARE` / `Links.DELETE_ACCOUNT` / `Links.SUPPORT_EMAIL`；不展示 `Provider.Manina.title`；无 `KeyDialog` / `KeyOfferDialog` / `pasteKey` / `signIn` 的界面入口；无 `ReportDialog` / `sendReport` / `api.report` 引用。
   - `android/app/src/test/java/ai/manina/agent/BrandStringsTest.kt` 通过并纳入 `verify.sh` 的单测运行。
5. **未决项签收**：Flagged #2/#3/#4/#6 已由 owner 于 2026-12-22 确认并记录；Flagged #5（非界面残留）作为明确非目标记录。
