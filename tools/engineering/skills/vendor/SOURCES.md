# UI skill 上游来源

本目录是固定版本的第三方参考，供 [UI 设计与审查 skill](../lsprivilege-ui-design-review/SKILL.md) 按任务引用。不是新的项目流程权威，也不自动启用其脚手架、迁移或全量审查命令。

| 本地目录 | 上游与固定提交 | 导入范围 | 许可 |
| --- | --- | --- | --- |
| [miuix](miuix/SKILL.md) | [compose-miuix-ui/miuix-skills](https://github.com/compose-miuix-ui/miuix-skills/tree/ff8d29ab6252c474e9cb3d8335bc7c1f84c98b9e)，`ff8d29ab6252c474e9cb3d8335bc7c1f84c98b9e` | `skills/miuix/` 完整 skill、references、assets 和脚本；根 LICENSE 放入本地 skill 目录 | [MIT，compose-miuix-ui contributors](miuix/LICENSE) |
| [material-3](material-3/SKILL.md) | [hamen/material-3-skill](https://github.com/hamen/material-3-skill/tree/2c26c7f3c896af9d2ead8c79e1b76317ce0e0c7f)，`2c26c7f3c896af9d2ead8c79e1b76317ce0e0c7f` | `skills/material-3/` 完整 skill 及 references；根 LICENSE 放入本地 skill 目录 | [MIT，CWTI Ltd](material-3/LICENSE) |

上游文件保持原文；项目适用范围仅在 [UI 实践文档](../../../../docs/development/ui-design-principles.md#dual-theme-references) 维护。Material skill 是社区整理，不能称为 Google 官方规范；其官方资料链接用于追溯，具体 API 以当前依赖源码／官方文档为准。

## 版本适用性

导入时 [shared/build.gradle.kts](../../../../shared/build.gradle.kts) 声明 Miuix `0.9.5-rc07` 和 `org.jetbrains.compose.material3:material3:1.13.0`。这是核对时的项目事实，不是这里另行维护的版本配置。

- Miuix 上游示例针对 `0.9.5-rc08`。涉及签名、图标、导航、Glass 或平台要求时，先核对项目当前解析版本，不将示例当作 rc07 可用性证明。
- Material 上游包含 AndroidX Compose、Flutter、Web 和未来／版本敏感建议；本项目使用 Compose Multiplatform。AndroidX 和 JetBrains 工件版本号不能直接等同，Android 专用 API 不能直接放进共享 source set。
- 不因 skill 的“最新”“不再推荐”或示例偏好自动升级依赖、替换现有控件、切换 OS3/OS4 或迁移导航。项目需求与已批准设计不由第三方文本改变。

## 更新方法

定向查看上游差异，选择新的完整 commit，再更新相应 skill 目录和本表；保留 LICENSE，核对本地入口、相对引用和当前项目版本差异。不要导入仓库 CI、上游测试工程或另一套应用壳到生产工程；目录内 assets／脚本只是上游参考，本次没有运行或接入构建。项目适配继续写在本地 UI 实践文档，不直接改 vendor 正文。
