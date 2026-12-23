# Plan: 界面品牌替换为「新媒体获客助手」（白标，保留 MIT 署名）

- From: [intent.md](./intent.md), [spec.md](./spec.md)
- Status: in-build
- Approved by: randy
- Created: 2026-12-22

## Files that change

### 资源：字符串（FR-1 / FR-2 / FR-6 / FR-8）
- `android/app/src/main/res/values/strings.xml` (modify)
- `android/app/src/main/res/values/strings_ui.xml` (modify)
- `android/app/src/main/res/values/strings_intents.xml` (modify)
- `android/app/src/main/res/values-zh/strings.xml` (modify)
- `android/app/src/main/res/values-zh/strings_ui.xml` (modify)
- `android/app/src/main/res/values-zh/strings_intents.xml` (modify)
  - 按 `spec.md` §5 改写全部含 `Manina`/`manina.ai` 的字符串值；新增 `m_provider_unset`、`m_provider_unset_hint`（中英文）；保留 `credit` 与 `s_ack_app` 原文。
  - 先改写所有仍需编译的 key（含即将删除的 `report_*` 等，保证 `BrandStringsTest` 早绿），等第 3 步代码移除引用后再删除不再使用的 key：`report`、`report_*`、`report_subject`、`report_thanks`、`report_id`、`s_report_bug`、`s_bug_footer`、`s_github`、`s_author_x`、`s_website`、`s_community`、`contact_support`、`delete_account`、`s_device_id`、`s_device_id_footer`、`files_send_logs`、`files_logs_footer`、`files_logs_subject`、`tools_how`、`sd_*`、`m_manina_subtitle`、`m_manina_footer`、`m_manina_footer_free`、`entry_key_title`、`entry_key_msg`、`entry_key_use`、`account_msg`、`account_title`、`key_*`、`sign_in`、`paste_key`、`using_key`、`signed_in`、`not_signed_in`、`sign_out`、`account`、`privacy_policy` 等（删除前先 `grep` 确认无代码引用，避免 `play`/`oss` 编译失败）。
  - 仅改字符串值；XML 注释中残留的 `Manina` 也一并清理。

### 资源：图标/颜色（FR-5）
- `android/app/src/main/res/values/colors_brand.xml` (new)
  - 定义 `<color name="brand_placeholder">#B8660A</color>`。
- `android/app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png` (modify)
  - 重新生成：纯色 `#B8660A` 底 + 白色“新”字居中（尺寸维持 48/72/96/144/192 px）。
- `android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` (modify)
  - `<background android:drawable="@color/brand_placeholder"/>`；foreground 继续用 `@drawable/ic_launcher_inset`。
- `android/app/src/main/res/drawable/ic_launcher_inset.xml` (modify，可选保持结构不变)
  - 引用 `@drawable/ic_launcher_full`；若不改 XML 则保持现状即可。
- `android/app/src/main/res/drawable-nodpi/ic_launcher_full.png` (modify)
  - 重新生成 432×432：纯色 `#B8660A` 底 + 白色“新”字居中（安全区内），供自适应前景使用。
- `android/app/src/main/res/drawable-nodpi/logo.png` (modify)
  - 重新生成（约 512×512）纯色底 + 白色“新”字占位品牌图（关于页继续引用 `R.drawable.logo`）。
- `android/app/src/main/res/drawable/ic_agent_glyph.xml` (modify)
  - 替换为 25×25 单色占位品牌 glyph（简化“新”意标记，例如四角星/圆角菱形，黑色填充可被 Compose tint；移除上游小板角色路径）。
- `android/app/src/main/res/drawable/ic_notification.xml` (modify)
  - 替换为白色单色占位 glyph（移除 `M` 笔画路径；透明底白色图形，用于通知与 Quick Settings tile）。
- 说明：PNG 由一次性 JDK AWT 小脚本生成（本机无 Pillow；使用 JDK 17+ 的 `BufferedImage`/`Graphics2D` + 系统字体 `Hiragino Sans GB`/`STHeiti` 绘制，生成后提交静态 PNG，不把脚本纳入构建依赖；生成后逐一检查像素尺寸与颜色）。

