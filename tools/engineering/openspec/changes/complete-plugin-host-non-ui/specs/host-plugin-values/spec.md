## ADDED Requirements

### Requirement: ResourceLibrary 在所有来源上保持同一事务语义

Host MUST 对 package read-only resource、user resource、Provider publish 和 external import 提供同一 query/ref/revision 视图；每个revision MUST保存exact Resource contract identity。create/update/delete MUST 在 metadata index 与物理对象间原子提交或留下可重放 recovery 记录。

#### Scenario: metadata 提交前进程死亡

- **WHEN** 新 user resource 的物理对象已固定而 index 尚未提交
- **THEN** recovery 将其识别为待提交或可回收对象
- **AND** 普通 query 不返回半提交 ResourceRef

### Requirement: external resource import 保留 provenance

Host MUST 固定外部输入及其声明的source contract；若目标ResourceType不接受该contract，命令必须显式选择一个source→target direct converter。Host随后调用声明支持target contract的codec/validator，并在提交ResourceRef时保存target contract、来源、digest、media type与适用的原始名称。unsupported contract、转换/验证失败或取消不得改变当前选择。

#### Scenario: contract codec 拒绝导入

- **WHEN** 声明支持 target contract 的 codec 判定输入无效
- **THEN** Host 不创建 revision
- **AND** 临时输入被回收或登记重试
- **AND** 当前 Attack preparation ref 不变

### Requirement: Contract codec、converter、Matcher 与 CRUD hooks 由 exact binding 解析

Host MUST 按 caller、domain、exact contract 和 exact installation binding 解析声明支持该 contract 的 codec；按 caller/domain/ResourceType 解析 matcher、editor/CRUD hooks。converter MUST 声明一个 exact source contract 和 target contract，并只在当前导入或显式转换命令选择时执行。多个支持同一 contract 的 codec 或同一 source/target 的 converter 候选且无 exact selection 时返回 conflict；Host 不得按 ResourceType、media type、plugin version 或加载顺序决定 bytes 格式或转换。Resource migration SHALL 使用 descriptor 单独声明的 exact target codec，不复用或猜测 caller/domain binding。

#### Scenario: 已绑定codec不支持revision contract

- **WHEN** caller/domain当前选择的codec没有声明支持ResourceRef记录的contract
- **THEN** Host返回unsupported-contract而不调用该codec
- **AND** 不按ResourceType寻找任意fallback实现

#### Scenario: 两个 matcher 同时可用

- **WHEN** ONE 语义的 matcher point 存在两个 domain-enabled contribution 且无 selection
- **THEN** Host 返回 binding conflict
- **AND** 不调用任一 matcher

### Requirement: package resource 编辑使用 copy-on-edit

Package resource MUST 保持只读。修改请求 MUST 先把所选 revision 复制为 user-owned resource，再调用 hook/codec 提交新 revision；不得修改安装目录。

#### Scenario: 编辑 bundled resource

- **WHEN** caller 修改 bundled package 中的 resource
- **THEN** 安装目录 bytes 与 manifest digest 不变
- **AND** 返回新的 user ResourceRef
- **AND** provenance 指向原 package resource

### Requirement: ArtifactStore 管理大文件而不伪装 Document

Host MUST 为 boot image、KO、archive 和其他大对象提供 stream/path/ref、长度、digest、media type、owner、retention 与原子发布。ArtifactRef 不得把大文件内容内联进 JSON/Document store。

#### Scenario: Artifact 发布中断

- **WHEN** writer 在 digest/length 完成前失败
- **THEN** ArtifactRef 不可见
- **AND** 临时物被回收或进入具名 recovery ledger
- **AND** 原 artifact revision 不变

### Requirement: Exporter 只消费已冻结 ref

Host MUST 让 Exporter 从冻结的 ResourceRef/ArtifactRef/Run result 读取，并将目标写入 platform export sink；Exporter 不拥有源对象生命周期，也不得通过输出失败重写业务 OperationOutcome。

