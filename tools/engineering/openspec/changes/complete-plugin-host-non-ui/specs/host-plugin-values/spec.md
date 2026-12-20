## ADDED Requirements

### Requirement: ResourceLibrary 在所有来源上保持同一事务语义

Host MUST 对 package read-only resource、user resource、Provider publish 和 external import 提供同一 query/ref/revision 视图；create/update/delete MUST 在 metadata index 与物理对象间原子提交或留下可重放 recovery 记录。

#### Scenario: metadata 提交前进程死亡

- **WHEN** 新 user resource 的物理对象已固定而 index 尚未提交
- **THEN** recovery 将其识别为待提交或可回收对象
- **AND** 普通 query 不返回半提交 ResourceRef

### Requirement: external resource import 保留 provenance

Host MUST 固定外部输入、调用 type-owned codec/validator，并在提交 ResourceRef 时保存来源、digest、media type 与适用的原始名称。失败或取消不得改变当前选择。

#### Scenario: codec 拒绝导入

- **WHEN** type-owned codec 判定输入无效
- **THEN** Host 不创建 revision
- **AND** 临时输入被回收或登记重试
- **AND** 当前 Attack preparation ref 不变

### Requirement: Codec Matcher 与 CRUD hooks 由 exact binding 解析

Host MUST 按 caller、domain、ResourceType 和 exact installation binding 解析 codec、matcher、editor/CRUD hooks；多个候选且无 exact selection 时返回 conflict，不按加载顺序选择。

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

Resource/settings/storage schema migration MUST 声明输入版本、输出版本、scope 和幂等标识；Host MUST 在切换 authority 前验证新对象并保留恢复事实。不得全局扫描后静默猜测插件业务迁移。

Migration MUST 使用prepare/commit生命周期：锁内冻结输入identity/revision/generation并取得installation/object lease；锁外在具名有界Runtime/Context scope执行插件migration；锁内commit时以CAS重新验证selection、generation和输入revision。Host MUST NOT 在持有全局PluginStoreTransactionLock时执行任意插件代码。取消、进程死亡、migration/close失败、卸载竞态和CAS失败 MUST 只有一个终态，并回收或登记prepared outputs。

#### Scenario: 多版本并存时迁移

- **WHEN** 两个 exact versions 同时安装且只一个被选择迁移
- **THEN** migration 只作用于声明的 coordinate/scope
- **AND** 另一 version 的 package objects 与 active refs 不变

#### Scenario: migration进行中selection改变

- **WHEN** migration已在锁外prepare，而另一管理命令改变selected exact version或输入revision
- **THEN** commit CAS失败且不切换当前authority
- **AND** prepared outputs被回收或留入同一recovery ledger
- **AND** migration Runtime/Context和installation lease各关闭一次

#### Scenario: migration期间请求卸载实现版本

- **WHEN** migration实现的exact installation仍被lease持有且收到卸载请求
- **THEN** 卸载只登记pending deletion
- **AND** migration按成功提交、失败或取消的唯一终态释放lease后才允许物理删除