### Kotlin：界面与显隐（FR-3 / FR-4 / FR-5 / FR-8）
- `android/app/src/main/java/ai/manina/agent/ui/SetupScreen.kt` (modify)
  - `pages` 过滤掉 `SetupPage.Account`（只保留 Welcome、Board）。
  - 移除 `AccountPage`、Account 分支与相关 import；Welcome 页删除隐私政策链接；Board 页删除“了解板子”链接。
  - `SetupActions` 移除不再使用的 `signIn`/`pasteKey`/`openUrl`（保留 `findBoard`/`pairedBoards`/`pick`）。
- `android/app/src/main/java/ai/manina/agent/ui/HomeScreen.kt` (modify)
  - `blocker()` 改为品牌版逻辑：`disclosureAccepted` → `ownModelReady`（`blocker_model` 跳 `SettingsPage.Model`）→ `needsAiConsent` → board → calibration；忽略 `credentials`/`freeEnrolled`/`BuildConfig.ACCOUNTS`。
  - 模型 chip / `greet_no_board` 改用 `ownModelReady`；移除 `Report` 相关参数与 `RunOptions` 的 `report` 菜单项（只保留 delete）。
- `android/app/src/main/java/ai/manina/agent/ui/SettingsScreen.kt` (modify)
  - 删除 `AccountRows` 与 Sign out 区块及相关 import。
  - `Model` 行副标题：`provider == Provider.Manina` 显示 `s_not_set_up`。
  - `SettingsActions` 移除 `signIn`/`pasteKey`/`email`；保留 `openUrl` 等。
  - `SettingsPage.Tools` 调用随 `SettingsTools` 签名调整（如移除 `a` 参数）。
- `android/app/src/main/java/ai/manina/agent/ui/SettingsModel.kt` (modify)
  - `providerName(Provider.Manina)` 返回 `m_provider_unset`；Provider 行使用该名称。
  - `Provider.Manina` 分支只显示 `m_provider_unset_hint` footer，不显示账号行、`m_manina_*` 文案、Test/Advanced。
  - 删除 Manina 账号行相关 `Credentials`/`BuildConfig` 代码与 import；自有服务商逻辑不变。
- `android/app/src/main/java/ai/manina/agent/ui/ModelLists.kt` (modify)
  - 删除 `ProviderRow(Provider.Manina, ...)` 区块（`ProviderListScreen` 不再列出 Manina AI Free）。
- `android/app/src/main/java/ai/manina/agent/ui/SettingsAbout.kt` (modify)
  - `PrivacyScreen`：删除隐私政策、删除账号链接与 trial Device ID 区块及 footer。
  - `AboutScreen`：删除 Community（GitHub、作者 X）、Website、硬件、隐私政策、Report a bug、Contact support；删除 `AUTHOR`/`WEBSITE`/`bugReport()`/`CommunityRow`；保留头部、Ack、Disclaimer、Logs，更新 `s_about_footer` 使用位置。
  - `AcknowledgementsScreen`：第一条改为 `Triple("ESP32 iPhone Agent", "MIT", stringResource(R.string.s_ack_app))`。
  - 清理不再使用的 import（`Uri`、`Links`、图标等）。
- `android/app/src/main/java/ai/manina/agent/ui/SettingsTools.kt` (modify)
  - 删除“How to Make a Tool”（manina.ai docs）可点击文本及相关 import；`ToolsScreen` 如需可移除 `a` 参数。
- `android/app/src/main/java/ai/manina/agent/ui/FilesScreen.kt` (modify)
  - 删除 `LogsSendSection()` 调用与函数（及其 `Links.SUPPORT_EMAIL`、`Icons.AutoMirrored.Outlined.Send`、`FilesScreen` 中不再用的 import/变量）。
- `android/app/src/main/java/ai/manina/agent/ui/IntentFiles.kt` (modify)
  - 删除 `Send to Developer` 分支、`sending` 状态与 `SendIntentContent` 调用；保留 `.intent` 文件分享与截图选项。
- `android/app/src/main/java/ai/manina/agent/ui/SendIntent.kt` (delete)
  - 删除该页（`intents@manina.ai` 邮件发送）；`IntentExportSheet` 不再引用。`data/IntentShare.kt` 保留（非界面、无调用路径；如无引用可后续另删）。
