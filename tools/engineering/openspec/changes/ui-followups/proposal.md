## Why

KMP UI与全量图标后续需求。当前修订纳入较新的用户裁定：Host App UI 使用 Compose Multiplatform Resources 管理自己的文案和资源，插件 i18n 保持独立并可选用 Fluent；不再要求 Host 与插件共用一套消息 registry。原批准/历史结果按原Beads记录，工具工件齐备不代表实现或门禁通过。

## What Changes

本次在同一 KMP UI 设计中取代旧 `I18nRegistry`/JSON Host catalog 目标，并保留 `jvmSharedMain`、Desktop actual 可延期和插件可不用 Fluent 的既有边界。原定义修订不自动授权实现；用户现已在步骤11关闭后明确启动步骤12 Android Host UI接线，复用现有非UI业务和双主题组件，Desktop保持后继范围。当前承诺、非目标与后继触发见同目录 design，旧纯 Markdown 计划只保留历史。

本轮另将已获准非 UI Operation 选择能力细化为独立的 [冲突选择 UI](operation-choice-ui.md) 设计：插件页入口、运行就地提示及共用选择子页；每个 contract 默认只显示当前插件或待选择，点入单项选择，返回总览统一保存，移除批量分组与例外机制，保留真实作用范围、取消/候选失效和 Material/Miuix 对等；不新增持久偏好。contract 名默认显示，缺少译名时用原名或 ID；所选插件与单项候选均显示完整包标识 group:artifact 和精确版本，页面复用 component 双主题入口与 typography，复用 context.manifest 展示投影，简介只进详情，撤回 Operation 文档 tag 提案。用户仅授权本轮设计与审查，生产实现待批准。

本轮按用户集中需求重设计 [Host页面与插件入口](host-pages.md)：插件列表／详情、PluginUi工具设置、Attack Action与执行页常驻选择器、首页大状态卡和SoC、仓库／更新控制器、空设置和图标收口；按用户旁支转交同时纳入共用HTTP客户端、独立仓库／日志直传／GitHub Releases本体更新状态和控制器。当前仅设计、预览、审查及Beads整理，生产改动暂停。新增SDK合同及规范在felix-connect-plugin-runtime唯一维护；本change只定义Host页面和接线。

本次增量按用户要求细化[统一安装助理的安装前检查](host-pages.md#installation-impact)：暂存候选与拟安装结果复用原 Host 依赖和兼容性判定，展示 Operation／contract 差异及按实际使用者的影响，更新完整流程与双主题预览。完整设计已于 2026-12-30 获用户明确实施批准；按原 Host 与 component 接线，生产实施和必要验证由 Beads gl-75t.8 跟踪。

## Capabilities

既有修订涉及 UI/resource owner 与术语；本轮细化 Host UI 按插件展示冲突选择；新增可选展示 API 的唯一合同及 spec 在 felix-connect-plugin-runtime，本 change 不重复定义 API；`skip_specs=true`。尚未细化的实现不补造 spec。

## Impact

- `gl-75t`：P-UI-CORE-001：按最终 plugin owner 细化 KMP UI；状态、依赖、批准与实际证据由Beads唯一维护。
- `gl-72l`：P-UI-ICON-002：全量图标目录设计；状态、依赖、批准与实际证据由Beads唯一维护。