#### Scenario: destination 写入失败

- **WHEN** export sink 在写入后半段失败
- **THEN** Host 返回 export infrastructure failure
- **AND** 源 Resource/Artifact 和 run result 不变
- **AND** 不把部分输出报告为成功

### Requirement: 发布后迁移可恢复且按 scope 执行

Resource/settings/storage schema migration MUST 声明输入版本、输出版本、scope 和幂等标识；Resource migration 还 MUST 声明 source contract、target contract 和 exact target codec ref。它的 exact migration implementation MUST 直接把 source-contract inputs 变成 target-contract outputs；Host 不得在此管线中隐式调用 converter。Host MUST 在切换 authority 前用 descriptor 指定且声明支持 target contract 的 codec 解析/验证新对象并保留恢复事实。不得全局扫描后静默猜测插件业务迁移，也不得以当前 caller/domain codec 反推持久对象 contract。

#### Scenario: 多版本并存时迁移

- **WHEN** 两个 exact versions 同时安装且只一个被选择迁移
- **THEN** migration 只作用于声明的 coordinate/scope
- **AND** 另一 version 的 package objects 与 active refs 不变

#### Scenario: migration输出声明错误contract

- **WHEN** Resource migration输出的contract不是descriptor声明的target contract，或target contract没有支持它的codec
- **THEN** ledger不得进入PREPARED
- **AND** 当前Resource authority与existing refs保持不变
- **AND** prepared output被回收或登记在同一recovery ledger

#### Scenario: target codec存在多个支持者

- **WHEN** 多个 codec 声明支持 target contract
- **THEN** Host 只 admit 并冻结 descriptor 的 exact target codec ref
- **AND** descriptor 未指定、ref 不可用或不支持 target contract 时 migration 在 Freeze 失败

### Requirement: Migration 使用冻结实现和 prepare/commit 生命周期

Migration MUST 在锁内冻结输入 identity/revision/generation、exact migration implementation、descriptor 指定的 target codec 及其 contract support fact，并取得相应 installation/object lease。ledger MUST 记录这些 exact refs 和 expected availability。它 MUST 在锁外的具名有界 Runtime/Context scope 执行插件 migration 与冻结的 validator，再在锁内以 CAS 重新验证 selection、generation、输入 revision 及两个 exact implementation 的 availability/support 后提交。

#### Scenario: migration进行中selection改变

- **WHEN** migration已在锁外prepare，而另一管理命令改变selected exact version或输入revision
- **THEN** commit CAS失败且不切换当前authority
- **AND** prepared outputs被回收或留入同一recovery ledger
- **AND** migration Runtime/Context和installation lease各关闭一次

#### Scenario: target codec在prepare后不可用

- **WHEN** target codec 的 exact installation 在 prepare 后不再满足冻结的 availability/support fact
- **THEN** commit CAS 返回 STALE 且不切换 Resource authority
- **AND** prepared outputs 被回收或登记在同一 recovery ledger

### Requirement: Migration 插件代码与失败终结不进入全局锁

Host MUST NOT 在持有全局 PluginStoreTransactionLock 时执行任意插件代码或长 I/O。每次取消、进程死亡、migration/close 失败、卸载竞态或 CAS 失败 MUST 只有一个终态，并回收或登记 prepared outputs。

#### Scenario: target codec validation抛出异常

- **WHEN** 冻结的 target codec 在锁外 validation 时失败
- **THEN** ledger 不进入 PREPARED
- **AND** migration、validator、object 与 installation owners 各终结一次

#### Scenario: migration期间请求卸载实现版本

- **WHEN** migration实现的exact installation仍被lease持有且收到卸载请求
- **THEN** 卸载只登记pending deletion
- **AND** migration按成功提交、失败或取消的唯一终态释放lease后才允许物理删除