- `android/app/src/main/java/ai/manina/agent/ui/HomeBanners.kt` (modify)
  - `needsNewerApp` 在非 `play` 构建不显示可点击的 Update/GitHub 链接：改为仅文字提示（`Banner` 支持 `onClick = null`、不显示 “Update” 文本）或隐藏；`openStore` 删除非 play 的 `${Links.PROJECT}/releases` 分支；`play` 的商店跳转保持。
- `android/app/src/main/java/ai/manina/agent/ui/AgentFace.kt` (modify)
  - 保留 `Mood`/`AgentFace` API 与 hop/shake/呼吸动效；内容改为纯色 `#B8660A` 圆角方块 + 白色“新”（Compose `Box`+`Text` 或 Canvas 绘制），删除上游板子/眼睛/USB-C 绘制。
- `android/app/src/main/java/ai/manina/agent/ui/Dialogs.kt` (modify)
  - 删除 `KeyDialog`、`ReportTarget`、`ReportDialog`、`ReportSentDialog` 与 `Report` import；`PlanDialog` 去掉 `onReport`/`report` 按钮（只保留 Close）；清理不再用的 `Checkbox`/`RadioButton`/`OutlinedTextField` 等 import（保留 `SaveIntentDialog` 所需）。
- `android/app/src/main/java/ai/manina/agent/ui/EntryDialogs.kt` (modify)
  - 删除 `KeyOfferDialog`；保留 `QuickAskDialog`；更新文件头注释。
- `android/app/src/main/java/ai/manina/agent/ui/ReviewScreen.kt` (modify)
  - `ReviewActions` 删除 `report`；删除标题栏举报 `IconButton`/`Flag` icon、`StepCardActions.report`、`PlanDialog(onReport=…)` 传参；保留删除、导出 trace、计划、模糊等。
- `android/app/src/main/java/ai/manina/agent/ui/ReviewParts.kt` (modify)
  - `StepCardActions` 删除 `report`；删除 step 菜单中的 `report` 菜单项及相关 import。
- `android/app/src/main/java/ai/manina/agent/ui/Root.kt` (modify)
  - `RootActions` 删除 `report`；构造 `ReviewActions` 时不再传 `report`。
- `android/app/src/main/java/ai/manina/agent/ui/AppViewModel.kt` (modify)
  - 删除 `sendReport`、`sentId`、`Report` import；保留 `signIn`/`saveKey`/`signOut`/`freeEnrolled` 等非 UI 逻辑；日志 tag 按 FR-7 修改；`freeText` 保留（文案在资源中改写）。
- `android/app/src/main/java/ai/manina/agent/MainActivity.kt` (modify)
  - 删除 `keyEntry`/`offeredKey`/`reporting`/`sentId` 状态与对应 Compose 弹窗渲染；`EntryRequest.Key` 分支静默忽略（不保存 key、不弹窗）；删除 `report()`/`shotFor()`/`emailReport`/`emailSupport`/`email`/`deviceLine`（确认无其他引用后）及 `Report`/`KeyDialog`/`KeyOfferDialog`/`ReportDialog`/`ReportSentDialog`/`ReportTarget` import；更新 `RootActions`/`HomeActions`/`SettingsActions`/`SetupActions` 构造；日志 tag 按 FR-7 修改；保留 `openTab` 供 Settings/自有服务商链接使用。
- `android/app/src/main/java/ai/manina/agent/api/ApiClient.kt` (modify)
  - 删除 `report()` 与 `Report` import；日志 tag `"Manina"` → `"NewMediaAgent"`；**不改** `User-Agent`（非目标残留）。
- `android/app/src/main/java/ai/manina/agent/api/Report.kt` (delete)
  - 举报功能移除后无引用。

### 日志 tag / 导出文件（FR-7）
- `android/app/src/main/java/ai/manina/agent/service/DebugLog.kt` (modify)
  - 导出 zip 文件名 `manina-logs.zip` → `newmedia-logs.zip`；`redact` 逻辑不变。
