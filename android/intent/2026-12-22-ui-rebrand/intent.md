# Intent: 界面品牌替换为「新媒体获客助手」（白标，保留 MIT 署名）

- Author: randy
- Status: approved
- Created: 2026-12-22
- Scope: android/oss

## Problem

当前 Android App 的用户界面仍大面积显示上游开源项目的品牌：应用名为 `Manina AI`（[strings.xml:3](../../app/src/main/res/values/strings.xml#L3)）、助手名为 `Manina`（[strings_ui.xml:6](../../app/src/main/res/values/strings_ui.xml#L6)），中英文资源文件中共有约 127 处 `Manina` 字样（英文 66 处、中文 61 处），分布在启动器名、欢迎语、提示、通知、免责声明、安装引导等处。

同时界面还暴露了上游项目的身份与服务入口：

- 启动器图标和 App 内 logo/头像为上游素材（`res/mipmap-*/ic_launcher.png`、`res/drawable-nodpi/logo.png`、`ui/AgentFace.kt`）。
- 「关于」页直接链接到上游 GitHub 仓库、作者 X、manina.ai 官网和硬件购买页（[SettingsAbout.kt:128-163](../../app/src/main/java/ai/manina/agent/ui/SettingsAbout.kt#L128-L163)），设置页底部显示 `Based on ESP32 iPhone Agent by Henry Yuan (MIT).`（[SettingsScreen.kt:115](../../app/src/main/java/ai/manina/agent/ui/SettingsScreen.kt#L115)）。
- 界面提供 `manina.ai` 账号登录、Manina 密钥、Manina AI Free 等入口（[SetupScreen.kt:114-115](../../app/src/main/java/ai/manina/agent/ui/SetupScreen.kt#L114-L115)、[SettingsScreen.kt:135](../../app/src/main/java/ai/manina/agent/ui/SettingsScreen.kt#L135)、[ModelLists.kt:69](../../app/src/main/java/ai/manina/agent/ui/ModelLists.kt#L69)、[strings.xml:10](../../app/src/main/res/values/strings.xml#L10) 等）。

二次开发方希望以自有品牌「新媒体获客助手」面向客户发布，不再使用 `manina.ai` 的账号与免费模型服务，客户在界面中不应看到上游品牌、上游社区入口或 `manina.ai` 服务入口。当前仓库未做界面层品牌隔离，直接发布会让客户识别出上游开源项目及相关服务。

> 说明：MIT 许可要求保留版权声明，因此本改动**不能**也不应完全隐藏开源出处；法律要求的版权署名按 Constraints 保留。

## Proposed outcome

1. **统一新品牌**：所有用户可见界面（中英文界面均使用中文名「新媒体获客助手」）改为新品牌：
   - 产品名 `app_name`、助手名 `agent_name`、启动器显示名、欢迎语（如 “Hi, I'm Manina”）、通知、提示语、按钮、免责声明等全部替换；
   - 用户可见文案中不再出现 `Manina` / `Manina AI` 作为产品名或助手名（仅保留 Constraints 中规定的版权/致谢署名）。
2. **图标与头像替换**：
   - 启动器图标（各密度 `ic_launcher` 及自适应图标 XML）、App 内 logo（`logo.png`）、助手头像/表情（`AgentFace`）更换为占位品牌素材：**纯色底 + “新”字（或“新媒体”字样）**，风格简洁，后续可再替换正式设计稿；
   - 界面中不再出现上游 logo 图形。
3. **隐藏 manina.ai 服务入口**：
   - 界面移除“用 manina.ai 账号登录”“Manina 密钥”“Manina AI Free / 免费线路”等入口、按钮、模型服务商行、说明文案和相关弹窗；
   - 保留并确保可用的「自带模型服务商（API 密钥 / Base URL）」配置路径，用户仍可自行配置模型服务完成任务；
   - 免责声明、首次使用同意、隐私说明等提到 `Manina's AI service (Holomix, Inc.)` 的文案统一改写为通用表述“你在设置中配置的 AI 模型服务商”，与原句含义和实际数据流向保持一致，不得误导用户；其余涉及 `manina.ai` 的页面文案（关于页脚注、导出/设备 ID 说明等）同步改写为新品牌表述。
4. **清理上游社区与服务入口**：
   - 「关于」页移除“在 GitHub 上查看源码”“作者 X”、manina.ai 官网和硬件购买入口；
   - 移除“报告问题”（上游 GitHub issue，含 `Manina AI Android` 版本信息）、隐私政策（`manina.ai/privacy`）、联系支持（`support@manina.ai`）入口及相关说明；启动页/设置页中指向 `manina.ai/hardware` 的“了解板子”等入口一并移除，不保留无法使用的死按钮；
   - 本次不编造替代的隐私政策或支持地址。
5. **保留法律署名**：
   - 设置页 `credit` 行（`Based on ESP32 iPhone Agent by Henry Yuan (MIT).`）保留可见；
   - 「关于 › 致谢」第一条项目名由 `Manina AI` 改为上游项目名 `ESP32 iPhone Agent`，并保留 `Copyright (c) 2026 Henry Yuan` 与 MIT 说明；
   - 仓库根目录 `LICENSE`、`NOTICE`、`README` 等署名文件不改动。

## Affected users and systems

- 所有 `oss` flavor 用户的可见界面，覆盖默认英文界面与中文（`values-zh`）界面。
- 资源文件：`android/app/src/main/res/values/strings*.xml`（`strings.xml`、`strings_ui.xml`、`strings_intents.xml`、`strings_presets.xml`、`strings_review.xml`、`strings_demo.xml`）及对应 `values-zh/` 文件。
- 清单与主题：`android/app/src/main/AndroidManifest.xml`（`android:label="@string/app_name"`、图标引用）。
- 界面代码入口：`ui/SetupScreen.kt`（登录/密钥引导）、`ui/HomeScreen.kt`（登录拦截、`agentName`、`AgentFace`）、`ui/SettingsScreen.kt`（登录行、`credit`）、`ui/SettingsModel.kt` 与 `ui/ModelLists.kt`（Manina 服务商、Free 列表/说明）、`ui/SettingsAbout.kt`（关于/致谢/报告问题链接）、`ui/EntryDialogs.kt`（密钥分享弹窗）、`ui/Dialogs.kt`、`ui/AgentFace.kt`、`ui/AppViewModel.kt`（Free/试用提示映射）。
- 图标素材：`res/mipmap-*/ic_launcher.png`、`res/mipmap-anydpi-v26/ic_launcher.xml`、`res/drawable/ic_launcher_inset.xml`、`res/drawable-nodpi/ic_launcher_full.png`、`res/drawable-nodpi/logo.png`、`res/drawable/ic_agent_glyph.xml`。
- 单元测试/评测：涉及字符串引用、账号入口或 UI 行为的既有测试（如 `android/evals/`、`android/app/src/test/`）需保持通过或按新界面预期更新。

## Constraints

- 目标 `oss` flavor（`minSdk 23`、`targetSdk 36`），不破坏 `play` flavor 编译。
- 严格遵循 `AGENTS.md` / `android/CLAUDE.md`：保留 MIT 版权声明与署名（仓库 `LICENSE` / `NOTICE` / `README` 不改；界面保留 `credit` 行与致谢页版权声明），禁止新增受限权限，不引入任何 store-only 文件或密钥。
- **纯界面范围**：不改包名 `ai.manina.agent`、默认 API 地址/后端接口（`api/Env.kt` 中服务常量）、账号与试用逻辑、`prompts/android/`、固件、iOS；「自有模型服务」的默认配置/登录体系改造列为非目标，另开 intent 处理。
- 界面隐藏 manina.ai 入口后，不得出现无法使用的死按钮或引导用户前往不存在的账号流程；“自带模型服务商”必须仍是可用的主要配置路径。
- 占位图标/logo 需满足启动器自适应图标规范（`minSdk 23` 兼容），不得复用上游受版权保护的图形素材作为新品牌图标。
- 不改变运行逻辑、权限申请、隐私数据流向；隐私/免责声明文案改动须与实际行为一致，不得谎称数据不发送给第三方模型服务商。

## Open questions

- 英文界面沿用中文名「新媒体获客助手」时，英文句子中的产品名/助手名是否允许为语法通顺做最小调整（如 “Hi, I'm 新媒体获客助手”）？默认允许，若要求英文句子逐字保持原句式请说明。
- 占位图标/头像的主色是否沿用当前主题强调色，还是指定品牌色？（不影响 Stage 1，可在 `spec.md` 确定。）
- 免责声明/同意文案改写后的最终逐字文案在 Stage 2 设计阶段确认，需保证与“用户自带模型服务商”的实际数据流向一致。
