## ADDED Requirements

### Requirement: Host 按能力合同承载插件而非识别产品名称

Host MUST 只根据 manifest module、artifact role、extension point、Operation contract、runtime target 与 exact binding 决定装载和执行；通用 Host 代码不得按 Diagnose、43499、43284、98260、Extractor 或其他产品名称选择路径。新增插件类型 MUST 通过公开合同组合表达，不得新增 Host-internal 临时接口。

#### Scenario: 第三方插件提供与内置插件相同能力

- **WHEN** 第三方 package 通过已 admission 的公开合同提供同一 capability
- **THEN** Host 使用普通 exact binding 和 activation 路径承载它
- **AND** 不要求 package ID、类名或安装来源匹配内置插件

### Requirement: data-only package 不创建代码 Runtime

仅包含 DATA/RESOURCE/i18n/manifest 的 package MUST 可安装、索引、选择和作为 Resource/Artifact 输入使用，而不创建 ClassLoader、加载生成 module 或要求虚构 entry class。若 package 同时声明代码 module，则只有该代码 module 进入对应 runtime admission。

#### Scenario: profile package 被选择

- **WHEN** activation 选择一个有效 data-only profile package
- **THEN** Host 解析其 exact package resource/ref 并交给真实 consumer
- **AND** 不创建 DEX/JAR ClassLoader
- **AND** 不要求空实现类或临时 Provider

### Requirement: Custom 使用公开动态 Operation 能力

Custom/advanced caller MUST 通过公开的 exact PluginProxy/Operation surface 枚举、选择和调用当前process/runtime内已发布 Operation。Host MUST 保留 typed Operation 的同一 admission、domain enable、local binding/dispatch 和 outcome 语义；不得为 Custom 合成跨进程调用、暴露实现反射、任意 Host service locator 或绕过 activation 的内部 dispatch。需要另一进程时，contract owner MUST 以显式local forwarding implementation拥有wire、失败和远端生命周期。

#### Scenario: Custom 调用另一个插件的 Operation

- **WHEN** Custom caller 在其 domain 中选择一个 exact published Operation
- **THEN** Host 按该 caller 的 exact activation/binding 在当前runtime解析实现并本地调用
- **AND** 未启用或 shape 不匹配时返回具名不可用事实
- **AND** 不反射 contribution implementation
- **AND** 不自动启动另一个physical run

### Requirement: Extractor 是普通 exact contribution

Extractor、codec、matcher 和其他预处理能力 MUST 通过公开 Operation 或 extension point 声明，并遵守 caller/domain/exact installation binding。Host 不得内置 extractor registry、按文件类型猜测实现或在多个候选中按加载顺序选择。

#### Scenario: 两个 Extractor 支持同一输入

- **WHEN** caller domain 中存在两个兼容候选且没有 exact selection
- **THEN** Host 报告 binding conflict
- **AND** 不运行任一 Extractor

### Requirement: toolchain 由目标与 artifact binding 选择

Host MUST 将 D8、native build、profile/extractor 工具和其他 toolchain 表达为具名 tool capability、target constraints、版本和 artifact inputs/outputs；选择 MUST 来自 exact binding 或明确 Host policy，不得依赖 PATH 首项、插件名称或当前工作目录。Host MUST 记录实际 tool identity、输入摘要、输出摘要和退出事实。

#### Scenario: Android 与未来 Desktop target 需要不同工具plan

- **WHEN** platform-neutral binding fixture为同一逻辑任务分别计算Android ARM64与Desktop Linux x64 target plan
- **THEN** 共享Host core分别解析满足target constraints的exact tool capability和provenance plan
- **AND** 不把Android二进制计划为Desktop工具
- **AND** 只有Android adapter实际启动本change承诺的tool；Desktop process/tool execution继续明确为`NOT_RUN`

### Requirement: SDK 与 Operation contract 以稳定 artifact 发布

Plugin API、Operation processor、package Gradle plugin 与可共享 Operation contract MUST 具有非 `unspecified` 的版本化发布坐标、兼容性元数据和可重放的外部消费 fixture。调用方与 Provider MUST 依赖同一 contract artifact；Host 不接受靠复制同名源码产生的不同 JVM class identity 作为同一 local contract。

跨插件 local contract MUST 在运行时只有一个 exact module owner。Provider/caller MAY 在编译期消费同一发布 artifact，但 package tooling MUST 让非 owner 以 compile-only/external contract 方式声明对 owner module 的依赖，不得把合同 classes 复制进多个隔离 payload。

#### Scenario: 独立仓库构建 Operation-only Provider

- **WHEN** 外部 fixture 只使用发布坐标声明 API、processor、package plugin 和 contract dependency
- **THEN** clean environment 可生成通过 schema/admission 的 `.glplugin.zip`
- **AND** Host fixture 可装载其 contribution 并由独立 caller 调用
- **AND** contract class 只从 manifest 声明的 exact owner module ClassLoader 解析
- **AND** fixture 不引用主仓库 project path 或未发布 JAR

### Requirement: Android 与未来 Desktop adapter 共享 jvmShared Host core

非 UI plugin management、package、registry、activation、Resource/Artifact、Operation 与生命周期核心 MUST 位于 `jvmSharedMain` 或等价共享 JVM source set。Android/Desktop 差异 MUST 只由实际平台能力 adapter 承担；不得复制一套 Desktop registry/runtime 语义。本 change MUST 证明共享核心不 import Android API，并通过 JVM/headless core fixture 验证 platform-neutral 行为。Desktop 产品入口、Container、进程和专属 actual MAY 按上层裁定延期，但 MUST 保持 `NOT_RUN`，不得用空壳 actual 或虚假 capability 冒充支持。

#### Scenario: platform-neutral fixture 扫描 data-only package

- **WHEN** 共享 JVM fixture 与 Android adapter 扫描同一有效 package bytes
- **THEN** 两者得到相同 package identity、manifest、resource 和 activation validation 结果
- **AND** 共享实现不依赖 Android API
- **AND** 未实现的 Desktop adapter 仍明确为 `NOT_RUN`

### Requirement: 平台代码 payload 显式区分

Manifest/package schema MUST 显式表达 platform、architecture、minimum runtime 与代码 payload kind。Android JVM code 使用 DEX/Android-compatible payload，Desktop JVM code 使用 JAR/classes，native payload 使用目标平台格式；Host MUST 在 ClassLoader 或进程启动前拒绝不兼容 payload，不通过扩展名或加载失败后猜测平台。

#### Scenario: Desktop Host 收到 Android-only DEX

- **WHEN** platform-neutral compatibility fixture 以 Desktop target 检查只声明 Android DEX 的 exact installation
- **THEN** validation 返回 target-incompatible
- **AND** 不进入任何 ClassLoader factory
- **AND** 不改变该 package 的安装或其他平台 selection