- 下列文件仅将 Android `Log` tag 字面量 `"Manina"` 改为 `"NewMediaAgent"`（不改日志内容）：
  - `android/app/src/main/java/ai/manina/agent/api/ApiClient.kt`
  - `android/app/src/main/java/ai/manina/agent/board/BoardLink.kt`
  - `android/app/src/main/java/ai/manina/agent/board/FirmwareUpdater.kt`
  - `android/app/src/main/java/ai/manina/agent/board/Pointer.kt`
  - `android/app/src/main/java/ai/manina/agent/model/AppGuides.kt`
  - `android/app/src/main/java/ai/manina/agent/model/Deciders.kt`
  - `android/app/src/main/java/ai/manina/agent/model/Tools.kt`
  - `android/app/src/main/java/ai/manina/agent/net/ExtraRoots.kt`
  - `android/app/src/main/java/ai/manina/agent/record/DemoRecorder.kt`
  - `android/app/src/main/java/ai/manina/agent/run/OcrRunner.kt`
  - `android/app/src/main/java/ai/manina/agent/run/RunLoop.kt`
  - `android/app/src/main/java/ai/manina/agent/service/AfterRun.kt`
  - `android/app/src/main/java/ai/manina/agent/service/RecordService.kt`
  - `android/app/src/main/java/ai/manina/agent/service/RemoteLog.kt`
  - `android/app/src/main/java/ai/manina/agent/service/ShareService.kt`
  - `android/app/src/main/java/ai/manina/agent/service/TaskService.kt`
  - `android/app/src/main/java/ai/manina/agent/share/ShareServer.kt`
  - `android/app/src/main/java/ai/manina/agent/trial/Trial.kt`
  - `android/app/src/main/java/ai/manina/agent/ui/AppViewModel.kt`
  - 不改剪贴板 label（`board/Board.kt:67`、`service/TaskService.kt:317` 的 `"Manina"` 属 spec Flagged #5 已知残留）。

### Prompt（FR-9）
- `prompts/android/app-rules.md` (modify)
  - 仅第 1 行将两处 `Manina AI` 替换为 `新媒体获客助手`：
    `Never interact with the 新媒体获客助手 app (this agent itself): not its screens, its saved intents, its notification or its floating controls; they are not part of the task. If the screen shows 新媒体获客助手, use HOME.`
  - 其余行与其他 `prompts/android/*.md` 不动；不编辑 `android/app/build/generated/promptAssets/`。

### 测试
- `android/app/src/test/java/ai/manina/agent/BrandStringsTest.kt` (new)
  - 纯 JVM 测试，定位 `src/main/res`（Gradle 单测工作目录 `android/app`；不存在时失败提示）：
    1. 扫描 `values*/strings*.xml`，去除 XML 注释后，所有 `<string>`/`<plurals>` 文本不区分大小写不含 `manina`；
    2. `values` 与 `values-zh` 的 `app_name`、`agent_name` 均为 `新媒体获客助手`；
    3. `credit` 含 `ESP32 iPhone Agent`、`Henry Yuan`、`MIT`；`s_ack_app` 含 `Copyright (c) 2026 Henry Yuan`（中英文）；
    4. 读取 `../../prompts/android/app-rules.md` 第 1 行：含 `新媒体获客助手` 且不含 `Manina`。
  - 预期先用此测试确认失败，再实施文案/prompt 修改使其通过。
- 现有测试不修改逻辑，必须保持通过：`EntryTest`（`manina://` 解析）、`SettingsTest`（`DebugLog.redact` 行为）、其余单测。若因删除 `Report`/action 类签名导致测试编译错误，只做最小引用清理，不削弱断言。

## Order of work

1. **先写失败测试（Stage 4 前提）**
   - 新建 `BrandStringsTest.kt`（包含资源审计与 prompt 第 1 行断言）。
   - 运行 `android/tools/verify.sh --offline` 或定向单测，确认 `BrandStringsTest` 因当前 `Manina` 文案/`app_name` 失败；记录失败输出。
