## ADDED Requirements

### Requirement: plugin locale 与 Host 文案 authority 分离

Host MUST 向每个 PluginContext 提供规范化 locale StateFlow 和按 exact package 定位 plugin-owned i18n 文件的 reader。Host App 文案继续由 Compose Multiplatform Resources 拥有；Host 不把 plugin key 注册进 Host Res，不解释 message pattern/arguments，也不要求插件使用 Fluent。Fluent adapter MAY 作为可选 SDK 实现，插件也 MAY 使用自己的 Compose Resources 或其他 formatter。

#### Scenario: Host locale 改变

- **WHEN** Host locale 从一个规范 tag 变为另一个 tag
- **THEN** 活跃 PluginContext 的 locale flow 发布新值
- **AND** plugin i18n reader 只在该插件声明的 bundle 中按 exact/language/default 次序定位资源
- **AND** Host Res catalog 不增加 plugin key

### Requirement: plugin i18n 文件定位具有具名结果

PluginLocalization MUST 区分 bundle found、missing-locale、missing-namespace 与 bundle-load failure；生产 Host 不得以 UnsupportedOperationException、固定 en-US 或空字符串代替结果，也不得从另一插件或 Host catalog 猜测 fallback。message key、参数和 pattern 错误属于插件选择的 formatter，不由 Host 重新定义。

#### Scenario: 插件缺少 locale variant

- **WHEN** 当前 locale 没有该插件 variant，但插件声明 default bundle
- **THEN** reader 返回该插件 default bundle
- **AND** 保留 fallback locale 事实
- **AND** 不读取其他插件 bundle

### Requirement: PluginStorage 与 PluginFiles 物理 owner 明确

Host MUST 分开提供 package 只读文件、按持久 Host domain＋Feature family＋bundle family 隔离的 persistent data、cache 与临时目录。路径解析锁定精确 scope，拒绝逃逸与 symlink 穿越；可信插件仍可使用普通 JVM/native 能力，不把 Host 路径边界冒充 sandbox。

普通 DataStore、PluginStorage 与已交付 Path 继续使用捕获的数据代，管理 close、禁用或撤出 MUST NOT 强制使其失效或切代。Host 不能撤销普通 Path；显式可关闭的 reader/session/log handle 仍按自身 owner 合同终结。

#### Scenario: update 后读取持久数据

- **WHEN** 同一持久 Host domain 内同 family 的新版本被选择
- **THEN** 持久数据 scope 保留；只有显式迁移成功提交才切换当前数据代
- **AND** 新建 Context 捕获当前代，既有 DataStore／PluginStorage／Path 保持原代
- **AND** package files 仍指向各自 exact installation
- **AND** version-scoped cache 不冒充持久数据

### Requirement: scoped settings 使用声明 owner

Host MUST 提供按持久 Host domain＋Feature family＋bundle family 隔离的 `DataStore<Preferences>`，允许插件在其上建立自己的 typed adapter，并具有 schema/version sidecar、插件声明的默认策略、原子提交、损坏诊断和显式 migration。一个插件不得通过 Host settings API 读取另一个插件 scope；Host 不解释插件业务字段。普通 Context、迁移和启动恢复 MUST 共用实际 contextRoot 的同一目录计算，域标识经确定性摘要进入 domains，不直接拼用户字符串；版本和数据代不是新的 domain。

#### Scenario: settings migration 失败

- **WHEN** 新插件版本的 migration 无法提交
- **THEN** 当前 authority 与数据代不切换，原 settings bytes 保持可恢复
- **AND** 新 Runtime 对该 scope fail closed 或使用插件明确声明的 default policy
- **AND** Host 报告 migration failure

### Requirement: logger 具有 plugin/module/run 上下文

PluginContext logger 和 native bridge MUST 自动绑定 exact plugin、module、可选 run/domain identity；Host log writer MUST 有有界 flush、关闭和失败诊断。插件 logger 名称不能覆盖 Host identity 字段。

#### Scenario: worker 在 flush 前死亡

- **WHEN** worker 进程在 terminal log barrier 前死亡
- **THEN** Host 将日志标为 truncated/unknown
- **AND** 不伪造 flush success
- **AND** 已持久写入记录保持可读

### Requirement: Context 生命周期跟随贡献对象

Host MUST 为 contribution/AttackSession/Operation/Provider 创建与其 owner 和 activation scope 一致的 Context，管理 close 不使已交付的普通 DataStore／PluginStorage 失效或切换数据代；显式可关闭的 Host-owned reader/session/log handle 按其自身 owner 合同终结。已经交付给可信插件的普通OS Path不可撤销，不计作可关闭handle。Context 不得暴露 Container；Container 仍只在 Attack execution route 绑定。

#### Scenario: 管理关闭后普通对象保持原代

- **WHEN** 管理关闭运行图后，调用者仍持有普通 DataStore、PluginStorage 或 Path
- **THEN** 原对象继续使用捕获的数据代，管理关闭不切换或删除旧代
- **AND** 不重开 Runtime 或创建隐式新 scope
- **AND** 不宣称此前已交付的普通JVM Path已失效
