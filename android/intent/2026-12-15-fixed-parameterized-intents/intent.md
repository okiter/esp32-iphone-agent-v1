# Intent: 固定业务意图与动态参数注入体系（含「小红书搜索留痕」）

- Author: Randy (Product Owner)
- Status: approved
- Created: 2026-12-15
- Scope: android/oss

## Problem

当前 Android App 允许用户在首页（`TaskSection`）、快捷入口（`QuickAskDialog`）、运行中纠偏（`SteerRow`）、运行后追问（`ContinueRow`/`ContinueLine`）以及自由录制/新建意图等位置手动输入任务指令。不同用户输入同一业务任务的表述差异很大，导致模型规划路径、执行步骤与最终行为不稳定、难以管控。

## Proposed outcome

1. **全局移除所有自由任务指令入口**：不让用户手写任务指令，用户仅能选择系统预设的固定业务意图，并向其中注入结构化动态参数。
2. **数据驱动的固定业务意图模板体系**：每个业务意图绑定一份固定不可编辑的指令模板与参数 Schema，记住用户上次填写的参数，支持后续通过注册表 / JSON 扩展新业务意图。
3. **内置「小红书搜索留痕」业务意图（含 v2 扩展参数）**：用户进入该意图后填写搜索关键字、目标评论条数、可选的笔记/账号/话题精准过滤条件、可选的小红书搜索 5 维筛选条件（默认收起）、评论内容生成方式（多条固定评论随机/轮换或 AI 根据提示实时生成）、可选的相册自定义表情图片位置与操作速度档位，点击启动后直接执行（无需额外参数确认弹窗）：自动打开小红书搜索关键字并应用筛选、按过滤条件与拟人节奏浏览笔记并发送文字或图文合并评论、记住已评笔记去重、自动向下翻页加载更多笔记继续评论，直至完成目标条数；遇到频控或验证码自动暂停交还人工。

## Affected users and systems

- `android/app/src/main/java/ai/manina/agent/preset/`（新增业务意图引擎、注册表与参数存储）
- `android/app/src/main/java/ai/manina/agent/run/` & `service/`（`HumanPacer`、`RateLimit`、`RunLoop`、`TaskService`）
- `android/app/src/main/java/ai/manina/agent/ui/` & `MainActivity.kt` & `App.kt`（固定业务意图列表、动态参数表单、全局移除自由输入入口）
- `android/app/src/main/res/values*/strings_presets.xml`（中英文资源）

## Constraints

- 面向 `android/` 的 `oss` flavor（`minSdk 23`, `targetSdk 36`），不破坏现有 `play` 编译与既有单元测试。
- 严格遵循 `AGENTS.md` / `android/CLAUDE.md`：保留 MIT 版权与致谢、禁止新增受限权限、绝不绕过验证码或受保护屏幕（`FLAG_SECURE`）、所有 Keystore/Privacy 保护保持不变。
- 启动前不增加额外的参数总确认弹窗：参数页校验通过后直接进入系统录屏授权并运行。

## Open questions

- 无（已通过交互原型 `fixed-intents-prototype.html` 对齐全部 UX 与边界）。