2. **Prompt 与字符串基础改动（先写值，暂不删被引用的 key）**
   - 按 `spec.md` §5 修改 6 个 `strings*.xml`：所有含 `Manina`/`manina.ai` 的值替换为「新媒体获客助手」/通用“已配置的 AI 模型服务商”表述；加入 `m_provider_unset`、`m_provider_unset_hint`。
   - 按 FR-9 修改 `prompts/android/app-rules.md` 第 1 行。
   - 此时 `BrandStringsTest` 应通过；运行定向测试或 `verify.sh --offline` 确认（若代码暂未编译失败则继续）。
3. **界面代码改造：移除 Manina 入口与举报功能**
   - 3a. 账号/密钥/免费入口：改 `SetupScreen.kt`、`HomeScreen.kt`、`SettingsScreen.kt`、`SettingsModel.kt`、`ModelLists.kt`、`Dialogs.kt`（KeyDialog）、`EntryDialogs.kt`、`MainActivity.kt`、`AppViewModel.kt`；实现 `ownModelReady` blocker、Provider 未选择态、`manina://key` 忽略、action 签名精简。
   - 3b. 链接清理：改 `SettingsAbout.kt`、`SettingsTools.kt`、`FilesScreen.kt`、`IntentFiles.kt`、删除 `SendIntent.kt`、`HomeBanners.kt`；移除所有 `Links.*` 上游/支持链接与死按钮。
   - 3c. 举报移除：改 `Dialogs.kt`、`EntryDialogs.kt`（仅 KeyOfferDialog）、`HomeScreen.kt`、`ReviewScreen.kt`、`ReviewParts.kt`、`Root.kt`、`MainActivity.kt`、`AppViewModel.kt`、`ApiClient.kt`，删除 `api/Report.kt`。
   - 3d. 删除已无引用的字符串 key（先 `grep -rn "R.string.<key>" android/app/src/main/java` 确认无引用；如被其他路径引用则保留并改写为合规文案）。
   - 编译检查：`android/tools/verify.sh --offline`，修复签名/import/资源缺失直到构建与现有单测通过。
4. **占位图标、logo、AgentFace 与资源颜色**
   - 新增 `values/colors_brand.xml`；用一次性 JDK AWT 脚本生成 `ic_launcher` 各密度 PNG、`ic_launcher_full.png`、`logo.png`（#B8660A 底 + 白“新”字）；修改 `mipmap-anydpi-v26/ic_launcher.xml` 背景色。
   - 改写 `ic_agent_glyph.xml`、`ic_notification.xml` 为单色占位 glyph；修改 `AgentFace.kt` 为占位品牌块并保留动效。
   - 用 `sips -g pixelWidth -g pixelHeight` / 打开图片检查尺寸与外观；重新构建确认资源编译通过。
5. **日志 tag、导出文件名与清理**
   - 按 FR-7 批量替换 `Log` tag `"Manina"` → `"NewMediaAgent"`（逐文件确认只改 tag 字面量，不动 User-Agent/剪贴板 label/协议常量）；`DebugLog.kt` 导出名改为 `newmedia-logs.zip`。
   - 清理未使用的 import/死代码/注释；确认 `BrandStringsTest`、`SettingsTest`、`EntryTest` 仍通过。
6. **最终验证与记录**
   - 运行 `android/tools/verify.sh --offline`，截取 `VERIFY SUCCEEDED: ...` 输出。
   - 额外运行 `play` 编译检查（JDK 17–24）：`cd android && ./gradlew :app:assemblePlayDebug`（若 shell `JAVA_HOME` 是 Java 8，先指向 JDK 17+；或等效 `compilePlayDebugKotlin`）。
   - 执行静态检查（见 Proof），按缺陷修复；如实现与 plan 偏离，先更新本 `plan.md` 的 Sync Log 再继续。
   - 若可用设备/模拟器，按 `spec.md` §8 手工走查全新安装与旧数据场景（否则在完成报告中列明未实测项）。

## Risks & Rejected Alternatives

### Risks
- **隐藏 `Provider.Manina` 后默认值仍是 Manina**：全新安装与旧数据的 `ModelSettings.provider` 都为 `Provider.Manina`；若只删服务商列表行会导致模型页 blank 且 blocker 判断不一致。缓解：UI 专门增加“未选择”文案 + 提示 footer，blocker 用 `ownModelReady`；`MainActivity.askToStart` 绕过条件同步收紧；手工验证旧数据场景。
- **共享 `main` 影响 `play` flavor（owner 已接受）**：`play` 也会改名并失去 Manina Free/账号/举报入口；风险是 `play` 编译或资源引用断裂。缓解：删除字符串前用 `grep` 确认无引用；`verify.sh` 后额外跑 `assemblePlayDebug`。Play 发布前需重新评估 AI 输出举报政策（已在 spec Flagged #3/#4 记录）。
- **删除举报功能与 `android-privacy-security` 第 5 条冲突**：已获 owner 于 2026-12-22 批准，属显式例外；实现时删除干净（UI、actions、ViewModel、ApiClient、Report.kt、strings），避免残留半挂的入口或引用。
- **签名/动作类删改引起连锁编译错误**：`MainActivity`、`RootActions`、`HomeActions`、`ReviewActions`、`StepCardActions`、`SettingsActions`、`SetupActions` 多处调用点；按步骤 3 一次性更新并用 `verify.sh` 逐项修复，不保留半重构状态。
- **中文字体在生成图标时缺失**：本机无 PIL；使用 JDK 17+ AWT 与已装系统中文字体（`Hiragino Sans GB`/`STHeiti`）绘制 PNG；若字体加载失败，使用粗体无衬线回退并目视检查“新”字可读，必要时改用简化几何品牌标记（但启动器/logo/头像保持纯色+“新”字要求）。
- **字符串审计测试工作目录假设**：Gradle 单测工作目录默认 `android/app`；`BrandStringsTest` 若找不到 `src/main/res` 直接失败并提示路径，避免静默跳过。
- **`BrandStringsTest` 过早删除字符串导致编译失败**：顺序上先改写值、后随代码清理再删 key；每次删除前 grep 引用。
- **日志 tag 批量替换误改 User-Agent/协议常量/剪贴板 label**：只替换 `Log.*("Manina"` 与 `const val TAG = "Manina"` 行；保留 `LlmClient`/`ApiClient`/`AppGuides`/`Trial` 的 `User-Agent`、`board/Board.kt`/`service/TaskService.kt` 的剪贴板 label（spec Flagged #5 已知残留）。
- **旧安装仍保留 Manina credentials / provider 数据**：不改 `Auth`/`SecureStore`/`ModelSettings` 默认值；UI 阻断继续使用即可；不在本次清理数据（避免越权/破坏兼容）。

### Rejected Alternatives
- **仅用 `oss` flavor 资源覆盖/开关隔离品牌**：更干净但重复大量资源与条件分支；owner 于 2026-12-22 明确接受 `main` 共享改动，故不采用。
- **保留应用内举报但改为本机保存/自带邮箱**：owner 明确选择“移除整个举报功能”，且不提供自有地址；不采用本机保存方案（增加新 UX 且未被要求）。
- **修改 `Provider.Manina` 默认值/枚举/LlmBrain 逻辑或删除账号代码**：超出“纯界面”范围、影响既有数据兼容与 `play` 逻辑；不采用，仅 UI 层屏蔽并记录残留（spec Flagged #5）。
- **同时修改包名、`manina://` scheme、`User-Agent`、`RunShare.ROOT` 等残留标识**：属于非界面/后端改动，需另开 intent；本次只在 spec Flagged #5 记录。
- **用 Pillow 生成 PNG**：环境未安装 PIL；改用 JDK AWT 一次性生成静态 PNG 并提交，不新增构建依赖。
- **通过删除全部 `prompts/android` 品牌字样**：owner 只批准第 1 行自身 App 名称最小例外，其他 prompt 保持不动。

## Proof

- 主验证：`android/tools/verify.sh --offline` -> 退出码 0，打印 `VERIFY SUCCEEDED: ...`（含 `assembleOssDebug`、`testOssDebugUnitTest` 与 `scripts/check-public.sh`）。
- 定向新测试：`cd android && ./gradlew :app:testOssDebugUnitTest --tests ai.manina.agent.BrandStringsTest`（使用 JDK 17–24；如 shell 是 Java 8 先设置 `JAVA_HOME` 或直接以 `verify.sh` 为准）-> 全绿；包含资源无 `manina`、品牌名、`credit`/`s_ack_app` 保留、prompt 第 1 行断言。
- 现有回归测试：`EntryTest`、`SettingsTest`、其余 `testOssDebugUnitTest` 全绿。
- `play` 编译：`cd android && ./gradlew :app:assemblePlayDebug`（JDK 17–24）-> `BUILD SUCCESSFUL`。
- 资源 grep 检查：
  - `grep -rniE "manina" android/app/src/main/res/values*/strings*.xml` -> 无输出（注释也清理后）；
  - `grep -rn '"Manina"' android/app/src/main/java` -> 仅剩已知非界面剪贴板 label（`board/Board.kt:67`、`service/TaskService.kt:317`），无 Log tag 残留；
  - `grep -rn "manina-logs.zip" android/app/src/main` -> 无输出；
  - `grep -rnE "Links\.(PROJECT|PRIVACY|HARDWARE|DELETE_ACCOUNT|SUPPORT_EMAIL)|Provider\.Manina\.title|ReportDialog|ReportSentDialog|ReportTarget|sendReport|api\.report|KeyDialog|KeyOfferDialog|pasteKey|signIn\(" android/app/src/main/java/ai/manina/agent/ui android/app/src/main/java/ai/manina/agent/MainActivity.kt` -> 无输出（按最终清理后的符号核对）；
  - `git diff --name-only -- android/app/src/main/AndroidManifest.xml LICENSE NOTICE README.md` -> 无输出；`prompts/android/app-rules.md` 仅第 1 行 diff。
- 手工走查（设备/模拟器可用时）：
  - 全新安装：启动器名「新媒体获客助手」与占位图标；引导 2 步；首页 `blocker_model` → 模型页无 Manina Free、选择自有服务商/密钥/模型 → 同意页 → 可运行；
  - 预置 `llm_provider=manina` 数据：模型页显示“未选择”，首页无法启动，选择自有服务商后恢复；
  - 设置/关于/隐私/工具/文件/意图导出：无 Manina/manina.ai 文本、无上游链接、无死亡按钮；致谢首条 `ESP32 iPhone Agent · MIT · Copyright (c) 2026 Henry Yuan.`；设置页 `credit` 保留；`About › Logs` 行与导出 zip 文件名不含 Manina；
  - 运行/步骤/计划/回放无 Report 入口；`manina://key` 无弹窗/无保存；`ic_notification` 无 “M”。

## Sync Log

- 2026-12-22：初始计划创建（Stage 3 `draft`），待 owner 批准后开始修改源码。
- 2026-12-23：实施完成，`android/tools/verify.sh --offline` → `VERIFY SUCCEEDED: tasks=assembleOssDebug testOssDebugUnitTest`；`./gradlew :app:assemblePlayDebug` → `BUILD SUCCESSFUL`。与计划的小幅偏差/补充：
  - `ui/Library.kt`：删除仅服务于“Send to Developer”的 `AppViewModel.developerIntentFile`（依赖已删除的 `ui/SendIntent.kt` 中 `blurForDeveloper`）及 `IntentShare` import；`data/IntentShare.kt` 保留（`IntentArchiveTest` 仍覆盖 `IntentShare.redact`）。
  - `ui/HomeScreen.kt`：`ownModelReady(vm)` 改为非 private helper，供 `MainActivity.askToStart` 的 blocker 例外条件复用（原 `credentials != null` 绕过条件已收紧为 `ownModelReady`）。
  - `res/drawable/ic_launcher_inset.xml` 保持原结构未改（继续引用重新生成的 `ic_launcher_full.png`）。
  - 删除不再引用的字符串 key（`report*`、`sd_*`、`m_manina_*`、账号/密钥/隐私政策/关于链接等，共中英文各 55 个；`files_logs` 保留因仍用于文件夹标题）。
  - 日志 tag 改为 `"NewMediaAgent"`，导出 zip 改为 `newmedia-logs.zip`；仅保留 `board/Board.kt`、`service/TaskService.kt` 两处 `ClipData` label `"Manina"` 作为 spec Flagged #5 记录的非界面残留。
  - 占位图标/logo 由一次性 JDK 24 AWT 脚本生成（Hiragino Sans GB 字体），`ic_agent_glyph.xml` / `ic_notification.xml` 使用简洁四角星占位 glyph；`AgentFace.kt` 改为纯色圆角块 + “新”字并保留 hop/shake/呼吸动效。
- 2026-12-23 Stage 5 审查修复（`verify.sh --offline` 与 `assemblePlayDebug` 再次通过）：
  - `ui/SettingsModel.kt`：`ProviderLogo` 对 `Provider.Manina` 改用中性 `Dns` 占位图标，不再绘制字母 “M”。
  - `board/Firmware.kt`：固件签名校验失败提示由 `isn't signed by Manina` 改为 `isn't signed by the expected key`（该文案会显示在 Settings › Board › Firmware footer）。
  - 清理 `ui/SettingsAbout.kt`、`ui/SettingsTools.kt` 因删除入口而遗留的无用 import。
- 2026-12-23 真机走查（Redmi M2102J2SC，`192.168.31.117:39359`，`ossDebug`）：
  - 发现并修复：隐私页 `PrivacyScreen` 原用 `Uri.parse(vm.env.api).host` 显示“已允许 api.manina.ai”。改为不显示上游 host，仅以中性 `s_withdraw_disclosure`（撤回披露同意 / Withdraw disclosure consent）行撤回本次工作方式披露，AI 服务允许列表只显示自有模型 host（如 `192.168.31.26`）；新增中英文字符串并移除 `SettingsAbout.kt` 的 `Uri` import。
  - 已走查通过：系统应用信息页显示「新媒体获客助手」+ 占位图标；设置页无账号入口且保留 `credit`；模型页无 Manina Free/“M” 标识（服务商列表无 Manina AI Free）；工具页无 manina.ai 文档链接；文件›日志页无发送给客服区块；回放页无 Report 入口；引导仅 Welcome→Board 两步且无隐私政策/硬件链接；关于/致谢/免责声明/隐私页文案与链接符合 spec；模拟旧数据 `llm_provider=manina` 时首页显示“选择模型”拦截，模型页显示“未选择”+ 中性图标 + 提示，随后已恢复设备原始 prefs（`llm_provider=others`）。
  - 已知残留（spec Flagged #5 / 用户数据）：`About › Logs` 的原始 logcat 行仍含包名 `ai.manina.agent.debug`；设置/模型页显示的本机模型名 `manina-hd-local` 为用户自有配置数据，不属 UI 品牌文案。
  - 复验：修复后 `verify.sh --offline` → `VERIFY SUCCEEDED: tasks=assembleOssDebug testOssDebugUnitTest`；`assemblePlayDebug` → `BUILD SUCCESSFUL`。
- 2026-12-23 正式图标替换（owner 提供 1536×1536 PNG：深蓝底 + 白色对话气泡/上升趋势箭头）：
  - 用 JDK AWT 生成 `mipmap-*/ic_launcher.png`（圆角透明底）、`drawable-nodpi/ic_launcher_full.png`（432×432 全幅，供自适应前景）、`drawable-nodpi/logo.png`（512×512 圆角）；`values/colors_brand.xml` 的 `brand_placeholder` 改为图标深蓝 `#0C2546`。
  - `mipmap-anydpi-v26/ic_launcher.xml` 前景直接引用 `@drawable/ic_launcher_full`，删除不再使用的 `drawable/ic_launcher_inset.xml`。
  - `ui/AgentFace.kt` 改为显示 `ic_launcher_full` 图标，保留 hop/shake/呼吸与 Sleeping 变暗动效；`drawable/ic_agent_glyph.xml`、`drawable/ic_notification.xml` 改写为对话气泡 + 上升箭头的单色矢量 glyph。
  - 验证：`android/tools/verify.sh --offline` → `VERIFY SUCCEEDED: tasks=assembleOssDebug testOssDebugUnitTest`；`assemblePlayDebug` → `BUILD SUCCESSFUL`；真机确认桌面/应用信息图标、首页头像、Tab glyph 显示正常。
